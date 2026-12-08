package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ResponseEncryptionNotConfiguredExceptionTest {

    @Test
    void shouldTestConstructor() {
        ResponseEncryptionNotConfiguredException exception = new ResponseEncryptionNotConfiguredException();

        assertEquals("Response encryption wrapping key is not configured", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldNotBeAWalletResponseError() {
        ResponseEncryptionNotConfiguredException exception = new ResponseEncryptionNotConfiguredException();

        assertInstanceOf(RuntimeException.class, exception);
        assertFalse(InvalidDirectPostJwtResponseException.class.isAssignableFrom(exception.getClass()));
    }
}
