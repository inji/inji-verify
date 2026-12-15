package io.inji.verify.key;

/**
 * Supplies the AES-256 key that {@link PrivateKeyWrapper} uses to wrap the per-request
 * {@code direct_post.jwt} private keys.
 *
 * <p>verify-core does not read the key itself: the application that embeds it decides where the
 * key comes from and registers one bean of this type. Without such a bean, or when it supplies no
 * key, the application still starts and only {@code direct_post.jwt} requests are rejected
 * ({@code RESPONSE_ENCRYPTION_NOT_CONFIGURED}).
 */
@FunctionalInterface
public interface WrappingKeySource {

    /**
     * @return the wrapping key as base64 of exactly 32 bytes, or {@code null} (or blank) when no
     *         key is configured
     */
    String wrappingKey();
}
