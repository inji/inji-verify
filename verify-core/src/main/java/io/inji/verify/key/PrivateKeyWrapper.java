package io.inji.verify.key;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts ("wraps") the per-request response encryption private key before it is saved in the
 * DB, so a copy of the DB alone cannot be used to decrypt Wallet responses.
 *
 * <p>Uses AES-256-GCM with a random 12-byte IV and the {@code kid} as associated data, so a wrapped
 * key copied to another row (another {@code kid}) cannot be unwrapped. Stored as
 * {@code base64(IV + ciphertext)}.
 *
 * <p>The wrapping key comes from {@code inji.verify.response-encryption.wrapping-key} (base64 of
 * 32 bytes). When blank, the service still starts and only {@code direct_post.jwt} requests are
 * rejected. When set but invalid, startup fails. The value is never logged.
 */
@Component
@Slf4j
public class PrivateKeyWrapper {

    static final String WRAPPING_KEY_PROPERTY = "inji.verify.response-encryption.wrapping-key";
    private static final int WRAPPING_KEY_LENGTH_BYTES = 32;
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Null when no wrapping key is configured. */
    private final SecretKey wrappingKey;

    public PrivateKeyWrapper(@Value("${" + WRAPPING_KEY_PROPERTY + ":}") String base64WrappingKey) {
        if (StringUtils.hasText(base64WrappingKey)) {
            this.wrappingKey = toWrappingKey(base64WrappingKey.trim());
        } else {
            this.wrappingKey = null;
            log.info("{} is not set; direct_post.jwt requests will be rejected", WRAPPING_KEY_PROPERTY);
        }
    }

    public boolean isConfigured() {
        return wrappingKey != null;
    }

    public String wrap(String privateJwkJson, String kid) throws GeneralSecurityException {
        byte[] iv = new byte[IV_LENGTH_BYTES];
        RANDOM.nextBytes(iv);
        Cipher cipher = initCipher(Cipher.ENCRYPT_MODE, new GCMParameterSpec(TAG_LENGTH_BITS, iv), kid);
        byte[] ciphertext = cipher.doFinal(privateJwkJson.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(
                ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array());
    }

    public String unwrap(String wrappedPrivateJwk, String kid) throws GeneralSecurityException {
        byte[] ivAndCiphertext;
        try {
            ivAndCiphertext = Base64.getDecoder().decode(wrappedPrivateJwk);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Wrapped key is not valid base64");
        }
        if (ivAndCiphertext.length <= IV_LENGTH_BYTES + TAG_LENGTH_BITS / 8) {
            throw new GeneralSecurityException("Wrapped key is too short");
        }
        Cipher cipher = initCipher(Cipher.DECRYPT_MODE,
                new GCMParameterSpec(TAG_LENGTH_BITS, ivAndCiphertext, 0, IV_LENGTH_BYTES), kid);
        byte[] plaintext = cipher.doFinal(ivAndCiphertext, IV_LENGTH_BYTES, ivAndCiphertext.length - IV_LENGTH_BYTES);
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    private Cipher initCipher(int mode, GCMParameterSpec gcmSpec, String kid) throws GeneralSecurityException {
        if (wrappingKey == null) {
            throw new GeneralSecurityException(WRAPPING_KEY_PROPERTY + " is not configured");
        }
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
        cipher.init(mode, wrappingKey, gcmSpec);
        cipher.updateAAD(kid.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    /** Fails startup on an invalid value. The messages never include the value itself. */
    private static SecretKey toWrappingKey(String base64WrappingKey) {
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(base64WrappingKey);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(WRAPPING_KEY_PROPERTY + " must be valid base64.");
        }
        if (keyBytes.length != WRAPPING_KEY_LENGTH_BYTES) {
            throw new IllegalStateException(WRAPPING_KEY_PROPERTY + " must decode to exactly "
                    + WRAPPING_KEY_LENGTH_BYTES + " bytes (AES-256). Generate one with: openssl rand -base64 32");
        }
        return new SecretKeySpec(keyBytes, "AES");
    }
}
