package io.inji.verify.mdoc;

import io.inji.verify.enums.ErrorCode;
import lombok.Getter;

/**
 * The holder proof could not be checked or did not pass. Carries the reason by name so a missing
 * encryption key, an unsupported method and a signature mismatch stay distinguishable (BR-6, BR-7).
 */
@Getter
public class MdocHolderBindingException extends RuntimeException {
    private final ErrorCode errorCode;

    public MdocHolderBindingException(ErrorCode errorCode) {
        this(errorCode, errorCode.getErrorMessage());
    }

    public MdocHolderBindingException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
