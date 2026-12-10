package io.inji.verify.exception;

import io.inji.verify.enums.ErrorCode;
import lombok.Getter;

/**
 * Server-side failure while preparing response encryption for a {@code direct_post.jwt} request
 * (key not configured, or the key could not be generated, wrapped or saved). Mapped to HTTP 500.
 */
@Getter
public class DirectPostJwtKeyException extends RuntimeException {

    private final ErrorCode errorCode;

    public DirectPostJwtKeyException(ErrorCode errorCode) {
        super(errorCode.getErrorMessage());
        this.errorCode = errorCode;
    }
}
