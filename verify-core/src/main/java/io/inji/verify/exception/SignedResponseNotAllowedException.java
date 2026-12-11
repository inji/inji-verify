package io.inji.verify.exception;

/**
 * Thrown when a direct_post.jwt {@code response} is signed (a JWS, or a JWS wrapped in a JWE).
 * OpenID4VP 1.0 requires an unsigned, encrypted response.
 */
public class SignedResponseNotAllowedException extends InvalidDirectPostJwtResponseException {
    public SignedResponseNotAllowedException(String customMessage) {
        super(customMessage);
    }
}
