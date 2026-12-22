package io.inji.verify.mdoc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.inji.verify.dto.dcql.CredentialQueryDto;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.VPRequestValidationException;
import org.junit.jupiter.api.Test;

import static io.inji.verify.testsupport.MdocTestFixtures.MDL_DOCTYPE;
import static io.inji.verify.testsupport.MdocTestFixtures.MDL_NAMESPACE;
import static io.inji.verify.testsupport.MdocTestFixtures.deviceResponse;
import static io.inji.verify.testsupport.MdocTestFixtures.document;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MdocPresentationValidatorOverlapTest {

    private static CredentialQueryDto query() throws Exception {
        return new ObjectMapper().readValue("{\"credentials\":[{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\""
                + MDL_DOCTYPE + "\"},\"claims\":[{\"path\":[\"" + MDL_NAMESPACE + "\",\"age_over_18\"],\"values\":[true]}]}]}",
                DCQLQueryDto.class).getCredentials().get(0);
    }

    private static JsonNode submitted(String deviceResponse) {
        return JsonNodeFactory.instance.arrayNode().add(deviceResponse);
    }

    @Test
    void should_reject_when_elementIsBothIssuerSignedAndDeviceSigned() throws Exception {
        String response = deviceResponse(document()
                .element(MDL_NAMESPACE, "age_over_18", false)
                .deviceElement(MDL_NAMESPACE, "age_over_18", true)
                .build());

        VPRequestValidationException e = assertThrows(VPRequestValidationException.class,
                () -> MdocPresentationValidator.validate(query(), submitted(response), true));
        assertEquals(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH, e.getErrorCode());
        assertTrue(e.getMessage().contains("both issuer-signed and device-signed"));
    }

    @Test
    void should_accept_when_requestedElementIsOnlyIssuerSigned() throws Exception {
        String response = deviceResponse(document().element(MDL_NAMESPACE, "age_over_18", true).build());

        assertDoesNotThrow(() -> MdocPresentationValidator.validate(query(), submitted(response), true));
    }
}
