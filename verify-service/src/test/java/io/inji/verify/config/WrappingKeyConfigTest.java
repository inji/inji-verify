package io.inji.verify.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WrappingKeyConfigTest {

    private static final String KEY = Base64.getEncoder().encodeToString(filled((byte) 7));
    private static final String OTHER_KEY = Base64.getEncoder().encodeToString(filled((byte) 9));
    private static final String PUBLISHED_DEV_KEY = "fuGDLeZ2nna2ipwh8gljYMukbOb67zEdvitM+R4aeQs=";

    @TempDir
    Path dir;

    // --- deployed (any profile other than local) ---

    @Test
    void should_readKeyFromFile_when_deployed() throws Exception {
        Path file = writeKeyFile(KEY + "\n");

        assertEquals(KEY, WrappingKeyConfig.loadWrappingKey(deployed(), file));
    }

    @Test
    void should_failStartup_when_deployedWithoutKeyFile() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> WrappingKeyConfig.loadWrappingKey(deployed(), dir.resolve("wrapping-key")));

        assertTrue(e.getMessage().contains("does not exist"));
        assertTrue(e.getMessage().contains("create-wrapping-key.sh"));
    }

    @Test
    void should_failStartupWithoutPrintingKey_when_deployedWithPropertySet() throws Exception {
        Path file = writeKeyFile(KEY);
        MockEnvironment environment = deployed().withProperty(WrappingKeyConfig.WRAPPING_KEY_PROPERTY, OTHER_KEY);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> WrappingKeyConfig.loadWrappingKey(environment, file));

        assertTrue(e.getMessage().contains(WrappingKeyConfig.WRAPPING_KEY_ENV));
        assertFalse(e.getMessage().contains(OTHER_KEY));
        assertFalse(e.getMessage().contains(KEY));
    }

    @Test
    void should_failStartup_when_deployedWithEnvironmentVariableSet() throws Exception {
        // As typed into Rancher: the environment variable reaches the property through relaxed binding.
        Path file = writeKeyFile(KEY);
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("rancher",
                Map.of(WrappingKeyConfig.WRAPPING_KEY_ENV, OTHER_KEY)));

        assertThrows(IllegalStateException.class, () -> WrappingKeyConfig.loadWrappingKey(environment, file));
    }

    @Test
    void should_ignoreProperty_when_deployedWithBlankProperty() throws Exception {
        // A shared config template may still define the property as ${INJI_VERIFY_RESPONSE_ENCRYPTION_WRAPPING_KEY:}.
        Path file = writeKeyFile(KEY);
        MockEnvironment environment = deployed().withProperty(WrappingKeyConfig.WRAPPING_KEY_PROPERTY, " ");

        assertEquals(KEY, WrappingKeyConfig.loadWrappingKey(environment, file));
    }

    @Test
    void should_failStartupWithoutPrintingValue_when_deployedKeyFileIsInvalid() throws Exception {
        String notBase64 = "not-base64-%%%";
        String tooShort = Base64.getEncoder().encodeToString(new byte[16]);
        String hex = "a".repeat(64);

        for (String invalid : new String[]{"", "  \n", notBase64, tooShort, hex}) {
            Path file = writeKeyFile(invalid);

            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> WrappingKeyConfig.loadWrappingKey(deployed(), file), "value: '" + invalid + "'");
            if (!invalid.isBlank()) {
                assertFalse(e.getMessage().contains(invalid));
            }
        }
    }

    @Test
    void should_failStartup_when_deployedKeyIsPublished() throws Exception {
        String verifyCoreTestKey = "VU38wtjQqpoYu4I4C/Uy9fcLcJmlpiNm6kgE9dRZRR0=";
        String integrationTestKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

        for (String published : new String[]{PUBLISHED_DEV_KEY, verifyCoreTestKey, integrationTestKey}) {
            Path file = writeKeyFile(published);

            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> WrappingKeyConfig.loadWrappingKey(deployed(), file), "key: " + published);

            assertTrue(e.getMessage().contains("published"));
            assertFalse(e.getMessage().contains(published));
        }
    }

    @Test
    void should_failStartup_when_deployedKeyFileIsTooLarge() throws Exception {
        Path file = writeKeyFile("A".repeat(2048));

        assertThrows(IllegalStateException.class, () -> WrappingKeyConfig.loadWrappingKey(deployed(), file));
    }

    // --- local profile ---

    @Test
    void should_useProperty_when_localProfile() {
        MockEnvironment environment = local().withProperty(WrappingKeyConfig.WRAPPING_KEY_PROPERTY, " " + KEY + " ");

        assertEquals(KEY, WrappingKeyConfig.loadWrappingKey(environment, dir.resolve("absent")));
    }

    @Test
    void should_acceptPublishedDevKey_when_localProfile() {
        MockEnvironment environment = local().withProperty(WrappingKeyConfig.WRAPPING_KEY_PROPERTY, PUBLISHED_DEV_KEY);

        assertEquals(PUBLISHED_DEV_KEY, WrappingKeyConfig.loadWrappingKey(environment, dir.resolve("absent")));
    }

    @Test
    void should_haveNoKey_when_localProfileWithoutPropertyOrFile() {
        assertNull(WrappingKeyConfig.loadWrappingKey(local(), dir.resolve("absent")));
    }

    @Test
    void should_readKeyFile_when_localProfileWithoutProperty() throws Exception {
        Path file = writeKeyFile(KEY);

        assertEquals(KEY, WrappingKeyConfig.loadWrappingKey(local(), file));
    }

    @Test
    void should_useBundledDevDefault_when_localProfileWithoutPropertyOrFile() throws Exception {
        StandardEnvironment environment = bundledLocal();

        assertEquals(PUBLISHED_DEV_KEY, WrappingKeyConfig.loadWrappingKey(environment, dir.resolve("absent")));
    }

    @Test
    void should_preferProperty_over_devDefault_when_localProfileWithoutFile() throws Exception {
        StandardEnvironment environment = bundledLocal();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("shell",
                Map.of(WrappingKeyConfig.WRAPPING_KEY_ENV, KEY)));

        assertEquals(KEY, WrappingKeyConfig.loadWrappingKey(environment, dir.resolve("absent")));
    }

    @Test
    void should_haveNoKey_when_localProfileSetsBlankPropertyOverDevDefault() throws Exception {
        StandardEnvironment environment = bundledLocal();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("shell",
                Map.of(WrappingKeyConfig.WRAPPING_KEY_ENV, "")));

        assertNull(WrappingKeyConfig.loadWrappingKey(environment, dir.resolve("absent")));
    }

    @Test
    void should_readKeyFile_when_bundledLocalPropertiesWithKeyFile() throws Exception {
        // The bundled dev default is not an explicit setting, so it neither fails startup nor replaces the file.
        Path file = writeKeyFile(KEY);

        assertEquals(KEY, WrappingKeyConfig.loadWrappingKey(bundledLocal(), file));
    }

    // --- local profile turned on where the key file is mounted (for example active_profile_env in Rancher) ---

    @Test
    void should_failStartupWithoutPrintingKey_when_localProfileWithKeyFileAndPropertySet() throws Exception {
        Path file = writeKeyFile(KEY);
        MockEnvironment environment = local().withProperty(WrappingKeyConfig.WRAPPING_KEY_PROPERTY, OTHER_KEY);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> WrappingKeyConfig.loadWrappingKey(environment, file));

        assertTrue(e.getMessage().contains(WrappingKeyConfig.WRAPPING_KEY_ENV));
        assertFalse(e.getMessage().contains(OTHER_KEY));
        assertFalse(e.getMessage().contains(KEY));
    }

    @Test
    void should_failStartup_when_localProfileWithKeyFileAndEnvironmentVariableSet() throws Exception {
        Path file = writeKeyFile(KEY);
        StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles(WrappingKeyConfig.LOCAL_PROFILE);
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("rancher",
                Map.of(WrappingKeyConfig.WRAPPING_KEY_ENV, PUBLISHED_DEV_KEY)));

        assertThrows(IllegalStateException.class, () -> WrappingKeyConfig.loadWrappingKey(environment, file));
    }

    @Test
    void should_failStartup_when_localProfileKeyFileIsPublished() throws Exception {
        Path file = writeKeyFile(PUBLISHED_DEV_KEY);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> WrappingKeyConfig.loadWrappingKey(local(), file));

        assertTrue(e.getMessage().contains("published"));
    }

    @Test
    void should_supplyLoadedKey_when_beanIsCreated() {
        MockEnvironment environment = local().withProperty(WrappingKeyConfig.WRAPPING_KEY_PROPERTY, KEY);

        assertEquals(KEY, new WrappingKeyConfig().wrappingKeySource(environment).wrappingKey());
    }

    private Path writeKeyFile(String content) throws Exception {
        Path file = Files.createTempFile(dir, "wrapping-key", "");
        Files.writeString(file, content);
        return file;
    }

    private static MockEnvironment deployed() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("default");
        return environment;
    }

    /** The local profile with the application-local.properties shipped in the jar. */
    private static StandardEnvironment bundledLocal() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles(WrappingKeyConfig.LOCAL_PROFILE);
        environment.getPropertySources().addFirst(
                new ResourcePropertySource(new ClassPathResource("application-local.properties")));
        return environment;
    }

    private static MockEnvironment local() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(WrappingKeyConfig.LOCAL_PROFILE);
        return environment;
    }

    private static byte[] filled(byte value) {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, value);
        return bytes;
    }
}
