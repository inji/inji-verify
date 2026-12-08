package io.inji.verify.exception;

/**
 * Operational fault: {@code inji.verify.response-encryption.wrapping-key} is not configured,
 * so stored response-encryption private keys cannot be unwrapped. Not a Wallet error.
 */
public class ResponseEncryptionNotConfiguredException extends RuntimeException {
    public ResponseEncryptionNotConfiguredException() {
        super("Response encryption wrapping key is not configured");
    }
}
