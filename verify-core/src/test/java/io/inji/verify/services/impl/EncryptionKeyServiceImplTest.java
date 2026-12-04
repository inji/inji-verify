package io.inji.verify.services.impl;

import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.KeyUse;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.EncryptionKeyException;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.services.EncryptionKeyService.EncryptionKey;
import org.junit.jupiter.api.Test;

import java.security.GeneralSecurityException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class EncryptionKeyServiceImplTest {

    // DEV ONLY - never use in real environments.
    private static final String WRAPPING_KEY = "VU38wtjQqpoYu4I4C/Uy9fcLcJmlpiNm6kgE9dRZRR0=";
    private static final String DEFAULT_ENC_VALUES = "A128GCM,A256GCM";

    private final PrivateKeyWrapper privateKeyWrapper = new PrivateKeyWrapper(WRAPPING_KEY);

    @Test
    void generateKey_returnsP256EcdhEsKeyWithRandomKid() throws Exception {
        EncryptionKey key = new EncryptionKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES).generateKey();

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
        EncryptionKeyServiceImpl service = new EncryptionKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES);

        EncryptionKey first = service.generateKey();
        EncryptionKey second = service.generateKey();

        assertNotEquals(first.kid(), second.kid());
        assertNotEquals(first.publicJwk(), second.publicJwk());
    }

    @Test
    void generateKey_whenWrappingKeyNotConfigured_throwsNotConfigured() {
        EncryptionKeyServiceImpl service =
                new EncryptionKeyServiceImpl(new PrivateKeyWrapper(""), DEFAULT_ENC_VALUES);

        EncryptionKeyException ex = assertThrows(EncryptionKeyException.class, service::generateKey);

        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_NOT_CONFIGURED, ex.getErrorCode());
    }

    @Test
    void generateKey_whenWrappingFails_throwsKeyGenerationFailed() throws Exception {
        PrivateKeyWrapper failingWrapper = mock(PrivateKeyWrapper.class);
        when(failingWrapper.isConfigured()).thenReturn(true);
        when(failingWrapper.wrap(anyString(), anyString())).thenThrow(new GeneralSecurityException("boom"));
        EncryptionKeyServiceImpl service = new EncryptionKeyServiceImpl(failingWrapper, DEFAULT_ENC_VALUES);

        EncryptionKeyException ex = assertThrows(EncryptionKeyException.class, service::generateKey);

        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_KEY_GENERATION_FAILED, ex.getErrorCode());
    }

    @Test
    void encryptionKey_toStringDoesNotIncludeKeys() {
        EncryptionKey key = new EncryptionKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES).generateKey();

        assertFalse(key.toString().contains(key.wrappedPrivateKey()));
        assertTrue(key.toString().contains(key.kid()));
    }

    @Test
    void encValues_defaultsAndValidSubsetsAreAccepted() {
        assertEquals(List.of("A128GCM", "A256GCM"),
                new EncryptionKeyServiceImpl(privateKeyWrapper, DEFAULT_ENC_VALUES).getEncValuesSupported());
        assertEquals(List.of("A256GCM"),
                new EncryptionKeyServiceImpl(privateKeyWrapper, " A256GCM ").getEncValuesSupported());
        assertEquals(List.of("A128GCM"),
                new EncryptionKeyServiceImpl(privateKeyWrapper, "A128GCM,A128GCM").getEncValuesSupported());
    }

    @Test
    void encValues_invalidOrEmpty_failsAtStartup() {
        for (String invalid : new String[]{"A192GCM", "A128GCM,A128CBC-HS256", "", " , ", null}) {
            assertThrows(IllegalStateException.class,
                    () -> new EncryptionKeyServiceImpl(privateKeyWrapper, invalid), "should reject: " + invalid);
        }
    }
}
