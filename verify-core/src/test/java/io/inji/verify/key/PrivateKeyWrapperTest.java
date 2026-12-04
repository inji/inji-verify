package io.inji.verify.key;

import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class PrivateKeyWrapperTest {

    // DEV ONLY - never use in real environments.
    private static final String WRAPPING_KEY = "VU38wtjQqpoYu4I4C/Uy9fcLcJmlpiNm6kgE9dRZRR0=";
    private static final String OTHER_WRAPPING_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String PRIVATE_JWK = "{\"kty\":\"EC\",\"crv\":\"P-256\",\"d\":\"secret\",\"x\":\"x\",\"y\":\"y\"}";
    private static final String KID = "3f0c1e9a-6b2d-4c3e-9a0f-1b2c3d4e5f60";

    private final PrivateKeyWrapper privateKeyWrapper = new PrivateKeyWrapper(WRAPPING_KEY);

    @Test
    void wrapThenUnwrap_returnsOriginal() throws Exception {
        String wrapped = privateKeyWrapper.wrap(PRIVATE_JWK, KID);

        assertTrue(privateKeyWrapper.isConfigured());
        assertEquals(PRIVATE_JWK, privateKeyWrapper.unwrap(wrapped, KID));
    }

    @Test
    void wrap_doesNotStorePlainJson_andUsesFreshIvEachTime() throws Exception {
        String wrapped = privateKeyWrapper.wrap(PRIVATE_JWK, KID);

        assertFalse(wrapped.contains("secret"));
        assertFalse(new String(Base64.getDecoder().decode(wrapped)).contains("secret"));
        assertNotEquals(wrapped, privateKeyWrapper.wrap(PRIVATE_JWK, KID));
    }

    @Test
    void unwrap_withDifferentKid_fails() throws Exception {
        String wrapped = privateKeyWrapper.wrap(PRIVATE_JWK, KID);

        assertThrows(GeneralSecurityException.class, () -> privateKeyWrapper.unwrap(wrapped, "another-kid"));
    }

    @Test
    void unwrap_withDifferentWrappingKey_fails() throws Exception {
        String wrapped = privateKeyWrapper.wrap(PRIVATE_JWK, KID);

        assertThrows(GeneralSecurityException.class,
                () -> new PrivateKeyWrapper(OTHER_WRAPPING_KEY).unwrap(wrapped, KID));
    }

    @Test
    void unwrap_tamperedOrMalformedValue_fails() throws Exception {
        byte[] wrapped = Base64.getDecoder().decode(privateKeyWrapper.wrap(PRIVATE_JWK, KID));
        wrapped[wrapped.length - 1] ^= 1;

        assertThrows(GeneralSecurityException.class,
                () -> privateKeyWrapper.unwrap(Base64.getEncoder().encodeToString(wrapped), KID));
        assertThrows(GeneralSecurityException.class, () -> privateKeyWrapper.unwrap("not base64!", KID));
        assertThrows(GeneralSecurityException.class, () -> privateKeyWrapper.unwrap("AAAA", KID));
    }

    @Test
    void blankWrappingKey_isNotConfigured_andCannotWrap() {
        for (String blank : new String[]{null, "", "   "}) {
            PrivateKeyWrapper notConfigured = new PrivateKeyWrapper(blank);

            assertFalse(notConfigured.isConfigured());
            assertThrows(GeneralSecurityException.class, () -> notConfigured.wrap(PRIVATE_JWK, KID));
        }
    }

    @Test
    void invalidWrappingKey_failsWithoutPrintingTheValue() {
        String notBase64 = "not-base64-%%%";
        String tooShort = Base64.getEncoder().encodeToString(new byte[16]);

        IllegalStateException notBase64Ex = assertThrows(IllegalStateException.class,
                () -> new PrivateKeyWrapper(notBase64));
        IllegalStateException tooShortEx = assertThrows(IllegalStateException.class,
                () -> new PrivateKeyWrapper(tooShort));

        assertFalse(notBase64Ex.getMessage().contains(notBase64));
        assertNull(notBase64Ex.getCause());
        assertFalse(tooShortEx.getMessage().contains(tooShort));
        assertTrue(tooShortEx.getMessage().contains("32 bytes"));
    }
}
