package io.inji.verify.config;

import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.key.WrappingKeySource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;

/**
 * Supplies the {@code direct_post.jwt} wrapping key to verify-core's {@link PrivateKeyWrapper}.
 *
 * <p>In every deployed environment the key comes <b>only</b> from {@link #WRAPPING_KEY_FILE}, which
 * the Helm chart mounts read-only from the Kubernetes secret that
 * {@code deploy/inji-verify-service/create-wrapping-key.sh} creates (docker-compose mounts a
 * generated one). Startup fails, with a message that never includes the key, when:
 * <ul>
 *   <li>the key is also set through {@value #WRAPPING_KEY_PROPERTY} or
 *       {@value #WRAPPING_KEY_ENV} (for example typed into Rancher, a configmap or a values file);</li>
 *   <li>the file is missing, unreadable or empty;</li>
 *   <li>the key is not base64 of exactly 32 bytes, or is a key published in this repository.</li>
 * </ul>
 *
 * <p>Only the {@value #LOCAL_PROFILE} profile, for a standalone run on a developer machine, may set
 * the key through the property or environment variable (falling back to the development default
 * {@value #LOCAL_DEFAULT_KEY_PROPERTY}), and only when {@link #WRAPPING_KEY_FILE} does not exist.
 * There a missing key only makes {@code direct_post.jwt} unavailable. When the file exists, as it
 * always does under the chart, the {@value #LOCAL_PROFILE} profile changes nothing and the
 * development default is ignored.
 */
@Configuration
@Slf4j
public class WrappingKeyConfig {

    static final String WRAPPING_KEY_PROPERTY = "inji.verify.response-encryption.wrapping-key";
    static final String WRAPPING_KEY_ENV = "INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY";
    static final Path WRAPPING_KEY_FILE = Path.of("/etc/inji-verify/response-encryption/wrapping-key");
    static final String LOCAL_PROFILE = "local";
    /**
     * Development default set in {@code application-local.properties}. Read only in the
     * {@value #LOCAL_PROFILE} profile without {@link #WRAPPING_KEY_FILE}, and only when
     * {@value #WRAPPING_KEY_PROPERTY} is not set. Kept apart from that property so that the bundled
     * default never counts as an explicitly configured key.
     */
    static final String LOCAL_DEFAULT_KEY_PROPERTY = "inji.verify.response-encryption.local-default-wrapping-key";

    /** Generous upper bound for the file: base64 of 32 bytes is 44 characters. */
    private static final long MAX_FILE_SIZE_BYTES = 1024;

    /**
     * Keys committed to this repository. They are public, so a key file holding one is always rejected.
     * When a new wrapping key is committed anywhere in the repository, add it here too.
     */
    private static final List<String> PUBLISHED_KEYS = List.of(
            // verify-service/src/main/resources/application-local.properties (local-default-wrapping-key)
            "fuGDLeZ2nna2ipwh8gljYMukbOb67zEdvitM+R4aeQs=",
            // verify-core tests: PrivateKeyWrapperTest, DirectPostJwtKeyServiceImplTest,
            // VerifiablePresentationRequestServiceImplTest
            "VU38wtjQqpoYu4I4C/Uy9fcLcJmlpiNm6kgE9dRZRR0=",
            // verify-service test DirectPostJwtSubmissionIntegrationTest (32 zero bytes)
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");

    private static final String HOW_TO_CREATE = "Create the secret with deploy/inji-verify-service/create-wrapping-key.sh"
            + " and use an inji-verify-service chart version that mounts it.";

    @Bean
    public WrappingKeySource wrappingKeySource(Environment environment) {
        String wrappingKey = loadWrappingKey(environment, WRAPPING_KEY_FILE);
        return () -> wrappingKey;
    }

    static String loadWrappingKey(Environment environment, Path keyFile) {
        String fromProperty = environment.getProperty(WRAPPING_KEY_PROPERTY);

        // The local exception applies only on a developer machine, which has no mounted key file. Under the
        // chart the file always exists, so turning on the local profile there (for example through
        // active_profile_env in Rancher) cannot bypass the rule.
        if (environment.acceptsProfiles(Profiles.of(LOCAL_PROFILE)) && !Files.exists(keyFile)) {
            if (fromProperty != null) {
                // Set explicitly, even to blank: a blank value runs without a key (direct_post.jwt unavailable).
                if (!StringUtils.hasText(fromProperty)) {
                    return null;
                }
                log.info("Using the response-encryption wrapping key from {} ({} profile)",
                        WRAPPING_KEY_PROPERTY, LOCAL_PROFILE);
                return fromProperty.trim();
            }
            String localDefault = environment.getProperty(LOCAL_DEFAULT_KEY_PROPERTY);
            if (StringUtils.hasText(localDefault)) {
                log.info("Using the published development wrapping key from {} ({} profile)",
                        LOCAL_DEFAULT_KEY_PROPERTY, LOCAL_PROFILE);
                return localDefault.trim();
            }
            return null;
        }

        // The development default (application-local.properties) is never an explicit setting: ignore it here.

        if (StringUtils.hasText(fromProperty)) {
            throw new IllegalStateException("The response-encryption wrapping key is set through " + WRAPPING_KEY_ENV
                    + " or " + WRAPPING_KEY_PROPERTY + ". It is read only from " + keyFile
                    + ", mounted from the Kubernetes secret (the '" + LOCAL_PROFILE + "' profile does not change this"
                    + " when that file exists). Remove " + WRAPPING_KEY_ENV
                    + " from the deployment (Rancher, configmaps, Helm values) and "
                    + WRAPPING_KEY_PROPERTY + " from the configuration.");
        }
        return readAndCheck(keyFile);
    }

    private static String readAndCheck(Path keyFile) {
        String key;
        try {
            if (!Files.isRegularFile(keyFile)) {
                throw new IllegalStateException("The response-encryption wrapping key file " + keyFile
                        + " does not exist. " + HOW_TO_CREATE);
            }
            if (Files.size(keyFile) > MAX_FILE_SIZE_BYTES) {
                throw new IllegalStateException("The response-encryption wrapping key file " + keyFile
                        + " is too large to hold a wrapping key. " + HOW_TO_CREATE);
            }
            key = Files.readString(keyFile, StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the response-encryption wrapping key file " + keyFile
                    + " (" + e.getClass().getSimpleName() + "). Check that the secret is mounted and readable.");
        }
        if (key.isEmpty()) {
            throw new IllegalStateException("The response-encryption wrapping key file " + keyFile + " is empty. "
                    + HOW_TO_CREATE);
        }

        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(key);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("The response-encryption wrapping key in " + keyFile
                    + " is not valid base64. " + HOW_TO_CREATE);
        }
        if (keyBytes.length != PrivateKeyWrapper.WRAPPING_KEY_LENGTH_BYTES) {
            throw new IllegalStateException("The response-encryption wrapping key in " + keyFile
                    + " must decode to exactly " + PrivateKeyWrapper.WRAPPING_KEY_LENGTH_BYTES + " bytes (AES-256). "
                    + HOW_TO_CREATE);
        }
        if (isPublished(keyBytes)) {
            throw new IllegalStateException("The response-encryption wrapping key in " + keyFile
                    + " is a key published in the inji-verify repository, so it protects nothing. "
                    + "Rotate it with deploy/inji-verify-service/rotate-wrapping-key.sh.");
        }
        log.info("Using the response-encryption wrapping key from {}", keyFile);
        return key;
    }

    private static boolean isPublished(byte[] keyBytes) {
        for (String published : PUBLISHED_KEYS) {
            if (MessageDigest.isEqual(keyBytes, Base64.getDecoder().decode(published))) {
                return true;
            }
        }
        return false;
    }
}
