package io.inji.verify.validator;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.VPRequestValidationException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class DcqlMdocValidatorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String MDL_DOCTYPE = "org.iso.18013.5.1.mDL";
    private static final String MDL_NAMESPACE = "org.iso.18013.5.1";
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
        void mdocQuery_withValuesClaimSetsAndMultiple_isAccepted() throws Exception {
            String claims = "[{\"id\":\"fn\",\"path\":[\"" + MDL_NAMESPACE + "\",\"family_name\"]},"
                    + "{\"id\":\"age\",\"path\":[\"" + MDL_NAMESPACE + "\",\"age_over_18\"],\"values\":[true]}]";
            assertDoesNotThrow(() -> validator.validate(query(mdlQuery(claims, "\"claim_sets\":[[\"fn\",\"age\"],[\"age\"]],\"multiple\":true"))));
        }

        @Test
        void mdocQuery_combinedWithLdpVcAndSdJwt_isAccepted() throws Exception {
            DCQLQueryDto q = query("{\"credentials\":["
                    + "{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\"" + MDL_DOCTYPE + "\"},\"claims\":[" + claim("family_name") + "]},"
                    + "{\"id\":\"pid\",\"format\":\"dc+sd-jwt\",\"meta\":{\"vct_values\":[\"pid\"]}},"
                    + "{\"id\":\"card\",\"format\":\"ldp_vc\",\"meta\":{\"type_values\":[[\"InsuranceCredential\"]]}}],"
                    + "\"credential_sets\":[{\"options\":[[\"mdl\"],[\"pid\",\"card\"]]}]}");
            assertDoesNotThrow(() -> validator.validate(q));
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

        @ParameterizedTest
        @ValueSource(strings = {"\"vct_values\":[\"y\"]", "\"type_values\":[[\"y\"]]"})
        void mdocQuery_withAnotherFormatsMetadata_isAMetadataMismatch(String otherMeta) throws Exception {
            DCQLQueryDto q = query("{\"credentials\":[{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\"x\"," + otherMeta + "}}]}");
            assertEquals(ErrorCode.DCQL_META_NOT_MATCHING_FORMAT,
                    assertThrows(VPRequestValidationException.class, () -> validator.validate(q)).getErrorCode());
        }

        @Test
        void mdocQuery_withHolderBindingWaived_isRefused() throws Exception {
            DCQLQueryDto q = query(mdlQuery("[" + claim("family_name") + "]", "\"require_cryptographic_holder_binding\":false"));
            VPRequestValidationException e = assertThrows(VPRequestValidationException.class, () -> validator.validate(q));
            assertEquals(ErrorCode.MDOC_REQUIRES_HOLDER_BINDING, e.getErrorCode());
        }

        @Test
        void mdocQuery_withHolderBindingRequiredExplicitly_isAccepted() throws Exception {
            DCQLQueryDto q = query(mdlQuery("[" + claim("family_name") + "]", "\"require_cryptographic_holder_binding\":true"));
            assertDoesNotThrow(() -> validator.validate(q));
        }

        @ParameterizedTest
        @ValueSource(strings = {"dc+sd-jwt", "vc+sd-jwt", "ldp_vc"})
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

        @Test
        void mdocClaimPath_inTheError_isOnOneLineAndCapped() throws Exception {
            String longElement = "line1\\nline2" + "x".repeat(500);
            DCQLQueryDto q = query(mdlQuery("[{\"path\":[\"" + MDL_NAMESPACE + "\",\"" + longElement + "\",\"extra\"]}]", null));
            String message = assertThrows(VPRequestValidationException.class, () -> validator.validate(q)).getMessage();
            assertFalse(message.contains("\n"));
            assertFalse(message.contains("xxxxxxxxxx"), "the caller's path is capped, not echoed in full");
        }
    }
}
