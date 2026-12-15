package io.inji.verify.services.impl;

import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.KeyUse;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.DirectPostJwtKeyException;
import io.inji.verify.exception.ResponseEncryptionKeyUnavailableException;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.services.DirectPostJwtKeyService.DirectPostJwtKey;
import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DirectPostJwtKeyServiceImplTest {

    // DEV ONLY - never use in real environments.
    private static final String WRAPPING_KEY = "VU38wtjQqpoYu4I4C/Uy9fcLcJmlpiNm6kgE9dRZRR0=";
    private static final String DEFAULT_ENC_VALUES = "A128GCM,A256GCM";

    private final PrivateKeyWrapper privateKeyWrapper = new PrivateKeyWrapper(WRAPPING_KEY);

    @Test
    void generateKey_returnsP256EcdhEsKeyWithRandomKid() throws Exception {
        DirectPostJwtKey key = new DirectPostJwtKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES).generateKey();

        assertDoesNotThrow(() -> UUID.fromString(key.kid()));
        ECKey publicJwk = ECKey.parse(key.publicJwk());
        assertFalse(publicJwk.isPrivate());
        assertFalse(key.publicJwk().contains("\"d\""));
        assertEquals(Curve.P_256, publicJwk.getCurve());
        assertEquals(KeyUse.ENCRYPTION, publicJwk.getKeyUse());
        assertEquals(JWEAlgorithm.ECDH_ES, publicJwk.getAlgorithm());
        assertEquals(key.kid(), publicJwk.getKeyID());

        ECKey privateJwk = ECKey.parse(privateKeyWrapper.unwrap(key.wrappedPrivateKey(), key.kid()));
        assertTrue(privateJwk.isPrivate());
        assertEquals(publicJwk, privateJwk.toPublicJWK());
    }

    @Test
    void generateKey_returnsNewKeyEachTime() {
        DirectPostJwtKeyServiceImpl service = new DirectPostJwtKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES);

        DirectPostJwtKey first = service.generateKey();
        DirectPostJwtKey second = service.generateKey();

        assertNotEquals(first.kid(), second.kid());
        assertNotEquals(first.publicJwk(), second.publicJwk());
    }

    @Test
    void generateKey_whenWrappingKeyNotConfigured_throwsNotConfigured() {
        DirectPostJwtKeyServiceImpl service =
                new DirectPostJwtKeyServiceImpl(new PrivateKeyWrapper(""), DEFAULT_ENC_VALUES);

        DirectPostJwtKeyException ex = assertThrows(DirectPostJwtKeyException.class, service::generateKey);

        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_NOT_CONFIGURED, ex.getErrorCode());
    }

    @Test
    void generateKey_whenWrappingFails_throwsKeyGenerationFailed() throws Exception {
        PrivateKeyWrapper failingWrapper = mock(PrivateKeyWrapper.class);
        when(failingWrapper.isConfigured()).thenReturn(true);
        when(failingWrapper.wrap(anyString(), anyString())).thenThrow(new GeneralSecurityException("boom"));
        DirectPostJwtKeyServiceImpl service = new DirectPostJwtKeyServiceImpl(failingWrapper, DEFAULT_ENC_VALUES);

        DirectPostJwtKeyException ex = assertThrows(DirectPostJwtKeyException.class, service::generateKey);

        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_KEY_GENERATION_FAILED, ex.getErrorCode());
    }

    @Test
    void unwrapKey_returnsPrivateJwkOfGeneratedKey() throws Exception {
        DirectPostJwtKeyServiceImpl service = new DirectPostJwtKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES);
        DirectPostJwtKey key = service.generateKey();

        ECKey privateJwk = ECKey.parse(service.unwrapKey(key.wrappedPrivateKey(), key.kid()));

        assertTrue(privateJwk.isPrivate());
        assertEquals(ECKey.parse(key.publicJwk()), privateJwk.toPublicJWK());
    }

    @Test
    void unwrapKey_whenWrappingKeyNotConfigured_throwsNotConfigured() {
        DirectPostJwtKeyServiceImpl service =
                new DirectPostJwtKeyServiceImpl(new PrivateKeyWrapper(""), DEFAULT_ENC_VALUES);

        DirectPostJwtKeyException ex =
                assertThrows(DirectPostJwtKeyException.class, () -> service.unwrapKey("wrapped", "kid"));

        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_NOT_CONFIGURED, ex.getErrorCode());
    }

    @Test
    void unwrapKey_whenStoredKeyCannotBeUnwrapped_throwsKeyUnavailable() {
        DirectPostJwtKeyServiceImpl service = new DirectPostJwtKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES);
        DirectPostJwtKey key = service.generateKey();

        assertThrows(ResponseEncryptionKeyUnavailableException.class,
                () -> service.unwrapKey(key.wrappedPrivateKey(), "other-kid"));
        assertThrows(ResponseEncryptionKeyUnavailableException.class, () -> service.unwrapKey("AAAA", key.kid()));
    }

    @Test
    void unwrapKey_whenUnwrappedKeyIsBlank_throwsKeyUnavailable() throws Exception {
        PrivateKeyWrapper blankWrapper = mock(PrivateKeyWrapper.class);
        when(blankWrapper.isConfigured()).thenReturn(true);
        when(blankWrapper.unwrap(anyString(), anyString())).thenReturn("  ");
        DirectPostJwtKeyServiceImpl service = new DirectPostJwtKeyServiceImpl(blankWrapper, DEFAULT_ENC_VALUES);

        assertThrows(ResponseEncryptionKeyUnavailableException.class, () -> service.unwrapKey("wrapped", "kid"));
    }

    @Test
    void encryptionKey_toStringDoesNotIncludeKeys() {
        DirectPostJwtKey key = new DirectPostJwtKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES).generateKey();

        assertFalse(key.toString().contains(key.wrappedPrivateKey()));
        assertTrue(key.toString().contains(key.kid()));
    }

    @Test
    void encValues_defaultsAndValidSubsetsAreAccepted() {
        assertEquals(List.of("A128GCM", "A256GCM"),
                new DirectPostJwtKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES).getEncValuesSupported());
        assertEquals(List.of("A256GCM"),
                new DirectPostJwtKeyServiceImpl(privateKeyWrapper, " A256GCM ").getEncValuesSupported());
        assertEquals(List.of("A128GCM"),
                new DirectPostJwtKeyServiceImpl(privateKeyWrapper, "A128GCM,A128GCM").getEncValuesSupported());
    }

    @Test
    void encValues_invalidOrEmpty_failsAtStartup() {
        for (String invalid : new String[]{"A192GCM", "A128GCM,A128CBC-HS256", "", " , ", null}) {
            assertThrows(IllegalStateException.class,
                    () -> new DirectPostJwtKeyServiceImpl(privateKeyWrapper, invalid), "should reject: " + invalid);
        }
    }
}
