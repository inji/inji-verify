package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SignedResponseNotAllowedExceptionTest {

    @Test
    void shouldTestMessageConstructor() {
        SignedResponseNotAllowedException exception = new SignedResponseNotAllowedException("signed response");

        assertEquals("signed response", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldBeAnInvalidDirectPostJwtResponseException() {
        assertInstanceOf(InvalidDirectPostJwtResponseException.class, new SignedResponseNotAllowedException("x"));
    }
}
