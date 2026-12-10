package io.inji.verify.utils;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.crypto.ECDHDecrypter;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.util.JSONObjectUtils;

import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.InvalidDirectPostJwtResponseException;
import io.inji.verify.exception.InvalidEncryptedResponseException;
import io.inji.verify.exception.ResponseEncryptionKeyUnavailableException;
import io.inji.verify.exception.ResponseEncryptionNotConfiguredException;
import io.inji.verify.exception.SignedResponseNotAllowedException;
import io.inji.verify.exception.UnsupportedResponseEncryptionException;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.key.PrivateKeyWrapper;

import java.security.GeneralSecurityException;

import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.inji.verify.shared.Constants;
import java.time.Instant;


import java.io.IOException;
import java.text.ParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decrypts the {@code response} parameter of an OpenID4VP {@code direct_post.jwt} submission
 * (a compact-serialized JWE) and returns its payload claims (vp_token, state, error, ...).
 * <p>
 * OpenID4VP 1.0 requires an unsigned, encrypted response. Signed responses (a bare JWS, or a
 * JWS wrapped in a JWE) are refused with {@link SignedResponseNotAllowedException}.
 * <p>
 * The verifier's private encryption key is supplied by the caller (it is per-request state,
 * not owned by this component).
 */
@Slf4j
@Component
public class DirectPostJwtResponseDecoder {

    private static final int MAX_KID_LENGTH = 64;

    private final Set<EncryptionMethod> allowedEnc;


    private final PrivateKeyWrapper privateKeyWrapper;

    private final AuthorizationRequestCreateResponseRepository authorizationRequestCreateResponseRepository;

    public DirectPostJwtResponseDecoder(
            @Value("${inji.verify.response-encryption.enc-values:A128GCM,A256GCM}") List<String> encValues,
            PrivateKeyWrapper privateKeyWrapper,
            AuthorizationRequestCreateResponseRepository authorizationRequestCreateResponseRepository) {
        this.privateKeyWrapper = privateKeyWrapper;
        this.authorizationRequestCreateResponseRepository = authorizationRequestCreateResponseRepository;
        this.allowedEnc = encValues.stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(EncryptionMethod::parse)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * @param response   compact JWE string from the {@code response} form field
     * @return the decrypted payload as a claims map
     * @throws SignedResponseNotAllowedException if the response is signed (JWS, or signed then encrypted)
     * @throws InvalidDirectPostJwtResponseException for any other unacceptable response
     * @throws VPRequestValidationException if no usable VP request exists for the JWE kid
     * @throws ResponseEncryptionNotConfiguredException if the wrapping key is not configured (500)
     * @throws ResponseEncryptionKeyUnavailableException if the stored key cannot be unwrapped (500)
     */
    public Map<String, Object> decode(String response) {
        if (response == null || response.isBlank()) {
            throw new InvalidEncryptedResponseException("response is empty");
        }
        JWEObject jwe = parseJWE(response);

        verifyJweHeader(jwe);

        JWEHeader header = jwe.getHeader();
        String kid = header.getKeyID();

        // Resolve the VP request using only this kid (never tries other keys).
        // Throws VPRequestValidationException: NO_MATCHING_VP_REQUEST, RESPONSE_MODE_MISMATCH,
        // VP_REQUEST_EXPIRED or VP_ALREADY_SUBMITTED.
        AuthorizationRequestCreateResponse authRequest = resolveRequestByEncryptionKid(kid);
        String WrappedResponseEncryptionPrivateKey = authRequest.getResponseEncryptionPrivateKey();

        if (!privateKeyWrapper.isConfigured()) {
            log.error("direct_post.jwt response cannot be processed: inji.verify.response-encryption.wrapping-key is not configured");
            throw new ResponseEncryptionNotConfiguredException();
        }

        String unwrappedPrivateJwk;
        try {
            unwrappedPrivateJwk = privateKeyWrapper.unwrap(WrappedResponseEncryptionPrivateKey, kid);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Operational fault (e.g. wrapping key changed or stored value corrupted), not a Wallet or decryption failure.
            log.error("Operational fault: stored response encryption key for a valid VP request could not be unwrapped "
                    + "(check inji.verify.response-encryption.wrapping-key was not changed): {}", e.getClass().getSimpleName());
            throw new ResponseEncryptionKeyUnavailableException(e);
        }

        if (unwrappedPrivateJwk == null || unwrappedPrivateJwk.isBlank()) {
            log.error("Operational fault: unwrapped response encryption key is empty");
            throw new ResponseEncryptionKeyUnavailableException(null);
        }

        Map<String, Object> payload;
        String plaintext;
        try {
            jwe.decrypt(new ECDHDecrypter(ECKey.parse(unwrappedPrivateJwk)));
            plaintext = jwe.getPayload().toString();
            rejectDuplicateMembers(plaintext);
            payload = jwe.getPayload().toJSONObject();
        } catch (JOSEException | ParseException e) {
            throw new InvalidDirectPostJwtResponseException("response decryption failed", e);
        }

        if (payload == null) {
            // A signed-then-encrypted response decrypts to a compact JWS rather than a JSON object.
            if (looksLikeCompactJws(plaintext)) {
                throw signedResponse("JWE wrapping a JWS");
            }
            throw new InvalidEncryptedResponseException("response payload is not a JSON object");
        }
        if (payload.isEmpty()) {
            throw new InvalidDirectPostJwtResponseException("decrypted response payload is empty");
        }

        verifyPayload(payload, authRequest.getRequestId());
        
        return payload;
    }

    /**
     * Parses a compact-serialized JWE (header.encryptedKey.iv.ciphertext.tag) into a {@link JWEObject}.
     * The returned object is still encrypted.
     *
     * @param response compact JWE string
     * @return the parsed, not yet decrypted JWE
     * @throws SignedResponseNotAllowedException if the value has 3 parts (a bare JWS)
     * @throws InvalidEncryptedResponseException if it is not a valid 5-part compact JWE
     */
    private static JWEObject parseJWE(String response) throws SignedResponseNotAllowedException, InvalidEncryptedResponseException {
        String compact = response.trim();
        int parts = compact.split("\\.", -1).length;
        if (parts == 3) {
            throw signedResponse("bare JWS");
        }
        if (parts != 5) {
            throw new InvalidEncryptedResponseException("response is not a compact JWE");
        }

        try {
            return JWEObject.parse(compact);
        } catch (ParseException e) {
            throw new InvalidEncryptedResponseException("response is not a valid JWE", e);
        }
    }

    /**
     * Checks the JWE header before any decryption is attempted.
     *
     * @param jwe the parsed, still encrypted JWE
     * @throws SignedResponseNotAllowedException if the header has {@code cty: "JWT"} (signed, then encrypted)
     * @throws UnsupportedResponseEncryptionException if the header violates any of these rules:
     *         {@code alg} is exactly {@code ECDH-ES}; {@code enc} is one of the configured values
     *         ({@code inji.verify.response-encryption.enc-values}); {@code kid} is present and at most
     *         64 characters; {@code epk} is present with {@code kty=EC}, {@code crv=P-256}; no {@code zip};
     *         no {@code crit}
     */
    private void verifyJweHeader(JWEObject jwe) throws SignedResponseNotAllowedException, UnsupportedResponseEncryptionException {
        JWEHeader header = jwe.getHeader();
        if ("JWT".equalsIgnoreCase(header.getContentType())) {
            throw signedResponse("JWE with cty=JWT");
        }
        if (!JWEAlgorithm.ECDH_ES.equals(header.getAlgorithm())) {
            throw unsupported("alg");
        }
        if (!allowedEnc.contains(header.getEncryptionMethod())) {
            throw unsupported("enc");
        }
        String kid = header.getKeyID();
        if (kid == null || kid.isEmpty() || kid.length() > MAX_KID_LENGTH) {
            throw unsupported("kid");
        }
        JWK epk = header.getEphemeralPublicKey();
        if (!(epk instanceof ECKey ecKey) || !Curve.P_256.equals(ecKey.getCurve())) {
            throw unsupported("epk");
        }
        if (header.getCompressionAlgorithm() != null) {
            throw unsupported("zip");
        }
        if (header.getCriticalParams() != null && !header.getCriticalParams().isEmpty()) {
            throw unsupported("crit");
        }
    }

    /**
     * Checks the decrypted payload before it is passed on to verification.
     * <ul>
     *   <li>{@code state} is present and equals the {@code requestId} of the row found by kid</li>
     *   <li>the payload contains {@code vp_token} or {@code error}</li>
     *   <li>{@code vp_token}, if present, is a JSON object</li>
     *   <li>{@code error} / {@code error_description}, if present, are a Wallet error: they are
     *       not rejected here and must be strings</li>
     * </ul>
     * Payload content is never logged.
     *
     * @param payload     the decrypted payload claims
     * @param requestId   the requestId of the VP request resolved by the JWE kid
     * @throws VPRequestValidationException       STATE_MISMATCH if state is missing or differs
     * @throws InvalidEncryptedResponseException  INVALID_ENCRYPTED_RESPONSE if neither vp_token nor error
     *                                            is present, or vp_token / error have the wrong type
     */
    private static void verifyPayload(Map<String, Object> payload, String requestId) {
        Object state = payload.get("state");
        if (!(state instanceof String stateValue) || !stateValue.equals(requestId)) {
            log.warn("Refused direct_post.jwt response: state missing or does not match the VP request");
            throw new VPRequestValidationException(ErrorCode.STATE_MISMATCH);
        }

        boolean hasVpToken = payload.get("vp_token") != null;
        boolean hasError = payload.get("error") != null;
        if (!hasVpToken && !hasError) {
            log.warn("Refused direct_post.jwt response: payload has neither vp_token nor error");
            throw new InvalidEncryptedResponseException("payload has neither vp_token nor error");
        }

        if (hasVpToken && !(payload.get("vp_token") instanceof Map)) {
            log.warn("Refused direct_post.jwt response: vp_token is not a JSON object");
            throw new InvalidEncryptedResponseException("vp_token is not a JSON object");
        }

        // error / error_description are a Wallet error (handled downstream), not a decryption failure.
        if (hasError) {
            Object errorDescription = payload.get("error_description");
            if (!(payload.get("error") instanceof String)
                    || (errorDescription != null && !(errorDescription instanceof String))) {
                log.warn("Refused direct_post.jwt response: error / error_description are not strings");
                throw new InvalidEncryptedResponseException("error / error_description must be strings");
            }
        }
    }

    private static void validateSignedClientId(AuthorizationRequestCreateResponse authRequest) throws VPRequestValidationException {
        AuthorizationRequestResponseDto authDetails = authRequest.getAuthorizationDetails();
        String clientId = authDetails.getClientId();
        if (!isSignedRequestScheme(clientId)) {
            throw new VPRequestValidationException(ErrorCode.DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID);
        }
    }


    
    private AuthorizationRequestCreateResponse resolveRequestByEncryptionKid(String kid) throws VPRequestValidationException {
        AuthorizationRequestCreateResponse request = authorizationRequestCreateResponseRepository
                .findByResponseEncryptionKid(kid)
                .orElseThrow(() -> new VPRequestValidationException(ErrorCode.NO_MATCHING_VP_REQUEST));
        if (!Constants.RESPONSE_MODE_DIRECT_POST_JWT.equals(request.getAuthorizationDetails().getResponseMode())) {
            throw new VPRequestValidationException(ErrorCode.RESPONSE_MODE_MISMATCH);
        }
        validateSignedClientId(request);
        if (request.getExpiresAt() < Instant.now().toEpochMilli()) {
            throw new VPRequestValidationException(ErrorCode.VP_REQUEST_EXPIRED);
        }
        if (request.getResponseEncryptionPrivateKey() == null) {
            throw new VPRequestValidationException(ErrorCode.VP_ALREADY_SUBMITTED);
        }
        return request;
    }

    /** Logs which header parameter was refused (never its value or the response content). */
    private static UnsupportedResponseEncryptionException unsupported(String param) {
        log.warn("Refused direct_post.jwt response: JWE header parameter not allowed ({})", param);
        return new UnsupportedResponseEncryptionException("JWE header not allowed: " + param);
    }

    /**
     * Scans a JSON-object plaintext for duplicate member names at any nesting depth, before it is
     * turned into a map (which would silently keep only the last value). Non-object or malformed
     * plaintext is left for the caller's existing handling.
     */
    private static void rejectDuplicateMembers(String plaintext) {
        if (!plaintext.stripLeading().startsWith("{")) {
            return;
        }
        JsonFactory factory = new JsonFactory().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        try (JsonParser parser = factory.createParser(plaintext)) {
            while (parser.nextToken() != null) {
                // walk every token so nested objects are checked too
            }
        } catch (JsonParseException e) {
            String message = e.getOriginalMessage();
            if (message != null && message.startsWith("Duplicate field")) {
                log.warn("Refused direct_post.jwt response: duplicate member in payload");
                throw new InvalidDirectPostJwtResponseException("decrypted response payload has duplicate members", e);
            }
            // Other syntax errors are handled by the normal "not a JSON object" path.
        } catch (IOException e) {
            throw new InvalidDirectPostJwtResponseException("response payload could not be parsed", e);
        }
    }

    private static boolean looksLikeCompactJws(String payload) {
        String p = payload.trim();
        return !p.startsWith("{") && p.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]*");
    }

    /** Logs the event (never the response content) so the Wallet's behaviour can be raised with its vendor. */
    private static SignedResponseNotAllowedException signedResponse(String kind) {
        log.warn("Refused direct_post.jwt response: signed responses are not allowed ({})", kind);
        return new SignedResponseNotAllowedException("Signed responses are not allowed");
    }

    private static boolean isSignedRequestScheme(String clientId) {
        return clientId != null && (
                clientId.startsWith(Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":")
                        || clientId.startsWith(Constants.CLIENT_ID_PREFIX_X509_SAN_DNS + ":"));
    }
}
