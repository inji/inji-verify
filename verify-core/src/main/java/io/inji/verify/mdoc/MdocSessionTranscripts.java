package io.inji.verify.mdoc;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWK;
import com.upokecenter.cbor.CBORObject;
import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.shared.Constants;
import org.springframework.util.StringUtils;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;

/**
 * Builds the ISO/IEC 18013-5 {@code SessionTranscript} that an mdoc {@code deviceSignature} is made
 * over, for each OpenID4VP delivery route.
 * <p>
 * The route (response mode) decides the transcript; each route has its own builder and none is
 * reused for another (BR-2). Every input comes from the authorization request as this Verifier
 * recorded it, never from the response (BR-1), so a response made for another request, nonce or
 * client_id does not verify.
 */
public final class MdocSessionTranscripts {

    static final String OPENID4VP_HANDOVER = "OpenID4VPHandover";

    private MdocSessionTranscripts() {
    }

    /**
     * The transcript for the response mode recorded on {@code request}. Only {@code direct_post.jwt}
     * is in scope for mdoc; any other mode is refused by name rather than given a transcript built
     * for a different route.
     *
     * @throws MdocHolderBindingException RESPONSE_ENCRYPTION_KEY_UNAVAILABLE if the encryption key
     *         the thumbprint is taken from is no longer recorded, or MDOC_SESSION_TRANSCRIPT_UNSUPPORTED
     */
    public static CBORObject forAuthorizationRequest(AuthorizationRequestCreateResponse request) {
        AuthorizationRequestResponseDto details = request.getAuthorizationDetails();
        String responseMode = details.getResponseMode();
        if (Constants.RESPONSE_MODE_DIRECT_POST_JWT.equals(responseMode)) {
            return forDirectPostJwt(details, request.getResponseEncryptionPublicJwk());
        }
        throw new MdocHolderBindingException(ErrorCode.MDOC_SESSION_TRANSCRIPT_UNSUPPORTED,
                ErrorCode.MDOC_SESSION_TRANSCRIPT_UNSUPPORTED.getErrorMessage() + " Response mode: " + responseMode);
    }

    /**
     * {@code direct_post.jwt} (OpenID4VP 1.0 Appendix B.2.6.1): the response is encrypted, so the
     * handover carries the RFC 7638 SHA-256 thumbprint of the public key sent in client_metadata.
     */
    private static CBORObject forDirectPostJwt(AuthorizationRequestResponseDto details, String encryptionPublicJwk) {
        if (!StringUtils.hasText(encryptionPublicJwk)) {
            throw new MdocHolderBindingException(ErrorCode.RESPONSE_ENCRYPTION_KEY_UNAVAILABLE);
        }
        byte[] thumbprint;
        try {
            thumbprint = JWK.parse(encryptionPublicJwk).toPublicJWK().computeThumbprint("SHA-256").decode();
        } catch (ParseException | JOSEException e) {
            throw new MdocHolderBindingException(ErrorCode.RESPONSE_ENCRYPTION_KEY_UNAVAILABLE);
        }
        return openId4VpHandoverTranscript(details.getClientId(), details.getNonce(), thumbprint, details.getResponseUri());
    }

    /**
     * <pre>
     * SessionTranscript = [ null, null, OpenID4VPHandover ]
     * OpenID4VPHandover = [ "OpenID4VPHandover", sha-256(OpenID4VPHandoverInfoBytes) ]
     * OpenID4VPHandoverInfo = [ clientId, nonce, jwkThumbprint / null, responseUri ]
     * </pre>
     * {@code clientId} is the full client_id, including its prefix.
     */
    static CBORObject openId4VpHandoverTranscript(String clientId, String nonce, byte[] jwkThumbprint, String responseUri) {
        if (clientId == null || nonce == null || responseUri == null) {
            throw new MdocHolderBindingException(ErrorCode.MDOC_SESSION_TRANSCRIPT_UNSUPPORTED,
                    ErrorCode.MDOC_SESSION_TRANSCRIPT_UNSUPPORTED.getErrorMessage()
                            + " The request has no recorded client_id, nonce or response_uri.");
        }
        CBORObject handoverInfo = CBORObject.NewArray()
                .Add(CBORObject.FromObject(clientId))
                .Add(CBORObject.FromObject(nonce))
                .Add(jwkThumbprint == null ? CBORObject.Null : CBORObject.FromObject(jwkThumbprint))
                .Add(CBORObject.FromObject(responseUri));
        CBORObject handover = CBORObject.NewArray()
                .Add(CBORObject.FromObject(OPENID4VP_HANDOVER))
                .Add(CBORObject.FromObject(sha256(handoverInfo.EncodeToBytes())));
        return CBORObject.NewArray()
                .Add(CBORObject.Null)
                .Add(CBORObject.Null)
                .Add(handover);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** Hex of the encoded transcript, for debug logging only (BR-8: never in a refusal). */
    static String toHex(CBORObject transcript) {
        StringBuilder hex = new StringBuilder();
        for (byte b : transcript.EncodeToBytes()) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}
