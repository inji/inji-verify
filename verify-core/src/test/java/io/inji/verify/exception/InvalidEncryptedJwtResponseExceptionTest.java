package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InvalidEncryptedJwtResponseExceptionTest {

    @Test
    void shouldTestDefaultConstructor() {
        InvalidEncryptedJwtResponseException exception = new InvalidEncryptedJwtResponseException();

        assertEquals("Invalid encrypted_jwt response", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldTestCustomMessageConstructor() {
        InvalidEncryptedJwtResponseException exception = new InvalidEncryptedJwtResponseException("custom");

        assertEquals("custom", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldTestMessageAndCauseConstructor() {
        RuntimeException cause = new RuntimeException("cause");
        InvalidEncryptedJwtResponseException exception = new InvalidEncryptedJwtResponseException("custom", cause);

        assertEquals("custom", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void shouldBeAnUncheckedException() {
        assertInstanceOf(RuntimeException.class, new InvalidEncryptedJwtResponseException());
    }
}
