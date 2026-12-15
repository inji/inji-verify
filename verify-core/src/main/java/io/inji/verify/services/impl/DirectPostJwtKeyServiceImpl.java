package io.inji.verify.services.impl;

import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.DirectPostJwtKeyException;
import io.inji.verify.exception.ResponseEncryptionKeyUnavailableException;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.services.DirectPostJwtKeyService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Generates the per-request {@code direct_post.jwt} key pair (EC P-256, {@code ECDH-ES}), as HAIP
 * 1.0 requires. Kept separate from the Ed25519 request-signing key, which cannot do ECDH-ES.
 */
@Service
@Slf4j
public class DirectPostJwtKeyServiceImpl implements DirectPostJwtKeyService {

    static final String ENC_VALUES_PROPERTY = "inji.verify.response-encryption.enc-values";
    private static final List<String> ALLOWED_ENC_VALUES =
            List.of(EncryptionMethod.A128GCM.getName(), EncryptionMethod.A256GCM.getName());

    private final PrivateKeyWrapper privateKeyWrapper;
    private final List<String> encValuesSupported;

    public DirectPostJwtKeyServiceImpl(
            PrivateKeyWrapper privateKeyWrapper,
            @Value("${" + ENC_VALUES_PROPERTY + ":A128GCM,A256GCM}") String encValues) {
        this.privateKeyWrapper = privateKeyWrapper;
        this.encValuesSupported = parseEncValues(encValues);
    }

    @Override
    public DirectPostJwtKey generateKey() {
        if (!privateKeyWrapper.isConfigured()) {
            // Logged once, by the controller's exception handler.
            throw new DirectPostJwtKeyException(ErrorCode.RESPONSE_ENCRYPTION_NOT_CONFIGURED);
        }
        try {
            ECKey encryptionKey = new ECKeyGenerator(Curve.P_256)
                    .keyUse(KeyUse.ENCRYPTION)
                    .algorithm(JWEAlgorithm.ECDH_ES)
                    .keyID(UUID.randomUUID().toString()) // random kid, not linked to state/requestId
                    .generate();
            String kid = encryptionKey.getKeyID();
            return new DirectPostJwtKey(
                    kid,
                    privateKeyWrapper.wrap(encryptionKey.toJSONString(), kid),
                    encryptionKey.toPublicJWK().toJSONString());
        } catch (JOSEException | GeneralSecurityException e) {
            log.error("Failed to generate the response encryption key: {}", e.getClass().getSimpleName());
            throw new DirectPostJwtKeyException(ErrorCode.RESPONSE_ENCRYPTION_KEY_GENERATION_FAILED);
        }
    }

    @Override
    public String unwrapKey(String wrappedKey, String kid) {
        if (!privateKeyWrapper.isConfigured()) {
            log.error("direct_post.jwt response cannot be processed: inji.verify.response-encryption.wrapping-key is not configured");
            throw new DirectPostJwtKeyException(ErrorCode.RESPONSE_ENCRYPTION_NOT_CONFIGURED);
        }
        String privateJwk;
        try {
            privateJwk = privateKeyWrapper.unwrap(wrappedKey, kid);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Operational fault (e.g. wrapping key changed or stored value corrupted), not a Wallet or decryption failure.
            log.error("Operational fault: stored response encryption key for a valid VP request could not be unwrapped "
                    + "(check inji.verify.response-encryption.wrapping-key was not changed): {}", e.getClass().getSimpleName());
            throw new ResponseEncryptionKeyUnavailableException(e);
        }
        if (privateJwk == null || privateJwk.isBlank()) {
            log.error("Operational fault: unwrapped response encryption key is empty");
            throw new ResponseEncryptionKeyUnavailableException(null);
        }
        return privateJwk;
    }

    @Override
    public List<String> getEncValuesSupported() {
        return encValuesSupported;
    }

    /** Fails startup unless the value is a non-empty list of A128GCM and/or A256GCM. */
    private static List<String> parseEncValues(String encValues) {
        List<String> values = encValues == null ? List.of() : Arrays.stream(encValues.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .distinct()
                .toList();
        if (values.isEmpty() || !ALLOWED_ENC_VALUES.containsAll(values)) {
            throw new IllegalStateException(ENC_VALUES_PROPERTY + " must be a comma-separated list of "
                    + ALLOWED_ENC_VALUES + ", but was '" + encValues + "'.");
        }
        return values;
    }
}
