package io.inji.verify.services;

import java.util.List;

/**
 * Per-request key pair used for OpenID4VP 1.0 {@code direct_post.jwt} (Section 8.3): the Wallet
 * encrypts its response to the public key sent in {@code client_metadata.jwks}, and only this
 * service holds the matching private key.
 */
public interface DirectPostJwtKeyService {

    /**
     * Generates a new EC P-256 key pair for {@code ECDH-ES} with a random {@code kid}.
     *
     * @throws io.inji.verify.exception.DirectPostJwtKeyException if response encryption is not
     *         configured or the key cannot be generated or wrapped
     */
    DirectPostJwtKey generateKey();

    /** The {@code enc} values sent in {@code encrypted_response_enc_values_supported}. */
    List<String> getEncValuesSupported();

    /**
     * @param kid               key ID, also sent to the Wallet
     * @param wrappedPrivateKey private JWK, encrypted with the wrapping key (safe to store)
     * @param publicJwk         public JWK JSON, exactly as sent to the Wallet
     */
    record DirectPostJwtKey(String kid, String wrappedPrivateKey, String publicJwk) {
        @Override
        public String toString() {
            return "DirectPostJwtKey[kid=" + kid + "]";
        }
    }
}
