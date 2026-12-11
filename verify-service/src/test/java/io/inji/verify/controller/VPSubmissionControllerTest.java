package io.inji.verify.controller;

import io.inji.verify.dto.core.ErrorDto;
import io.inji.verify.dto.submission.DcApiVpSubmissionRequestDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.InvalidDirectPostJwtResponseException;
import io.inji.verify.exception.InvalidVpTokenException;
import io.inji.verify.exception.ResponseEncryptionKeyUnavailableException;
import io.inji.verify.exception.ResponseEncryptionNotConfiguredException;
import io.inji.verify.exception.SignedResponseNotAllowedException;
import io.inji.verify.exception.UnsupportedResponseEncryptionException;
import io.inji.verify.exception.RedirectUriGenerationException;
import io.inji.verify.exception.VPAlreadySubmittedException;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.services.VerifiablePresentationSubmissionService;
import io.inji.verify.shared.Constants;
import jakarta.servlet.http.HttpServletRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The submission flow itself lives in
 * {@link VerifiablePresentationSubmissionService#submitVerifiablePresentation} (see
 * VerifiablePresentationSubmissionServiceImplTest for the detailed business-rule cases and the
 * full-flow orchestration tests). This controller does exactly two things: rejects unknown form
 * parameters (an HTTP transport-shape concern, kept here rather than in the service), and
 * translates each exception type thrown by the service call into the right HTTP response.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VPSubmissionControllerTest {

    @Mock
    private VerifiablePresentationSubmissionService vpSubmissionService;

    @Mock
    private HttpServletRequest request;

    @InjectMocks
    private VPSubmissionController controller;

    private static final String STATE = "state-123";
    private static final String VALID_VP_TOKEN = "{\"query1\":[{\"type\":\"VerifiablePresentation\"}]}";

    @BeforeEach
    void setup() {
        Map<String, String[]> params = new HashMap<>();
        params.put("state", new String[]{STATE});
        params.put("vp_token", new String[]{VALID_VP_TOKEN});
        when(request.getParameterMap()).thenReturn(params);
    }

    // ---- unknown parameter check (stays in the controller) ----

    @Test
    void shouldReturnBadRequest_whenUnknownParameterPresent() {
        Map<String, String[]> params = new HashMap<>();
        params.put("state", new String[]{STATE});
        params.put("unexpected", new String[]{"x"});
        when(request.getParameterMap()).thenReturn(params);

        ResponseEntity<?> response = controller.submitVP(null, STATE, "access_denied", null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorCode(), body.getErrorCode());
        assertTrue(body.getErrorMessage().contains("unexpected"));
        verify(vpSubmissionService, never()).submitVerifiablePresentation(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldCallService_whenOnlyAllowedParametersPresent() {
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DIRECT_POST), any()))
                .thenReturn(new HashMap<>());

        controller.submitVP(VALID_VP_TOKEN, STATE, null, null, request);

        verify(vpSubmissionService).submitVerifiablePresentation(
                eq(VALID_VP_TOKEN), eq(STATE), isNull(), isNull(), eq(Constants.RESPONSE_MODE_DIRECT_POST), eq(java.util.Optional.empty()));
    }

    // ---- success paths ----

    @Test
    void shouldReturnSuccess_withEmptyBody_whenNoResponseCode() {
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DIRECT_POST), any()))
                .thenReturn(new HashMap<>());

        ResponseEntity<?> response = controller.submitVP(VALID_VP_TOKEN, STATE, null, null, request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(Map.of(), response.getBody());
    }

    @Test
    void shouldReturnSuccess_withRedirectUri_whenResponseCodeGenerated() {
        Map<String, Object> serviceResponse = new HashMap<>();
        serviceResponse.put("redirect_uri", "https://example.com/cb?response_code=resp-code-123");
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DIRECT_POST), any()))
                .thenReturn(serviceResponse);

        ResponseEntity<?> response = controller.submitVP(VALID_VP_TOKEN, STATE, null, null, request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertEquals("https://example.com/cb?response_code=resp-code-123", body.get("redirect_uri"));
    }

    @Test
    void shouldReturnSuccess_forErrorOnlySubmission() {
        Map<String, String[]> params = new HashMap<>();
        params.put("state", new String[]{STATE});
        params.put("error", new String[]{"access_denied"});
        params.put("error_description", new String[]{"user cancelled"});
        when(request.getParameterMap()).thenReturn(params);
        when(vpSubmissionService.submitVerifiablePresentation(
                isNull(), eq(STATE), eq("access_denied"), eq("user cancelled"), eq(Constants.RESPONSE_MODE_DIRECT_POST), eq(java.util.Optional.empty())))
                .thenReturn(new HashMap<>());

        ResponseEntity<?> response = controller.submitVP(null, STATE, "access_denied", "user cancelled", request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(vpSubmissionService).submitVerifiablePresentation(
                isNull(), eq(STATE), eq("access_denied"), eq("user cancelled"), eq(Constants.RESPONSE_MODE_DIRECT_POST), eq(java.util.Optional.empty()));
    }

    // ---- exception mapping ----

    @Test
    void shouldReturnBadRequest_whenServiceThrowsVPRequestValidationException() {
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DIRECT_POST), any()))
                .thenThrow(new VPRequestValidationException(ErrorCode.VP_REQUEST_EXPIRED));

        ResponseEntity<?> response = controller.submitVP(VALID_VP_TOKEN, STATE, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.VP_REQUEST_EXPIRED.getErrorCode(), body.getErrorCode());
    }

    @Test
    void shouldReturnInternalServerError_whenServiceThrowsRedirectUriGenerationException() {
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DIRECT_POST), any()))
                .thenThrow(new RedirectUriGenerationException());

        ResponseEntity<?> response = controller.submitVP(VALID_VP_TOKEN, STATE, null, null, request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.REDIRECT_URI_NOT_FOUND.getErrorCode(), body.getErrorCode());
    }

    @Test
    void shouldReturnBadRequest_whenServiceThrowsVPAlreadySubmittedException() {
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DIRECT_POST), any()))
                .thenThrow(new VPAlreadySubmittedException());

        ResponseEntity<?> response = controller.submitVP(VALID_VP_TOKEN, STATE, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.VP_ALREADY_SUBMITTED.getErrorCode(), body.getErrorCode());
    }

    @Test
    void shouldReturnBadRequest_whenServiceThrowsInvalidVpTokenException() {
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DIRECT_POST), any()))
                .thenThrow(new InvalidVpTokenException("bad structure"));

        ResponseEntity<?> response = controller.submitVP(VALID_VP_TOKEN, STATE, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.VP_TOKEN_NOT_VALID_JSON_OBJECT.getErrorCode(), body.getErrorCode());
        assertEquals(ErrorCode.VP_TOKEN_NOT_VALID_JSON_OBJECT.getErrorMessage(), body.getErrorMessage());
        assertFalse(body.getErrorMessage().contains("bad structure"));
    }

    // ---- direct_post.jwt endpoint ----

    private static final String JWE_RESPONSE = "eyJhbGciOiJFQ0RILUVTIn0..iv.ciphertext.tag";

    private void stubParams(String... keyValues) {
        Map<String, String[]> params = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            params.put(keyValues[i], new String[]{keyValues[i + 1]});
        }
        when(request.getParameterMap()).thenReturn(params);
    }

    private void stubEncryptedServiceThrows(Throwable t) {
        when(vpSubmissionService.submitEncryptedVerifiablePresentation(any(), any(), any(), any(), any()))
                .thenThrow(t);
    }

    private void verifyEncryptedServiceNeverCalled() {
        verify(vpSubmissionService, never())
                .submitEncryptedVerifiablePresentation(any(), any(), any(), any(), any());
    }

    @Test
    void jwt_shouldReturnBadRequest_whenVpTokenParameterPresent() {
        stubParams("state", STATE, "vp_token", VALID_VP_TOKEN);

        ResponseEntity<?> response = controller.submitJWT(null, STATE, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorCode(), body.getErrorCode());
        assertTrue(body.getErrorMessage().contains("vp_token"));
        verifyEncryptedServiceNeverCalled();
    }

    @Test
    void jwt_shouldReturnBadRequest_whenUnknownParameterPresent() {
        stubParams("response", JWE_RESPONSE, "unexpected", "x");

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorCode(), body.getErrorCode());
        assertTrue(body.getErrorMessage().contains("unexpected"));
        verifyEncryptedServiceNeverCalled();
    }

    @Test
    void jwt_shouldReturnBadRequest_whenParameterRepeated() {
        Map<String, String[]> params = new HashMap<>();
        params.put("state", new String[]{STATE, "other-state"});
        params.put("error", new String[]{"access_denied"});
        when(request.getParameterMap()).thenReturn(params);

        ResponseEntity<?> response = controller.submitJWT(null, STATE, "access_denied", null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorCode(), body.getErrorCode());
        assertTrue(body.getErrorMessage().contains("Repeated"));
        verifyEncryptedServiceNeverCalled();
    }

    @Test
    void jwt_shouldReturnBadRequest_whenResponseSentWithOtherParameters() {
        stubParams("response", JWE_RESPONSE, "state", STATE);

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, STATE, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorCode(), body.getErrorCode());
        assertTrue(body.getErrorMessage().contains("'response' must not be sent together"));
        verifyEncryptedServiceNeverCalled();
    }

    @Test
    void jwt_shouldReturnBadRequest_whenNeitherResponseNorErrorProvided() {
        stubParams("state", STATE);

        ResponseEntity<?> response = controller.submitJWT(null, STATE, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.EITHER_VP_TOKEN_OR_ERROR_REQUIRED.getErrorCode(), body.getErrorCode());
        verifyEncryptedServiceNeverCalled();
    }

    @Test
    void jwt_shouldReturnBadRequest_whenResponseAndErrorAreBlank() {
        stubParams("response", " ", "error", "");

        ResponseEntity<?> response = controller.submitJWT(" ", null, "", null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        verifyEncryptedServiceNeverCalled();
    }

    @Test
    void jwt_shouldReturnSuccess_whenOnlyResponseProvided() {
        stubParams("response", JWE_RESPONSE);
        when(vpSubmissionService.submitEncryptedVerifiablePresentation(any(), any(), any(), any(), any()))
                .thenReturn(new HashMap<>());

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(Map.of(), response.getBody());
        verify(vpSubmissionService).submitEncryptedVerifiablePresentation(
                eq(JWE_RESPONSE), isNull(), isNull(), isNull(), eq(java.util.Optional.empty()));
        verify(vpSubmissionService, never()).submitVerifiablePresentation(any(), any(), any(), any(), any(), any());
    }

    @Test
    void jwt_shouldReturnSuccess_forErrorOnlySubmission() {
        stubParams("state", STATE, "error", "access_denied", "error_description", "user cancelled");
        when(vpSubmissionService.submitEncryptedVerifiablePresentation(any(), any(), any(), any(), any()))
                .thenReturn(new HashMap<>());

        ResponseEntity<?> response = controller.submitJWT(null, STATE, "access_denied", "user cancelled", request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(vpSubmissionService).submitEncryptedVerifiablePresentation(
                isNull(), eq(STATE), eq("access_denied"), eq("user cancelled"), eq(java.util.Optional.empty()));
    }

    @Test
    void jwt_shouldReturnRedirectUri_whenServiceGeneratesResponseCode() {
        stubParams("response", JWE_RESPONSE);
        Map<String, Object> serviceResponse = new HashMap<>();
        serviceResponse.put("redirect_uri", "https://example.com/cb?response_code=resp-code-123");
        when(vpSubmissionService.submitEncryptedVerifiablePresentation(any(), any(), any(), any(), any()))
                .thenReturn(serviceResponse);

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertEquals("https://example.com/cb?response_code=resp-code-123", body.get("redirect_uri"));
    }

    @Test
    void jwt_shouldReturnBadRequest_whenServiceThrowsVPRequestValidationException() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new VPRequestValidationException(ErrorCode.VP_REQUEST_EXPIRED));

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.VP_REQUEST_EXPIRED.getErrorCode(), body.getErrorCode());
    }

    @Test
    void jwt_shouldReturnBadRequest_whenServiceThrowsVPAlreadySubmittedException() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new VPAlreadySubmittedException());

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.VP_ALREADY_SUBMITTED.getErrorCode(), body.getErrorCode());
    }

    @Test
    void jwt_shouldReturnBadRequest_whenServiceThrowsInvalidVpTokenException() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new InvalidVpTokenException("bad structure"));

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.VP_TOKEN_NOT_VALID_JSON_OBJECT.getErrorCode(), body.getErrorCode());
        assertFalse(body.getErrorMessage().contains("bad structure"));
    }

    @Test
    void jwt_shouldReturnInternalServerError_whenServiceThrowsRedirectUriGenerationException() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new RedirectUriGenerationException());

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.REDIRECT_URI_NOT_FOUND.getErrorCode(), body.getErrorCode());
    }

    @Test
    void jwt_shouldReturnInternalServerError_whenEncryptionNotConfigured() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new ResponseEncryptionNotConfiguredException());

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_NOT_CONFIGURED.getErrorCode(), body.getErrorCode());
    }

    @Test
    void jwt_shouldReturnInternalServerError_whenEncryptionKeyUnavailable() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new ResponseEncryptionKeyUnavailableException(new RuntimeException("unwrap failed")));

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_KEY_UNAVAILABLE.getErrorCode(), body.getErrorCode());
    }

    // NOTE: the next three are expected to FAIL until submitJWT's catch clause also lists
    // InvalidDirectPostJwtResponseException (and its subclasses); today they escape the controller.

    @Test
    void jwt_shouldReturnBadRequest_whenSignedResponseNotAllowed() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new SignedResponseNotAllowedException("JWS inside JWE"));

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.SIGNED_RESPONSE_NOT_ALLOWED.getErrorCode(), body.getErrorCode());
        assertFalse(body.getErrorMessage().contains("JWS inside JWE"));
    }

    @Test
    void jwt_shouldReturnBadRequest_whenUnsupportedResponseEncryption() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new UnsupportedResponseEncryptionException("alg=RSA1_5"));

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.UNSUPPORTED_RESPONSE_ENCRYPTION.getErrorCode(), body.getErrorCode());
        assertFalse(body.getErrorMessage().contains("RSA1_5"));
    }

    @Test
    void jwt_shouldReturnBadRequest_whenInvalidDirectPostJwtResponse() {
        stubParams("response", JWE_RESPONSE);
        stubEncryptedServiceThrows(new InvalidDirectPostJwtResponseException("decryption failed"));

        ResponseEntity<?> response = controller.submitJWT(JWE_RESPONSE, null, null, null, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto body = (ErrorDto) response.getBody();
        assertNotNull(body);
        assertEquals(ErrorCode.INVALID_ENCRYPTED_RESPONSE.getErrorCode(), body.getErrorCode());
        assertFalse(body.getErrorMessage().contains("decryption failed"));
    }

    // ---- DC API JSON endpoint ----

    @Test
    void shouldReturnBadRequest_whenDcApiRequestIdMissing() {
        DcApiVpSubmissionRequestDto body = new DcApiVpSubmissionRequestDto();
        body.setVpToken(new ObjectMapper().createObjectNode().put("x", "y"));

        ResponseEntity<?> response = controller.submitVpDcApi(body, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto error = (ErrorDto) response.getBody();
        assertNotNull(error);
        assertEquals(ErrorCode.INVALID_REQUEST_ID_MISSING.getErrorCode(), error.getErrorCode());
        verify(vpSubmissionService, never()).submitVerifiablePresentation(any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldReturnAccepted_whenDcApiSubmissionSucceeds() {
        DcApiVpSubmissionRequestDto body = new DcApiVpSubmissionRequestDto();
        body.setRequestId(STATE);
        body.setVpToken(new ObjectMapper().createObjectNode().putArray("query1").addObject().put("type", "VerifiablePresentation"));
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DC_API), any()))
                .thenReturn(new HashMap<>());

        ResponseEntity<?> response = controller.submitVpDcApi(body, request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNull(response.getBody());
        verify(vpSubmissionService).submitVerifiablePresentation(
                eq(body.getVpToken().toString()), eq(STATE), isNull(), isNull(), eq(Constants.RESPONSE_MODE_DC_API), any(java.util.Optional.class));
    }

    @Test
    void shouldMapValidationException_whenDcApiServiceRejects() {
        DcApiVpSubmissionRequestDto body = new DcApiVpSubmissionRequestDto();
        body.setRequestId(STATE);
        body.setError("access_denied");
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DC_API), any()))
                .thenThrow(new VPRequestValidationException(ErrorCode.SUBMISSION_ORIGIN_NOT_ALLOWED));

        ResponseEntity<?> response = controller.submitVpDcApi(body, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto error = (ErrorDto) response.getBody();
        assertNotNull(error);
        assertEquals(ErrorCode.SUBMISSION_ORIGIN_NOT_ALLOWED.getErrorCode(), error.getErrorCode());
    }

    @Test
    void shouldMapAlreadySubmitted_whenDcApiServiceRejectsDuplicate() {
        DcApiVpSubmissionRequestDto body = new DcApiVpSubmissionRequestDto();
        body.setRequestId(STATE);
        body.setError("access_denied");
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DC_API), any()))
                .thenThrow(new VPAlreadySubmittedException());

        ResponseEntity<?> response = controller.submitVpDcApi(body, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto error = (ErrorDto) response.getBody();
        assertNotNull(error);
        assertEquals(ErrorCode.VP_ALREADY_SUBMITTED.getErrorCode(), error.getErrorCode());
    }

    @Test
    void shouldMapInvalidVpToken_whenDcApiServiceRejectsToken() {
        DcApiVpSubmissionRequestDto body = new DcApiVpSubmissionRequestDto();
        body.setRequestId(STATE);
        body.setVpToken(new ObjectMapper().createObjectNode().putArray("query1").addObject());
        when(vpSubmissionService.submitVerifiablePresentation(any(), any(), any(), any(), eq(Constants.RESPONSE_MODE_DC_API), any()))
                .thenThrow(new InvalidVpTokenException("bad structure"));

        ResponseEntity<?> response = controller.submitVpDcApi(body, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        ErrorDto error = (ErrorDto) response.getBody();
        assertNotNull(error);
        assertEquals(ErrorCode.VP_TOKEN_NOT_VALID_JSON_OBJECT.getErrorCode(), error.getErrorCode());
        assertEquals(ErrorCode.VP_TOKEN_NOT_VALID_JSON_OBJECT.getErrorMessage(), error.getErrorMessage());
        assertFalse(error.getErrorMessage().contains("bad structure"));
    }
}
