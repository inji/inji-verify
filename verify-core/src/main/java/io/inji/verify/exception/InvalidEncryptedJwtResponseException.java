package io.inji.verify.exception;

/**
 * Thrown when a direct_post.jwt {@code response} cannot be parsed, is not acceptable
 * (unsupported alg/enc, bad payload) or fails decryption.
 */
public class InvalidEncryptedJwtResponseException extends RuntimeException {
    private static final String message = "Invalid encrypted_jwt response";

    public InvalidEncryptedJwtResponseException() {
        super(message);
    }

    public InvalidEncryptedJwtResponseException(String customMessage) {
        super(customMessage);
    }

    public InvalidEncryptedJwtResponseException(String customMessage, Throwable cause) {
        super(customMessage, cause);
    }
}
