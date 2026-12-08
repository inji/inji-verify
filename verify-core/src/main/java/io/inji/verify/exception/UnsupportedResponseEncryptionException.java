package io.inji.verify.exception;

/**
 * Thrown when the JWE header of a direct_post.jwt {@code response} is not allowed
 * (alg, enc, kid, epk, zip or crit).
 */
public class UnsupportedResponseEncryptionException extends InvalidDirectPostJwtResponseException {
    public UnsupportedResponseEncryptionException(String customMessage) {
        super(customMessage);
    }
}
