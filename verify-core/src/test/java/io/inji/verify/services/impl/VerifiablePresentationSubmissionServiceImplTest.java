package io.inji.verify.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbusds.jose.shaded.gson.Gson;
import io.inji.verify.dto.VerificationSessionRequestDto;
import io.inji.verify.dto.core.ErrorDto;
import io.inji.verify.dto.result.CredentialResultsDto;
import io.inji.verify.dto.result.VPTokenDto;
import io.inji.verify.dto.submission.VPTokenResultDto;
import io.inji.verify.dto.verification.VCVerificationResultDto;
import io.inji.verify.dto.verification.SchemaAndSignatureCheckDto;
import io.inji.verify.dto.verification.VCVerificationRequestDto;
import io.inji.verify.dto.dcql.CredentialMetaDto;
import io.inji.verify.dto.dcql.CredentialQueryDto;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.dto.result.DcqlTokensDto;
import io.inji.verify.dto.authorizationrequest.VPRequestStatusDto;
import io.inji.verify.enums.KBJwtErrorCodes;
import io.inji.verify.enums.VPRequestStatus;
import io.inji.verify.enums.VPResultStatus;
import io.inji.verify.exception.*;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.models.VPSubmission;
import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.testsupport.DcqlTestFixtures;
import io.inji.verify.dto.result.VPVerificationResultDto;
import io.inji.verify.dto.result.VerificationRequestDto;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import io.inji.verify.services.VCSubmissionService;
import io.inji.verify.utils.JweResponseDecrypter;
import io.mosip.pixelpass.PixelPass;
import io.mosip.vercred.vcverifier.data.*;
import io.inji.verify.repository.VPSubmissionRepository;
import io.mosip.vercred.vcverifier.CredentialsVerifier;
import io.mosip.vercred.vcverifier.PresentationVerifier;
import jakarta.validation.Validator;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.inji.verify.shared.Constants;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.ECDHEncrypter;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.services.DirectPostJwtKeyService;
@Slf4j
public class VerifiablePresentationSubmissionServiceImplTest {

    @Mock
    private VPSubmissionRepository vpSubmissionRepository;

    @Mock
    private PresentationVerifier presentationVerifier;

    @Mock
    private VerifiablePresentationRequestServiceImpl verifiablePresentationRequestService;

    @Mock
    private CredentialsVerifier credentialsVerifier;

    @Mock
    private VCVerificationServiceImpl vcVerificationService;

    @InjectMocks
    private VerifiablePresentationSubmissionServiceImpl verifiablePresentationSubmissionService;

    @Mock
    private PixelPass pixelPass;

    @Mock
    private AuthorizationRequestCreateResponseRepository authorizationRequestCreateResponseRepository;

    @Mock
    private Gson gson;

    @Mock
    private Validator validator;

    @Mock
    private VCSubmissionService vcSubmissionService;

    @Mock
    private JweResponseDecrypter jweResponseDecrypter;

    private final io.inji.verify.validator.DcqlValidator dcqlValidator = new io.inji.verify.validator.DcqlValidator();

    @BeforeEach
    public void setUp() {
        MockitoAnnotations.openMocks(this);
        verifiablePresentationSubmissionService = new VerifiablePresentationSubmissionServiceImpl(vpSubmissionRepository, credentialsVerifier, presentationVerifier, verifiablePresentationRequestService, vcVerificationService, pixelPass, authorizationRequestCreateResponseRepository, gson, validator, new ObjectMapper(), dcqlValidator, vcSubmissionService, jweResponseDecrypter, mock(DirectPostJwtKeyService.class));
            }

            private static DirectPostJwtKeyServiceImpl keyServiceFor(PrivateKeyWrapper wrapper) {
                return new DirectPostJwtKeyServiceImpl(wrapper, "A128GCM,A256GCM");
    }

            private static JweResponseDecrypter decrypterFor(DirectPostJwtKeyService keyService) {
                return new JweResponseDecrypter(keyService);
            }
    /** What the JPA layer throws for a primary-key conflict; the service decides via existsById, not the cause. */
    private static DataIntegrityViolationException primaryKeyConflict(String message) {
        return new DataIntegrityViolationException(message);
    }

    private static VPSubmission vpSubmission(
            String requestId,
            String vpToken,
            String error,
            String errorDescription,
            String responseCode,
            Timestamp responseCodeExpiryAt,
            boolean responseCodeUsed) {
        return new VPSubmission(
                requestId,
                vpToken,
                null,
                error,
                errorDescription,
                responseCode,
                responseCodeExpiryAt,
                responseCodeUsed);
    }

    @Nested
    class TestVPResult {
        @Test
        public void testGetVPResult_Success_JSONObject() {
            List<String> requestIds = List.of("req123");
            List<VCResultWithCredentialStatus> vcResults = List.of(
                    new VCResultWithCredentialStatus("Verified successfully", VerificationStatus.SUCCESS, new HashMap<>())
            );
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2020\"},\"verifiableCredential\":[{\"type\":[\"VerifiablePresentation\"]}]}]}",
                    null, "", "", null, false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList())).thenReturn(
                    new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);
            VPTokenResultDto resultDto = (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.SUCCESS, resultDto.getVpResultStatus());
            assertEquals(1, resultDto.getVcResults().size());
        }

        @Test
        public void testGetVPResult_Success_Base64EncodedString() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";
            String vpTokenJson = "{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[{\"type\":[\"VerifiablePresentation\"]}]}";
            String base64Token = Base64.getUrlEncoder().encodeToString(vpTokenJson.getBytes());
            List<VCResultWithCredentialStatus> vcResults = List.of(
                    new VCResultWithCredentialStatus("", VerificationStatus.SUCCESS, new HashMap<>())
            );
            VPSubmission vpSubmission = vpSubmission("state123", "\"" + base64Token + "\"",
                    "", "", "", null, false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList())).thenReturn(
                    new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);
            VPTokenResultDto resultDto = (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);
            assertNotNull(resultDto);
            assertEquals(VPResultStatus.SUCCESS, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_Success_JSONArray() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";
            List<VCResultWithCredentialStatus> vcResults1 = List.of(
                    new VCResultWithCredentialStatus("vc1", VerificationStatus.SUCCESS, new HashMap<>())
            );
            List<VCResultWithCredentialStatus> vcResults2 = List.of(
                    new VCResultWithCredentialStatus("vc2", VerificationStatus.SUCCESS, new HashMap<>())
            );
            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]},{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}]}",
                    null,
                    null,
                    null,
                    null,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList()))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults1))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults2));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);
            VPTokenResultDto resultDto = (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);
            assertNotNull(resultDto);
            assertEquals(VPResultStatus.SUCCESS, resultDto.getVpResultStatus());
            assertEquals(2, resultDto.getVcResults().size());
        }

        @Test
        public void testGetVPResult_Success_JSONArrayWithBase64() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            String vpToken1Json = "{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"VerifiablePresentation\":[{\"type\":[\"VerifiablePresentation\"]}]}";
            String base64Token1 = Base64.getUrlEncoder().encodeToString(vpToken1Json.getBytes());

            List<VCResultWithCredentialStatus> vcResults = List.of(
                    new VCResultWithCredentialStatus("", VerificationStatus.SUCCESS, new HashMap<>())
            );

            VPSubmission vpSubmission = vpSubmission("state123",
                    "[\"" + base64Token1 + "\", \"{\\\"type\\\":[\\\"VerifiablePresentation\\\"],\\\"proof\\\":{\\\"type\\\":\\\"Ed25519Signature2018\\\"},\\\"VerifiablePresentation\\\":[{\\\"type\\\":[\\\"VerifiablePresentation\\\"]}]}\"]",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList()))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto = (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.SUCCESS, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_VPSubmissionNotFound() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(new ArrayList<>());

            assertThrows(VPSubmissionNotFoundException.class,
                    () -> verifiablePresentationSubmissionService.getVPResult(transactionId));
        }

        @Test
        public void testGetVPResult_VerificationFailed_InvalidVPStatus() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList())).thenReturn(
                    new PresentationResultWithCredentialStatus(VPVerificationStatus.INVALID, new ArrayList<>()));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_VerificationFailed_InvalidVCStatus() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            List<VCResultWithCredentialStatus> vcResults = List.of(
                    new VCResultWithCredentialStatus("",
                            VerificationStatus.INVALID, new HashMap<>())
            );

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList())).thenReturn(
                    new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_VerificationFailed_ExpiredVCStatus() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            List<VCResultWithCredentialStatus> vcResults = List.of(
                    new VCResultWithCredentialStatus("",
                            VerificationStatus.SUCCESS, new HashMap<>())
            );

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null,  null, null
                    , false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList())).thenReturn(
                    new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_TokenMatchingFailed_NullRequest() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null, null, null,
                    false);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(null);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_TokenMatchingFailedException() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null, null, null,
                    false);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(null);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_TokenMatchingFailed_EmptyDescriptorMap() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null, null, null, false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_TokenMatchingFailed_NullDescriptorMap() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null, null, null, false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_ExceptionHandling_RuntimeException() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), any()))
                    .thenThrow(new RuntimeException("Verification error"));

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }



        @Test
        public void testGetVPResult_EmptyVpVerificationStatuses() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}]}",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_VerificationFailedException() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}]}",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            List<VCResultWithCredentialStatus> vcResults = List.of(
                    new VCResultWithCredentialStatus("", VerificationStatus.INVALID, new HashMap<>()));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList()))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
        }

        @Test
        public void testGetVPResult_MixedVerificationStatuses() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            List<VCResultWithCredentialStatus> vcResults = Arrays.asList(
                    new VCResultWithCredentialStatus("Verified successfully", VerificationStatus.SUCCESS, new HashMap<>()),
                    new VCResultWithCredentialStatus("Verified successfully", VerificationStatus.REVOKED, new HashMap<>()),
                    new VCResultWithCredentialStatus("Verified successfully", VerificationStatus.EXPIRED, new HashMap<>()),
                    new VCResultWithCredentialStatus("Verified successfully", VerificationStatus.INVALID, new HashMap<>())
            );

            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}]}",
                    null,
                    null,
                    null,
                    null,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList()))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.INVALID, new ArrayList<>()));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
            assertEquals(4, resultDto.getVcResults().size());
            assertEquals(VerificationStatus.SUCCESS, resultDto.getVcResults().get(0).getVerificationStatus());
            assertEquals(VerificationStatus.REVOKED, resultDto.getVcResults().get(1).getVerificationStatus());
            assertEquals(VerificationStatus.EXPIRED, resultDto.getVcResults().get(2).getVerificationStatus());
            assertEquals(VerificationStatus.INVALID, resultDto.getVcResults().get(3).getVerificationStatus());
        }

        @Test
        public void testGetVPResult_AllVerificationStatusTypes() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            List<VCResultWithCredentialStatus> successResults = List.of(new VCResultWithCredentialStatus("vc_success", VerificationStatus.SUCCESS, new HashMap<>()));
            List<VCResultWithCredentialStatus> expiredResults = List.of(new VCResultWithCredentialStatus("vc_expired", VerificationStatus.EXPIRED, new HashMap<>()));
            List<VCResultWithCredentialStatus> invalidResults = List.of(new VCResultWithCredentialStatus("vc_invalid", VerificationStatus.INVALID, new HashMap<>()));

            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]},{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]},{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}]}",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList()))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, successResults))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, expiredResults))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, invalidResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
            assertEquals(3, resultDto.getVcResults().size());

            assertTrue(resultDto.getVcResults().stream()
                    .anyMatch(vc -> vc.getVerificationStatus() == VerificationStatus.SUCCESS));
            assertTrue(resultDto.getVcResults().stream()
                    .anyMatch(vc -> vc.getVerificationStatus() == VerificationStatus.EXPIRED));
            assertTrue(resultDto.getVcResults().stream()
                    .anyMatch(vc -> vc.getVerificationStatus() == VerificationStatus.INVALID));
        }

        @Test
        public void testGetVPResult_Revoked_JSONObject() {
            List<String> requestIds = List.of("req123");
            List<VCResultWithCredentialStatus> vcResults = List.of(new VCResultWithCredentialStatus("Verified successfully", VerificationStatus.REVOKED, new HashMap<>()));
            String transactionId = "tx123";

            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2020\"},\"verifiableCredential\":[{\"type\":[\"VerifiablePresentation\"]}]}]}",
                    null,
                    null,
                    null, null, false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList())).thenReturn(
                    new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);
            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
            assertEquals(1, resultDto.getVcResults().size());
            assertEquals(VerificationStatus.REVOKED, resultDto.getVcResults().getFirst().getVerificationStatus());
        }

        @Test
        void testProcessSubmission_NoProof_Accepted() {
            String vpToken = "{\"type\":\"VerifiablePresentation\",\"verifiableCredential\":[\"vc1\"]}";
            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "state", true, false, Constants.RESPONSE_MODE_DIRECT_POST, null);

            AuthorizationRequestCreateResponse auth = mock(AuthorizationRequestCreateResponse.class);
            when(auth.getAuthorizationDetails()).thenReturn(authDetails);

            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(any())).thenReturn(auth);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(any())).thenReturn(List.of("id"));
            when(vpSubmissionRepository.findAllById(any())).thenReturn(List.of(
                    vpSubmission("st", vpToken, null, "", "",
                            null, false)));

            CredentialVerificationSummary summary = mock(CredentialVerificationSummary.class);
            VerificationResult vResult = mock(VerificationResult.class);
            when(summary.getVerificationResult()).thenReturn(vResult);
            when(vResult.getVerificationStatus()).thenReturn(true);

            when(credentialsVerifier.verifyAndGetCredentialStatus(anyString(), any(), anyList(), anyBoolean(), anyBoolean()))
                    .thenReturn(summary);

            assertDoesNotThrow(() -> verifiablePresentationSubmissionService.getVPResult("tx"));
        }

        @Test
        public void testIsVPTokenNotMatching_AllValidConditions() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";

            List<VCResultWithCredentialStatus> vcResults = List.of(
                    new VCResultWithCredentialStatus("", VerificationStatus.SUCCESS, new HashMap<>())
            );
            VPSubmission vpSubmission = vpSubmission("state123",
                    "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[]}]}",
                    null, null, null, null,
                    false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(presentationVerifier.verifyAndGetCredentialStatus(anyString(), anyList()))
                    .thenReturn(new PresentationResultWithCredentialStatus(VPVerificationStatus.VALID, vcResults));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.SUCCESS, resultDto.getVpResultStatus());
            verify(verifiablePresentationRequestService, times(1)).getLatestAuthorizationRequestFor(transactionId);
        }

        @Test
        public void testProcessJsonVpTokens_SimpleVC() {
            // Prepare a VPSubmission with a simple VC token
            JSONArray types = new JSONArray();
            types.put("VerifiableCredential");
            JSONObject vc = new JSONObject();
            vc.put("type", types);

            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    vc.toString(),
                    null,
                    null,
                    null,
                    null,
                    false
            );

            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));

            // Mock CredentialVerificationSummary and VerificationResult
            io.mosip.vercred.vcverifier.data.CredentialVerificationSummary mockSummary = mock(io.mosip.vercred.vcverifier.data.CredentialVerificationSummary.class);
            VerificationResult mockResult = mock(VerificationResult.class);
            when(mockResult.getVerificationStatus()).thenReturn(true);
            when(mockSummary.getVerificationResult()).thenReturn(mockResult);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(credentialsVerifier.verifyAndGetCredentialStatus(anyString(), eq(io.mosip.vercred.vcverifier.constants.CredentialFormat.LDP_VC), anyList(), anyBoolean(), anyBoolean()))
                    .thenReturn(mockSummary);
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.FAILED, resultDto.getVpResultStatus());
            assertTrue(resultDto.getVcResults().isEmpty());
        }

        @Test
        public void testProcessSdJwtVpTokens_Success() {
            String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"typ\":\"dc+sd-jwt\"}".getBytes());
            // cnf claim is required when require_cryptographic_holder_binding=true (default for unknown query IDs)
            String payload = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"123\",\"cnf\":{\"kid\":\"k1\"}}".getBytes());
            String signature = Base64.getUrlEncoder().withoutPadding().encodeToString("signature".getBytes());
            String kbHeader = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"typ\":\"kb+jwt\"}".getBytes());
            String kbPayload = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"nonce\":\"abc\"}".getBytes());
            String kbSig = Base64.getUrlEncoder().withoutPadding().encodeToString("kbsig".getBytes());
            // SD-JWT with cnf and KB-JWT: header.payload.sig~disclosure~kb-header.kb-payload.kb-sig
            String sdJwtToken = header + "." + payload + "." + signature
                    + "~disclosure~" + kbHeader + "." + kbPayload + "." + kbSig;
            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "{\"age_credential\":[\"" + sdJwtToken + "\"]}",
                    null,
                    null,
                    null,
                    null,
                    false
            );

            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));

            io.mosip.vercred.vcverifier.data.CredentialVerificationSummary mockSummary = mock(io.mosip.vercred.vcverifier.data.CredentialVerificationSummary.class);
            VerificationResult mockResult = mock(VerificationResult.class);
            when(mockResult.getVerificationStatus()).thenReturn(true);
            when(mockSummary.getVerificationResult()).thenReturn(mockResult);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(credentialsVerifier.verifyAndGetCredentialStatus(anyString(), eq(io.mosip.vercred.vcverifier.constants.CredentialFormat.DC_SD_JWT), anyList(), anyBoolean(), anyBoolean()))
                    .thenReturn(mockSummary);
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(authResponse);

            VPTokenResultDto resultDto =
                    (VPTokenResultDto) verifiablePresentationSubmissionService.getVPResult(transactionId);

            assertNotNull(resultDto);
            assertEquals(VPResultStatus.SUCCESS, resultDto.getVpResultStatus());
            assertFalse(resultDto.getVcResults().isEmpty());
        }

        @Test
        void testGetVPResult_throwResponseCodeNotUsed_ifResponseCodeVerificationRequiredIsTrue() {
            VerificationSessionRequestDto request = new VerificationSessionRequestDto();
            request.setResponseCode("code123");
            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto("clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce", "responseUri", true, true, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            VPSubmission vpSubmission = mock(VPSubmission.class);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);
            when(vpSubmission.getError()).thenReturn(null);
            when(vpSubmission.getResponseCode()).thenReturn("code123");
            when(vpSubmission.getResponseCodeExpiryAt()).thenReturn(new Timestamp(Instant.now().plus(10, ChronoUnit.MINUTES).toEpochMilli()));
            when(vpSubmissionRepository.markResponseCodeAsUsed(any())).thenReturn(0);

            ResponseCodeException exception = assertThrows(ResponseCodeException.class, () ->
                    verifiablePresentationSubmissionService.getVPResult(transactionId));
            assertEquals(ErrorCode.RESPONSE_CODE_NOT_USED, exception.getErrorCode());
        }

        @Test
        public void testGetVPResult_ifResponseCodeUsed_AndIfResponseCodeVerificationRequiredIsTrue() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";
            VerificationRequestDto verificationRequestDto = new VerificationRequestDto(true, List.of(), false);
            String vpToken = "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[{\"type\":[\"VerifiableCredential\"],\"credentialSubject\":{\"name\":\"John Doe\"}}]}]}";
            VPSubmission vpSubmission = vpSubmission("state123", vpToken,
                    null,
                    null, null, null, true);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(),null, "nonce",
                    "responseUri", false, true, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);

            PresentationVerificationResultV2 presentationVerificationResult = mock(PresentationVerificationResultV2.class);
            VerificationResult proofVerificationResult = mock(VerificationResult.class);
            when(presentationVerificationResult.getProofVerificationResult()).thenReturn(proofVerificationResult);
            when(proofVerificationResult.getVerificationStatus()).thenReturn(true);
            VerificationResult verificationResult = new VerificationResult(true, "", "");
            VCResultV2 vcResult = new VCResultV2("{\"type" + "\":[\"VerifiableCredential" + "\"], \"credentialSubject\": {\"name\":\"John Doe\"}}", verificationResult);
            List<VCResultV2> vcResults = new ArrayList<>();
            vcResults.add(vcResult);
            when(presentationVerificationResult.getVcResults()).thenReturn(vcResults);
            when(presentationVerifier.verifyV2(anyString())).thenReturn(presentationVerificationResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPResultV2(verificationRequestDto, transactionId);
            List<CredentialResultsDto> credentialResults = result.getCredentialResults();

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, credentialResults.size());
            assertTrue(credentialResults.getFirst().isAllChecksSuccessful());
            assertTrue(credentialResults.getFirst().getExpiryCheck().isValid());
            assertTrue(credentialResults.getFirst().getSchemaAndSignatureCheck().isValid());
            assertTrue(credentialResults.getFirst().getHolderProofCheck().isValid());
        }
    }

    @Nested
    class TestVPSessionResults {
        @Test
        void testGetVPSessionResults_responseCodeRequiredButMissing() {
            VerificationSessionRequestDto request = new VerificationSessionRequestDto();
            request.setResponseCode(null);
            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", true, true, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            assertThrows(VPSubmissionNotFoundException.class, () -> verifiablePresentationSubmissionService.getVPSessionResults(request, transactionId));
        }

        @Test
        void testGetVPSessionResults_submissionNotFound() {
            VerificationSessionRequestDto request = new VerificationSessionRequestDto();
            request.setResponseCode("code123");
            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", true, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(Collections.emptyList());

            assertThrows(VPSubmissionNotFoundException.class, () ->
                    verifiablePresentationSubmissionService.getVPSessionResults(request, transactionId));
        }

        @Test
        public void testGetVPSessionResults_success() {
            List<String> requestIds = List.of("req123");
            String transactionId = "tx123";
            VerificationSessionRequestDto verificationRequestDto = new VerificationSessionRequestDto(true, List.of(), false, "abc");
            String vpToken = "{\"age_credential\":[{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"},\"verifiableCredential\":[{\"type\":[\"VerifiableCredential\"],\"credentialSubject\":{\"name\":\"John Doe\"}}]}]}";
            VPSubmission vpSubmission = vpSubmission("state123", vpToken,
                    null,
                    null, null, null, false);

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);

            PresentationVerificationResultV2 presentationVerificationResult = mock(PresentationVerificationResultV2.class);
            VerificationResult proofVerificationResult = mock(VerificationResult.class);
            when(presentationVerificationResult.getProofVerificationResult()).thenReturn(proofVerificationResult);
            when(proofVerificationResult.getVerificationStatus()).thenReturn(true);
            VerificationResult verificationResult = new VerificationResult(true, "", "");
            VCResultV2 vcResult = new VCResultV2("{\"type" + "\":[\"VerifiableCredential" + "\"], \"credentialSubject\": {\"name\":\"John Doe\"}}", verificationResult);
            List<VCResultV2> vcResults = new ArrayList<>();
            vcResults.add(vcResult);
            when(presentationVerificationResult.getVcResults()).thenReturn(vcResults);
            when(presentationVerifier.verifyV2(anyString())).thenReturn(presentationVerificationResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPSessionResults(verificationRequestDto, transactionId);
            List<CredentialResultsDto> credentialResults = result.getCredentialResults();

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, credentialResults.size());
            assertTrue(credentialResults.getFirst().isAllChecksSuccessful());
            assertTrue(credentialResults.getFirst().getExpiryCheck().isValid());
            assertTrue(credentialResults.getFirst().getSchemaAndSignatureCheck().isValid());
            assertTrue(credentialResults.getFirst().getHolderProofCheck().isValid());
        }

        @Test
        void testGetVPSessionResults_responseCodeMismatch() {
            VerificationSessionRequestDto request = new VerificationSessionRequestDto();
            request.setResponseCode("wrongCode");
            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto("clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", true, true, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            VPSubmission vpSubmission = mock(VPSubmission.class);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);
            when(vpSubmission.getError()).thenReturn(null);
            when(vpSubmission.getResponseCode()).thenReturn("expectedCode");

            ResponseCodeException exception = assertThrows(ResponseCodeException.class, () ->
                    verifiablePresentationSubmissionService.getVPSessionResults(request, transactionId));
            assertEquals(ErrorCode.RESPONSE_CODE_NOT_MATCHING, exception.getErrorCode());
        }

        @Test
        void testGetVPSessionResults_responseCodeExpired() {
            VerificationSessionRequestDto request = new VerificationSessionRequestDto();
            request.setResponseCode("code123");
            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto("clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", true, true, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            VPSubmission vpSubmission = mock(VPSubmission.class);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);
            when(vpSubmission.getError()).thenReturn(null);
            when(vpSubmission.getResponseCode()).thenReturn("code123");
            when(vpSubmission.getResponseCodeExpiryAt()).thenReturn(new Timestamp(Instant.now().minus(10, ChronoUnit.MINUTES).toEpochMilli()));

            ResponseCodeException exception = assertThrows(ResponseCodeException.class, () ->
                    verifiablePresentationSubmissionService.getVPSessionResults(request, transactionId));
            assertEquals(ErrorCode.RESPONSE_CODE_EXPIRED, exception.getErrorCode());
        }

        @Test
        void testGetVPSessionResults_responseCodeAlreadyUsed() {
            VerificationSessionRequestDto request = new VerificationSessionRequestDto();
            request.setResponseCode("code123");
            String transactionId = "tx123";
            List<String> requestIds = List.of("req123");

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto("clientId", DcqlTestFixtures.minimalDcqlDto(), null,"nonce", "responseUri", true, true, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    "state123", transactionId, authDetails, System.currentTimeMillis() + 100000);

            VPSubmission vpSubmission = mock(VPSubmission.class);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authResponse);
            when(vpSubmission.getError()).thenReturn(null);
            when(vpSubmission.getResponseCode()).thenReturn("code123");
            when(vpSubmission.getResponseCodeExpiryAt()).thenReturn(new Timestamp(Instant.now().plus(10, ChronoUnit.MINUTES).toEpochMilli()));
            when(vpSubmissionRepository.markResponseCodeAsUsed(any())).thenReturn(0);

            ResponseCodeException exception = assertThrows(ResponseCodeException.class, () ->
                    verifiablePresentationSubmissionService.getVPSessionResults(request, transactionId));
            assertEquals(ErrorCode.RESPONSE_CODE_USED, exception.getErrorCode());
        }
    }

    @Nested
    class FetchVpSubmissionIfValid {
        @Test
        public void testFetchVpSubmissionIfValid_Success_NoResponseCode() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    null,
                    null,
                    false
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.empty());

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class, String.class, AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);
            VPSubmission result =
                    (VPSubmission) method.invoke(verifiablePresentationSubmissionService, requestIds, null, null, false);

            assertNotNull(result);
            assertEquals(requestId, result.getRequestId());
            verify(vpSubmissionRepository, times(1)).findAllById(requestIds);
            verify(vpSubmissionRepository, never()).save(any());
        }

        @Test
        public void testFetchVpSubmissionIfValid_Success_CrossDevice() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    null,
                    null,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    false
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);
            VPSubmission result =
                    (VPSubmission) method.invoke(verifiablePresentationSubmissionService, requestIds, null, authResponse, false);

            assertNotNull(result);
            assertEquals(requestId, result.getRequestId());
        }

        @Test
        public void testFetchVpSubmissionIfValid_Success_WithResponseCode_SameDevice() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "code123";
            Timestamp expiryAt = Timestamp.from(Instant.now().plus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiryAt,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));
            when(vpSubmissionRepository.markResponseCodeAsUsed(requestId)).thenReturn(1);

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);
            VPSubmission result =
                    (VPSubmission) method.invoke(verifiablePresentationSubmissionService, requestIds, responseCode, authResponse, true);

            assertNotNull(result);
            assertEquals(requestId, result.getRequestId());
        }

        @Test
        public void testFetchVpSubmissionIfValid_ThrowsVPSubmissionNotFoundException_WhenNoSubmissionFound() throws Exception {
            List<String> requestIds = List.of("req123");
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(Collections.emptyList());

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class,
                            () -> method.invoke(verifiablePresentationSubmissionService, requestIds, null, null, true));

            assertInstanceOf(VPSubmissionNotFoundException.class, exception.getCause());
            verify(vpSubmissionRepository, times(1)).findAllById(requestIds);
        }

        @Test
        public void testFetchVpSubmissionIfValid_ThrowsResponseCodeException_WhenResponseCodeValidationRequiredAndSubmissionHasNoResponseCode() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "code123";

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    null,
                    null,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class,
                            () -> method.invoke(verifiablePresentationSubmissionService, requestIds, responseCode, authResponse, true));

            assertInstanceOf(ResponseCodeException.class, exception.getCause());
            ResponseCodeException responseCodeException = (ResponseCodeException) exception.getCause();
            assertEquals(ErrorCode.RESPONSE_CODE_NOT_FOUND, responseCodeException.getErrorCode());
        }

        @Test
        public void testFetchVpSubmissionIfValid_ThrowsResponseCodeException_WhenResponseCodeNotEqual() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "code123";
            String wrongResponseCode = "wrongCode";
            Timestamp expiryAt = Timestamp.from(Instant.now().plus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiryAt,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class,
                            () -> method.invoke(verifiablePresentationSubmissionService, requestIds, wrongResponseCode, authResponse, true));

            assertInstanceOf(ResponseCodeException.class, exception.getCause());
            ResponseCodeException responseCodeException = (ResponseCodeException) exception.getCause();
            assertEquals(ErrorCode.RESPONSE_CODE_NOT_MATCHING, responseCodeException.getErrorCode());
        }

        @Test
        public void testFetchVpSubmissionIfValid_ThrowsResponseCodeException_WhenResponseCodeExpired() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "code123";
            Timestamp expiredAt = Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiredAt,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class,
                            () -> method.invoke(verifiablePresentationSubmissionService, requestIds, responseCode, authResponse, true));

            assertInstanceOf(ResponseCodeException.class, exception.getCause());
            ResponseCodeException responseCodeException = (ResponseCodeException) exception.getCause();
            assertEquals(ErrorCode.RESPONSE_CODE_EXPIRED, responseCodeException.getErrorCode());
        }

        @Test
        public void testFetchVpSubmissionIfValid_ThrowsResponseCodeException_WhenResponseCodeAlreadyUsed() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "code123";
            Timestamp expiryAt = Timestamp.from(Instant.now().plus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiryAt,
                    true  // responseCodeUsed = true
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class,
                            () -> method.invoke(verifiablePresentationSubmissionService, requestIds, responseCode, authResponse, true));

            assertInstanceOf(ResponseCodeException.class, exception.getCause());
            ResponseCodeException responseCodeException = (ResponseCodeException) exception.getCause();
            assertEquals(ErrorCode.RESPONSE_CODE_USED, responseCodeException.getErrorCode());
        }

        @Test
        public void testFetchVpSubmissionIfValid_ThrowsVPSubmissionWalletError_WhenErrorPresent() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String error = "wallet_error";
            String errorDescription = "Error from wallet";

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    error,
                    errorDescription,
                    null,
                    null,
                    false
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.empty());

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class,
                            () -> method.invoke(verifiablePresentationSubmissionService, requestIds, null, null, true));

            assertInstanceOf(VPSubmissionWalletError.class, exception.getCause());
            VPSubmissionWalletError walletError = (VPSubmissionWalletError) exception.getCause();
            assertEquals(error, walletError.getErrorCode());
            assertEquals(errorDescription, walletError.getErrorDescription());
        }

        @Test
        public void testFetchVpSubmissionIfValid_DoesNotValidateExpiry_WhenResponseCodeValidationRequiredIsFalse() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "code123";
            Timestamp expiredAt = Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiredAt,
                    false
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.empty());
            when(vpSubmissionRepository.markResponseCodeAsUsed(requestId)).thenReturn(1);

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);
            VPSubmission result =
                    (VPSubmission) method.invoke(verifiablePresentationSubmissionService, requestIds, responseCode, null, true);

            assertNotNull(result);
            assertEquals(requestId, result.getRequestId());
        }

        @Test
        public void testFetchVpSubmissionIfValid_ValidResponseCode_MarksAsUsed() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "valid-code-123";
            Timestamp expiryAt = Timestamp.from(Instant.now().plus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiryAt,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);

            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));
            when(vpSubmissionRepository.markResponseCodeAsUsed(requestId)).thenReturn(1);

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class
                            , String.class,
                            AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);
            VPSubmission result =
                    (VPSubmission) method.invoke(verifiablePresentationSubmissionService, requestIds, responseCode, authResponse, true);

            assertNotNull(result);
            assertEquals(requestId, result.getRequestId());
            assertEquals(responseCode, result.getResponseCode());
            // Verify with requestId, not responseCode
            verify(vpSubmissionRepository, times(1)).markResponseCodeAsUsed(requestId);
        }

        @Test
        public void testFetchVpSubmissionIfValid_ResponseCodeExpired_ThrowsException() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String responseCode = "expired-code";
            Timestamp expiredAt = Timestamp.from(Instant.now().minus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiredAt,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));

            Method method = VerifiablePresentationSubmissionServiceImpl.class
                    .getDeclaredMethod("fetchVpSubmissionIfValid", List.class, String.class, AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class, () -> method.invoke(verifiablePresentationSubmissionService, requestIds, responseCode, authResponse, true));

            assertInstanceOf(ResponseCodeException.class, exception.getCause());
            ResponseCodeException responseCodeException = (ResponseCodeException) exception.getCause();
            assertEquals(ErrorCode.RESPONSE_CODE_EXPIRED, responseCodeException.getErrorCode());
        }

        @Test
        public void testFetchVpSubmissionIfValid_MismatchedResponseCode_ThrowsException() throws Exception {
            List<String> requestIds = List.of("req123");
            String requestId = "req123";
            String storedResponseCode = "stored-code-123";
            String providedResponseCode = "different-code-456";
            Timestamp expiryAt = Timestamp.from(Instant.now().plus(5, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    requestId,
                    "vpToken",
                    null,
                    null,
                    storedResponseCode,
                    expiryAt,
                    false
            );

            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId",
                    DcqlTestFixtures.minimalDcqlDto(),
                    null,
                    "nonce",
                    "responseUri",
                    false,
                    true
            , Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse = new AuthorizationRequestCreateResponse(
                    requestId,
                    "transactionId",
                    authDetails,
                    System.currentTimeMillis() + 100000
            );

            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(vpSubmission));
            when(authorizationRequestCreateResponseRepository.findById(requestId)).thenReturn(Optional.of(authResponse));

            Method method =
                    VerifiablePresentationSubmissionServiceImpl.class.getDeclaredMethod("fetchVpSubmissionIfValid", List.class, String.class, AuthorizationRequestCreateResponse.class, boolean.class);
            method.setAccessible(true);

            Exception exception =
                    assertThrows(InvocationTargetException.class,
                            () -> method.invoke(verifiablePresentationSubmissionService, requestIds, providedResponseCode, authResponse, true));

            assertInstanceOf(ResponseCodeException.class, exception.getCause());
            ResponseCodeException responseCodeException = (ResponseCodeException) exception.getCause();
            assertEquals(ErrorCode.RESPONSE_CODE_NOT_MATCHING, responseCodeException.getErrorCode());
        }
    }

    @Nested
    class TestResponseCode {
        @Test
        public void testResponseCodeUsed_InitiallyFalse() {
            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "vpToken",
                    null,
                    null,
                    "code123",
                    Timestamp.from(Instant.now().plus(5, ChronoUnit.MINUTES)),
                    false
            );

            assertFalse(vpSubmission.isResponseCodeUsed(), "responseCodeUsed should be false initially");
        }

        @Test
        public void testResponseCodeUsed_CanBeTrue() {
            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "vpToken",
                   null,
                    null,
                    "code123",
                    Timestamp.from(Instant.now().plus(5, ChronoUnit.MINUTES)),
                    true
            );

            assertTrue(vpSubmission.isResponseCodeUsed(), "responseCodeUsed can be set to true");
        }

        @Test
        public void testResponseCode_CanBeNull() {
            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "vpToken",
                    null,
                    null,
                    null,
                    null,
                    false
            );

            assertNull(vpSubmission.getResponseCode(), "responseCode can be null for cross-device flow");
            assertNull(vpSubmission.getResponseCodeExpiryAt(), "responseCodeExpiryAt should be null when responseCode is null");
        }

        @Test
        public void testResponseCode_WithExpiry() {
            String responseCode = "code456";
            Timestamp expiryAt = Timestamp.from(Instant.now().plus(10, ChronoUnit.MINUTES));

            VPSubmission vpSubmission = vpSubmission(
                    "state123",
                    "vpToken",
                    null,
                    null,
                    responseCode,
                    expiryAt,
                    false
            );

            assertEquals(responseCode, vpSubmission.getResponseCode());
            assertEquals(expiryAt, vpSubmission.getResponseCodeExpiryAt());
            assertNotNull(vpSubmission.getResponseCodeExpiryAt());
            assertTrue(vpSubmission.getResponseCodeExpiryAt().toInstant().isAfter(Instant.now()),
                    "Response code expiry should be in the future");
        }
    }

    @Nested
    class TestSingleCredential {
        @Test
        void testverifyAndGetCredentialStatusV2_NonSdJwt() {
            VerificationRequestDto request = new VerificationRequestDto();
            String vcData = "jwt.vc.data";

            VCVerificationResultDto mockResult = new VCVerificationResultDto();
            mockResult.setAllChecksSuccessful(true);
            mockResult.setSchemaAndSignatureCheck(new SchemaAndSignatureCheckDto(true, null));

            when(vcVerificationService.verifyV2(any(VCVerificationRequestDto.class), anyBoolean())).thenReturn(mockResult);

            CredentialResultsDto results = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService,
                    "verifyAndGetCredentialStatusV2",
                    request, vcData, false, false);

            assertNotNull(results);
            assertNull(results.getHolderProofCheck(), "HolderProof should be null for non-SD-JWT");
            assertEquals(vcData, results.getVerifiableCredential());
        }

        @Test
        void testverifyAndGetCredentialStatusV2_SdJwt_Valid() {
            VerificationRequestDto request = new VerificationRequestDto();

            VCVerificationResultDto mockResult = new VCVerificationResultDto();
            mockResult.setSchemaAndSignatureCheck(new SchemaAndSignatureCheckDto(true, null));

            when(vcVerificationService.verifyV2(any(VCVerificationRequestDto.class), anyBoolean())).thenReturn(mockResult);

            CredentialResultsDto results = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService,
                    "verifyAndGetCredentialStatusV2",
                    request, "sd-jwt-content", true, true);

            assertNotNull(results);
            assertTrue(results.getHolderProofCheck().isValid());
            assertNull(results.getHolderProofCheck().getError());
        }

        @Test
        void testverifyAndGetCredentialStatusV2_SdJwt_InvalidWithError() {
            VerificationRequestDto request = new VerificationRequestDto();
            String validEnumName = KBJwtErrorCodes.ERR_INVALID_KB_SIGNATURE.name();

            ErrorDto errorDto = new ErrorDto(validEnumName, "Key binding failed");
            SchemaAndSignatureCheckDto signatureCheck = new SchemaAndSignatureCheckDto(false, errorDto);

            VCVerificationResultDto mockResult = new VCVerificationResultDto();
            mockResult.setSchemaAndSignatureCheck(signatureCheck);

            when(vcVerificationService.verifyV2(any(VCVerificationRequestDto.class), anyBoolean())).thenReturn(mockResult);

            CredentialResultsDto results = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService,
                    "verifyAndGetCredentialStatusV2",
                    request, "sd-jwt-content", true, true);

            assertNotNull(results);
            assertNotNull(results.getHolderProofCheck(), "HolderProofCheck should not be null if the error code matched an enum");
            assertFalse(results.getHolderProofCheck().isValid());
            assertEquals(validEnumName, results.getHolderProofCheck().getError().getErrorCode());
        }
    }

    @Nested
    class ExtractTokens {
        @Test
        public void testExtractTokens_MixedArray() {
            String vcJson = "{\"type\":[\"VerifiableCredential\"]}";
            String base64Token = Base64.getUrlEncoder().encodeToString(vcJson.getBytes());
            String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"typ\":\"dc+sd-jwt\"}".getBytes());
            String payload = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"123\"}".getBytes());
            String signature = Base64.getUrlEncoder().withoutPadding().encodeToString("sig".getBytes());
            String sdJwtToken = header + "." + payload + "." + signature;
            String arrayToken = "[\"" + base64Token + "\",\"" + sdJwtToken + "\"]";
            VPTokenDto vpTokenDto = verifiablePresentationSubmissionService.extractTokens(arrayToken);

            assertEquals(1, vpTokenDto.getJsonVpTokens().size());
            assertEquals(1, vpTokenDto.getSdJwtVpTokens().size());
        }

        @Test
        public void testExtractTokens_InvalidBase64() {
            String arrayToken = "[\"invalid-base64!!!\"]";
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(arrayToken));
        }

        @Test
        public void testExtractTokens_NullVpToken() {
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(null));
        }

        @Test
        public void testExtractTokens_EmptyVpToken() {
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(""));
        }

        @Test
        public void testExtractTokens_MalformedJsonVpToken() {
            String malformedJson = "{invalid json}";
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(malformedJson));
        }

        @Test
        public void testExtractTokens_MalformedArrayVpToken() {
            String malformedArray = "[invalid array format";
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(malformedArray));
        }

        @Test
        public void testExtractTokens_EmptyArrayVpToken() {
            String emptyArray = "[]";
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(emptyArray));
        }

        @Test
        public void testExtractTokens_ArrayWithEmptyStrings() {
            String arrayWithEmptyStrings = "[\"\", \"\"]";
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(arrayWithEmptyStrings));
        }

        @Test
        public void testExtractTokens_InvalidBase64InArray() {
            String arrayToken = "[\"valid-base64-first\", \"invalid!!!base64\"]";
            assertThrows(InvalidVpTokenException.class, () -> verifiablePresentationSubmissionService.extractTokens(arrayToken));
        }
    }

    @Nested
    class ExtractDcqlTokens {

        private static final String H = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"typ\":\"dc+sd-jwt\"}".getBytes());
        private static final String PAYLOAD_NO_CNF = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"123\"}".getBytes());
        private static final String PAYLOAD_WITH_CNF = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"123\",\"cnf\":{\"kid\":\"k1\"}}".getBytes());
        private static final String SIG = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("sig".getBytes());
        private static final String KB_HEADER = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"typ\":\"kb+jwt\"}".getBytes());
        private static final String KB_PAYLOAD = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"cnf\":\"abc\"}".getBytes());
        private static final String KB_SIG = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("kbsig".getBytes());

        /** dc+sd-jwt with cnf claim and KB-JWT appended */
        private static final String SD_JWT_WITH_CNF_AND_KB =
                H + "." + PAYLOAD_WITH_CNF + "." + SIG + "~" + KB_HEADER + "." + KB_PAYLOAD + "." + KB_SIG;

        /** dc+sd-jwt with cnf claim but no KB-JWT (trailing ~) */
        private static final String SD_JWT_WITH_CNF_NO_KB =
                H + "." + PAYLOAD_WITH_CNF + "." + SIG + "~disclosure~";

        /** dc+sd-jwt without cnf claim */
        private static final String SD_JWT_WITHOUT_CNF =
                H + "." + PAYLOAD_NO_CNF + "." + SIG + "~";

        private AuthorizationRequestResponseDto buildAuthRequest(boolean holderBinding) {
            DCQLQueryDto dcql = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(
                            "cred1", "dc+sd-jwt",
                            new CredentialMetaDto(List.of("cred1"), null, null),
                            holderBinding, false, null, null)),
                    null);
            return new AuthorizationRequestResponseDto("clientId", dcql, null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
        }

        @Test
        void shouldThrow_whenSdJwtMissingCnf_andHolderBindingRequired() {
            String vpToken = "{\"cred1\":[\"" + SD_JWT_WITHOUT_CNF + "\"]}";
            AuthorizationRequestResponseDto authRequest = buildAuthRequest(true);

            InvalidVpTokenException ex = assertThrows(InvalidVpTokenException.class,
                    () -> verifiablePresentationSubmissionService.extractDcqlTokens(vpToken, authRequest));
            assertTrue(ex.getMessage().contains("missing cnf claim"));
        }

        @Test
        void shouldThrow_whenSdJwtHasCnf_butMissingKbJwt_andHolderBindingRequired() {
            String vpToken = "{\"cred1\":[\"" + SD_JWT_WITH_CNF_NO_KB + "\"]}";
            AuthorizationRequestResponseDto authRequest = buildAuthRequest(true);

            InvalidVpTokenException ex = assertThrows(InvalidVpTokenException.class,
                    () -> verifiablePresentationSubmissionService.extractDcqlTokens(vpToken, authRequest));
            assertTrue(ex.getMessage().contains("missing required Key Binding JWT"));
        }

        @Test
        void shouldSucceed_whenSdJwtHasCnfAndKbJwt_andHolderBindingRequired() throws InvalidVpTokenException {
            String vpToken = "{\"cred1\":[\"" + SD_JWT_WITH_CNF_AND_KB + "\"]}";
            AuthorizationRequestResponseDto authRequest = buildAuthRequest(true);

            DcqlTokensDto result = verifiablePresentationSubmissionService.extractDcqlTokens(vpToken, authRequest);
            assertNotNull(result);
            assertTrue(result.getSdJwtTokens().containsKey("cred1"));
            assertEquals(1, result.getSdJwtTokens().get("cred1").size());
        }

        @Test
        void shouldSucceed_whenSdJwtMissingCnf_andHolderBindingNotRequired() throws InvalidVpTokenException {
            String vpToken = "{\"cred1\":[\"" + SD_JWT_WITHOUT_CNF + "\"]}";
            AuthorizationRequestResponseDto authRequest = buildAuthRequest(false);

            DcqlTokensDto result = verifiablePresentationSubmissionService.extractDcqlTokens(vpToken, authRequest);
            assertNotNull(result);
            assertTrue(result.getSdJwtTokens().containsKey("cred1"));
            assertEquals(1, result.getSdJwtTokens().get("cred1").size());
        }
    }

    @Nested
    class TestProcessSubmissionV2 {

        // VP token with proof (signed) containing a valid VC
        private static final String SIGNED_LDP_VP_TOKEN =
                "{\"type\":[\"VerifiablePresentation\"],\"proof\":{\"type\":\"Ed25519Signature2018\"}," +
                "\"verifiableCredential\":[{\"type\":[\"VerifiableCredential\"],\"credentialSubject\":{\"name\":\"Alice\"}}]}";

        // PE-based authRequest (presentationDefinition non-null, dcqlQuery null)
        private AuthorizationRequestCreateResponse peAuthResponse(String transactionId, boolean acceptWithoutProof) {
            io.inji.verify.dto.presentation.VPDefinitionResponseDto pd =
                    new io.inji.verify.dto.presentation.VPDefinitionResponseDto("pd1", List.of(), null, null, null, null);
            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", null, pd, "nonce", "responseUri", acceptWithoutProof, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            return new AuthorizationRequestCreateResponse("state1", transactionId, authDetails,
                    System.currentTimeMillis() + 100000);
        }

        // DCQL-based authRequest (defaulting CHB=true for unknown queryIds)
        private AuthorizationRequestCreateResponse dcqlAuthResponse(String transactionId) {
            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            return new AuthorizationRequestCreateResponse("state1", transactionId, authDetails,
                    System.currentTimeMillis() + 100000);
        }

        // DCQL-based authRequest with age_credential query having require_cryptographic_holder_binding=false
        private AuthorizationRequestCreateResponse dcqlAuthResponseNoCHB(String transactionId) {
            io.inji.verify.dto.dcql.DCQLQueryDto dcql = new io.inji.verify.dto.dcql.DCQLQueryDto(
                    List.of(new io.inji.verify.dto.dcql.CredentialQueryDto(
                            "age_credential", "ldp_vc",
                            new io.inji.verify.dto.dcql.CredentialMetaDto(null, List.of(List.of("VerifiableCredential")), null),
                            false, false, null, null)),
                    null);
            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    "clientId", dcql, null, "nonce", "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            return new AuthorizationRequestCreateResponse("state1", transactionId, authDetails,
                    System.currentTimeMillis() + 100000);
        }

        // Mock VPSubmission with a non-empty descriptor map so token matching passes
        private VPSubmission signedVpSubmission(String vpToken) {
            VPSubmission sub = mock(VPSubmission.class);
            when(sub.getVpToken()).thenReturn("[" + vpToken + "]");
            when(sub.getPresentationSubmission()).thenReturn(
                    new io.inji.verify.dto.submission.PresentationSubmissionDto(
                            "ps1", "pd1",
                            List.of(new io.inji.verify.dto.submission.DescriptorMapDto("desc1", "ldp_vp", "$.verifiableCredential[0]", null))));
            when(sub.getError()).thenReturn(null);
            when(sub.getResponseCode()).thenReturn(null);
            return sub;
        }

        @Test
        void testProcessSubmissionV2_PE_SignedVP_SkipStatusChecks_Success() {
            String transactionId = "tx1";
            List<String> requestIds = List.of("req1");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            VPSubmission sub = signedVpSubmission(SIGNED_LDP_VP_TOKEN);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(peAuthResponse(transactionId, false));

            PresentationVerificationResultV2 pvResult = mock(PresentationVerificationResultV2.class);
            VerificationResult proofResult = new VerificationResult(true, "", "");
            VerificationResult vcResult = new VerificationResult(true, "", "");
            VCResultV2 vcRes = new VCResultV2("{\"type\":[\"VerifiableCredential\"],\"credentialSubject\":{\"name\":\"Alice\"}}", vcResult);
            when(pvResult.getProofVerificationResult()).thenReturn(proofResult);
            when(pvResult.getVcResults()).thenReturn(List.of(vcRes));
            when(presentationVerifier.verifyV2(anyString())).thenReturn(pvResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPResultV2(request, transactionId);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
            assertTrue(result.getCredentialResults().getFirst().getHolderProofCheck().isValid());
        }

        @Test
        void testProcessSubmissionV2_PE_SignedVP_WithStatusChecks_Success() {
            String transactionId = "tx2";
            List<String> requestIds = List.of("req2");
            VerificationRequestDto request = new VerificationRequestDto(false, List.of("revocation"), false);

            VPSubmission sub = signedVpSubmission(SIGNED_LDP_VP_TOKEN);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(peAuthResponse(transactionId, false));

            PresentationResultWithCredentialStatusV2 pvResult = mock(PresentationResultWithCredentialStatusV2.class);
            VerificationResult proofResult = new VerificationResult(true, "", "");
            VerificationResult vcVResult = new VerificationResult(true, "", "");
            VCResultWithCredentialStatusV2 vcRes = new VCResultWithCredentialStatusV2(
                    "{\"type\":[\"VerifiableCredential\"]}", vcVResult, Map.of());
            when(pvResult.getProofVerificationResult()).thenReturn(proofResult);
            when(pvResult.getVcResults()).thenReturn(List.of(vcRes));
            when(presentationVerifier.verifyAndGetCredentialStatusV2(anyString(), anyList())).thenReturn(pvResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPResultV2(request, transactionId);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
            assertTrue(result.getCredentialResults().getFirst().getHolderProofCheck().isValid());
        }

        @Test
        void testProcessSubmissionV2_PE_UnsignedVP_AcceptedWithCredentials_Success() {
            String transactionId = "tx3";
            List<String> requestIds = List.of("req3");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            String unsignedVp = "{\"type\":[\"VerifiablePresentation\"],\"verifiableCredential\":[{\"type\":[\"VerifiableCredential\"]}]}";
            VPSubmission sub = signedVpSubmission(unsignedVp);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(peAuthResponse(transactionId, true)); // acceptVPWithoutHolderProof=true

            VCVerificationResultDto mockVcResult = new VCVerificationResultDto();
            mockVcResult.setAllChecksSuccessful(true);
            mockVcResult.setSchemaAndSignatureCheck(new SchemaAndSignatureCheckDto(true, null));
            when(vcVerificationService.verifyV2(any(), anyBoolean())).thenReturn(mockVcResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPResultV2(request, transactionId);

            assertTrue(result.isAllChecksSuccessful());
            assertFalse(result.getCredentialResults().isEmpty());
        }

        @Test
        void testProcessSubmissionV2_PE_UnsignedVP_NotAccepted_ThrowsVPWithoutProofException() {
            String transactionId = "tx4";
            List<String> requestIds = List.of("req4");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            String unsignedVp = "{\"type\":[\"VerifiablePresentation\"],\"verifiableCredential\":[]}";
            VPSubmission sub = signedVpSubmission(unsignedVp);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(peAuthResponse(transactionId, false)); // acceptVPWithoutHolderProof=false

            assertThrows(VPWithoutProofException.class, () ->
                    verifiablePresentationSubmissionService.getVPResultV2(request, transactionId));
        }

        @Test
        void testProcessSubmissionV2_PE_TokenNotMatching_ThrowsTokenMatchingFailedException() {
            String transactionId = "tx5";
            List<String> requestIds = List.of("req5");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            // No presentationSubmission → descriptorMap null → token mismatch
            VPSubmission sub = vpSubmission("state1", "[" + SIGNED_LDP_VP_TOKEN + "]",
                    null, null, null, null, false);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(peAuthResponse(transactionId, false));

            assertThrows(TokenMatchingFailedException.class, () ->
                    verifiablePresentationSubmissionService.getVPResultV2(request, transactionId));
        }

        @Test
        void testProcessSubmissionV2_DCQL_LDPVPSkipStatusChecks_Success() {
            String transactionId = "tx6";
            List<String> requestIds = List.of("req6");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            String vpToken = "{\"age_credential\":[" + SIGNED_LDP_VP_TOKEN + "]}";
            VPSubmission sub = vpSubmission("state1", vpToken, null, null, null, null, false);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(dcqlAuthResponse(transactionId));

            PresentationVerificationResultV2 pvResult = mock(PresentationVerificationResultV2.class);
            VerificationResult proofResult = new VerificationResult(true, "", "");
            VCResultV2 vcRes = new VCResultV2("{\"type\":[\"VerifiableCredential\"]}", new VerificationResult(true, "", ""));
            when(pvResult.getProofVerificationResult()).thenReturn(proofResult);
            when(pvResult.getVcResults()).thenReturn(List.of(vcRes));
            when(presentationVerifier.verifyV2(anyString())).thenReturn(pvResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPResultV2(request, transactionId);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
        }

        @Test
        void testProcessSubmissionV2_DCQL_LDPVPWithStatusChecks_Success() {
            String transactionId = "tx7";
            List<String> requestIds = List.of("req7");
            VerificationRequestDto request = new VerificationRequestDto(false, List.of("revocation"), false);

            String vpToken = "{\"age_credential\":[" + SIGNED_LDP_VP_TOKEN + "]}";
            VPSubmission sub = vpSubmission("state1", vpToken, null, null, null, null, false);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(dcqlAuthResponse(transactionId));

            PresentationResultWithCredentialStatusV2 pvResult = mock(PresentationResultWithCredentialStatusV2.class);
            VerificationResult proofResult = new VerificationResult(true, "", "");
            VCResultWithCredentialStatusV2 vcRes = new VCResultWithCredentialStatusV2(
                    "{\"type\":[\"VerifiableCredential\"]}", new VerificationResult(true, "", ""), Map.of());
            when(pvResult.getProofVerificationResult()).thenReturn(proofResult);
            when(pvResult.getVcResults()).thenReturn(List.of(vcRes));
            when(presentationVerifier.verifyAndGetCredentialStatusV2(anyString(), anyList())).thenReturn(pvResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPResultV2(request, transactionId);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
        }

        @Test
        void testProcessSubmissionV2_DCQL_LDPVCTokens_Success() {
            String transactionId = "tx8";
            List<String> requestIds = List.of("req8");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            // LDP VC token (no proof, not an SD-JWT) wrapped in DCQL map
            // require_cryptographic_holder_binding=false so the VC (not VP) format is accepted
            String vpToken = "{\"age_credential\":[{\"type\":[\"VerifiableCredential\"],\"credentialSubject\":{\"name\":\"Bob\"}}]}";
            VPSubmission sub = vpSubmission("state1", vpToken, null, null, null, null, false);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(dcqlAuthResponseNoCHB(transactionId));

            VCVerificationResultDto mockVcResult = new VCVerificationResultDto();
            mockVcResult.setAllChecksSuccessful(true);
            mockVcResult.setSchemaAndSignatureCheck(new SchemaAndSignatureCheckDto(true, null));
            when(vcVerificationService.verifyV2(any(), anyBoolean())).thenReturn(mockVcResult);

            VPVerificationResultDto result = verifiablePresentationSubmissionService.getVPResultV2(request, transactionId);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
        }

        @Test
        void testProcessSubmissionV2_GenericException_ThrowsVPVerificationException() {
            String transactionId = "tx9";
            List<String> requestIds = List.of("req9");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            String vpToken = "{\"age_credential\":[" + SIGNED_LDP_VP_TOKEN + "]}";
            VPSubmission sub = vpSubmission("state1", vpToken, null, null, null, null, false);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(dcqlAuthResponse(transactionId));
            when(presentationVerifier.verifyV2(anyString())).thenThrow(new RuntimeException("unexpected"));

            assertThrows(VPVerificationException.class, () ->
                    verifiablePresentationSubmissionService.getVPResultV2(request, transactionId));
        }

        @Test
        void testGetVPResultV2_SubmissionNotFound_ThrowsVPSubmissionNotFoundException() {
            String transactionId = "tx10";
            List<String> requestIds = List.of("req10");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(Collections.emptyList());
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(dcqlAuthResponse(transactionId));

            assertThrows(VPSubmissionNotFoundException.class, () ->
                    verifiablePresentationSubmissionService.getVPResultV2(request, transactionId));
        }

        @Test
        void testGetVPResultV2_WalletError_ThrowsVPSubmissionWalletError() {
            String transactionId = "tx11";
            List<String> requestIds = List.of("req11");
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), false);

            VPSubmission sub = mock(VPSubmission.class);
            when(sub.getError()).thenReturn("wallet_error");
            when(sub.getResponseCode()).thenReturn(null);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(requestIds);
            when(vpSubmissionRepository.findAllById(requestIds)).thenReturn(List.of(sub));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId))
                    .thenReturn(dcqlAuthResponse(transactionId));

            assertThrows(VPSubmissionWalletError.class, () ->
                    verifiablePresentationSubmissionService.getVPResultV2(request, transactionId));
        }
    }

    @Nested
    class TestPrivateHelpers {

        @Test
        void testIsAuthRequestWithPresentationExchange_NullAuthRequest() {
            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isAuthRequestWithPresentationExchange",
                    (AuthorizationRequestCreateResponse) null);
            assertFalse(result);
        }

        @Test
        void testIsAuthRequestWithPresentationExchange_NullAuthDetails() {
            AuthorizationRequestCreateResponse auth = mock(AuthorizationRequestCreateResponse.class);
            when(auth.getAuthorizationDetails()).thenReturn(null);
            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isAuthRequestWithPresentationExchange", auth);
            assertFalse(result);
        }

        @Test
        void testIsAuthRequestWithPresentationExchange_WithPresentationDefinition() {
            io.inji.verify.dto.presentation.VPDefinitionResponseDto pd =
                    new io.inji.verify.dto.presentation.VPDefinitionResponseDto("pd-id", List.of(), null, null, null, null);
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    "clientId", null, pd, "nonce", "uri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse auth = mock(AuthorizationRequestCreateResponse.class);
            when(auth.getAuthorizationDetails()).thenReturn(details);

            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isAuthRequestWithPresentationExchange", auth);
            assertTrue(result);
        }

        @Test
        void testIsAuthRequestWithPresentationExchange_WithDcqlQuery() {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    "clientId", DcqlTestFixtures.minimalDcqlDto(), null, "nonce", "uri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse auth = mock(AuthorizationRequestCreateResponse.class);
            when(auth.getAuthorizationDetails()).thenReturn(details);

            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isAuthRequestWithPresentationExchange", auth);
            assertFalse(result);
        }

        @Test
        void testIsAcceptVPWithoutHolderProof_True() {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    "clientId", null, null, "nonce", "uri", true, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse auth = mock(AuthorizationRequestCreateResponse.class);
            when(auth.getAuthorizationDetails()).thenReturn(details);

            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isAcceptVPWithoutHolderProof", auth);
            assertTrue(result);
        }

        @Test
        void testIsAcceptVPWithoutHolderProof_False() {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    "clientId", null, null, "nonce", "uri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse auth = mock(AuthorizationRequestCreateResponse.class);
            when(auth.getAuthorizationDetails()).thenReturn(details);

            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isAcceptVPWithoutHolderProof", auth);
            assertFalse(result);
        }

        @Test
        void testIsAcceptVPWithoutHolderProof_NullAuthDetails() {
            AuthorizationRequestCreateResponse auth = mock(AuthorizationRequestCreateResponse.class);
            when(auth.getAuthorizationDetails()).thenReturn(null);

            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isAcceptVPWithoutHolderProof", auth);
            assertFalse(result);
        }

        @Test
        void testPopulateHolderProofDto_Valid() {
            VerificationResult vr = new VerificationResult(true, "", "");
            io.inji.verify.dto.result.HolderProofCheckDto result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "populateHolderProofDto", vr);
            assertNotNull(result);
            assertTrue(result.isValid());
            assertNull(result.getError());
        }

        @Test
        void testPopulateHolderProofDto_Invalid() {
            // Kotlin VerificationResult constructor order: (status, verificationMessage, verificationErrorCode)
            VerificationResult vr = new VerificationResult(false, "some error", "ERR_CODE");
            io.inji.verify.dto.result.HolderProofCheckDto result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "populateHolderProofDto", vr);
            assertNotNull(result);
            assertFalse(result.isValid());
            assertNotNull(result.getError());
            assertEquals("ERR_CODE", result.getError().getErrorCode());
        }

        @Test
        void testGetListOfVerifiableCredentials_JSONArray() {
            JSONArray arr = new JSONArray();
            arr.put(new JSONObject("{\"type\":\"vc1\"}"));
            arr.put("sd-jwt-string");
            List<Object> result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "getListOfVerifiableCredentials", arr);
            assertEquals(2, result.size());
        }

        @Test
        void testGetListOfVerifiableCredentials_EmptyJSONArray_ThrowsInvalidVpTokenException() {
            assertThrows(InvalidVpTokenException.class, () ->
                    ReflectionTestUtils.invokeMethod(verifiablePresentationSubmissionService,
                            "getListOfVerifiableCredentials", new JSONArray()));
        }

        @Test
        void testGetListOfVerifiableCredentials_JSONObject() {
            JSONObject obj = new JSONObject("{\"type\":\"vc\"}");
            List<Object> result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "getListOfVerifiableCredentials", obj);
            assertEquals(1, result.size());
        }

        @Test
        void testGetListOfVerifiableCredentials_String() {
            List<Object> result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "getListOfVerifiableCredentials", "some-sd-jwt");
            assertEquals(1, result.size());
        }

        @Test
        void testGetListOfVerifiableCredentials_NullOrOtherType_ThrowsInvalidVpTokenException() {
            assertThrows(InvalidVpTokenException.class, () ->
                    ReflectionTestUtils.invokeMethod(verifiablePresentationSubmissionService,
                            "getListOfVerifiableCredentials", 42));
        }

        @Test
        void testIsValidVerifiablePresentation_True() {
            JSONObject vp = new JSONObject("{\"type\":[\"VerifiablePresentation\"]}");
            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isValidVerifiablePresentation", vp);
            assertTrue(result);
        }

        @Test
        void testIsValidVerifiablePresentation_False_WrongType() {
            JSONObject vp = new JSONObject("{\"type\":[\"SomethingElse\"]}");
            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isValidVerifiablePresentation", vp);
            assertFalse(result);
        }

        @Test
        void testIsVerifiablePresentationSigned_WithProof() {
            JSONObject vp = new JSONObject("{\"proof\":{\"type\":\"Ed25519Signature2018\"}}");
            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isVerifiablePresentationSigned", vp);
            assertTrue(result);
        }

        @Test
        void testIsVerifiablePresentationSigned_WithoutProof() {
            JSONObject vp = new JSONObject("{\"type\":[\"VerifiablePresentation\"]}");
            boolean result = ReflectionTestUtils.invokeMethod(
                    verifiablePresentationSubmissionService, "isVerifiablePresentationSigned", vp);
            assertFalse(result);
        }
    }

    @Nested
    class ProcessSdJwtAudienceAndNonce {

        private static final String EXPECTED_NONCE = "test-nonce-value";
        private static final String EXPECTED_CLIENT_ID = "https://verifier.example.com";
        private static final String ORIGIN_AUD = "origin:https://verify.example.com";

        private static String b64(String json) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes());
        }

        private static final String CRED_HEADER = b64("{\"typ\":\"dc+sd-jwt\"}");
        private static final String CRED_PAYLOAD = b64("{\"sub\":\"123\",\"cnf\":{\"kid\":\"k1\"}}");
        private static final String CRED_SIG = b64("sig");
        private static final String KB_HEADER = b64("{\"typ\":\"kb+jwt\"}");
        private static final String KB_SIG = b64("kbsig");
        private static final long NOW_SEC = System.currentTimeMillis() / 1000;

        private static final String SD_JWT_VALID_KB =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"" + EXPECTED_CLIENT_ID + "\",\"iat\":" + NOW_SEC + "}") + "." + KB_SIG;

        private static final String SD_JWT_WRONG_NONCE =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                + KB_HEADER + "." + b64("{\"nonce\":\"wrong-nonce\",\"aud\":\"" + EXPECTED_CLIENT_ID + "\",\"iat\":" + NOW_SEC + "}") + "." + KB_SIG;

        private static final String SD_JWT_WRONG_AUD =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"https://wrong.example.com\",\"iat\":" + NOW_SEC + "}") + "." + KB_SIG;

        /** SD-JWT without a KB-JWT (trailing ~ only — KB-JWT payload will be undecodable). */
        private static final String SD_JWT_NO_KB =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~";

        /** Builds an auth request with require_cryptographic_holder_binding=true for "cred1". */
        private AuthorizationRequestResponseDto buildAuthRequest() {
            DCQLQueryDto dcql = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(
                            "cred1", "dc+sd-jwt",
                            new CredentialMetaDto(List.of("cred1"), null, null),
                            true, false, null, null)),
                    null);
            return new AuthorizationRequestResponseDto(EXPECTED_CLIENT_ID, dcql, null, EXPECTED_NONCE, "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
        }

        private Map<String, List<String>> tokens(String sdJwt) {
            Map<String, List<String>> map = new HashMap<>();
            map.put("cred1", List.of(sdJwt));
            return map;
        }

        @Test
        void clientId_passes_whenKbJwtAudMatches() {
            assertNull(verifiablePresentationSubmissionService
                    .processSdJwtClientId(buildAuthRequest(), tokens(SD_JWT_VALID_KB)));
        }

        @Test
        void clientId_passes_whenSdJwtTokensMapIsEmpty() {
            assertNull(verifiablePresentationSubmissionService
                    .processSdJwtClientId(buildAuthRequest(), new HashMap<>()));
        }

        @Test
        void clientId_fails_whenKbJwtAudMismatch() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtClientId(buildAuthRequest(), tokens(SD_JWT_WRONG_AUD));
            assertEquals(ErrorCode.CLIENT_ID_VALIDATION_FAILED, result);
        }

        @Test
        void clientId_fails_whenKbJwtIsAbsent() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtClientId(buildAuthRequest(), tokens(SD_JWT_NO_KB));
            assertEquals(ErrorCode.CLIENT_ID_VALIDATION_FAILED, result);
        }

        @Test
        void nonce_fails_whenKbJwtNonceMismatch() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .validateSdJwtNonce(buildAuthRequest(), tokens(SD_JWT_WRONG_NONCE));
            assertEquals(ErrorCode.NONCE_VALIDATION_FAILED, result);
        }

        @Test
        void clientId_skips_whenHolderBindingNotRequired() {
            DCQLQueryDto dcql = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(
                            "cred1", "dc+sd-jwt",
                            new CredentialMetaDto(List.of("cred1"), null, null),
                            false, false, null, null)),
                    null);
            AuthorizationRequestResponseDto authRequest = new AuthorizationRequestResponseDto(
                    EXPECTED_CLIENT_ID, dcql, null, EXPECTED_NONCE, "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);

            assertNull(verifiablePresentationSubmissionService
                    .processSdJwtClientId(authRequest, tokens(SD_JWT_WRONG_AUD)));
            assertNull(verifiablePresentationSubmissionService
                    .validateSdJwtNonce(authRequest, tokens(SD_JWT_WRONG_NONCE)));
        }

        @Test
        void origin_passes_whenKbJwtAudMatchesOrigin() {
            String sdJwt = CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                    + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"" + ORIGIN_AUD + "\",\"iat\":" + NOW_SEC + "}") + "." + KB_SIG;
            String sdJwtLegacySlash = CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                    + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"origin:https://verify.example.com/\",\"iat\":" + NOW_SEC + "}") + "." + KB_SIG;

            assertNull(verifiablePresentationSubmissionService
                    .processSdJwtOrigin(buildAuthRequest(), tokens(sdJwt), ORIGIN_AUD));
            assertNull(verifiablePresentationSubmissionService
                    .processSdJwtOrigin(buildAuthRequest(), tokens(sdJwtLegacySlash), ORIGIN_AUD));
        }

        @Test
        void origin_fails_whenKbJwtAudIsClientId() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtOrigin(buildAuthRequest(), tokens(SD_JWT_VALID_KB), ORIGIN_AUD);
            assertEquals(ErrorCode.ORIGIN_AUDIENCE_VALIDATION_FAILED, result);
        }

        @Test
        void origin_passes_whenDidClientIdAndKbJwtAudIsOrigin() {
            String didClientId = Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verify.example.com";
            DCQLQueryDto dcql = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(
                            "cred1", "dc+sd-jwt",
                            new CredentialMetaDto(List.of("cred1"), null, null),
                            true, false, null, null)),
                    null);
            AuthorizationRequestResponseDto authRequest = new AuthorizationRequestResponseDto(
                    didClientId, dcql, null, EXPECTED_NONCE, "responseUri", false, false,
                    Constants.RESPONSE_MODE_DC_API, List.of("https://verify.example.com"));
            String sdJwt = CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                    + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"" + ORIGIN_AUD + "\",\"iat\":" + NOW_SEC + "}") + "." + KB_SIG;

            assertNull(verifiablePresentationSubmissionService
                    .processSdJwtOrigin(authRequest, tokens(sdJwt), ORIGIN_AUD));
        }
    }

    @Nested
    class ProcessLdpVpAudienceAndNonce {

        private static final String EXPECTED_NONCE = "test-nonce-value";
        private static final String EXPECTED_CLIENT_ID = "https://verifier.example.com";
        private static final String ORIGIN_AUD = "origin:https://verify.example.com";

        private AuthorizationRequestResponseDto buildAuthRequest() {
            DCQLQueryDto dcql = new DCQLQueryDto(
                    List.of(new CredentialQueryDto("cred1", "ldp_vc", new CredentialMetaDto(null, null, null), true, false, null, null)),
                    null);
            return new AuthorizationRequestResponseDto(
                    EXPECTED_CLIENT_ID, dcql, null, EXPECTED_NONCE, "responseUri", false, false,
                    Constants.RESPONSE_MODE_DIRECT_POST, null);
        }

        private Map<String, List<JSONObject>> tokens(String domain, String challenge) {
            JSONObject vp = new JSONObject();
            vp.put("type", List.of("VerifiablePresentation"));
            JSONObject proof = new JSONObject();
            proof.put("domain", domain);
            proof.put("challenge", challenge);
            vp.put("proof", proof);
            return Map.of("cred1", List.of(vp));
        }

        @Test
        void clientId_passes() {
            assertNull(verifiablePresentationSubmissionService.processLdpVpClientId(
                    buildAuthRequest(), tokens(EXPECTED_CLIENT_ID, EXPECTED_NONCE)));
        }

        @Test
        void origin_passes_whenProofDomainMatchesOrigin() {
            assertNull(verifiablePresentationSubmissionService.processLdpVpOrigin(
                    tokens(ORIGIN_AUD, EXPECTED_NONCE), ORIGIN_AUD));
            assertNull(verifiablePresentationSubmissionService.processLdpVpOrigin(
                    tokens("origin:https://verify.example.com/", EXPECTED_NONCE), ORIGIN_AUD));
        }

        @Test
        void origin_fails_whenProofDomainIsAttackerOrigin() {
            ErrorCode result = verifiablePresentationSubmissionService.processLdpVpOrigin(
                    tokens("https://attacker.example.com", EXPECTED_NONCE), ORIGIN_AUD);
            assertEquals(ErrorCode.ORIGIN_AUDIENCE_VALIDATION_FAILED, result);
        }

        @Test
        void origin_fails_whenProofDomainIsClientId() {
            ErrorCode result = verifiablePresentationSubmissionService.processLdpVpOrigin(
                    tokens(EXPECTED_CLIENT_ID, EXPECTED_NONCE), ORIGIN_AUD);
            assertEquals(ErrorCode.ORIGIN_AUDIENCE_VALIDATION_FAILED, result);
        }

        @Test
        void nonce_fails_whenChallengeMismatch() {
            ErrorCode result = verifiablePresentationSubmissionService.validateLdpNonce(
                    buildAuthRequest(), tokens(EXPECTED_CLIENT_ID, "wrong-nonce"));
            assertEquals(ErrorCode.NONCE_VALIDATION_FAILED, result);
        }

        @Test
        void origin_passes_whenDidClientIdAndProofDomainIsOrigin() {
            assertNull(verifiablePresentationSubmissionService.processLdpVpOrigin(
                    tokens(ORIGIN_AUD, EXPECTED_NONCE), ORIGIN_AUD));
        }
    }

    @Nested
    class ProcessSdJwtKbJwtIat {

        @BeforeEach
        void setMaxAge() {
            ReflectionTestUtils.setField(verifiablePresentationSubmissionService, "kbJwtMaxAgeSeconds", 600L);
        }

        private static final String EXPECTED_NONCE = "test-nonce-value";
        private static final String EXPECTED_CLIENT_ID = "https://verifier.example.com";

        private static String b64(String json) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes());
        }

        private static final String CRED_HEADER = b64("{\"typ\":\"dc+sd-jwt\"}");
        private static final String CRED_PAYLOAD = b64("{\"sub\":\"123\",\"cnf\":{\"kid\":\"k1\"}}");
        private static final String CRED_SIG = b64("sig");
        private static final String KB_HEADER = b64("{\"typ\":\"kb+jwt\"}");
        private static final String KB_SIG = b64("kbsig");
        private static final long NOW_SEC = System.currentTimeMillis() / 1000;

        private static final String SD_JWT_VALID_IAT =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"" + EXPECTED_CLIENT_ID + "\",\"iat\":" + NOW_SEC + "}") + "." + KB_SIG;

        private static final String SD_JWT_IAT_MISSING =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"" + EXPECTED_CLIENT_ID + "\"}") + "." + KB_SIG;

        private static final String SD_JWT_IAT_IN_FUTURE =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"" + EXPECTED_CLIENT_ID + "\",\"iat\":" + (NOW_SEC + 120) + "}") + "." + KB_SIG;

        // iat = 1 year in the past (exceeds 600 s / 10 min default max-age)
        private static final String SD_JWT_IAT_TOO_OLD =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~"
                + KB_HEADER + "." + b64("{\"nonce\":\"" + EXPECTED_NONCE + "\",\"aud\":\"" + EXPECTED_CLIENT_ID + "\",\"iat\":" + (NOW_SEC - 31536000) + "}") + "." + KB_SIG;

        private static final String SD_JWT_NO_KB =
                CRED_HEADER + "." + CRED_PAYLOAD + "." + CRED_SIG + "~";

        private AuthorizationRequestResponseDto buildAuthRequest() {
            DCQLQueryDto dcql = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(
                            "cred1", "dc+sd-jwt",
                            new CredentialMetaDto(List.of("cred1"), null, null),
                            true, false, null, null)),
                    null);
            return new AuthorizationRequestResponseDto(EXPECTED_CLIENT_ID, dcql, null, EXPECTED_NONCE, "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);
        }

        private Map<String, List<String>> tokens(String sdJwt) {
            Map<String, List<String>> map = new HashMap<>();
            map.put("cred1", List.of(sdJwt));
            return map;
        }

        @Test
        void shouldReturnNull_whenKbJwtIatIsValid() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtKbJwtIat(buildAuthRequest(), tokens(SD_JWT_VALID_IAT));
            assertNull(result);
        }

        @Test
        void shouldReturnNull_whenSdJwtTokensMapIsEmpty() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtKbJwtIat(buildAuthRequest(), new HashMap<>());
            assertNull(result);
        }

        @Test
        void shouldReturnIatMissingOrInvalid_whenKbJwtIatAbsent() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtKbJwtIat(buildAuthRequest(), tokens(SD_JWT_IAT_MISSING));
            assertEquals(ErrorCode.KB_JWT_IAT_MISSING_OR_INVALID, result);
        }

        @Test
        void shouldReturnIatMissingOrInvalid_whenKbJwtAbsent() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtKbJwtIat(buildAuthRequest(), tokens(SD_JWT_NO_KB));
            assertEquals(ErrorCode.KB_JWT_IAT_MISSING_OR_INVALID, result);
        }

        @Test
        void shouldReturnIatInFuture_whenKbJwtIatIsInFuture() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtKbJwtIat(buildAuthRequest(), tokens(SD_JWT_IAT_IN_FUTURE));
            assertEquals(ErrorCode.KB_JWT_IAT_IN_FUTURE, result);
        }

        @Test
        void shouldReturnIatTooOld_whenKbJwtIatExceedsMaxAge() {
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtKbJwtIat(buildAuthRequest(), tokens(SD_JWT_IAT_TOO_OLD));
            assertEquals(ErrorCode.KB_JWT_IAT_TOO_OLD, result);
        }

        @Test
        void shouldReturnNull_whenHolderBindingNotRequired() {
            DCQLQueryDto dcql = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(
                            "cred1", "dc+sd-jwt",
                            new CredentialMetaDto(List.of("cred1"), null, null),
                            false, false, null, null)),
                    null);
            AuthorizationRequestResponseDto authRequest = new AuthorizationRequestResponseDto(
                    EXPECTED_CLIENT_ID, dcql, null, EXPECTED_NONCE, "responseUri", false, false, Constants.RESPONSE_MODE_DIRECT_POST, null);

            // iat is not checked when holder binding is not required
            ErrorCode result = verifiablePresentationSubmissionService
                    .processSdJwtKbJwtIat(authRequest, tokens(SD_JWT_IAT_MISSING));
            assertNull(result);
        }
    }

    /**
     * Validation logic moved here from VPSubmissionController so that any caller — the
     * controller or a consumer embedding this service directly — gets identical guarantees.
     */
    @Nested
    class TestSubmissionValidation {

        private static final String STATE = "state-123";
        private static final String CLIENT_ID = "https://verifier.example.com";
        private static final String NONCE = "test-nonce-value";

        // validateSubmissionRequest, validateState, validateVpTokenStructure, validateVpTokenAgainstDcql
        // and validateAudienceAndNonce are private (called only from submitVerifiablePresentation), so
        // they're exercised here through that single public entry point rather than called directly.
        // Audience/nonce business rules keep dedicated coverage in ProcessSdJwtAudienceAndNonce /
        // ProcessLdpVpAudienceAndNonce / ProcessSdJwtKbJwtIat. Only DCQL and audience/nonce rejections
        // are persisted; earlier checks throw without burning the one-shot submission slot.

        private void stubActiveState() {
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new io.inji.verify.dto.authorizationrequest.VPRequestStatusDto(io.inji.verify.enums.VPRequestStatus.ACTIVE));
        }

        private void stubAuthRequest(AuthorizationRequestCreateResponse authResponse) {
            when(authorizationRequestCreateResponseRepository.findById(STATE)).thenReturn(Optional.of(authResponse));
        }

        private void assertValidationFailurePersisted(String expectedError) {
            ArgumentCaptor<VPSubmission> captor = ArgumentCaptor.forClass(VPSubmission.class);
            verify(vpSubmissionRepository).save(captor.capture());
            VPSubmission saved = captor.getValue();
            assertEquals(expectedError, saved.getError());
            assertNotNull(saved.getErrorDescription());
            assertNull(saved.getResponseCode());
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        private void assertSubmissionNotPersisted() {
            verify(vpSubmissionRepository, never()).save(any());
            verify(verifiablePresentationRequestService, never()).invokeVpRequestStatusListener(any());
        }

        private AuthorizationRequestCreateResponse authRequestWithDcql(String credentialId) {
            DCQLQueryDto dcqlQuery = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(credentialId, "ldp_vc", new CredentialMetaDto(null, null, null), true, false, null, null)),
                    null);
            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    CLIENT_ID, dcqlQuery, null, NONCE, "https://resp.example/post", false, false,
                    Constants.RESPONSE_MODE_DIRECT_POST, null);
            return new AuthorizationRequestCreateResponse(STATE, "tx", authDetails, Instant.now().toEpochMilli() + 10000);
        }

        // ---- validateSubmissionRequest ----
        // Note: the unknown-form-parameter check no longer lives in this service (it was moved
        // back to VPSubmissionController, an HTTP transport-shape concern); see
        // VPSubmissionControllerTest#shouldReturnBadRequest_whenUnknownParameterPresent for that case.

        @Test
        void submitVerifiablePresentation_neitherVpTokenNorError_throws() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            null, STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.EITHER_VP_TOKEN_OR_ERROR_REQUIRED, ex.getErrorCode());
        }

        @Test
        void submitVerifiablePresentation_bothVpTokenAndError_throws() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "vp", STATE, "error", null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.BOTH_VP_TOKEN_AND_ERROR_NOT_ALLOWED, ex.getErrorCode());
        }

        @Test
        void submitVerifiablePresentation_errorDescriptionWithVpToken_throws() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "vp", STATE, null, "desc", Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.ERROR_DESCRIPTION_VP_TOKEN_CONFLICT, ex.getErrorCode());
        }

        @Test
        void submitVerifiablePresentation_errorDescriptionWithoutError_throws() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            null, STATE, null, "desc", Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.ERROR_DESCRIPTION_ERROR_REQUIRED, ex.getErrorCode());
        }

        // ---- validateState ----

        @Test
        void submitVerifiablePresentation_blankState_throws() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":\"VP\"}]}", "", null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.INVALID_STATE_MISSING, ex.getErrorCode());
        }

        @Test
        void submitVerifiablePresentation_noMatchingRequestState_throws() {
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE)).thenReturn(null);
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":\"VP\"}]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.NO_MATCHING_VP_REQUEST, ex.getErrorCode());
        }

        @Test
        void submitVerifiablePresentation_expiredState_throws() {
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new io.inji.verify.dto.authorizationrequest.VPRequestStatusDto(io.inji.verify.enums.VPRequestStatus.EXPIRED));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":\"VP\"}]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_REQUEST_EXPIRED, ex.getErrorCode());
        }

        @Test
        void submitVerifiablePresentation_alreadySubmittedState_throws() {
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new io.inji.verify.dto.authorizationrequest.VPRequestStatusDto(io.inji.verify.enums.VPRequestStatus.VP_SUBMITTED));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":\"VP\"}]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_ALREADY_SUBMITTED, ex.getErrorCode());
        }

        // ---- validateVpTokenStructure ----

        @Test
        void submitVerifiablePresentation_vpTokenLiteralNull_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "null", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_REQUIRED, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenJsonArray_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "[{\"type\":\"VP\"}]", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_NOT_VALID_JSON_OBJECT, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenEmptyObject_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_MUST_HAVE_KEY_VALUE_PAIR, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenValueNotArray_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":{\"type\":\"VP\"}}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_VALUES_MUST_BE_ARRAYS, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenEmptyArray_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_ARRAYS_MUST_HAVE_ELEMENTS, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenFirstElementInvalid_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{}]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_ARRAY_ELEMENTS_INVALID, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenMixedObjectThenString_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":\"VP\"}, \"sd-jwt-string\"]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_ALL_ELEMENTS_MUST_BE_OBJECTS, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenMixedSdJwtThenObject_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[\"header.payload.sig~kb\", {\"type\":\"VP\"}]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_ALL_ELEMENTS_MUST_BE_SD_JWT, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_vpTokenDuplicateQueryIds_throws() {
            stubActiveState();
            // the response-mode check now runs before the structure check, so the request must exist
            stubAuthRequest(authRequestWithDcql("query1"));
            String duplicateKeys = "{\"cred1\":[{\"type\":\"VP\"}],\"cred1\":[{\"type\":\"VP\"}]}";
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            duplicateKeys, STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.DUPLICATE_QUERY_IDS_NOT_ALLOWED, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        // ---- validateVpTokenAgainstDcql (delegates to the real DcqlValidator) ----

        @Test
        void submitVerifiablePresentation_vpTokenUnknownCredentialId_throws() {
            stubActiveState();
            stubAuthRequest(authRequestWithDcql("query1"));
            String vpTokenWithUnknownId = "{\"unknown_id\":[{\"type\":\"VerifiablePresentation\"}]}";

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            vpTokenWithUnknownId, STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
            assertEquals(ErrorCode.VP_TOKEN_UNKNOWN_CREDENTIAL_ID, ex.getErrorCode());
            assertValidationFailurePersisted(ErrorCode.VP_TOKEN_UNKNOWN_CREDENTIAL_ID.name());
        }

        private AuthorizationRequestCreateResponse dcApiAuthRequestWithLdp(String credentialId) {
            DCQLQueryDto dcqlQuery = new DCQLQueryDto(
                    List.of(new CredentialQueryDto(credentialId, "ldp_vc", new CredentialMetaDto(null, null, null), true, false, null, null)),
                    null);
            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    CLIENT_ID, dcqlQuery, null, NONCE, null, false, false,
                    Constants.RESPONSE_MODE_DC_API, List.of("https://verify.example.com"));
            return new AuthorizationRequestCreateResponse(STATE, "tx-dc", authDetails, Instant.now().toEpochMilli() + 10000);
        }

        @Test
        void submitVerifiablePresentation_dcApiSession_errorOnly_missingOrigin_rejected() {
            stubActiveState();
            stubAuthRequest(dcApiAuthRequestWithLdp("cred1"));

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            null, STATE, "access_denied", "user cancelled", Constants.RESPONSE_MODE_DC_API, Optional.empty()));
            assertEquals(ErrorCode.VERIFIER_ORIGIN_REQUIRED, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_dcApi_walletError_succeedsWithoutRedirect() {
            stubActiveState();
            stubAuthRequest(dcApiAuthRequestWithLdp("cred1"));

            Map<String, Object> response = verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    null, STATE, "access_denied", "user cancelled", Constants.RESPONSE_MODE_DC_API, Optional.of("https://verify.example.com"));

            assertTrue(response.isEmpty());
            ArgumentCaptor<VPSubmission> captor = ArgumentCaptor.forClass(VPSubmission.class);
            verify(vpSubmissionRepository).save(captor.capture());
            assertEquals("access_denied", captor.getValue().getError());
            assertNull(captor.getValue().getResponseCode());
        }

        @Test
        void submitVerifiablePresentation_dcApi_originAudienceMismatch_rejected() {
            stubActiveState();
            stubAuthRequest(dcApiAuthRequestWithLdp("cred1"));
            String vpToken = "{\"cred1\":[{\"type\":[\"VerifiablePresentation\"],"
                    + "\"proof\":{\"domain\":\"" + CLIENT_ID + "\",\"challenge\":\"" + NONCE + "\"}}]}";

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            vpToken, STATE, null, null, Constants.RESPONSE_MODE_DC_API, Optional.of("https://verify.example.com")));
            assertEquals(ErrorCode.ORIGIN_AUDIENCE_VALIDATION_FAILED, ex.getErrorCode());
            assertValidationFailurePersisted(ErrorCode.ORIGIN_AUDIENCE_VALIDATION_FAILED.name());
        }

        @Test
        void submitVerifiablePresentation_dcApi_nonceMismatch_rejected() {
            stubActiveState();
            stubAuthRequest(dcApiAuthRequestWithLdp("cred1"));
            String vpToken = "{\"cred1\":[{\"type\":[\"VerifiablePresentation\"],"
                    + "\"proof\":{\"domain\":\"origin:https://verify.example.com\",\"challenge\":\"wrong-nonce\"}}]}";

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            vpToken, STATE, null, null, Constants.RESPONSE_MODE_DC_API, Optional.of("https://verify.example.com")));
            assertEquals(ErrorCode.NONCE_VALIDATION_FAILED, ex.getErrorCode());
            assertValidationFailurePersisted(ErrorCode.NONCE_VALIDATION_FAILED.name());
        }

        @Test
        void submitVerifiablePresentation_dcApi_missingOrigin_rejected() {
            stubActiveState();
            stubAuthRequest(dcApiAuthRequestWithLdp("cred1"));

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":[\"VerifiablePresentation\"]}]}",
                            STATE, null, null, Constants.RESPONSE_MODE_DC_API, Optional.empty()));
            assertEquals(ErrorCode.VERIFIER_ORIGIN_REQUIRED, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_dcApi_originNotAllowed_rejected() {
            stubActiveState();
            stubAuthRequest(dcApiAuthRequestWithLdp("cred1"));

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":[\"VerifiablePresentation\"]}]}",
                            STATE, null, null, Constants.RESPONSE_MODE_DC_API, Optional.of("https://evil.example.com")));
            assertEquals(ErrorCode.SUBMISSION_ORIGIN_NOT_ALLOWED, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_dcApi_walletError_missingOrigin_rejected() {
            stubActiveState();
            stubAuthRequest(dcApiAuthRequestWithLdp("cred1"));

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            null, STATE, "access_denied", "user cancelled", Constants.RESPONSE_MODE_DC_API, Optional.empty()));
            assertEquals(ErrorCode.VERIFIER_ORIGIN_REQUIRED, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        @Test
        void submitVerifiablePresentation_dcApi_duplicateSubmission_rejected() {
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new io.inji.verify.dto.authorizationrequest.VPRequestStatusDto(
                            io.inji.verify.enums.VPRequestStatus.VP_SUBMITTED));

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            null, STATE, "access_denied", null, Constants.RESPONSE_MODE_DC_API, Optional.of("https://verify.example.com")));
            assertEquals(ErrorCode.VP_ALREADY_SUBMITTED, ex.getErrorCode());
            assertSubmissionNotPersisted();
        }

        // ---- blank error / error_description alongside a vp_token are treated as absent ----

        /** Submits with a blank error, checks the stored submission, then reads the result back from the stored data. */
        private void assertAcceptedAndResultIsValid(AuthorizationRequestCreateResponse authRequest, String vpToken,
                                                    String responseMode, Optional<String> origin) {
            stubActiveState();
            stubAuthRequest(authRequest);

            Map<String, Object> response = verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    vpToken, STATE, " ", " ", responseMode, origin);

            assertTrue(response.isEmpty());
            ArgumentCaptor<VPSubmission> captor = ArgumentCaptor.forClass(VPSubmission.class);
            verify(vpSubmissionRepository).save(captor.capture());
            VPSubmission submission = captor.getValue();
            assertEquals(STATE, submission.getRequestId());
            assertEquals(vpToken, submission.getVpToken());
            assertNull(submission.getError());
            assertNull(submission.getErrorDescription());
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);

            String transactionId = authRequest.getTransactionId();
            // the signed LDP VP is verified by the presentation verifier (verification itself is mocked)
            PresentationVerificationResultV2 verifierOk = mock(PresentationVerificationResultV2.class);
            when(verifierOk.getProofVerificationResult()).thenReturn(new VerificationResult(true, "", ""));
            when(verifierOk.getVcResults()).thenReturn(List.of(new VCResultV2(
                    "{\"type\":[\"VerifiableCredential\"],\"credentialSubject\":{\"name\":\"Alice\"}}",
                    new VerificationResult(true, "", ""))));
            when(presentationVerifier.verifyV2(anyString())).thenReturn(verifierOk);
            when(verifiablePresentationRequestService.getLatestRequestIdFor(transactionId)).thenReturn(List.of(STATE));
            when(vpSubmissionRepository.findAllById(List.of(STATE))).thenReturn(List.of(submission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(transactionId)).thenReturn(authRequest);

            // a blank error left in the stored data would surface here as a wallet error
            VPVerificationResultDto result = verifiablePresentationSubmissionService
                    .getVPResultV2(new VerificationRequestDto(true, List.of(), false), transactionId);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
            assertTrue(result.getCredentialResults().getFirst().isAllChecksSuccessful());
        }

        @Test
        void should_acceptAndTreatErrorAsAbsent_when_directPostHasVpTokenAndBlankError() {
            String vpToken = "{\"cred1\":[{\"type\":[\"VerifiablePresentation\"],"
                    + "\"proof\":{\"domain\":\"" + CLIENT_ID + "\",\"challenge\":\"" + NONCE + "\"}}]}";

            assertAcceptedAndResultIsValid(authRequestWithDcql("cred1"), vpToken,
                    Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty());
        }

        @Test
        void should_acceptAndTreatErrorAsAbsent_when_dcApiHasVpTokenAndBlankError() {
            String vpToken = "{\"cred1\":[{\"type\":[\"VerifiablePresentation\"],"
                    + "\"proof\":{\"domain\":\"origin:https://verify.example.com\",\"challenge\":\"" + NONCE + "\"}}]}";

            assertAcceptedAndResultIsValid(dcApiAuthRequestWithLdp("cred1"), vpToken,
                    Constants.RESPONSE_MODE_DC_API, Optional.of("https://verify.example.com"));
        }

        // ---- resolveRedirectUri ----

        @Test
        void resolveRedirectUri_missingConfig_throws() {
            ReflectionTestUtils.setField(verifiablePresentationSubmissionService, "redirectUri", null);
            assertThrows(RedirectUriGenerationException.class,
                    () -> verifiablePresentationSubmissionService.resolveRedirectUri("resp-code"));
        }

        @Test
        void resolveRedirectUri_configured_returnsUri() {
            ReflectionTestUtils.setField(verifiablePresentationSubmissionService, "redirectUri", "https://example.com/cb");
            String result = verifiablePresentationSubmissionService.resolveRedirectUri("resp-code-123");
            assertNotNull(result);
            assertTrue(result.contains("resp-code-123"));
        }

        // ---- submitVerifiablePresentation (full-flow orchestration) ----

        @Test
        void submitVerifiablePresentation_errorOnlySubmission_endToEnd_succeeds() {
            AuthorizationRequestResponseDto authDetails = new AuthorizationRequestResponseDto(
                    CLIENT_ID, null, null, NONCE, "https://resp.example/post", false, false,
                    Constants.RESPONSE_MODE_DIRECT_POST, null);
            AuthorizationRequestCreateResponse authResponse =
                    new AuthorizationRequestCreateResponse(STATE, "tx", authDetails, Instant.now().toEpochMilli() + 10000);
            when(authorizationRequestCreateResponseRepository.findById(STATE)).thenReturn(Optional.of(authResponse));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new io.inji.verify.dto.authorizationrequest.VPRequestStatusDto(io.inji.verify.enums.VPRequestStatus.ACTIVE));

            Map<String, Object> response = verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    null, STATE, "access_denied", "user cancelled", Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty());

            assertNotNull(response);
            assertTrue(response.isEmpty());
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        @Test
        void submitVerifiablePresentation_shortCircuitsOnStateValidationFailure() {
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE)).thenReturn(null);

            assertThrows(VPRequestValidationException.class, () ->
                    verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            "{\"cred1\":[{\"type\":\"VP\"}]}", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));

            verify(authorizationRequestCreateResponseRepository, never()).findById(any());
        }

        @Test
        void submitVerifiablePresentation_shortCircuitsOnRequestValidationFailure() {
            assertThrows(VPRequestValidationException.class, () ->
                    verifiablePresentationSubmissionService.submitVerifiablePresentation(
                            null, null, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));

            verify(verifiablePresentationRequestService, never()).getCurrentRequestStatus(any());
        }
    }

    // =====================================================================================
    // direct_post.jwt support: model, submitEncryptedVerifiablePresentation
    // =====================================================================================

    @Nested
    class AuthorizationRequestCreateResponseModel {

        private AuthorizationRequestResponseDto details() {
            return new AuthorizationRequestResponseDto(
                    "https://verifier.example.com", null, null, "nonce", "https://resp.example/post",
                    false, false, Constants.RESPONSE_MODE_DIRECT_POST_JWT, null);
        }

        @Test
        void should_leaveEncryptionFieldsNull_when_fourArgConstructorIsUsed() {
            AuthorizationRequestCreateResponse model =
                    new AuthorizationRequestCreateResponse("req", "tx", details(), 123L);

            assertEquals("req", model.getRequestId());
            assertEquals("tx", model.getTransactionId());
            assertEquals(123L, model.getExpiresAt());
            assertNull(model.getResponseEncryptionKid());
            assertNull(model.getResponseEncryptionPrivateKey());
        }

        @Test
        void should_setEncryptionFields_when_allArgsConstructorIsUsed() {
            AuthorizationRequestCreateResponse model =
                    new AuthorizationRequestCreateResponse("req", "tx", details(), 123L, "kid-1", "wrapped-key", "{\"kty\":\"EC\"}");

            assertEquals("kid-1", model.getResponseEncryptionKid());
            assertEquals("wrapped-key", model.getResponseEncryptionPrivateKey());
        }

        @Test
        void should_updateAndClearKey_when_setResponseEncryptionPrivateKeyIsCalled() {
            AuthorizationRequestCreateResponse model =
                    new AuthorizationRequestCreateResponse("req", "tx", details(), 123L, "kid-1", "wrapped-key", "{\"kty\":\"EC\"}");

            model.setResponseEncryptionPrivateKey("rotated");
            assertEquals("rotated", model.getResponseEncryptionPrivateKey());

            model.setResponseEncryptionPrivateKey(null);
            assertNull(model.getResponseEncryptionPrivateKey());
            assertEquals("kid-1", model.getResponseEncryptionKid());
        }
    }

    @Nested
    class SubmitEncryptedVerifiablePresentation {

        private static final String STATE = "state-jwt-1";
        private static final String JWE = "header.key.iv.cipher.tag";

        private AuthorizationRequestCreateResponse jwtRequest(String mode) {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    "https://verifier.example.com", null, null, "nonce", "https://resp.example/post",
                    false, false, mode, null);
            return new AuthorizationRequestCreateResponse(STATE, "tx", details,
                    Instant.now().toEpochMilli() + 60_000, "kid-1", "wrapped-key", "{\"kty\":\"EC\"}");
        }

        private void stubActiveRequest(AuthorizationRequestCreateResponse request) {
            when(authorizationRequestCreateResponseRepository.findById(STATE)).thenReturn(Optional.of(request));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new VPRequestStatusDto(
                            VPRequestStatus.ACTIVE));
        }

        private Map<String, Object> errorPayload() {
            Map<String, Object> payload = new HashMap<>();
            payload.put("state", STATE);
            payload.put("error", "access_denied");
            payload.put("error_description", "user cancelled");
            return payload;
        }

        @Test
        void should_decodeSubmitAndClearPrivateKey_when_responseIsEncrypted() {
            AuthorizationRequestCreateResponse request = jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST_JWT);
            stubActiveRequest(request);
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(errorPayload());

            Map<String, Object> result = verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null);

            assertTrue(result.isEmpty());
            verify(jweResponseDecrypter).decrypt(eq(JWE), any());
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
            verify(authorizationRequestCreateResponseRepository).clearResponseEncryptionPrivateKey(STATE);
        }

        @Test
        void should_useStateFromPayloadNotParameter_when_responseIsEncrypted() {
            stubActiveRequest(jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST_JWT));
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(errorPayload());

            verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null);

            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        @Test
        void should_rejectResponseSentWithOtherParameters() {
            for (String[] others : new String[][]{{"s", null, null}, {null, "e", null}, {null, null, "d"}}) {
                VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                        () -> verifiablePresentationSubmissionService
                                .submitEncryptedVerifiablePresentation(JWE, others[0], others[1], others[2]));
                assertEquals(ErrorCode.UNKNOWN_PARAMETER, ex.getErrorCode());
            }
            verify(jweResponseDecrypter, never()).decrypt(any(), any());
        }

        @Test
        void should_throwResponseTooLarge_when_responseExceedsLimit() {
            verifiablePresentationSubmissionService.maxResponseSize = org.springframework.util.unit.DataSize.ofBytes(10);

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService
                            .submitEncryptedVerifiablePresentation("x".repeat(11), null, null, null));

            assertEquals(ErrorCode.RESPONSE_TOO_LARGE, ex.getErrorCode());
            verify(jweResponseDecrypter, never()).decrypt(any(), any());
        }

        @Test
        void should_throwEitherRequired_when_responseIsBlankAndErrorIsBlank() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService
                            .submitEncryptedVerifiablePresentation(null, null, " ", null));

            assertEquals(ErrorCode.EITHER_VP_TOKEN_OR_ERROR_REQUIRED, ex.getErrorCode());
        }

        @Test
        void should_clearPrivateKey_when_encryptedResponseFailsDcqlValidation() {
            // DCQL-rejected submission is persisted and re-thrown; the key must still be cleared
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    "https://verifier.example.com",
                    new DCQLQueryDto(List.of(new CredentialQueryDto("query1", "ldp_vc",
                            new CredentialMetaDto(null, null, null), true, false, null, null)), null),
                    null, "nonce", "https://resp.example/post", false, false,
                    Constants.RESPONSE_MODE_DIRECT_POST_JWT, null);
            stubActiveRequest(new AuthorizationRequestCreateResponse(STATE, "tx", details,
                    Instant.now().toEpochMilli() + 60_000, "kid-1", "wrapped-key", "{\"kty\":\"EC\"}"));
            Map<String, Object> payload = new HashMap<>();
            payload.put("state", STATE);
            payload.put("vp_token", "{\"unknown_id\":[{\"type\":\"VerifiablePresentation\"}]}");
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(payload);

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService
                            .submitEncryptedVerifiablePresentation(JWE, null, null, null));

            assertEquals(ErrorCode.VP_TOKEN_UNKNOWN_CREDENTIAL_ID, ex.getErrorCode());
            verify(vpSubmissionRepository).save(any(VPSubmission.class));
            verify(authorizationRequestCreateResponseRepository).clearResponseEncryptionPrivateKey(STATE);
        }

        @Test
        void should_keepPrivateKey_when_saveFails() {
            stubActiveRequest(jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST_JWT));
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(errorPayload());
            when(vpSubmissionRepository.save(any())).thenThrow(primaryKeyConflict("dup"));
            when(vpSubmissionRepository.existsById(STATE)).thenReturn(true);

            assertThrows(VPAlreadySubmittedException.class, () -> verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null));

            verify(authorizationRequestCreateResponseRepository, never()).clearResponseEncryptionPrivateKey(STATE);
        }

        @Test
        void should_notReportAlreadySubmitted_when_saveFailsAndNoRowExists() {
            stubActiveRequest(jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST_JWT));
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(errorPayload());
            // e.g. value too long, or a response_code clash with another request: no row for this state
            when(vpSubmissionRepository.save(any())).thenThrow(new DataIntegrityViolationException("too long"));
            when(vpSubmissionRepository.existsById(STATE)).thenReturn(false);

            assertThrows(DataIntegrityViolationException.class, () -> verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null));
            verify(authorizationRequestCreateResponseRepository, never()).clearResponseEncryptionPrivateKey(STATE);
        }

        @Test
        void should_reportAlreadySubmitted_when_saveFailsAndRowExists_whateverTheCause() {
            stubActiveRequest(jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST_JWT));
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(errorPayload());
            when(vpSubmissionRepository.save(any())).thenThrow(new DataIntegrityViolationException("no cause"));
            when(vpSubmissionRepository.existsById(STATE)).thenReturn(true);

            assertThrows(VPAlreadySubmittedException.class, () -> verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null));
        }

        @Test
        void should_swallowException_when_dataAccessFailsWhileClearingKey() {
            AuthorizationRequestCreateResponse request = jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST_JWT);
            stubActiveRequest(request);
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(errorPayload());
            when(authorizationRequestCreateResponseRepository.clearResponseEncryptionPrivateKey(any()))
                    .thenThrow(new DataIntegrityViolationException("db down"));

            Map<String, Object> result = assertDoesNotThrow(() -> verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null));

            assertTrue(result.isEmpty());
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        @Test
        void should_propagateAndKeepPrivateKey_when_submissionIsRejected() {
            // decrypted payload carries neither vp_token nor error -> rejected before anything is persisted
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(new HashMap<>(Map.of("state", STATE)));

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService
                            .submitEncryptedVerifiablePresentation(JWE, null, null, null));

            assertEquals(ErrorCode.EITHER_VP_TOKEN_OR_ERROR_REQUIRED, ex.getErrorCode());
            verify(authorizationRequestCreateResponseRepository, never()).save(any());
        }

        @Test
        void should_propagateWithoutSubmitting_when_decrypterFails() {
            when(jweResponseDecrypter.decrypt(eq(JWE), any()))
                    .thenThrow(new InvalidJweResponseException("bad jwe"));

            assertThrows(InvalidJweResponseException.class, () -> verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null));

            verify(authorizationRequestCreateResponseRepository, never()).findById(any());
            verify(vpSubmissionRepository, never()).save(any(VPSubmission.class));
            verify(authorizationRequestCreateResponseRepository, never())
                    .clearResponseEncryptionPrivateKey(anyString());
            verify(verifiablePresentationRequestService, never()).invokeVpRequestStatusListener(any());
        }

        @Test
        void should_throwModeMismatch_when_encryptedResponseRequestResponseModeIsDirectPost() {
            stubActiveRequest(jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST));
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(errorPayload());

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService
                            .submitEncryptedVerifiablePresentation(JWE, null, null, null));

            assertEquals(ErrorCode.RESPONSE_MODE_MISMATCH, ex.getErrorCode());
            verify(vpSubmissionRepository, never()).save(any(VPSubmission.class));
            verify(authorizationRequestCreateResponseRepository, never())
                     .clearResponseEncryptionPrivateKey(anyString());
        }

        @Test
        void should_fallBackToPlainParamsAndClearKey_when_noResponseParam() {
            AuthorizationRequestCreateResponse request = jwtRequest(Constants.RESPONSE_MODE_DIRECT_POST_JWT);
            stubActiveRequest(request);

            Map<String, Object> result = verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(null, STATE, "access_denied", "user cancelled");

            assertTrue(result.isEmpty());
            verify(jweResponseDecrypter, never()).decrypt(any(), any());
            verify(authorizationRequestCreateResponseRepository).clearResponseEncryptionPrivateKey(STATE);
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        @Test
        void should_throwEitherRequired_when_responseParamIsEmpty() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService
                            .submitEncryptedVerifiablePresentation("", null, null, null));

            assertEquals(ErrorCode.EITHER_VP_TOKEN_OR_ERROR_REQUIRED, ex.getErrorCode());
            verify(jweResponseDecrypter, never()).decrypt(any(), any());
        }

        @Test
        void should_throwEitherVpTokenOrErrorRequired_when_noResponseParamAndNoOtherParams() {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> verifiablePresentationSubmissionService
                            .submitEncryptedVerifiablePresentation(null, null, null, null));

            assertEquals(ErrorCode.EITHER_VP_TOKEN_OR_ERROR_REQUIRED, ex.getErrorCode());
        }
    }

    // =====================================================================================
    // Response mode check in processSubmission: endpoint response mode vs. authorization request response mode
    //   endpoint response mode must equal the request response mode exactly:
    //   direct_post     -> accepts only request response mode direct_post
    //   dc_api          -> accepts only request response mode dc_api
    //   direct_post.jwt -> accepts only request response mode direct_post.jwt
    // Error-only submissions are used so the test isolates the mode check from vp_token validation.
    // =====================================================================================

    @Nested
    class ResponseModeCheck {

        private static final String STATE = "state-mode-1";
        private static final String DC_API_ORIGIN = "https://verify.example.com";
        private static final String JWE = "header.key.iv.cipher.tag";

        private void stubRequestWithMode(String requestResponseMode) {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    "https://verifier.example.com", null, null, "nonce", "https://resp.example/post",
                    false, false, requestResponseMode,
                    Constants.RESPONSE_MODE_DC_API.equals(requestResponseMode) ? List.of(DC_API_ORIGIN) : null);
            AuthorizationRequestCreateResponse request = new AuthorizationRequestCreateResponse(
                    STATE, "tx", details, Instant.now().toEpochMilli() + 60_000, "kid-1", "wrapped-key", "{\"kty\":\"EC\"}");
            when(authorizationRequestCreateResponseRepository.findById(STATE)).thenReturn(Optional.of(request));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new VPRequestStatusDto(
                            VPRequestStatus.ACTIVE));
        }

        private Map<String, Object> submitDirectPost(Optional<String> origin) {
            return verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    null, STATE, "access_denied", "user cancelled", Constants.RESPONSE_MODE_DIRECT_POST, origin);
        }

        private Map<String, Object> submitDcApi(Optional<String> origin) {
            return verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    null, STATE, "access_denied", "user cancelled", Constants.RESPONSE_MODE_DC_API, origin);
        }

        private Map<String, Object> submitDirectPostJwtPlain() {
            return verifiablePresentationSubmissionService.submitEncryptedVerifiablePresentation(
                    null, STATE, "access_denied", "user cancelled");
        }

        private void assertModeMismatchAndNothingPersisted(Executable call) {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class, call);
            assertEquals(ErrorCode.RESPONSE_MODE_MISMATCH, ex.getErrorCode());
            verify(vpSubmissionRepository, never()).save(any());
            verify(verifiablePresentationRequestService, never()).invokeVpRequestStatusListener(any());
        }

        // ---- direct_post endpoint ----

        @Test
        void should_accept_when_requestResponseModeIsDirectPostForDirectPostEndpoint() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DIRECT_POST);

            assertTrue(submitDirectPost(Optional.empty()).isEmpty());

            verify(vpSubmissionRepository).save(any(VPSubmission.class));
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        @Test
        void should_accept_when_requestResponseModeIsDcApiForDcApiEndpoint() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DC_API);

            assertTrue(submitDcApi(Optional.of(DC_API_ORIGIN)).isEmpty());

            verify(vpSubmissionRepository).save(any(VPSubmission.class));
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        @Test
        void should_checkModeBeforeVpTokenStructure_when_directPostUsedOnDcApiRequest() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DC_API);

            // "null" would fail the structure check; the mode mismatch must win.
            assertModeMismatchAndNothingPersisted(() -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    "null", STATE, null, null, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty()));
        }

        @Test
        void should_checkModeBeforeVpTokenStructure_when_dcApiUsedOnDirectPostRequest() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DIRECT_POST);

            assertModeMismatchAndNothingPersisted(() -> verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    "null", STATE, null, null, Constants.RESPONSE_MODE_DC_API, Optional.of(DC_API_ORIGIN)));
        }

        @Test
        void should_reject_when_endpointResponseModeIsDirectPostAndRequestResponseModeIsDirectPostJwt() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DIRECT_POST_JWT);

            assertModeMismatchAndNothingPersisted(() -> submitDirectPost(Optional.empty()));
        }

        // ---- direct_post.jwt endpoint (plain params fallback, no encrypted response) ----

        @Test
        void should_accept_when_endpointResponseModeIsDirectPostJwtAndRequestResponseModeIsDirectPostJwt() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DIRECT_POST_JWT);

            assertTrue(submitDirectPostJwtPlain().isEmpty());

            verify(vpSubmissionRepository).save(any(VPSubmission.class));
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
        }

        @Test
        void should_reject_when_endpointResponseModeIsDirectPostJwtAndRequestResponseModeIsDirectPost() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DIRECT_POST);

            assertModeMismatchAndNothingPersisted(() -> submitDirectPostJwtPlain());
        }

        @Test
        void         should_reject_when_endpointResponseModeIsDirectPostJwtAndRequestResponseModeIsDcApi() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DC_API);

                    // the endpoint response mode must equal the request response mode exactly
            assertModeMismatchAndNothingPersisted(() -> submitDirectPostJwtPlain());
        }

        // ---- direct_post.jwt endpoint with an encrypted response (decrypted payload) ----

        @Test
        void should_reject_when_encryptedEndpointResponseModeIsDirectPostJwtAndRequestResponseModeIsDcApi() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DC_API);
            Map<String, Object> payload = new HashMap<>();
            payload.put("state", STATE);
            payload.put("error", "access_denied");
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(payload);

            assertModeMismatchAndNothingPersisted(() -> verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null));
            verify(authorizationRequestCreateResponseRepository, never()).save(any());
        }

        @Test
        void should_accept_when_encryptedEndpointResponseModeIsDirectPostJwtAndRequestResponseModeIsDirectPostJwt() {
            stubRequestWithMode(Constants.RESPONSE_MODE_DIRECT_POST_JWT);
            Map<String, Object> payload = new HashMap<>();
            payload.put("state", STATE);
            payload.put("error", "access_denied");
            when(jweResponseDecrypter.decrypt(eq(JWE), any())).thenReturn(payload);

            assertTrue(verifiablePresentationSubmissionService
                    .submitEncryptedVerifiablePresentation(JWE, null, null, null).isEmpty());

            verify(vpSubmissionRepository).save(any(VPSubmission.class));
        }
    }

    // =====================================================================================
    // End to end: wallet-encrypted direct_post.jwt submission -> real decoder -> real submit
    // pipeline (DCQL, audience, nonce, iat) -> stored submission -> result.
    // Only persistence and the credential signature/status verifier are mocked.
    // =====================================================================================

    // =====================================================================================
    // Decryption key resolution (moved here from the decoder): lookup, checks and unwrapping
    // =====================================================================================

    @Nested
    class DecryptionKeyResolution {

        private static final String KID = "res-kid";
        private static final String STATE = "res-state";
        private static final String SIGNED_CLIENT_ID =
                Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";
        private static final String WRAPPING_KEY = Base64.getEncoder().encodeToString(new byte[32]);

        private ECKey verifierKey;
        private PrivateKeyWrapper wrapper;
        private VerifiablePresentationSubmissionServiceImpl service;
        private String response;

        @BeforeEach
        void setUp() throws Exception {
            verifierKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            wrapper = new PrivateKeyWrapper(WRAPPING_KEY);
            service = serviceWith(wrapper);
            JWEObject jwe = new JWEObject(
                    new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, EncryptionMethod.A128GCM).keyID(KID).build(),
                    new Payload(Map.of("state", STATE, "vp_token", Map.of("q", List.of("c")))));
            jwe.encrypt(new ECDHEncrypter(verifierKey.toECPublicKey()));
            response = jwe.serialize();
        }

        private VerifiablePresentationSubmissionServiceImpl serviceWith(PrivateKeyWrapper w) {
            return serviceWith(keyServiceFor(w));
        }

        private VerifiablePresentationSubmissionServiceImpl serviceWith(DirectPostJwtKeyServiceImpl keyService) {
            return new VerifiablePresentationSubmissionServiceImpl(vpSubmissionRepository, credentialsVerifier,
                    presentationVerifier, verifiablePresentationRequestService, vcVerificationService, pixelPass,
                    authorizationRequestCreateResponseRepository, gson, validator, new ObjectMapper(), dcqlValidator,
                    vcSubmissionService, decrypterFor(keyService), keyService);
        }

        private void givenRequest(String clientId, String mode, long expiresAt, String wrappedKey) {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    clientId, null, null, "nonce", "https://resp.example/post", false, false, mode, null);
            when(authorizationRequestCreateResponseRepository.findByResponseEncryptionKid(KID)).thenReturn(Optional.of(
                    new AuthorizationRequestCreateResponse(STATE, "tx", details, expiresAt, KID, wrappedKey,
                            verifierKey.toPublicJWK().toJSONString())));
        }

        private ErrorCode errorCode() {
            return assertThrows(VPRequestValidationException.class,
                    () -> service.submitEncryptedVerifiablePresentation(response, null, null, null)).getErrorCode();
        }

        private void submit() {
            service.submitEncryptedVerifiablePresentation(response, null, null, null);
        }

        private long future() { return Instant.now().toEpochMilli() + 60_000; }

        @Test
        void should_throwNoMatchingRequest_when_kidIsUnknown() {
            when(authorizationRequestCreateResponseRepository.findByResponseEncryptionKid(KID)).thenReturn(Optional.empty());
            assertEquals(ErrorCode.NO_MATCHING_VP_REQUEST, errorCode());
        }

        @Test
        void should_throwResponseModeMismatch_when_modeIsNotDirectPostJwt() {
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST, future(), "wrapped");
            assertEquals(ErrorCode.RESPONSE_MODE_MISMATCH, errorCode());
        }

        @Test
        void should_throwVpRequestExpired_when_requestIsExpired() {
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, Instant.now().toEpochMilli() - 1_000, "wrapped");
            assertEquals(ErrorCode.VP_REQUEST_EXPIRED, errorCode());
        }

        @Test
        void should_throwVpAlreadySubmitted_when_privateKeyAlreadyCleared() {
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, future(), null);
            assertEquals(ErrorCode.VP_ALREADY_SUBMITTED, errorCode());
        }

        @Test
        void should_throwNotConfigured_when_wrappingKeyNotConfigured() {
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, future(), "wrapped");
            service = serviceWith(new PrivateKeyWrapper(""));
            DirectPostJwtKeyException ex = assertThrows(DirectPostJwtKeyException.class, this::submit);
            assertEquals(ErrorCode.RESPONSE_ENCRYPTION_NOT_CONFIGURED, ex.getErrorCode());
        }

        @Test
        void should_throwKeyUnavailable_when_storedKeyIsCorrupted() {
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, future(),
                    Base64.getEncoder().encodeToString(new byte[40]));
            assertThrows(ResponseEncryptionKeyUnavailableException.class, this::submit);
        }

        @Test
        void should_throwKeyUnavailable_when_storedKeyIsTooShort() {
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, future(), "AAAA");
            assertThrows(ResponseEncryptionKeyUnavailableException.class, this::submit);
        }

        @Test
        void should_throwKeyUnavailable_when_keyWrappedForDifferentKid() throws Exception {
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, future(),
                    wrapper.wrap(verifierKey.toJSONString(), "other-kid"));
            assertThrows(ResponseEncryptionKeyUnavailableException.class, this::submit);
        }

        @Test
        void should_throwKeyUnavailable_when_unwrappedKeyIsBlank() throws Exception {
            PrivateKeyWrapper mockWrapper = mock(PrivateKeyWrapper.class);
            when(mockWrapper.isConfigured()).thenReturn(true);
            when(mockWrapper.unwrap(any(), any())).thenReturn("  ");
            service = serviceWith(mockWrapper);
            givenRequest(SIGNED_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, future(), "wrapped");
            assertThrows(ResponseEncryptionKeyUnavailableException.class, this::submit);
        }
    }

    @Nested
    class EncryptedSubmissionEndToEnd {

        private static final String KID = "e2e-kid";
        private static final String STATE = "e2e-state";
        private static final String TX = "e2e-tx";
        private static final String CLIENT_ID =
                Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";
        private static final String NONCE = "e2e-nonce";
        private static final String WRAPPING_KEY = Base64.getEncoder().encodeToString(new byte[32]);

        private ECKey verifierKey;
        private AuthorizationRequestCreateResponse storedRequest;
        private VerifiablePresentationSubmissionServiceImpl service;

        private static String b64(String json) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes());
        }

        /** Wires the real decoder + real service; stores a direct_post.jwt request for the given DCQL query. */
        private void givenStoredRequest(CredentialQueryDto query) throws Exception {
            verifierKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            PrivateKeyWrapper wrapper = new PrivateKeyWrapper(WRAPPING_KEY);
            DirectPostJwtKeyServiceImpl keyService = keyServiceFor(wrapper);
            JweResponseDecrypter realDecrypter = decrypterFor(keyService);

            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    CLIENT_ID, new DCQLQueryDto(List.of(query), null), null, NONCE, "https://resp.example/post",
                    false, false, Constants.RESPONSE_MODE_DIRECT_POST_JWT, null);
            storedRequest = new AuthorizationRequestCreateResponse(
                    STATE, TX, details, Instant.now().toEpochMilli() + 60_000,
                    KID, wrapper.wrap(verifierKey.toJSONString(), KID), verifierKey.toPublicJWK().toJSONString());

            when(authorizationRequestCreateResponseRepository.findByResponseEncryptionKid(KID))
                    .thenReturn(Optional.of(storedRequest));
            when(authorizationRequestCreateResponseRepository.findById(STATE))
                    .thenReturn(Optional.of(storedRequest));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new VPRequestStatusDto(VPRequestStatus.ACTIVE));

            service = new VerifiablePresentationSubmissionServiceImpl(vpSubmissionRepository, credentialsVerifier,
                    presentationVerifier, verifiablePresentationRequestService, vcVerificationService, pixelPass,
                    authorizationRequestCreateResponseRepository, gson, validator, new ObjectMapper(),
                    dcqlValidator, vcSubmissionService, realDecrypter, keyService);
            ReflectionTestUtils.setField(service, "kbJwtMaxAgeSeconds", 600L);
        }

        /** Encrypts {state, vp_token:{queryId:[credential]}} to the verifier key, as a wallet would. */
        private String walletEncrypt(String queryId, Object credential) throws Exception {
            return walletEncrypt(queryId, credential, Map.of());
        }

        private String walletEncrypt(String queryId, Object credential, Map<String, Object> extraClaims) throws Exception {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("state", STATE);
            claims.put("vp_token", Map.of(queryId, List.of(credential)));
            claims.putAll(extraClaims);
            JWEObject jwe = new JWEObject(
                    new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, EncryptionMethod.A128GCM).keyID(KID).build(),
                    new Payload(claims));
            jwe.encrypt(new ECDHEncrypter(verifierKey.toECPublicKey()));
            return jwe.serialize();
        }

        /** Submits, then checks the stored submission and returns the result from the stored data. */
        private VPVerificationResultDto submitAndFetchResult(String jwe, boolean expectKbJwtValidation) {
            VCVerificationResultDto verifierOk = new VCVerificationResultDto();
            verifierOk.setAllChecksSuccessful(true);
            verifierOk.setSchemaAndSignatureCheck(new SchemaAndSignatureCheckDto(true, null));
            when(vcVerificationService.verifyV2(any(), anyBoolean())).thenReturn(verifierOk);

            Map<String, Object> response = service
                    .submitEncryptedVerifiablePresentation(jwe, null, null, null);
            assertTrue(response.isEmpty());

            ArgumentCaptor<VPSubmission> saved = ArgumentCaptor.forClass(VPSubmission.class);
            verify(vpSubmissionRepository).save(saved.capture());
            VPSubmission submission = saved.getValue();
            assertEquals(STATE, submission.getRequestId());
            assertNull(submission.getError());
            assertNotNull(submission.getVpToken());
            verify(verifiablePresentationRequestService).invokeVpRequestStatusListener(STATE);
            verify(authorizationRequestCreateResponseRepository).clearResponseEncryptionPrivateKey(STATE);

            when(verifiablePresentationRequestService.getLatestRequestIdFor(TX)).thenReturn(List.of(STATE));
            when(vpSubmissionRepository.findAllById(List.of(STATE))).thenReturn(List.of(submission));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(TX)).thenReturn(storedRequest);

            VPVerificationResultDto result = service.getVPResultV2(new VerificationRequestDto(true, List.of(), false), TX);
            verify(vcVerificationService).verifyV2(any(), eq(expectKbJwtValidation));
            return result;
        }

        @Test
        void should_beValid_when_encryptedLdpVcIsSubmittedEndToEnd() throws Exception {
            givenStoredRequest(new CredentialQueryDto("vc1", "ldp_vc",
                    new CredentialMetaDto(null, null, null), false, false, null, null));
            Map<String, Object> vc = new LinkedHashMap<>();
            vc.put("type", List.of("VerifiableCredential"));
            vc.put("credentialSubject", Map.of("name", "Alice"));

            VPVerificationResultDto result = submitAndFetchResult(walletEncrypt("vc1", vc), false);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
            CredentialResultsDto credential = result.getCredentialResults().getFirst();
            assertTrue(credential.isAllChecksSuccessful());
            // the credential the verifier checked is the one the wallet encrypted
            assertTrue(new JSONObject(credential.getVerifiableCredential()).similar(new JSONObject(vc)));
        }

        @Test
        void should_acceptAndTreatErrorAsAbsent_when_encryptedPayloadHasVpTokenAndBlankError() throws Exception {
            givenStoredRequest(new CredentialQueryDto("vc1", "ldp_vc",
                    new CredentialMetaDto(null, null, null), false, false, null, null));
            Map<String, Object> vc = new LinkedHashMap<>();
            vc.put("type", List.of("VerifiableCredential"));
            vc.put("credentialSubject", Map.of("name", "Alice"));
            String jwe = walletEncrypt("vc1", vc, Map.of("error", " ", "error_description", " "));

            // submitAndFetchResult asserts the stored error is null and that the result is read without a wallet error
            VPVerificationResultDto result = submitAndFetchResult(jwe, false);

            assertTrue(result.isAllChecksSuccessful());
        }

        @Test
        void should_beValid_when_encryptedSdJwtIsSubmittedEndToEnd() throws Exception {
            givenStoredRequest(new CredentialQueryDto("sd1", "dc+sd-jwt",
                    new CredentialMetaDto(List.of("e2e-vct"), null, null), true, false, null, null));
            long now = System.currentTimeMillis() / 1000;
            String sdJwt = b64("{\"typ\":\"dc+sd-jwt\"}") + "."
                    + b64("{\"vct\":\"e2e-vct\",\"cnf\":{\"kid\":\"k1\"}}") + "." + b64("sig")
                    + "~" + b64("{\"typ\":\"kb+jwt\"}") + "."
                    + b64("{\"nonce\":\"" + NONCE + "\",\"aud\":\"" + CLIENT_ID + "\",\"iat\":" + now + "}")
                    + "." + b64("kbsig");

            VPVerificationResultDto result = submitAndFetchResult(walletEncrypt("sd1", sdJwt), true);

            assertTrue(result.isAllChecksSuccessful());
            assertEquals(1, result.getCredentialResults().size());
            CredentialResultsDto credential = result.getCredentialResults().getFirst();
            assertTrue(credential.isAllChecksSuccessful());
            assertEquals(sdJwt, credential.getVerifiableCredential());
            assertTrue(credential.getHolderProofCheck().isValid());
        }

        // ---- a tampered response is refused without burning the one-shot submission ----

        /** Changes one part of the compact JWE at byte level (header: same JSON plus whitespace). */
        private String tamper(String jwe, int part) {
            String[] parts = jwe.split("\\.", -1);
            byte[] bytes = com.nimbusds.jose.util.Base64URL.from(parts[part]).decode();
            if (part == 0) {
                bytes = (new String(bytes, java.nio.charset.StandardCharsets.UTF_8) + " ")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            } else {
                bytes[0] ^= 0x01;
            }
            parts[part] = com.nimbusds.jose.util.Base64URL.encode(bytes).toString();
            return String.join(".", parts);
        }

        private void assertTamperRefusedAndRetryAccepted(int part) throws Exception {
            givenStoredRequest(new CredentialQueryDto("vc1", "ldp_vc",
                    new CredentialMetaDto(null, null, null), false, false, null, null));
            Map<String, Object> vc = new LinkedHashMap<>();
            vc.put("type", List.of("VerifiableCredential"));
            vc.put("credentialSubject", Map.of("name", "Alice"));
            String jwe = walletEncrypt("vc1", vc);

            InvalidJweResponseException ex = assertThrows(InvalidJweResponseException.class,
                    () -> service.submitEncryptedVerifiablePresentation(tamper(jwe, part), null, null, null));
            assertEquals(InvalidJweResponseException.class, ex.getClass());
            verify(vpSubmissionRepository, never()).save(any());
            verify(authorizationRequestCreateResponseRepository, never()).clearResponseEncryptionPrivateKey(any());
            verify(verifiablePresentationRequestService, never()).invokeVpRequestStatusListener(any());

            // the key is still usable: the genuine response is accepted afterwards
            assertTrue(service.submitEncryptedVerifiablePresentation(jwe, null, null, null).isEmpty());
            verify(vpSubmissionRepository).save(any(VPSubmission.class));
            verify(authorizationRequestCreateResponseRepository).clearResponseEncryptionPrivateKey(STATE);
        }

        @Test
        void should_refuseAndAllowWalletRetry_when_headerIsTampered() throws Exception {
            assertTamperRefusedAndRetryAccepted(0);
        }

        @Test
        void should_refuseAndAllowWalletRetry_when_ivIsTampered() throws Exception {
            assertTamperRefusedAndRetryAccepted(2);
        }

        @Test
        void should_refuseAndAllowWalletRetry_when_ciphertextIsTampered() throws Exception {
            assertTamperRefusedAndRetryAccepted(3);
        }

        @Test
        void should_refuseAndAllowWalletRetry_when_tagIsTampered() throws Exception {
            assertTamperRefusedAndRetryAccepted(4);
        }
    }

    // =====================================================================================
    // Parity: the same credential submitted via direct_post (plain vp_token) and via
    // direct_post.jwt (encrypted response) must be stored and verified identically.
    // Two stored requests are needed because the endpoint response mode must equal the request response mode.
    // =====================================================================================

    @Nested
    class DirectPostAndDirectPostJwtParity {

        private static final String KID = "parity-kid";
        private static final String STATE_PLAIN = "parity-state-plain";
        private static final String STATE_JWT = "parity-state-jwt";
        private static final String TX_PLAIN = "parity-tx-plain";
        private static final String TX_JWT = "parity-tx-jwt";
        private static final String CLIENT_ID =
                Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";
        private static final String NONCE = "parity-nonce";
        private static final String WRAPPING_KEY = Base64.getEncoder().encodeToString(new byte[32]);

        private final ObjectMapper mapper = new ObjectMapper();
        private ECKey verifierKey;
        private VerifiablePresentationSubmissionServiceImpl service;
        private final List<String> verifierInputs = new ArrayList<>();
        private boolean verifierRejects;

        private static String b64(String json) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes());
        }

        private void store(String state, String tx, String mode, CredentialQueryDto query, String kid, String wrappedKey) {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    CLIENT_ID, new DCQLQueryDto(List.of(query), null), null, NONCE, "https://resp.example/post",
                    false, false, mode, null);
            AuthorizationRequestCreateResponse request = new AuthorizationRequestCreateResponse(
                    state, tx, details, Instant.now().toEpochMilli() + 60_000, kid, wrappedKey,
                    kid == null ? null : verifierKey.toPublicJWK().toJSONString());
            when(authorizationRequestCreateResponseRepository.findById(state)).thenReturn(Optional.of(request));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(state))
                    .thenReturn(new VPRequestStatusDto(VPRequestStatus.ACTIVE));
            when(verifiablePresentationRequestService.getLatestRequestIdFor(tx)).thenReturn(List.of(state));
            when(verifiablePresentationRequestService.getLatestAuthorizationRequestFor(tx)).thenReturn(request);
            if (kid != null) {
                when(authorizationRequestCreateResponseRepository.findByResponseEncryptionKid(kid))
                        .thenReturn(Optional.of(request));
            }
        }

        /** The verifier's answer is computed from the credential it receives, never constant. */
        private void stubInputDrivenVerifier() {
            when(vcVerificationService.verifyV2(any(), anyBoolean())).thenAnswer(inv -> {
                VCVerificationRequestDto req = inv.getArgument(0);
                boolean kb = inv.getArgument(1);
                String vc = req.getVerifiableCredential();
                verifierInputs.add(kb + "|" + vc);
                VCVerificationResultDto out = new VCVerificationResultDto();
                out.setAllChecksSuccessful(!verifierRejects);
                out.setSchemaAndSignatureCheck(verifierRejects
                        ? new SchemaAndSignatureCheckDto(false, new ErrorDto("ERR_SIGNATURE", "rejected:" + vc.hashCode()))
                        : new SchemaAndSignatureCheckDto(true, null));
                out.setClaims(Map.of("vcLength", vc.length()));
                return out;
            });
        }

        private String walletEncrypt(String queryId, Object credential) throws Exception {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("state", STATE_JWT);
            claims.put("vp_token", Map.of(queryId, List.of(credential)));
            JWEObject jwe = new JWEObject(
                    new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, EncryptionMethod.A128GCM).keyID(KID).build(),
                    new Payload(claims));
            jwe.encrypt(new ECDHEncrypter(verifierKey.toECPublicKey()));
            return jwe.serialize();
        }

        /**
         * Submits {@code credential} through both endpoints and asserts parity of the stored
         * submission, of what the verifier received, and of the resulting DTO (transactionId aside).
         */
        private void assertParity(CredentialQueryDto query, Object credential, boolean kbExpected, boolean reject) throws Exception {
            verifierKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            PrivateKeyWrapper wrapper = new PrivateKeyWrapper(WRAPPING_KEY);
            DirectPostJwtKeyServiceImpl keyService = keyServiceFor(wrapper);
            service = new VerifiablePresentationSubmissionServiceImpl(vpSubmissionRepository, credentialsVerifier,
                    presentationVerifier, verifiablePresentationRequestService, vcVerificationService, pixelPass,
                    authorizationRequestCreateResponseRepository, gson, validator, new ObjectMapper(), dcqlValidator,
                    vcSubmissionService, decrypterFor(keyService), keyService);
            ReflectionTestUtils.setField(service, "kbJwtMaxAgeSeconds", 600L);
            store(STATE_PLAIN, TX_PLAIN, Constants.RESPONSE_MODE_DIRECT_POST, query, null, null);
            store(STATE_JWT, TX_JWT, Constants.RESPONSE_MODE_DIRECT_POST_JWT, query, KID,
                    wrapper.wrap(verifierKey.toJSONString(), KID));
            verifierRejects = reject;
            stubInputDrivenVerifier();

            String queryId = query.getId();
            // direct_post: the wallet posts vp_token as a JSON string
            String plainVpToken = mapper.writeValueAsString(Map.of(queryId, List.of(credential)));
            service.submitVerifiablePresentation(plainVpToken, STATE_PLAIN, null, null,
                    Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty());
            // direct_post.jwt: the same vp_token inside an encrypted response
            service.submitEncryptedVerifiablePresentation(walletEncrypt(queryId, credential), null, null, null);

            ArgumentCaptor<VPSubmission> saved = ArgumentCaptor.forClass(VPSubmission.class);
            verify(vpSubmissionRepository, times(2)).save(saved.capture());
            VPSubmission plain = saved.getAllValues().get(0);
            VPSubmission jwt = saved.getAllValues().get(1);
            assertEquals(STATE_PLAIN, plain.getRequestId());
            assertEquals(STATE_JWT, jwt.getRequestId());

            // stored submission: same vp_token (as JSON, not as text) and no error on either side
            assertEquals(mapper.readTree(plain.getVpToken()), mapper.readTree(jwt.getVpToken()));
            assertNull(plain.getError());
            assertNull(jwt.getError());
            // only the encrypted path has a one-time key to clear
            verify(authorizationRequestCreateResponseRepository).clearResponseEncryptionPrivateKey(STATE_JWT);

            when(vpSubmissionRepository.findAllById(List.of(STATE_PLAIN))).thenReturn(List.of(plain));
            when(vpSubmissionRepository.findAllById(List.of(STATE_JWT))).thenReturn(List.of(jwt));
            VerificationRequestDto request = new VerificationRequestDto(true, List.of(), true);
            VPVerificationResultDto plainResult = service.getVPResultV2(request, TX_PLAIN);
            VPVerificationResultDto jwtResult = service.getVPResultV2(request, TX_JWT);

            // the verifier received the same credential, with the same KB-JWT setting, both times
            assertEquals(2, verifierInputs.size());
            assertEquals(verifierInputs.get(0), verifierInputs.get(1));
            assertTrue(verifierInputs.get(0).startsWith(kbExpected + "|"));

            // the results are identical apart from the transaction id
            assertEquals(!reject, plainResult.isAllChecksSuccessful());
            ObjectNode plainJson = mapper.valueToTree(plainResult);
            ObjectNode jwtJson = mapper.valueToTree(jwtResult);
            assertEquals(TX_PLAIN, plainJson.remove("transactionId").asText());
            assertEquals(TX_JWT, jwtJson.remove("transactionId").asText());
            assertEquals(plainJson, jwtJson);
        }

        /** Nested objects, arrays, numbers, booleans and non-ASCII text, to probe re-serialization. */
        private Map<String, Object> ldpVc() {
            Map<String, Object> subject = new LinkedHashMap<>();
            subject.put("name", "Zoë Müller");
            subject.put("age", 42);
            subject.put("score", 3.5);
            subject.put("active", true);
            subject.put("address", Map.of("street", "1 Main St", "tags", List.of("a", List.of("b", 2))));
            Map<String, Object> vc = new LinkedHashMap<>();
            vc.put("@context", List.of("https://www.w3.org/2018/credentials/v1", Map.of("ex", "https://example.org/")));
            vc.put("type", List.of("VerifiableCredential", "ExampleCredential"));
            vc.put("credentialSubject", subject);
            return vc;
        }

        private String sdJwt() {
            long now = System.currentTimeMillis() / 1000;
            return b64("{\"typ\":\"dc+sd-jwt\"}") + "."
                    + b64("{\"vct\":\"parity-vct\",\"cnf\":{\"kid\":\"k1\"}}") + "." + b64("sig")
                    + "~" + b64("{\"typ\":\"kb+jwt\"}") + "."
                    + b64("{\"nonce\":\"" + NONCE + "\",\"aud\":\"" + CLIENT_ID + "\",\"iat\":" + now + "}")
                    + "." + b64("kbsig");
        }

        private CredentialQueryDto ldpQuery() {
            return new CredentialQueryDto("vc1", "ldp_vc", new CredentialMetaDto(null, null, null), false, false, null, null);
        }

        private CredentialQueryDto sdJwtQuery() {
            return new CredentialQueryDto("sd1", "dc+sd-jwt",
                    new CredentialMetaDto(List.of("parity-vct"), null, null), true, false, null, null);
        }

        @Test
        void should_returnSameResultViaBothEndpoints_when_credentialIsLdpVc() throws Exception {
            assertParity(ldpQuery(), ldpVc(), false, false);
        }

        @Test
        void should_returnSameResultViaBothEndpoints_when_credentialIsSdJwt() throws Exception {
            assertParity(sdJwtQuery(), sdJwt(), true, false);
        }

        @Test
        void should_returnSameFailureViaBothEndpoints_when_ldpVcIsRejected() throws Exception {
            assertParity(ldpQuery(), ldpVc(), false, true);
        }

        @Test
        void should_returnSameFailureViaBothEndpoints_when_sdJwtIsRejected() throws Exception {
            assertParity(sdJwtQuery(), sdJwt(), true, true);
        }
    }

    // =====================================================================================
    // Only one submission is accepted per request, even when several arrive at once.
    // No database: the repository is an in-memory table with insert-only semantics (an atomic
    // putIfAbsent, throwing DataIntegrityViolationException for an existing id), which is the
    // guarantee a primary key gives. getCurrentRequestStatus always answers ACTIVE, which is what
    // every request that read before the first commit sees, so the check-then-save window is open.
    // These tests show the SERVICE is correct whenever the persistence layer refuses duplicates;
    // they cannot show that the real repository does.
    // =====================================================================================

    @Nested
    class OnlyOneSubmissionAccepted {

        private static final int THREADS = 8;
        private static final int ROUNDS = 20;
        private static final String CLIENT_ID =
                Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";
        private static final String WRAPPING_KEY = Base64.getEncoder().encodeToString(new byte[32]);

        private final Map<String, VPSubmission> table = new java.util.concurrent.ConcurrentHashMap<>();
        private ECKey verifierKey;
        private PrivateKeyWrapper wrapper;
        private VerifiablePresentationSubmissionServiceImpl service;

        /** One attempt by a wallet; i identifies the attempt in the stored content. */
        private interface Attempt {
            void run(int i) throws Exception;
        }

        @BeforeEach
        void inMemoryRepositoryAndRealDecrypter() throws Exception {
            when(vpSubmissionRepository.save(any(VPSubmission.class))).thenAnswer(invocation -> {
                VPSubmission submission = invocation.getArgument(0);
                if (table.putIfAbsent(submission.getRequestId(), submission) != null) {
                    throw primaryKeyConflict("duplicate key: " + submission.getRequestId());
                }
                return submission;
            });
            when(vpSubmissionRepository.existsById(any())).thenAnswer(inv -> table.containsKey(inv.<String>getArgument(0)));
            verifierKey = new ECKeyGenerator(Curve.P_256).generate();
            wrapper = new PrivateKeyWrapper(WRAPPING_KEY);
            DirectPostJwtKeyServiceImpl keyService = keyServiceFor(wrapper);
            service = new VerifiablePresentationSubmissionServiceImpl(vpSubmissionRepository, credentialsVerifier,
                    presentationVerifier, verifiablePresentationRequestService, vcVerificationService, pixelPass,
                    authorizationRequestCreateResponseRepository, gson, validator, new ObjectMapper(),
                    dcqlValidator, vcSubmissionService, decrypterFor(keyService), keyService);
        }

        private AuthorizationRequestCreateResponse storeRequest(String state, String mode) throws Exception {
            String kid = "kid-" + state;
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    CLIENT_ID, null, null, "nonce", "https://resp.example/post", false, false, mode, null);
            boolean jwt = Constants.RESPONSE_MODE_DIRECT_POST_JWT.equals(mode);
            AuthorizationRequestCreateResponse request = new AuthorizationRequestCreateResponse(
                    state, "tx-" + state, details, Instant.now().toEpochMilli() + 60_000,
                    jwt ? kid : null,
                    jwt ? wrapper.wrap(verifierKey.toJSONString(), kid) : null,
                    jwt ? verifierKey.toPublicJWK().toJSONString() : null);
            when(authorizationRequestCreateResponseRepository.findById(state)).thenReturn(Optional.of(request));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(state))
                    .thenReturn(new VPRequestStatusDto(VPRequestStatus.ACTIVE));
            if (jwt) {
                when(authorizationRequestCreateResponseRepository.findByResponseEncryptionKid(kid))
                        .thenReturn(Optional.of(request));
            }
            return request;
        }

        private void submitPlain(String state, int i) {
            service.submitVerifiablePresentation(null, state, "access_denied", "attempt-" + i,
                    Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty());
        }

        private void submitEncrypted(String state, int i) throws Exception {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("state", state);
            claims.put("error", "access_denied");
            claims.put("error_description", "attempt-" + i);
            JWEObject jwe = new JWEObject(
                    new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, EncryptionMethod.A128GCM).keyID("kid-" + state).build(),
                    new Payload(claims));
            jwe.encrypt(new ECDHEncrypter(verifierKey.toECPublicKey()));
            service.submitEncryptedVerifiablePresentation(jwe.serialize(), null, null, null);
        }

        /** Runs THREADS attempts released together; returns null for an accepted attempt, else what it threw. */
        private Throwable[] race(Attempt attempt) throws Exception {
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(THREADS);
            java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(THREADS);
            try {
                List<java.util.concurrent.Future<Throwable>> futures = new ArrayList<>();
                for (int i = 0; i < THREADS; i++) {
                    final int attemptNumber = i;
                    futures.add(pool.submit(() -> {
                        start.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        try {
                            attempt.run(attemptNumber);
                            return null;
                        } catch (Throwable t) {
                            return t;
                        }
                    }));
                }
                Throwable[] outcomes = new Throwable[THREADS];
                for (int i = 0; i < THREADS; i++) {
                    outcomes[i] = futures.get(i).get(30, java.util.concurrent.TimeUnit.SECONDS);
                }
                return outcomes;
            } finally {
                pool.shutdownNow();
            }
        }

        private void assertOnlyOneAccepted(String state, Throwable[] outcomes) {
            List<Integer> accepted = new ArrayList<>();
            for (int i = 0; i < outcomes.length; i++) {
                if (outcomes[i] == null) {
                    accepted.add(i);
                } else {
                    assertInstanceOf(VPAlreadySubmittedException.class, outcomes[i],
                            "attempt " + i + " failed with " + outcomes[i]);
                }
            }
            assertEquals(1, accepted.size(), "exactly one attempt must be accepted");
            assertEquals(1, table.keySet().stream().filter(state::equals).count());
            // the stored row is the accepted attempt's, never overwritten by a later one
            assertEquals("attempt-" + accepted.getFirst(), table.get(state).getErrorDescription());
            verify(verifiablePresentationRequestService, times(1)).invokeVpRequestStatusListener(state);
        }

        // ---- direct_post ----

        @Test
        void should_rejectSecondAndKeepFirst_when_directPostSubmissionFollowsStaleRead() throws Exception {
            storeRequest("plain-seq", Constants.RESPONSE_MODE_DIRECT_POST);

            submitPlain("plain-seq", 0);
            assertThrows(VPAlreadySubmittedException.class, () -> submitPlain("plain-seq", 1));

            assertEquals("attempt-0", table.get("plain-seq").getErrorDescription());
            verify(verifiablePresentationRequestService, times(1)).invokeVpRequestStatusListener("plain-seq");
        }

        @Test
        void should_acceptOnlyOne_when_directPostSubmissionsAreConcurrent() throws Exception {
            for (int round = 0; round < ROUNDS; round++) {
                String state = "plain-" + round;
                storeRequest(state, Constants.RESPONSE_MODE_DIRECT_POST);

                assertOnlyOneAccepted(state, race(i -> submitPlain(state, i)));
            }
        }

        // ---- direct_post.jwt ----

        @Test
        void should_rejectSecondKeepFirstAndClearKeyOnce_when_directPostJwtSubmissionFollowsStaleRead() throws Exception {
            storeRequest("jwt-seq", Constants.RESPONSE_MODE_DIRECT_POST_JWT);

            submitEncrypted("jwt-seq", 0);
            assertThrows(VPAlreadySubmittedException.class, () -> submitEncrypted("jwt-seq", 1));

            assertEquals("attempt-0", table.get("jwt-seq").getErrorDescription());
            verify(verifiablePresentationRequestService, times(1)).invokeVpRequestStatusListener("jwt-seq");
            // only the winner clears the one-time key; a failed save never does
            verify(authorizationRequestCreateResponseRepository, times(1)).clearResponseEncryptionPrivateKey("jwt-seq");
        }

        @Test
        void should_acceptOnlyOne_when_directPostJwtSubmissionsAreConcurrent() throws Exception {
            for (int round = 0; round < ROUNDS; round++) {
                String state = "jwt-" + round;
                storeRequest(state, Constants.RESPONSE_MODE_DIRECT_POST_JWT);

                assertOnlyOneAccepted(state, race(i -> submitEncrypted(state, i)));
                verify(authorizationRequestCreateResponseRepository, times(1)).clearResponseEncryptionPrivateKey(state);
            }
        }
    }

    // =====================================================================================
    // Another pod / after a restart. The only things shared between pods are the request row in
    // the database and the configured wrapping key; every other component is rebuilt per pod.
    // Pods with the same wrapping key can serve each other's requests. A pod whose wrapping key
    // differs from the creating pod's must fail with an error and leave the request untouched;
    // there is deliberately no success path between pods with different wrapping keys.
    // The wrapping keys are random (never the all-zero constant used elsewhere), so "different"
    // really is different.
    // =====================================================================================

    @Nested
    class AcrossPodsAndRestarts {

        private static final String STATE = "pods-state";
        private static final String CLIENT_ID =
                Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";

        /** Everything a pod builds at startup from its configuration. */
        private record Pod(DirectPostJwtKeyServiceImpl keyService, VerifiablePresentationSubmissionServiceImpl service) {}

        private String wrappingKeyA;
        private String wrappingKeyB;
        private io.inji.verify.services.DirectPostJwtKeyService.DirectPostJwtKey key;

        private static String randomWrappingKey() {
            byte[] bytes = new byte[32];
            new java.security.SecureRandom().nextBytes(bytes);
            return Base64.getEncoder().encodeToString(bytes);
        }

        private Pod startPod(String wrappingKey) {
            PrivateKeyWrapper wrapper = new PrivateKeyWrapper(wrappingKey);
            DirectPostJwtKeyServiceImpl keyService = new DirectPostJwtKeyServiceImpl(wrapper, "A128GCM,A256GCM");
            VerifiablePresentationSubmissionServiceImpl service = new VerifiablePresentationSubmissionServiceImpl(
                    vpSubmissionRepository, credentialsVerifier, presentationVerifier,
                    verifiablePresentationRequestService, vcVerificationService, pixelPass,
                    authorizationRequestCreateResponseRepository, gson, validator, new ObjectMapper(),
                    dcqlValidator, vcSubmissionService, decrypterFor(keyService), keyService);
            return new Pod(keyService, service);
        }

        /** The request row as the database holds it: plain strings, rebuilt on every read. */
        private AuthorizationRequestCreateResponse rowFromDatabase() {
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    CLIENT_ID, null, null, "nonce", "https://resp.example/post", false, false,
                    Constants.RESPONSE_MODE_DIRECT_POST_JWT, null);
            return new AuthorizationRequestCreateResponse(STATE, "tx", details,
                    Instant.now().toEpochMilli() + 60_000, key.kid(), key.wrappedPrivateKey(), key.publicJwk());
        }

        @BeforeEach
        void createRequestOnPodA() {
            wrappingKeyA = randomWrappingKey();
            wrappingKeyB = randomWrappingKey();
            assertNotEquals(wrappingKeyA, wrappingKeyB);
            // pod A creates the request; from here on only the stored strings and the config are shared
            key = startPod(wrappingKeyA).keyService().generateKey();

            when(authorizationRequestCreateResponseRepository.findByResponseEncryptionKid(key.kid()))
                    .thenAnswer(invocation -> Optional.of(rowFromDatabase()));
            when(authorizationRequestCreateResponseRepository.findById(STATE))
                    .thenAnswer(invocation -> Optional.of(rowFromDatabase()));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE))
                    .thenReturn(new VPRequestStatusDto(VPRequestStatus.ACTIVE));
        }

        /** What the wallet sends: encrypted to the public JWK the request advertised. */
        private String walletResponse() throws Exception {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("state", STATE);
            claims.put("error", "access_denied");
            claims.put("error_description", "from-the-wallet");
            JWEHeader header = new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, EncryptionMethod.A128GCM)
                    .keyID(key.kid()).build();
            JWEObject jwe = new JWEObject(header, new Payload(claims));
            jwe.encrypt(new ECDHEncrypter(ECKey.parse(key.publicJwk()).toECPublicKey()));
            return jwe.serialize();
        }

        private void assertAcceptedOnce() {
            ArgumentCaptor<VPSubmission> saved = ArgumentCaptor.forClass(VPSubmission.class);
            verify(vpSubmissionRepository).save(saved.capture());
            assertEquals(STATE, saved.getValue().getRequestId());
            assertEquals("from-the-wallet", saved.getValue().getErrorDescription());
            verify(authorizationRequestCreateResponseRepository).clearResponseEncryptionPrivateKey(STATE);
        }

        private void assertRequestUntouched() {
            verify(vpSubmissionRepository, never()).save(any());
            verify(authorizationRequestCreateResponseRepository, never()).clearResponseEncryptionPrivateKey(any());
            verify(verifiablePresentationRequestService, never()).invokeVpRequestStatusListener(any());
        }

        @Test
        void should_decrypt_when_anotherPodHasSameWrappingKey() throws Exception {
            Pod podB = startPod(wrappingKeyA);

            podB.service().submitEncryptedVerifiablePresentation(walletResponse(), null, null, null);

            assertAcceptedOnce();
        }

        @Test
        void should_decryptKeyGeneratedBeforeRestart_when_podRestartedAfterFailedAttempt() throws Exception {
            Pod podA = startPod(wrappingKeyA);
            String response = walletResponse();
            String[] parts = response.split("\\.", -1);
            byte[] tag = com.nimbusds.jose.util.Base64URL.from(parts[4]).decode();
            tag[0] ^= 0x01;
            parts[4] = com.nimbusds.jose.util.Base64URL.encode(tag).toString();
            assertThrows(InvalidJweResponseException.class,
                    () -> podA.service().submitEncryptedVerifiablePresentation(String.join(".", parts), null, null, null));
            assertRequestUntouched();

            // restart: every instance of pod A is gone; a new pod is built from the same configuration
            Pod restarted = startPod(wrappingKeyA);
            restarted.service().submitEncryptedVerifiablePresentation(response, null, null, null);

            assertAcceptedOnce();
        }

        @Test
        void should_failWithErrorAndLeaveRequestUntouched_when_podHasDifferentWrappingKey() throws Exception {
            Pod otherPod = startPod(wrappingKeyB);
            String response = walletResponse();

            assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> otherPod.service().submitEncryptedVerifiablePresentation(response, null, null, null));

            assertRequestUntouched();
        }

        @Test
        void should_neverSucceed_when_podWithDifferentWrappingKeyIsRetried() throws Exception {
            Pod otherPod = startPod(wrappingKeyB);
            String response = walletResponse();

            for (int attempt = 0; attempt < 3; attempt++) {
                assertThrows(ResponseEncryptionKeyUnavailableException.class,
                        () -> otherPod.service().submitEncryptedVerifiablePresentation(response, null, null, null));
            }
            // a restart of the mis-configured pod, still with its own key, changes nothing
            Pod otherPodRestarted = startPod(wrappingKeyB);
            assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> otherPodRestarted.service().submitEncryptedVerifiablePresentation(response, null, null, null));

            assertRequestUntouched();
        }
    }

    // =====================================================================================
    // The one-time response-encryption key after a submission.
    //   - saved submissions (accepted, or rejected by DCQL / audience / nonce): key is NULL, and
    //     replaying the same JWE is refused with VP_ALREADY_SUBMITTED;
    //   - rejections that save nothing (params, structure): the key is kept and the request stays
    //     open, so the wallet can retry.
    // The authorization-request repository is an in-memory row whose clear really sets the key to
    // null, so the tests check the key state, not just that a clear was requested. No database.
    // =====================================================================================

    @Nested
    class KeyClearedOnRejection {

        private static final String KID = "clear-kid";
        private static final String STATE = "clear-state";
        private static final String CLIENT_ID =
                Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";
        private static final String NONCE = "clear-nonce";
        private static final String VCT = "clear-vct";

        private ECKey verifierKey;
        private AuthorizationRequestCreateResponse row;
        private final Map<String, VPSubmission> table = new HashMap<>();
        private VerifiablePresentationSubmissionServiceImpl service;

        private static String b64(String json) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes());
        }

        @BeforeEach
        void inMemoryRepositories() {
            when(vpSubmissionRepository.save(any(VPSubmission.class))).thenAnswer(invocation -> {
                VPSubmission submission = invocation.getArgument(0);
                if (table.putIfAbsent(submission.getRequestId(), submission) != null) {
                    throw primaryKeyConflict("duplicate key");
                }
                return submission;
            });
            when(vpSubmissionRepository.existsById(any())).thenAnswer(inv -> table.containsKey(inv.<String>getArgument(0)));
            when(verifiablePresentationRequestService.getCurrentRequestStatus(STATE)).thenAnswer(invocation ->
                    new VPRequestStatusDto(table.containsKey(STATE) ? VPRequestStatus.VP_SUBMITTED : VPRequestStatus.ACTIVE));
            when(authorizationRequestCreateResponseRepository.clearResponseEncryptionPrivateKey(STATE))
                    .thenAnswer(invocation -> {
                        row.setResponseEncryptionPrivateKey(null);
                        return 1;
                    });
        }

        private void givenRequest(CredentialQueryDto query) throws Exception {
            verifierKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            byte[] wrappingKeyBytes = new byte[32];
            new java.security.SecureRandom().nextBytes(wrappingKeyBytes);
            PrivateKeyWrapper wrapper = new PrivateKeyWrapper(Base64.getEncoder().encodeToString(wrappingKeyBytes));
            AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                    CLIENT_ID, new DCQLQueryDto(List.of(query), null), null, NONCE, "https://resp.example/post",
                    false, false, Constants.RESPONSE_MODE_DIRECT_POST_JWT, null);
            row = new AuthorizationRequestCreateResponse(STATE, "tx", details, Instant.now().toEpochMilli() + 60_000,
                    KID, wrapper.wrap(verifierKey.toJSONString(), KID), verifierKey.toPublicJWK().toJSONString());
            when(authorizationRequestCreateResponseRepository.findById(STATE)).thenAnswer(invocation -> Optional.of(row));
            when(authorizationRequestCreateResponseRepository.findByResponseEncryptionKid(KID))
                    .thenAnswer(invocation -> Optional.of(row));
            DirectPostJwtKeyServiceImpl keyService = keyServiceFor(wrapper);
            service = new VerifiablePresentationSubmissionServiceImpl(vpSubmissionRepository, credentialsVerifier,
                    presentationVerifier, verifiablePresentationRequestService, vcVerificationService, pixelPass,
                    authorizationRequestCreateResponseRepository, gson, validator, new ObjectMapper(), dcqlValidator,
                    vcSubmissionService, decrypterFor(keyService), keyService);
            ReflectionTestUtils.setField(service, "kbJwtMaxAgeSeconds", 600L);
            assertNotNull(row.getResponseEncryptionPrivateKey(), "precondition: the key is stored");
        }

        private CredentialQueryDto ldpQuery() {
            return new CredentialQueryDto("vc1", "ldp_vc", new CredentialMetaDto(null, null, null), false, false, null, null);
        }

        private CredentialQueryDto sdJwtQuery() {
            return new CredentialQueryDto("sd1", "dc+sd-jwt",
                    new CredentialMetaDto(List.of(VCT), null, null), true, false, null, null);
        }

        private Map<String, Object> ldpVc() {
            Map<String, Object> vc = new LinkedHashMap<>();
            vc.put("type", List.of("VerifiableCredential"));
            vc.put("credentialSubject", Map.of("name", "Alice"));
            return vc;
        }

        private String sdJwt(boolean withCnf, String aud, String nonce) {
            long now = System.currentTimeMillis() / 1000;
            String payload = withCnf ? "{\"vct\":\"" + VCT + "\",\"cnf\":{\"kid\":\"k1\"}}" : "{\"vct\":\"" + VCT + "\"}";
            return b64("{\"typ\":\"dc+sd-jwt\"}") + "." + b64(payload) + "." + b64("sig")
                    + "~" + b64("{\"typ\":\"kb+jwt\"}") + "."
                    + b64("{\"nonce\":\"" + nonce + "\",\"aud\":\"" + aud + "\",\"iat\":" + now + "}")
                    + "." + b64("kbsig");
        }

        /** Encrypts the given claims to the request's public key, as the wallet would. */
        private String encrypt(Map<String, Object> claims) throws Exception {
            JWEObject jwe = new JWEObject(
                    new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, EncryptionMethod.A128GCM).keyID(KID).build(),
                    new Payload(claims));
            jwe.encrypt(new ECDHEncrypter(verifierKey.toECPublicKey()));
            return jwe.serialize();
        }

        private Map<String, Object> claims(Object vpToken) {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("state", STATE);
            claims.put("vp_token", vpToken);
            return claims;
        }

        private void submit(String jwe) {
            service.submitEncryptedVerifiablePresentation(jwe, null, null, null);
        }

        private void assertReplayRefusedAsAlreadySubmitted(String jwe) {
            VPRequestValidationException replay = assertThrows(VPRequestValidationException.class, () -> submit(jwe));
            assertEquals(ErrorCode.VP_ALREADY_SUBMITTED, replay.getErrorCode());
        }

        /** A rejection that is saved: error code stored, key NULL, request closed to replays. */
        private void assertRejectionSavedAndKeyCleared(String jwe, ErrorCode expected) {
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class, () -> submit(jwe));

            assertEquals(expected, ex.getErrorCode());
            assertNotNull(table.get(STATE), "the rejection is stored");
            assertEquals(expected.name(), table.get(STATE).getError());
            assertNull(row.getResponseEncryptionPrivateKey(), "the key is NULL after the rejection");
            verify(verifiablePresentationRequestService, times(1)).invokeVpRequestStatusListener(STATE);
            assertReplayRefusedAsAlreadySubmitted(jwe);
        }

        /** A rejection that saves nothing: key kept, request still open, same answer on retry. */
        private void assertRejectionNotSavedAndKeyKept(String jwe, ErrorCode expected) {
            for (int attempt = 0; attempt < 2; attempt++) {
                VPRequestValidationException ex = assertThrows(VPRequestValidationException.class, () -> submit(jwe));
                assertEquals(expected, ex.getErrorCode(), "a retry gets the same answer, not VP_ALREADY_SUBMITTED");
            }
            assertTrue(table.isEmpty(), "nothing is saved");
            assertNotNull(row.getResponseEncryptionPrivateKey(), "the key is kept");
            verify(vpSubmissionRepository, never()).save(any());
            verify(authorizationRequestCreateResponseRepository, never()).clearResponseEncryptionPrivateKey(any());
            verify(verifiablePresentationRequestService, never()).invokeVpRequestStatusListener(any());
        }

        // ---- positive flow ----

        @Test
        void should_clearKeyAndRefuseReplay_when_submissionIsAccepted() throws Exception {
            givenRequest(ldpQuery());
            String jwe = encrypt(claims(Map.of("vc1", List.of(ldpVc()))));

            submit(jwe);

            assertNotNull(table.get(STATE), "the submission is saved");
            assertNull(table.get(STATE).getError());
            assertNull(row.getResponseEncryptionPrivateKey(), "the key is NULL after the save");
            verify(verifiablePresentationRequestService, times(1)).invokeVpRequestStatusListener(STATE);
            assertReplayRefusedAsAlreadySubmitted(jwe);
        }

        // ---- A. saved rejections: key becomes NULL ----

        @Test
        void should_clearKeyAndRefuseReplay_when_dcqlRejection() throws Exception {
            givenRequest(ldpQuery());
            String jwe = encrypt(claims(Map.of("unknown_id", List.of(ldpVc()))));

            assertRejectionSavedAndKeyCleared(jwe, ErrorCode.VP_TOKEN_UNKNOWN_CREDENTIAL_ID);
        }

        @Test
        void should_clearKeyAndRefuseReplay_when_audienceRejection() throws Exception {
            givenRequest(sdJwtQuery());
            String jwe = encrypt(claims(Map.of("sd1", List.of(sdJwt(true, "https://wrong.example.com", NONCE)))));

            assertRejectionSavedAndKeyCleared(jwe, ErrorCode.CLIENT_ID_VALIDATION_FAILED);
        }

        @Test
        void should_clearKeyAndRefuseReplay_when_nonceRejection() throws Exception {
            givenRequest(sdJwtQuery());
            String jwe = encrypt(claims(Map.of("sd1", List.of(sdJwt(true, CLIENT_ID, "wrong-nonce")))));

            assertRejectionSavedAndKeyCleared(jwe, ErrorCode.NONCE_VALIDATION_FAILED);
        }

        /** Caught by the DCQL validator (step 5), so it is a saved rejection, not an unsaved malformed-token one. */
        @Test
        void should_saveDcqlRejectionClearKeyAndRefuseReplay_when_sdJwtMissingCnf() throws Exception {
            givenRequest(sdJwtQuery());
            String jwe = encrypt(claims(Map.of("sd1", List.of(sdJwt(false, CLIENT_ID, NONCE)))));

            assertRejectionSavedAndKeyCleared(jwe, ErrorCode.VP_TOKEN_SD_JWT_MISSING_CNF);
        }

        // ---- E. rejections that save nothing: key kept ----

        @Test
        void should_keepKeyAndSaveNothing_when_vpTokenIsStructurallyInvalid() throws Exception {
            givenRequest(ldpQuery());
            // a credential id with an empty array is refused before the DCQL step
            String jwe = encrypt(claims(Map.of("vc1", List.of())));

            assertRejectionNotSavedAndKeyKept(jwe, ErrorCode.VP_TOKEN_ARRAYS_MUST_HAVE_ELEMENTS);
        }

        @Test
        void should_keepKeyAndSaveNothing_when_vpTokenIsGivenTogetherWithError() throws Exception {
            givenRequest(ldpQuery());
            Map<String, Object> claims = claims(Map.of("vc1", List.of(ldpVc())));
            claims.put("error", "access_denied");
            String jwe = encrypt(claims);

            assertRejectionNotSavedAndKeyKept(jwe, ErrorCode.BOTH_VP_TOKEN_AND_ERROR_NOT_ALLOWED);
        }
    }
}

