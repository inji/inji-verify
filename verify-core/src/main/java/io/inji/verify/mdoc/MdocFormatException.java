package io.inji.verify.mdoc;

/**
 * The input is not a well-formed ISO/IEC 18013-5 {@code DeviceResponse}. The message names the
 * structural problem only; it never carries data element values.
 */
public class MdocFormatException extends RuntimeException {
    public MdocFormatException(String message) {
        super(message);
    }

    public MdocFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
