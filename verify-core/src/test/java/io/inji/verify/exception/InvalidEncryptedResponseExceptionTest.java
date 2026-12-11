package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InvalidEncryptedResponseExceptionTest {

    @Test
    void shouldTestMessageConstructor() {
        InvalidEncryptedResponseException exception = new InvalidEncryptedResponseException("not a JWE");

        assertEquals("not a JWE", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldTestMessageAndCauseConstructor() {
        RuntimeException cause = new RuntimeException("cause");
        InvalidEncryptedResponseException exception = new InvalidEncryptedResponseException("decrypt failed", cause);

        assertEquals("decrypt failed", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void shouldBeAnInvalidDirectPostJwtResponseException() {
        assertInstanceOf(InvalidDirectPostJwtResponseException.class, new InvalidEncryptedResponseException("x"));
    }
}
