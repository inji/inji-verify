package io.inji.verify.exception;

/**
 * Operational fault: the stored private key of a still-valid VP request cannot be unwrapped
 * (for example the wrapping key was changed). Not a decryption or Wallet error.
 */
public class ResponseEncryptionKeyUnavailableException extends RuntimeException {
    public ResponseEncryptionKeyUnavailableException(Throwable cause) {
        super("Response encryption key is unavailable", cause);
    }
}
