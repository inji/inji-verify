package io.inji.verify.utils;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.crypto.ECDHDecrypter;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;

import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.InvalidEncryptedJwtResponseException;
import io.inji.verify.exception.SignedResponseNotAllowedException;
import io.inji.verify.exception.UnsupportedResponseEncryptionException;
import io.inji.verify.exception.VPRequestValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.text.ParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Decrypts the {@code response} parameter of an OpenID4VP encrypted-response submission
 * (a compact-serialized JWE) and returns its payload claims (vp_token, state, error, ...).
 * <p>
 * This class does no I/O: it never touches the database or the key wrapper. The caller supplies,
 * through a {@code keyResolver}, the verifier's private key and the expected {@code state} once the
 * JWE header has been validated. This keeps it reusable for other encrypted response modes
 * (e.g. {@code dc_api.jwt}, mdoc).
 * <p>
 * OpenID4VP 1.0 requires an unsigned, encrypted response. Signed responses (a bare JWS, or a
 * JWS wrapped in a JWE) are refused with {@link SignedResponseNotAllowedException}.
 */
@Slf4j
@Component
public class EncryptedResponseDecoder {

    private static final int MAX_KID_LENGTH = 64;

    private static final ObjectMapper STRICT_MAPPER = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    /**
     * What the caller resolves for a given JWE {@code kid}.
     *
     * @param privateJwk    the verifier's private encryption key, as a JWK JSON string
     * @param expectedState the {@code state} the decrypted payload must carry (the request id)
     */
    public record DecryptionKey(String privateJwk, String expectedState) {}

    private final Set<EncryptionMethod> allowedEnc;

    public EncryptedResponseDecoder(
            @Value("${inji.verify.response-encryption.enc-values:A128GCM,A256GCM}") List<String> encValues) {
        this.allowedEnc = encValues.stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(EncryptionMethod::parse)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * @param response    compact JWE string from the {@code response} form field
     * @param keyResolver called with the JWE {@code kid} only after the header passed validation;
     *                    returns the key and expected state, or throws if none can be provided
     * @return the decrypted payload as a claims map
     * @throws SignedResponseNotAllowedException if the response is signed (JWS, or signed then encrypted)
     * @throws InvalidEncryptedJwtResponseException for any other unacceptable response
     * @throws RuntimeException anything thrown by {@code keyResolver} is propagated unchanged
     */
    public Map<String, Object> decode(String response, Function<String, DecryptionKey> keyResolver) {
        if (response == null || response.isBlank()) {
            throw new InvalidEncryptedJwtResponseException("response is empty");
        }
        JWEObject jwe = parseJWE(response);

        verifyJweHeader(jwe);

        // Resolve the key using only this kid (never tries other keys).
        JWEHeader header = jwe.getHeader();
        DecryptionKey key = keyResolver.apply(header.getKeyID());

        String plaintext;
        try {
            jwe.decrypt(new ECDHDecrypter(ECKey.parse(key.privateJwk())));
            plaintext = jwe.getPayload().toString();
        } catch (JOSEException | ParseException e) {
            // Class name only: never the message, and never any response content.
            log.warn("Encrypted response refused: requestId={}, kid={}, alg={}, enc={}, outcome=decryption_failed ({})",
                    safe(key.expectedState()), safe(header.getKeyID()), header.getAlgorithm(),
                    header.getEncryptionMethod(), e.getClass().getSimpleName());
            throw new InvalidEncryptedJwtResponseException("response decryption failed", e);
        }

        // A signed-then-encrypted response decrypts to a compact JWS rather than a JSON object.
        if (looksLikeCompactJws(plaintext)) {
            throw signedResponse("JWE wrapping a JWS");
        }
        Map<String, Object> payload = parseJsonObject(plaintext);
        if (payload.isEmpty()) {
            throw new InvalidEncryptedJwtResponseException("decrypted response payload is empty");
        }

        verifyPayload(payload, key.expectedState());

        log.info("Encrypted response decrypted: requestId={}, kid={}, alg={}, enc={}, outcome=accepted",
                safe(key.expectedState()), safe(header.getKeyID()), header.getAlgorithm(), header.getEncryptionMethod());
        return payload;
    }

    /**
     * Parses a compact-serialized JWE (header.encryptedKey.iv.ciphertext.tag) into a {@link JWEObject}.
     * The returned object is still encrypted.
     *
     * @param response compact JWE string
     * @return the parsed, not yet decrypted JWE
     * @throws SignedResponseNotAllowedException if the value has 3 parts (a bare JWS)
     * @throws InvalidEncryptedJwtResponseException if it is not a valid 5-part compact JWE
     */
    private static JWEObject parseJWE(String response) throws SignedResponseNotAllowedException, InvalidEncryptedJwtResponseException {
        String compact = response.trim();
        int separators = 0;
        for (int i = 0; i < compact.length() && separators <= 4; i++) {
            if (compact.charAt(i) == '.') {
                separators++;
            }
        }
        if (separators == 2) {
            throw signedResponse("bare JWS");
        }
        if (separators != 4) {
            throw new InvalidEncryptedJwtResponseException("response is not a compact JWE");
        }

        try {
            return JWEObject.parse(compact);
        } catch (ParseException | IllegalArgumentException e) {
            // Nimbus throws IllegalArgumentException for some malformed headers (e.g. an epk carrying "d")
            throw new InvalidEncryptedJwtResponseException("response is not a valid JWE", e);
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
        if (header.getCriticalParams() != null) {
            throw unsupported("crit");
        }
    }

    /**
     * Checks the decrypted payload before it is passed on to verification.
     * <ul>
     *   <li>{@code state} is present and equals the expected state (the request id)</li>
     *   <li>the payload contains {@code vp_token} or {@code error}</li>
     *   <li>{@code vp_token}, if present, is a JSON object</li>
     *   <li>{@code error} / {@code error_description}, if present, are a Wallet error: they are
     *       not rejected here and must be strings</li>
     * </ul>
     * Payload content is never logged.
     *
     * @param payload       the decrypted payload claims
     * @param expectedState the state supplied by the key resolver
     * @throws VPRequestValidationException       STATE_MISMATCH if state is missing or differs
     * @throws InvalidEncryptedJwtResponseException  INVALID_ENCRYPTED_RESPONSE if neither vp_token nor error
     *                                            is present, or vp_token / error have the wrong type
     */
    private static void verifyPayload(Map<String, Object> payload, String expectedState) {
        Object state = payload.get("state");
        if (!(state instanceof String stateValue) || !stateValue.equals(expectedState)) {
            log.warn("Refused encrypted response: state missing or does not match the VP request");
            throw new VPRequestValidationException(ErrorCode.STATE_MISMATCH);
        }

        boolean hasVpToken = payload.get("vp_token") != null;
        boolean hasError = payload.get("error") != null;
        if (!hasVpToken && !hasError) {
            log.warn("Refused encrypted response: payload has neither vp_token nor error");
            throw new InvalidEncryptedJwtResponseException("payload has neither vp_token nor error");
        }

        if (hasVpToken && !(payload.get("vp_token") instanceof Map)) {
            log.warn("Refused encrypted response: vp_token is not a JSON object");
            throw new InvalidEncryptedJwtResponseException("vp_token is not a JSON object");
        }

        // error / error_description are a Wallet error (handled downstream), not a decryption failure.
        // error_description is type-checked independently of error.
        Object errorDescription = payload.get("error_description");
        if ((hasError && !(payload.get("error") instanceof String))
                || (errorDescription != null && !(errorDescription instanceof String))) {
            log.warn("Refused encrypted response: error / error_description are not strings");
            throw new InvalidEncryptedJwtResponseException("error / error_description must be strings");
        }
    }

    /** Wallet-controlled values (kid) go into logs: drop control characters so they cannot forge log lines. */
    /** Replaces control characters so untrusted values (e.g. the JWE kid) cannot forge log lines. */
    public static String safe(String value) {
        return value == null ? null : value.replaceAll("[\\p{Cntrl}]", "_");
    }

    /** Logs which header parameter was refused (never its value or the response content). */
    private static UnsupportedResponseEncryptionException unsupported(String param) {
        log.warn("Refused encrypted response: JWE header parameter not allowed ({})", param);
        return new UnsupportedResponseEncryptionException("JWE header not allowed: " + param);
    }

    /**
     * Parses the decrypted plaintext in a single pass, rejecting duplicate member names at any
     * nesting depth (a plain map parse would silently keep only the last value). Any parse failure,
     * or a plaintext that is not a JSON object, is refused.
     */
    private static Map<String, Object> parseJsonObject(String plaintext) {
        try {
            Map<String, Object> parsed = STRICT_MAPPER.readValue(plaintext, new TypeReference<Map<String, Object>>() {});
            if (parsed == null) {
                throw new InvalidEncryptedJwtResponseException("response payload is not a JSON object");
            }
            return parsed;
        } catch (IOException e) {
            // Never log the exception message: it can echo payload content.
            log.warn("Refused encrypted response: payload is not a valid JSON object without duplicate members");
            throw new InvalidEncryptedJwtResponseException("response payload is not a valid JSON object", e);
        }
    }

    private static boolean looksLikeCompactJws(String payload) {
        String p = payload.trim();
        return !p.startsWith("{") && p.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]*");
    }

    /** Logs the event (never the response content) so the Wallet's behaviour can be raised with its vendor. */
    private static SignedResponseNotAllowedException signedResponse(String kind) {
        log.warn("Refused encrypted response: signed responses are not allowed ({})", kind);
        return new SignedResponseNotAllowedException("Signed responses are not allowed");
    }
}
