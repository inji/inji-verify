package io.inji.verify.exception;

/**
 * Thrown when a direct_post.jwt {@code response} cannot be parsed, is not acceptable
 * (unsupported alg/enc, bad payload) or fails decryption.
 */
public class InvalidDirectPostJwtResponseException extends RuntimeException {
    private static final String message = "Invalid direct_post_jwt response";

    public InvalidDirectPostJwtResponseException() {
        super(message);
    }

    public InvalidDirectPostJwtResponseException(String customMessage) {
        super(customMessage);
    }

    public InvalidDirectPostJwtResponseException(String customMessage, Throwable cause) {
        super(customMessage, cause);
    }
}
