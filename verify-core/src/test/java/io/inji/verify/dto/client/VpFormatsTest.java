package io.inji.verify.dto.client;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class VpFormatsTest {

    @Test
    public void testVpFormats_WithLdpVp() {
        List<String> proofTypes = Arrays.asList("LdProof", "JsonWebSignature2020");
        List<String> cryptoSuites = Arrays.asList("eddsa-rdfc-2022", "ecdsa-rdfc-2019");
        LdpVc ldpVc = new LdpVc(proofTypes, cryptoSuites);

        VpFormatsSupported vpFormatsSupported = new VpFormatsSupported(ldpVc, null, null);

        assertNotNull(vpFormatsSupported.getLdpVc(), "The LdpVp object should not be null.");
        assertEquals(ldpVc, vpFormatsSupported.getLdpVc(), "The LdpVp object should match the one set in the constructor.");

        List<String> retrievedProofTypes = vpFormatsSupported.getLdpVc().getProofTypeValues();
        assertNotNull(retrievedProofTypes, "The proofType list should not be null.");
        assertEquals(2, retrievedProofTypes.size(), "The proofType list should contain 2 elements.");
        assertTrue(retrievedProofTypes.contains("LdProof"), "The proofType list should contain 'LdProof'.");
        assertTrue(retrievedProofTypes.contains("JsonWebSignature2020"), "The proofType list should contain 'JsonWebSignature2020'.");

        List<String> retrievedCryptoSuites = vpFormatsSupported.getLdpVc().getCryptoSuiteValues();
        assertNotNull(retrievedCryptoSuites, "The cryptoSuiteValues list should not be null.");
        assertEquals(cryptoSuites, retrievedCryptoSuites, "The cryptoSuiteValues list should match the one set in the constructor.");
    }

    @Test
    public void testVpFormats_WithNullLdpVp() {
        VpFormatsSupported vpFormatsSupported = new VpFormatsSupported(null, null, null);

        assertNull(vpFormatsSupported.getLdpVc(), "The LdpVp object should be null when initialized with null.");
    }

    @Test
    public void testVpFormats_WithLdpVp_EmptyProofTypeList() {
        List<String> proofTypes = Arrays.asList();
        List<String> cryptoSuites = Arrays.asList();
        LdpVc ldpVc = new LdpVc(proofTypes, cryptoSuites);

        VpFormatsSupported vpFormatsSupported = new VpFormatsSupported(ldpVc, null, null);

        assertNotNull(vpFormatsSupported.getLdpVc(), "The LdpVp object should not be null.");
        assertEquals(ldpVc, vpFormatsSupported.getLdpVc(), "The LdpVp object should match the one set in the constructor.");

        List<String> retrievedProofTypes = vpFormatsSupported.getLdpVc().getProofTypeValues();
        assertNotNull(retrievedProofTypes, "The proofType list should not be null.");
        assertTrue(retrievedProofTypes.isEmpty(), "The proofType list should be empty.");

        List<String> retrievedCryptoSuites = vpFormatsSupported.getLdpVc().getCryptoSuiteValues();
        assertNotNull(retrievedCryptoSuites, "The cryptoSuiteValues list should not be null.");
        assertTrue(retrievedCryptoSuites.isEmpty(), "The cryptoSuiteValues list should be empty.");
    }
    @Test
     void testVpFormats_WithSdJwt() {
        List<String> algs = Arrays.asList("EdDSA");
        List<String> proofTypes = Arrays.asList("JwtProof2020");

        SdJwt sdJwt = new SdJwt(algs, proofTypes);

        VpFormatsSupported vpFormatsSupported = new VpFormatsSupported(null, sdJwt, null);

        assertNotNull(vpFormatsSupported.getDcSdJwt(), "The SdJwt object should not be null.");
        assertEquals(sdJwt, vpFormatsSupported.getDcSdJwt(), "The SdJwt object should match the one set in the constructor.");
        assertEquals(algs, vpFormatsSupported.getDcSdJwt().getSdAlgValues(), "The sd-jwt_alg_values should match the one set in the constructor.");
        assertEquals(proofTypes, vpFormatsSupported.getDcSdJwt().getKbAlgValues(), "The kb-jwt_alg_values should match the one set in the constructor.");
    }
}