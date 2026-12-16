package io.inji.verify.exception;

/**
 * Thrown when a direct_post.jwt {@code response} cannot be parsed, is not acceptable
 * (unsupported alg/enc, bad payload) or fails decryption.
 */
public class InvalidJweResponseException extends RuntimeException {
    private static final String message = "Invalid encrypted_jwe response";

    public InvalidJweResponseException() {
        super(message);
    }

    public InvalidJweResponseException(String customMessage) {
        super(customMessage);
    }

    public InvalidJweResponseException(String customMessage, Throwable cause) {
        super(customMessage, cause);
    }
}
