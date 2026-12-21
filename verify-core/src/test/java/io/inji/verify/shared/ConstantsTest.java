package io.inji.verify.shared;

import io.inji.verify.dto.client.LdpVc;
import io.inji.verify.dto.client.VpFormatsSupported;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class ConstantsTest {

    @Test
    @DisplayName("Verify numeric constants")
    void testNumericConstants() {
        assertEquals(300, Constants.DEFAULT_EXPIRY);
    }

    @Test
    @DisplayName("Verify URI constants")
    void should_exposeExpectedUriPaths_when_constantsDefined() {
        assertEquals("/v2/vp-submission/direct-post", Constants.VP_DIRECT_POST_SUBMISSION_URI);
        assertEquals("/vp-submission/dc-api", Constants.VP_DC_API_SUBMISSION_URI);
        assertEquals("/v2/vp-request", Constants.VP_REQUEST_URI);
    }

    @Test
    @DisplayName("Verify response type constant")
    void testResponseTypeConstants() {
        assertEquals("vp_token", Constants.RESPONSE_TYPE);
    }

    @Test
    @DisplayName("Verify ID prefix constants")
    void testIdPrefixConstants() {
        assertEquals("txn", Constants.TRANSACTION_ID_PREFIX);
        assertEquals("req", Constants.REQUEST_ID_PREFIX);
        assertEquals("decentralized_identifier", Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER);
        assertEquals("x509_san_dns", Constants.CLIENT_ID_PREFIX_X509_SAN_DNS);
        assertEquals("redirect_uri", Constants.CLIENT_ID_PREFIX_REDIRECT_URI);
    }

    @Test
    @DisplayName("Verify signature constants")
    void testSignatureTypeConstants() {
        assertEquals("RsaSignature2018", Constants.RSA_SIGNATURE_2018);
        assertEquals("Ed25519Signature2018", Constants.ED25519_SIGNATURE_2018);
        assertEquals("Ed25519Signature2020", Constants.ED25519_SIGNATURE_2020);
    }

    @Test
    @DisplayName("Verify JSON key constants")
    void testJsonKeyConstants() {
        assertEquals("proof", Constants.KEY_PROOF);
        assertEquals("type", Constants.KEY_TYPE);
        assertEquals("jws", Constants.KEY_JWS);
        assertEquals("verificationMethod", Constants.KEY_VERIFICATION_METHOD);
        assertEquals("verifiableCredential", Constants.KEY_VERIFIABLE_CREDENTIAL);
        assertEquals("credential", Constants.KEY_CREDENTIAL);
    }

    @Test
    @DisplayName("Verify VP_FORMATS_SUPPORTED configuration")
    void testVpFormatsSupportedConstant() {
        assertNotNull(Constants.VP_FORMATS_SUPPORTED);
        assertInstanceOf(VpFormatsSupported.class, Constants.VP_FORMATS_SUPPORTED);

        LdpVc ldpVc = Constants.VP_FORMATS_SUPPORTED.getLdpVc();
        assertNotNull(ldpVc);

        List<String> proofTypes = ldpVc.getProofType();
        assertNotNull(proofTypes);
        assertEquals(7, proofTypes.size());

        List<String> expectedOrder = Arrays.asList(
                "Ed25519Signature2018",
                "Ed25519Signature2020",
                "RsaSignature2018",
                "EcdsaSecp256k1Signature2019",
                "EcdsaSecp256r1Signature2019",
                "JsonWebSignature2020",
                "DataIntegrityProof"
        );

        assertEquals(expectedOrder, proofTypes);

        List<String> cryptoSuites = ldpVc.getCryptoSuiteValues();
        assertNotNull(cryptoSuites);
        assertEquals(2, cryptoSuites.size());
        assertEquals(Arrays.asList("eddsa-rdfc-2022", "ecdsa-rdfc-2019"), cryptoSuites);
        assertTrue(cryptoSuites.contains(Constants.EDDSA_RDFC_2022));
        assertTrue(cryptoSuites.contains(Constants.ECDSA_RDFC_2019));

        assertNull(Constants.VP_FORMATS_SUPPORTED.getSdJwt());
        assertNotNull(Constants.VP_FORMATS_SUPPORTED.getDcSdJwt());

        assertTrue(proofTypes.contains(Constants.ED25519_SIGNATURE_2018));
        assertTrue(proofTypes.contains(Constants.ED25519_SIGNATURE_2020));
        assertTrue(proofTypes.contains(Constants.RSA_SIGNATURE_2018));
        assertTrue(proofTypes.contains(Constants.DATA_INTEGRITY_PROOF));
    }

    @Test
    @DisplayName("Verify constants are not null or empty")
    void should_keepUriAndResponseConstantsNonEmpty_when_defined() {
        assertNotNull(Constants.VP_DIRECT_POST_SUBMISSION_URI);
        assertFalse(Constants.VP_DIRECT_POST_SUBMISSION_URI.isEmpty());

        assertNotNull(Constants.VP_DC_API_SUBMISSION_URI);
        assertFalse(Constants.VP_DC_API_SUBMISSION_URI.isEmpty());

        assertNotNull(Constants.VP_REQUEST_URI);
        assertFalse(Constants.VP_REQUEST_URI.isEmpty());

        assertNotNull(Constants.RESPONSE_TYPE);
        assertFalse(Constants.RESPONSE_TYPE.isEmpty());

        assertNotNull(Constants.TRANSACTION_ID_PREFIX);
        assertNotNull(Constants.REQUEST_ID_PREFIX);

        assertNotNull(Constants.VP_FORMATS_SUPPORTED);
    }

    @Test
    @DisplayName("Verify URI formatting")
    void testUriFormatting() {
        assertTrue(Constants.VP_REQUEST_URI.startsWith("/"));
    }

    @Test
    @DisplayName("Cover private constructor for SonarQube")
    void coverPrivateConstructor() throws Exception {
        Constructor<Constants> constructor = Constants.class.getDeclaredConstructor();
        constructor.setAccessible(true);

        Executable exec = constructor::newInstance;
        assertDoesNotThrow(exec);
    }

    @Test
    @DisplayName("Verify Status Purpose Constant")
    void testStatusPurposeConstant() {
        assertEquals("revocation", Constants.STATUS_PURPOSE_REVOKED);
    }
}
