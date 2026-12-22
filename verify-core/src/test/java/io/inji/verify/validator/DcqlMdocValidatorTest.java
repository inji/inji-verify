package io.inji.verify.validator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.upokecenter.cbor.CBORObject;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.VPRequestValidationException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static io.inji.verify.testsupport.MdocTestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class DcqlMdocValidatorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final DcqlValidator validator = new DcqlValidator();

    private static DCQLQueryDto query(String json) throws Exception {
        return MAPPER.readValue(json, DCQLQueryDto.class);
    }

    private static String mdlQuery(String claims, String extra) {
        return "{\"credentials\":[{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\"" + MDL_DOCTYPE + "\"}"
                + (claims != null ? ",\"claims\":" + claims : "") + (extra != null ? "," + extra : "") + "}]}";
    }

    private static String claim(String element) {
        return "{\"path\":[\"" + MDL_NAMESPACE + "\",\"" + element + "\"]}";
    }

    @Nested
    class RequestCreation {

        @Test
        void mdocQuery_withDoctypeAndTwoElementPaths_isAccepted() throws Exception {
            assertDoesNotThrow(() -> validator.validate(query(mdlQuery("[" + claim("family_name") + "," + claim("birth_date") + "]", null))));
        }

        @Test
        void mdocQuery_withoutDoctype_isRefused() throws Exception {
            DCQLQueryDto q = query("{\"credentials\":[{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{}}]}");
            assertEquals(ErrorCode.DCQL_META_DOCTYPE_REQUIRED,
                    assertThrows(VPRequestValidationException.class, () -> validator.validate(q)).getErrorCode());
        }

        @Test
        void mdocQuery_withBlankDoctype_isRefused() throws Exception {
            DCQLQueryDto q = query("{\"credentials\":[{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\" \"}}]}");
            assertEquals(ErrorCode.DCQL_META_DOCTYPE_REQUIRED,
                    assertThrows(VPRequestValidationException.class, () -> validator.validate(q)).getErrorCode());
        }

        @Test
        void mdocQuery_withAnotherFormatsMetadata_isAMetadataMismatch() throws Exception {
            DCQLQueryDto q = query("{\"credentials\":[{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\"x\",\"vct_values\":[\"y\"]}}]}");
            assertEquals(ErrorCode.DCQL_META_NOT_MATCHING_FORMAT,
                    assertThrows(VPRequestValidationException.class, () -> validator.validate(q)).getErrorCode());
        }

        @ParameterizedTest
        @ValueSource(strings = {"dc+sd-jwt", "ldp_vc"})
        void doctypeOnAnotherFormat_isAMetadataMismatch(String format) throws Exception {
            DCQLQueryDto q = query("{\"credentials\":[{\"id\":\"c\",\"format\":\"" + format + "\",\"meta\":{\"doctype_value\":\"" + MDL_DOCTYPE + "\"}}]}");
            assertEquals(ErrorCode.DCQL_META_NOT_MATCHING_FORMAT,
                    assertThrows(VPRequestValidationException.class, () -> validator.validate(q)).getErrorCode());
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "[\"org.iso.18013.5.1\"]",
                "[\"org.iso.18013.5.1\",\"driving_privileges\",0]",
                "[\"org.iso.18013.5.1\",null]",
                "[\"org.iso.18013.5.1\",0]",
                "[\"org.iso.18013.5.1\",\" \"]"})
        void mdocClaimPath_otherThanNamespaceAndElement_isRefusedNamingThePath(String path) throws Exception {
            DCQLQueryDto q = query(mdlQuery("[{\"path\":" + path + "}]", null));
            VPRequestValidationException e = assertThrows(VPRequestValidationException.class, () -> validator.validate(q));
            assertEquals(ErrorCode.DCQL_CLAIM_PATH_INVALID, e.getErrorCode());
            assertTrue(e.getMessage().startsWith("Invalid claim path:"));
        }
    }

    @Nested
    class Submission {

        private void validate(String queryJson, String... deviceResponses) throws Exception {
            ObjectNode token = MAPPER.createObjectNode();
            ArrayNode entries = token.putArray("mdl");
            for (String dr : deviceResponses) {
                entries.add(dr);
            }
            validator.validateVpTokenAgainstDcql(query(queryJson), token);
        }

        private VPRequestValidationException refused(String queryJson, String... deviceResponses) {
            return assertThrows(VPRequestValidationException.class, () -> validate(queryJson, deviceResponses));
        }

        private final String familyNameQuery = mdlQuery("[" + claim("family_name") + "]", null);

        @Test
        void matchingDeviceResponse_isAccepted() {
            assertDoesNotThrow(() -> validate(familyNameQuery,
                    deviceResponse(document().element(MDL_NAMESPACE, "family_name", "Doe").build())));
        }

        @Test
        void sdJwtOrJsonInAnMdocEntry_isAFormatMismatch() throws Exception {
            ObjectNode token = MAPPER.createObjectNode();
            token.putArray("mdl").add("eyJhbGciOiJFUzI1NiJ9.eyJ9.sig~");
            assertEquals(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH, assertThrows(VPRequestValidationException.class,
                    () -> validator.validateVpTokenAgainstDcql(query(familyNameQuery), token)).getErrorCode());

            ObjectNode jsonToken = MAPPER.createObjectNode();
            jsonToken.putArray("mdl").addObject().put("type", "VerifiableCredential");
            assertEquals(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH, assertThrows(VPRequestValidationException.class,
                    () -> validator.validateVpTokenAgainstDcql(query(familyNameQuery), jsonToken)).getErrorCode());
        }

        @Test
        void nonZeroStatus_isRefusedCarryingTheStatus() {
            VPRequestValidationException e = refused(familyNameQuery, deviceResponse("1.0", 20, null));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_STATUS_ERROR, e.getErrorCode());
            assertTrue(e.getMessage().contains("status 20"));
        }

        @Test
        void unsupportedVersion_isRefusedByName() {
            VPRequestValidationException e = refused(familyNameQuery,
                    deviceResponse("2.0", 0, null, document().element(MDL_NAMESPACE, "family_name", "Doe").build()));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_VERSION_UNSUPPORTED, e.getErrorCode());
            assertTrue(e.getMessage().contains("2.0"));
        }

        @Test
        void noDocuments_surfacesDocumentErrors() {
            VPRequestValidationException e = refused(familyNameQuery, deviceResponse("1.0", 0, Map.of(MDL_DOCTYPE, 0)));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_NO_DOCUMENTS, e.getErrorCode());
            assertTrue(e.getMessage().contains(MDL_DOCTYPE + "=0"));
        }

        @Test
        void docTypeOtherThanRequested_isRefusedNamingIt() {
            VPRequestValidationException e = refused(familyNameQuery,
                    deviceResponse(document().docType("org.iso.23220.photoid.1").element(MDL_NAMESPACE, "family_name", "Doe").build()));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_DOCTYPE_MISMATCH, e.getErrorCode());
            assertTrue(e.getMessage().contains("org.iso.23220.photoid.1"));
        }

        @Test
        void docTypeDifferentFromTheMso_isRefused() {
            VPRequestValidationException e = refused(familyNameQuery,
                    deviceResponse(document().msoDocType("org.iso.23220.photoid.1").element(MDL_NAMESPACE, "family_name", "Doe").build()));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_DOCTYPE_MISMATCH, e.getErrorCode());
            assertTrue(e.getMessage().contains("Mobile Security Object"));
        }

        @Test
        void missingRequestedClaim_isRefusedNamingIt_andSurfacesTheWalletError() {
            VPRequestValidationException e = refused(familyNameQuery,
                    deviceResponse(document().walletError(MDL_NAMESPACE, "family_name", 0).build()));
            assertEquals(ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND, e.getErrorCode());
            assertTrue(e.getMessage().contains("[" + MDL_NAMESPACE + ", family_name]"));
            assertTrue(e.getMessage().contains("wallet reported error code 0"));
        }

        @Test
        void unrequestedClaim_isRefusedNamingIt() {
            VPRequestValidationException e = refused(familyNameQuery, deviceResponse(document()
                    .element(MDL_NAMESPACE, "family_name", "Doe")
                    .element(MDL_NAMESPACE, "portrait", new byte[]{1, 2, 3}).build()));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_UNREQUESTED_CLAIM, e.getErrorCode());
            assertTrue(e.getMessage().contains("portrait"));
        }

        @Test
        void queryWithoutClaims_acceptsOnlyADocumentWithNoElements() {
            String noClaims = mdlQuery(null, null);
            assertDoesNotThrow(() -> validate(noClaims, deviceResponse(document().build())));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_UNREQUESTED_CLAIM, refused(noClaims,
                    deviceResponse(document().element(MDL_NAMESPACE, "family_name", "Doe").build())).getErrorCode());
        }

        @Test
        void constrainedValues_areComparedAfterCborToJsonConversion() {
            String q = mdlQuery("[{\"path\":[\"" + MDL_NAMESPACE + "\",\"birth_date\"],\"values\":[\"1990-01-01\"]},"
                    + "{\"path\":[\"" + MDL_NAMESPACE + "\",\"age_in_years\"],\"values\":[34]},"
                    + "{\"path\":[\"" + MDL_NAMESPACE + "\",\"age_over_18\"],\"values\":[true]}]", null);
            CBORObject fullDate = CBORObject.FromObjectAndTag("1990-01-01", 1004);
            assertDoesNotThrow(() -> validate(q, deviceResponse(document()
                    .element(MDL_NAMESPACE, "birth_date", fullDate)
                    .element(MDL_NAMESPACE, "age_in_years", 34)
                    .element(MDL_NAMESPACE, "age_over_18", true).build())));
        }

        @Test
        void constrainedValueMismatch_isRefusedWithoutDisclosingTheValue() {
            String q = mdlQuery("[{\"path\":[\"" + MDL_NAMESPACE + "\",\"family_name\"],\"values\":[\"Smith\"]}]", null);
            VPRequestValidationException e = refused(q, deviceResponse(document().element(MDL_NAMESPACE, "family_name", "Doe").build()));
            assertEquals(ErrorCode.VP_TOKEN_CLAIM_VALUE_MISMATCH, e.getErrorCode());
            assertFalse(e.getMessage().contains("Doe"));
        }

        @Test
        void typeExactMatching_stringDoesNotMatchInteger() {
            String q = mdlQuery("[{\"path\":[\"" + MDL_NAMESPACE + "\",\"age_in_years\"],\"values\":[\"34\"]}]", null);
            assertEquals(ErrorCode.VP_TOKEN_CLAIM_VALUE_MISMATCH,
                    refused(q, deviceResponse(document().element(MDL_NAMESPACE, "age_in_years", 34).build())).getErrorCode());
        }

        @Test
        void claimSets_holderSharingOneOptionsSubset_isAccepted() {
            String q = mdlQuery("[{\"id\":\"a\",\"path\":[\"" + MDL_NAMESPACE + "\",\"family_name\"]},"
                            + "{\"id\":\"b\",\"path\":[\"" + MDL_NAMESPACE + "\",\"given_name\"]},"
                            + "{\"id\":\"c\",\"path\":[\"" + MDL_NAMESPACE + "\",\"age_over_18\"]}]",
                    "\"claim_sets\":[[\"a\",\"b\"],[\"c\"]]");
            assertDoesNotThrow(() -> validate(q, deviceResponse(document().element(MDL_NAMESPACE, "age_over_18", true).build())));
            assertEquals(ErrorCode.VP_TOKEN_CLAIM_SETS_NOT_SATISFIED,
                    refused(q, deviceResponse(document().element(MDL_NAMESPACE, "family_name", "Doe").build())).getErrorCode());
        }

        @Test
        void moreDocumentsThanMultiplePermits_isRefused_whetherInOneContainerOrSeveral() {
            CBORObject doc = document().element(MDL_NAMESPACE, "family_name", "Doe").build();
            assertEquals(ErrorCode.VP_TOKEN_MULTIPLE_CREDENTIALS_NOT_ALLOWED,
                    refused(familyNameQuery, deviceResponse(doc, doc)).getErrorCode());
            assertEquals(ErrorCode.VP_TOKEN_MULTIPLE_CREDENTIALS_NOT_ALLOWED,
                    refused(familyNameQuery, deviceResponse(doc), deviceResponse(doc)).getErrorCode());
        }

        @Test
        void multipleAllowed_acceptsSeveralDocumentsInOneContainerAndAcrossEntries() {
            String q = mdlQuery("[" + claim("family_name") + "]", "\"multiple\":true");
            CBORObject doc = document().element(MDL_NAMESPACE, "family_name", "Doe").build();
            assertDoesNotThrow(() -> validate(q, deviceResponse(doc, doc), deviceResponse(doc)));
        }

        @Test
        void holderBindingRequired_withoutDeviceSigned_isRefused() {
            assertEquals(ErrorCode.VP_TOKEN_MDOC_MISSING_DEVICE_SIGNED, refused(familyNameQuery,
                    deviceResponse(document().withoutDeviceSigned().element(MDL_NAMESPACE, "family_name", "Doe").build())).getErrorCode());
        }

        @Test
        void deviceMac_isRefusedByName() {
            VPRequestValidationException e = refused(familyNameQuery,
                    deviceResponse(document().deviceMac().element(MDL_NAMESPACE, "family_name", "Doe").build()));
            assertEquals(ErrorCode.VP_TOKEN_MDOC_DEVICE_AUTH_UNSUPPORTED, e.getErrorCode());
            assertTrue(e.getMessage().contains("deviceMac"));
        }

        @Test
        void holderBindingWaived_acceptsADocumentWithoutDeviceSigned() {
            String q = mdlQuery("[" + claim("family_name") + "]", "\"require_cryptographic_holder_binding\":false");
            assertDoesNotThrow(() -> validate(q,
                    deviceResponse(document().withoutDeviceSigned().element(MDL_NAMESPACE, "family_name", "Doe").build())));
        }

        @Test
        void mdocAlongsideSdJwt_bothValidatedInOneQuery() throws Exception {
            DCQLQueryDto q = query("{\"credentials\":["
                    + "{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\"" + MDL_DOCTYPE + "\"},\"claims\":[" + claim("family_name") + "]},"
                    + "{\"id\":\"pid\",\"format\":\"dc+sd-jwt\",\"meta\":{\"vct_values\":[\"pid\"]},\"require_cryptographic_holder_binding\":false}]}");
            ObjectNode token = MAPPER.createObjectNode();
            token.putArray("mdl").add(deviceResponse(document().element(MDL_NAMESPACE, "family_name", "Doe").build()));
            token.putArray("pid").add("not-an-sd-jwt");
            // The mdoc entry passes; the SD-JWT entry is still checked by its own rules.
            VPRequestValidationException e = assertThrows(VPRequestValidationException.class,
                    () -> validator.validateVpTokenAgainstDcql(q, token));
            assertEquals(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH, e.getErrorCode());
            assertTrue(e.getMessage().contains("pid"));
        }
    }
}
