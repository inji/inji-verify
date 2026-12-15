package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InvalidJweResponseExceptionTest {

    @Test
    void shouldTestDefaultConstructor() {
        InvalidJweResponseException exception = new InvalidJweResponseException();

        assertEquals("Invalid encrypted_jwt response", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldTestCustomMessageConstructor() {
        InvalidJweResponseException exception = new InvalidJweResponseException("custom");

        assertEquals("custom", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldTestMessageAndCauseConstructor() {
        RuntimeException cause = new RuntimeException("cause");
        InvalidJweResponseException exception = new InvalidJweResponseException("custom", cause);

        assertEquals("custom", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void shouldBeAnUncheckedException() {
        assertInstanceOf(RuntimeException.class, new InvalidJweResponseException());
    }
}
