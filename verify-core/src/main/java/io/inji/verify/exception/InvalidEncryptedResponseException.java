package io.inji.verify.exception;

/**
 * Thrown when a direct_post.jwt {@code response} is not a JWE, or cannot be decrypted
 * (wrong key, tampered data).
 */
public class InvalidEncryptedResponseException extends InvalidDirectPostJwtResponseException {
    public InvalidEncryptedResponseException(String customMessage) {
        super(customMessage);
    }

    public InvalidEncryptedResponseException(String customMessage, Throwable cause) {
        super(customMessage, cause);
    }
}
