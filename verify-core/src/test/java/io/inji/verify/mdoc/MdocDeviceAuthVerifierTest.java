package io.inji.verify.mdoc;

import com.upokecenter.cbor.CBORObject;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.testsupport.MdocTestFixtures.DeviceKeyType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static io.inji.verify.testsupport.MdocTestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class MdocDeviceAuthVerifierTest {

    private static MdocDeviceResponse.Document only(CBORObject document) {
        return MdocDeviceResponse.parse(deviceResponse(document)).getDocuments().get(0);
    }

    private static ErrorCode failure(CBORObject document, CBORObject transcript) {
        return assertThrows(MdocHolderBindingException.class,
                () -> MdocDeviceAuthVerifier.verify(only(document), transcript)).getErrorCode();
    }

    @ParameterizedTest
    @EnumSource(DeviceKeyType.class)
    void validDeviceSignature_verifies(DeviceKeyType keyType) {
        CBORObject document = document().keyType(keyType).element(MDL_NAMESPACE, "family_name", "Doe").build();
        assertDoesNotThrow(() -> MdocDeviceAuthVerifier.verify(only(document), defaultSessionTranscript()));
    }

    @Test
    void fullySpecifiedAlgorithm_onItsOwnCurve_verifies() {
        CBORObject document = document().keyType(DeviceKeyType.P256).alg(-9).build();
        assertDoesNotThrow(() -> MdocDeviceAuthVerifier.verify(only(document), defaultSessionTranscript()));
    }

    @Test
    void fullySpecifiedAlgorithm_onAnotherCurve_isRefusedByName() {
        CBORObject document = document().keyType(DeviceKeyType.P384).alg(-9).build();
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED, failure(document, defaultSessionTranscript()));
    }

    @Test
    void replay_withAnotherNonce_fails() {
        CBORObject document = document().build();
        CBORObject otherRequest = sessionTranscript(CLIENT_ID, "a-different-nonce-123456", hex(ENCRYPTION_JWK_THUMBPRINT_HEX), RESPONSE_URI);
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_INVALID, failure(document, otherRequest));
    }

    @Test
    void replay_toAnotherClientId_fails() {
        CBORObject document = document().build();
        CBORObject otherVerifier = sessionTranscript("x509_san_dns:attacker.example", NONCE, hex(ENCRYPTION_JWK_THUMBPRINT_HEX), RESPONSE_URI);
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_INVALID, failure(document, otherVerifier));
    }

    @Test
    void signatureMadeWithoutTheEncryptionThumbprint_fails() {
        CBORObject document = document().signedOver(sessionTranscript(CLIENT_ID, NONCE, null, RESPONSE_URI)).build();
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_INVALID, failure(document, defaultSessionTranscript()));
    }

    @Test
    void tamperedSignature_fails() {
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_INVALID, failure(document().corruptSignature().build(), defaultSessionTranscript()));
    }

    @Test
    void deviceMac_isRefusedByName_notAsSignatureFailure() {
        MdocHolderBindingException e = assertThrows(MdocHolderBindingException.class,
                () -> MdocDeviceAuthVerifier.verify(only(document().deviceMac().build()), defaultSessionTranscript()));
        assertEquals(ErrorCode.MDOC_DEVICE_AUTH_METHOD_UNSUPPORTED, e.getErrorCode());
        assertTrue(e.getMessage().contains("deviceMac"));
    }

    @Test
    void missingDeviceSigned_fails() {
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNED_MISSING, failure(document().withoutDeviceSigned().build(), defaultSessionTranscript()));
    }

    @Test
    void unsupportedAlgorithm_isRefusedByName() {
        MdocHolderBindingException e = assertThrows(MdocHolderBindingException.class,
                () -> MdocDeviceAuthVerifier.verify(only(document().alg(-257).build()), defaultSessionTranscript()));
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED, e.getErrorCode());
        assertTrue(e.getMessage().contains("-257"));
    }

    @Test
    void algorithmOnlyOutsideTheProtectedHeader_isRefused() {
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED,
                failure(document().noAlgInProtectedHeader().build(), defaultSessionTranscript()));
    }

    @Test
    void deviceSignedElement_withoutKeyAuthorizations_isRefusedNamingTheClaim() {
        CBORObject document = document().deviceElement(MDL_NAMESPACE, "age_over_18", true).build();
        MdocHolderBindingException e = assertThrows(MdocHolderBindingException.class,
                () -> MdocDeviceAuthVerifier.verify(only(document), defaultSessionTranscript()));
        assertEquals(ErrorCode.MDOC_DEVICE_KEY_NOT_AUTHORIZED, e.getErrorCode());
        assertTrue(e.getMessage().contains("[" + MDL_NAMESPACE + ", age_over_18]"));
    }

    @Test
    void deviceSignedElement_coveredByNamespaceAuthorization_verifies() {
        CBORObject auth = CBORObject.NewMap().Add("nameSpaces", CBORObject.NewArray().Add(MDL_NAMESPACE));
        CBORObject document = document().keyAuthorizations(auth).deviceElement(MDL_NAMESPACE, "age_over_18", true).build();
        assertDoesNotThrow(() -> MdocDeviceAuthVerifier.verify(only(document), defaultSessionTranscript()));
    }

    @Test
    void deviceSignedElement_coveredByDataElementAuthorization_verifies_andOthersAreRefused() {
        CBORObject auth = CBORObject.NewMap().Add("dataElements",
                CBORObject.NewMap().Add(MDL_NAMESPACE, CBORObject.NewArray().Add("age_over_18")));
        CBORObject covered = document().keyAuthorizations(auth).deviceElement(MDL_NAMESPACE, "age_over_18", true).build();
        assertDoesNotThrow(() -> MdocDeviceAuthVerifier.verify(only(covered), defaultSessionTranscript()));

        CBORObject notCovered = document().keyAuthorizations(auth).deviceElement(MDL_NAMESPACE, "family_name", "Doe").build();
        assertEquals(ErrorCode.MDOC_DEVICE_KEY_NOT_AUTHORIZED, failure(notCovered, defaultSessionTranscript()));
    }
}
