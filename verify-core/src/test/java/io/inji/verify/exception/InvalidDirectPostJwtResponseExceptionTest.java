package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InvalidDirectPostJwtResponseExceptionTest {

    @Test
    void shouldTestDefaultConstructor() {
        InvalidDirectPostJwtResponseException exception = new InvalidDirectPostJwtResponseException();

        assertEquals("Invalid direct_post_jwt response", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldTestCustomMessageConstructor() {
        InvalidDirectPostJwtResponseException exception = new InvalidDirectPostJwtResponseException("custom");

        assertEquals("custom", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldTestMessageAndCauseConstructor() {
        RuntimeException cause = new RuntimeException("cause");
        InvalidDirectPostJwtResponseException exception = new InvalidDirectPostJwtResponseException("custom", cause);

        assertEquals("custom", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void shouldBeAnUncheckedException() {
        assertInstanceOf(RuntimeException.class, new InvalidDirectPostJwtResponseException());
    }
}
