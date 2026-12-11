package io.inji.verify.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UnsupportedResponseEncryptionExceptionTest {

    @Test
    void shouldTestMessageConstructor() {
        UnsupportedResponseEncryptionException exception = new UnsupportedResponseEncryptionException("bad alg");

        assertEquals("bad alg", exception.getMessage());
        assertNull(exception.getCause());
    }

    @Test
    void shouldBeAnInvalidDirectPostJwtResponseException() {
        assertInstanceOf(InvalidDirectPostJwtResponseException.class, new UnsupportedResponseEncryptionException("x"));
    }
}
