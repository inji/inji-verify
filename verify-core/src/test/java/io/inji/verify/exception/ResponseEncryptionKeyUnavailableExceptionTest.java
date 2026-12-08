package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ResponseEncryptionKeyUnavailableExceptionTest {

    @Test
    void shouldTestConstructor() {
        RuntimeException cause = new RuntimeException("cause");
        ResponseEncryptionKeyUnavailableException exception = new ResponseEncryptionKeyUnavailableException(cause);

        assertEquals("Response encryption key is unavailable", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void shouldNotBeAWalletResponseError() {
        ResponseEncryptionKeyUnavailableException exception =
                new ResponseEncryptionKeyUnavailableException(new RuntimeException("cause"));

        assertInstanceOf(RuntimeException.class, exception);
        assertFalse(InvalidDirectPostJwtResponseException.class.isAssignableFrom(exception.getClass()));
    }
}
