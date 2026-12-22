package io.inji.verify.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.shaded.gson.Gson;
import com.upokecenter.cbor.CBORObject;
import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.dto.core.ErrorDto;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.dto.result.CredentialResultsDto;
import io.inji.verify.dto.result.DcqlTokensDto;
import io.inji.verify.dto.result.VPVerificationResultDto;
import io.inji.verify.dto.result.VerificationRequestDto;
import io.inji.verify.dto.submission.VPTokenResultDto;
import io.inji.verify.dto.verification.SchemaAndSignatureCheckDto;
import io.inji.verify.dto.verification.VCVerificationRequestDto;
import io.inji.verify.dto.verification.VCVerificationResultDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.enums.VPResultStatus;
import io.inji.verify.exception.InvalidVpTokenException;
import io.inji.verify.mdoc.MdocDeviceResponse;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.models.VPSubmission;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import io.inji.verify.repository.VPSubmissionRepository;
import io.inji.verify.services.DirectPostJwtKeyService;
import io.inji.verify.services.VCSubmissionService;
import io.inji.verify.shared.Constants;
import io.inji.verify.utils.JweResponseDecrypter;
import io.inji.verify.validator.DcqlValidator;
import io.mosip.pixelpass.PixelPass;
import io.mosip.vercred.vcverifier.CredentialsVerifier;
import io.mosip.vercred.vcverifier.PresentationVerifier;
import io.mosip.vercred.vcverifier.constants.CredentialFormat;
import io.mosip.vercred.vcverifier.data.CredentialVerificationSummary;
import io.mosip.vercred.vcverifier.data.VerificationResult;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static io.inji.verify.testsupport.MdocTestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Result processing of mso_mdoc presentations: per-document results, holder proof, routing. */
class VerifiablePresentationSubmissionServiceMdocTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TXN = "txn_1";
    private static final String REQ = "req_1";

    private VPSubmissionRepository vpSubmissionRepository;
    private VerifiablePresentationRequestServiceImpl requestService;
    private VCVerificationServiceImpl vcVerificationService;
    private CredentialsVerifier credentialsVerifier;
    private PresentationVerifier presentationVerifier;
    private AuthorizationRequestCreateResponseRepository authorizationRepository;
    private VerifiablePresentationSubmissionServiceImpl service;

    @BeforeEach
    void setUp() {
        vpSubmissionRepository = mock(VPSubmissionRepository.class);
        requestService = mock(VerifiablePresentationRequestServiceImpl.class);
        vcVerificationService = mock(VCVerificationServiceImpl.class);
        credentialsVerifier = mock(CredentialsVerifier.class);
        presentationVerifier = mock(PresentationVerifier.class);
        authorizationRepository = mock(AuthorizationRequestCreateResponseRepository.class);
        service = new VerifiablePresentationSubmissionServiceImpl(vpSubmissionRepository, credentialsVerifier,
                presentationVerifier, requestService, vcVerificationService, mock(PixelPass.class),
                authorizationRepository, new Gson(), mock(Validator.class), MAPPER,
                new DcqlValidator(), mock(VCSubmissionService.class), mock(JweResponseDecrypter.class),
                mock(DirectPostJwtKeyService.class));
        issuerProof(true);
    }

    private void issuerProof(boolean valid) {
        SchemaAndSignatureCheckDto check = new SchemaAndSignatureCheckDto(valid,
                valid ? null : new ErrorDto("ERR_INVALID_MSO", "issuer signature invalid"));
        when(vcVerificationService.verifyV2(any(VCVerificationRequestDto.class), anyBoolean()))
                .thenReturn(new VCVerificationResultDto(valid, check, null, List.of(),
                        Map.of(MDL_NAMESPACE, Map.of("family_name", "Doe"))));
    }

    private static DCQLQueryDto mdlQuery(String extra) throws Exception {
        return MAPPER.readValue("{\"credentials\":[{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\""
                + MDL_DOCTYPE + "\"},\"claims\":[{\"path\":[\"" + MDL_NAMESPACE + "\",\"family_name\"]}]"
                + (extra != null ? "," + extra : "") + "}]}", DCQLQueryDto.class);
    }

    private static AuthorizationRequestCreateResponse recorded(DCQLQueryDto query, String nonce, String publicJwk) {
        AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(CLIENT_ID, query, null, nonce,
                RESPONSE_URI, false, false, Constants.RESPONSE_MODE_DIRECT_POST_JWT, null);
        return new AuthorizationRequestCreateResponse(REQ, TXN, details, Long.MAX_VALUE, "kid", null, publicJwk);
    }

    private VPVerificationResultDto resultsFor(AuthorizationRequestCreateResponse request, String vpToken) {
        when(requestService.getLatestRequestIdFor(TXN)).thenReturn(List.of(REQ));
        when(requestService.getLatestAuthorizationRequestFor(TXN)).thenReturn(request);
        when(vpSubmissionRepository.findAllById(List.of(REQ)))
                .thenReturn(List.of(new VPSubmission(REQ, vpToken, null, null, null, null, null, false)));
        VerificationRequestDto verificationRequest = new VerificationRequestDto();
        verificationRequest.setIncludeClaims(true);
        return service.getVPResultV2(verificationRequest, TXN);
    }

    private static String token(String id, String... entries) throws Exception {
        var node = MAPPER.createObjectNode();
        var array = node.putArray(id);
        for (String e : entries) {
            array.add(e);
        }
        return MAPPER.writeValueAsString(node);
    }

    private static CBORObject mdl() {
        return document().element(MDL_NAMESPACE, "family_name", "Doe").build();
    }

    @Test
    void singleDocument_isVerified_withHolderBindingPopulated_andCredentialKeptAsReceived() throws Exception {
        String deviceResponse = deviceResponse(mdl());
        VPVerificationResultDto result = resultsFor(recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK), token("mdl", deviceResponse));

        assertTrue(result.isAllChecksSuccessful());
        assertEquals(1, result.getCredentialResults().size());
        CredentialResultsDto credential = result.getCredentialResults().get(0);
        assertEquals(deviceResponse, credential.getVerifiableCredential());
        assertNotNull(credential.getHolderProofCheck());
        assertTrue(credential.getHolderProofCheck().isValid());
        assertEquals(Map.of(MDL_NAMESPACE, Map.of("family_name", "Doe")), credential.getClaims());
        verifyNoInteractions(presentationVerifier);
    }

    @Test
    void issuerProof_runsOnTheDocumentThroughTheExistingVerifier_withoutKbJwt() throws Exception {
        String deviceResponse = deviceResponse(mdl());
        resultsFor(recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK), token("mdl", deviceResponse));
        ArgumentCaptor<VCVerificationRequestDto> captor = ArgumentCaptor.forClass(VCVerificationRequestDto.class);
        verify(vcVerificationService).verifyV2(captor.capture(), eq(false));
        assertEquals(deviceResponse, captor.getValue().getVerifiableCredential());
    }

    @Test
    void severalDocuments_inOneContainerAndAcrossEntries_giveOneResultEach() throws Exception {
        VPVerificationResultDto result = resultsFor(recorded(mdlQuery("\"multiple\":true"), NONCE, ENCRYPTION_PUBLIC_JWK),
                token("mdl", deviceResponse(mdl(), mdl()), deviceResponse(mdl())));

        assertEquals(3, result.getCredentialResults().size());
        assertTrue(result.isAllChecksSuccessful());
        for (CredentialResultsDto credential : result.getCredentialResults()) {
            assertTrue(credential.getHolderProofCheck().isValid());
            // Each result carries a DeviceResponse holding just its own document.
            assertEquals(1, MdocDeviceResponse.parse(credential.getVerifiableCredential()).getDocuments().size());
        }
        verify(vcVerificationService, times(3)).verifyV2(any(), eq(false));
    }

    @Test
    void replayedResponse_forAnotherNonce_failsHolderBinding() throws Exception {
        VPVerificationResultDto result = resultsFor(recorded(mdlQuery(null), "another-nonce-0123456789", ENCRYPTION_PUBLIC_JWK),
                token("mdl", deviceResponse(mdl())));

        assertFalse(result.isAllChecksSuccessful());
        CredentialResultsDto credential = result.getCredentialResults().get(0);
        assertFalse(credential.getHolderProofCheck().isValid());
        assertEquals(ErrorCode.MDOC_DEVICE_SIGNATURE_INVALID.getErrorCode(), credential.getHolderProofCheck().getError().getErrorCode());
        // The issuer proof is reported on its own and is unaffected.
        assertTrue(credential.getSchemaAndSignatureCheck().isValid());
    }

    @Test
    void encryptionKeyNoLongerRecorded_failsNamingThatCause() throws Exception {
        VPVerificationResultDto result = resultsFor(recorded(mdlQuery(null), NONCE, null), token("mdl", deviceResponse(mdl())));

        CredentialResultsDto credential = result.getCredentialResults().get(0);
        assertFalse(credential.getHolderProofCheck().isValid());
        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_KEY_UNAVAILABLE.getErrorCode(),
                credential.getHolderProofCheck().getError().getErrorCode());
        assertFalse(result.isAllChecksSuccessful());
    }

    @Test
    void holderBindingWaived_leavesTheFieldAbsent_notPassed() throws Exception {
        VPVerificationResultDto result = resultsFor(
                recorded(mdlQuery("\"require_cryptographic_holder_binding\":false"), NONCE, ENCRYPTION_PUBLIC_JWK),
                token("mdl", deviceResponse(document().withoutDeviceSigned().element(MDL_NAMESPACE, "family_name", "Doe").build())));

        CredentialResultsDto credential = result.getCredentialResults().get(0);
        assertNull(credential.getHolderProofCheck());
        assertTrue(result.isAllChecksSuccessful());
    }

    @Test
    void failedIssuerProof_failsTheResult_evenWithAValidHolderProof() throws Exception {
        issuerProof(false);
        VPVerificationResultDto result = resultsFor(recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK), token("mdl", deviceResponse(mdl())));

        CredentialResultsDto credential = result.getCredentialResults().get(0);
        assertTrue(credential.getHolderProofCheck().isValid());
        assertFalse(credential.isAllChecksSuccessful());
        assertFalse(result.isAllChecksSuccessful());
    }

    @Test
    void mdocRequestedAlongsideSdJwt_returnsBothInOneResultSet() throws Exception {
        DCQLQueryDto query = MAPPER.readValue("{\"credentials\":["
                + "{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\"" + MDL_DOCTYPE + "\"},"
                + "\"claims\":[{\"path\":[\"" + MDL_NAMESPACE + "\",\"family_name\"]}]},"
                + "{\"id\":\"pid\",\"format\":\"dc+sd-jwt\",\"meta\":{\"vct_values\":[\"pid\"]},\"require_cryptographic_holder_binding\":false}]}",
                DCQLQueryDto.class);
        String header = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"ES256\",\"typ\":\"dc+sd-jwt\"}".getBytes());
        String sdJwt = header + ".eyJ2Y3QiOiJwaWQifQ.c2ln~";
        var node = MAPPER.createObjectNode();
        node.putArray("mdl").add(deviceResponse(mdl()));
        node.putArray("pid").add(sdJwt);

        VPVerificationResultDto result = resultsFor(recorded(query, NONCE, ENCRYPTION_PUBLIC_JWK), MAPPER.writeValueAsString(node));

        assertEquals(2, result.getCredentialResults().size());
        assertTrue(result.getCredentialResults().stream().anyMatch(r -> sdJwt.equals(r.getVerifiableCredential())));
        assertTrue(result.getCredentialResults().stream().anyMatch(r -> r.getHolderProofCheck() != null && r.getHolderProofCheck().isValid()));
    }

    @Test
    void extractDcqlTokens_routesADeviceResponseByTheQueryFormat_neverAsSdJwtOrLdp() throws Exception {
        String deviceResponse = deviceResponse(mdl());
        DcqlTokensDto tokens = service.extractDcqlTokens(token("mdl", deviceResponse),
                recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK).getAuthorizationDetails());

        assertEquals(List.of(deviceResponse), tokens.getMdocTokens().get("mdl"));
        assertTrue(tokens.getSdJwtTokens().isEmpty());
        assertTrue(tokens.getLdpVpTokens().isEmpty());
        assertTrue(tokens.getLdpVcTokens().isEmpty());
    }

    @Test
    void extractDcqlTokens_refusesAnMdocEntryThatIsNotADeviceResponse() throws Exception {
        AuthorizationRequestResponseDto details = recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK).getAuthorizationDetails();
        assertThrows(InvalidVpTokenException.class, () -> service.extractDcqlTokens(token("mdl", "eyJhbGciOiJFUzI1NiJ9.e30.c2ln~"), details));
    }

    private void activeRequest(AuthorizationRequestCreateResponse request) {
        when(requestService.getCurrentRequestStatus(REQ))
                .thenReturn(new io.inji.verify.dto.authorizationrequest.VPRequestStatusDto(io.inji.verify.enums.VPRequestStatus.ACTIVE));
        when(authorizationRepository.findById(REQ)).thenReturn(java.util.Optional.of(request));
    }

    @Test
    void submission_ofAConformingDeviceResponse_isAcceptedThroughTheExistingPipeline() throws Exception {
        activeRequest(recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK));

        service.submitVerifiablePresentation(token("mdl", deviceResponse(mdl())), REQ, null, null,
                Constants.RESPONSE_MODE_DIRECT_POST_JWT, java.util.Optional.empty());

        ArgumentCaptor<VPSubmission> saved = ArgumentCaptor.forClass(VPSubmission.class);
        verify(vpSubmissionRepository).save(saved.capture());
        assertNull(saved.getValue().getError());
        verify(requestService).invokeVpRequestStatusListener(REQ);
        verifyNoInteractions(vcVerificationService, credentialsVerifier, presentationVerifier);
    }

    @Test
    void submission_violatingTheQuery_isRefusedBeforeAnyCryptography_andRecordedAsRejected() throws Exception {
        activeRequest(recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK));
        String unrequested = deviceResponse(document()
                .element(MDL_NAMESPACE, "family_name", "Doe")
                .element(MDL_NAMESPACE, "portrait", new byte[]{1}).build());

        io.inji.verify.exception.VPRequestValidationException e = assertThrows(io.inji.verify.exception.VPRequestValidationException.class,
                () -> service.submitVerifiablePresentation(token("mdl", unrequested), REQ, null, null,
                        Constants.RESPONSE_MODE_DIRECT_POST_JWT, java.util.Optional.empty()));
        assertEquals(ErrorCode.VP_TOKEN_MDOC_UNREQUESTED_CLAIM, e.getErrorCode());

        ArgumentCaptor<VPSubmission> saved = ArgumentCaptor.forClass(VPSubmission.class);
        verify(vpSubmissionRepository).save(saved.capture());
        assertEquals(ErrorCode.VP_TOKEN_MDOC_UNREQUESTED_CLAIM.name(), saved.getValue().getError());
        verifyNoInteractions(vcVerificationService, credentialsVerifier, presentationVerifier);
    }

    @Test
    void submission_withANonZeroWalletStatus_isRefusedCarryingIt() throws Exception {
        activeRequest(recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK));
        io.inji.verify.exception.VPRequestValidationException e = assertThrows(io.inji.verify.exception.VPRequestValidationException.class,
                () -> service.submitVerifiablePresentation(token("mdl", deviceResponse("1.0", 10, null)), REQ, null, null,
                        Constants.RESPONSE_MODE_DIRECT_POST_JWT, java.util.Optional.empty()));
        assertEquals(ErrorCode.VP_TOKEN_MDOC_STATUS_ERROR, e.getErrorCode());
        assertTrue(e.getMessage().contains("status 10"));
    }

    @Test
    void legacyV1Result_reportsAFailedHolderProofAsFailed() throws Exception {
        VerificationResult verificationResult = mock(VerificationResult.class);
        when(verificationResult.getVerificationStatus()).thenReturn(true);
        when(verificationResult.getVerificationErrorCode()).thenReturn("");
        CredentialVerificationSummary summary = mock(CredentialVerificationSummary.class);
        when(summary.getVerificationResult()).thenReturn(verificationResult);
        when(summary.getCredentialStatus()).thenReturn(Map.of());
        when(credentialsVerifier.verifyAndGetCredentialStatus(anyString(), eq(CredentialFormat.MSO_MDOC), anyList(), eq(false), anyBoolean()))
                .thenReturn(summary);

        when(requestService.getLatestRequestIdFor(TXN)).thenReturn(List.of(REQ));
        when(vpSubmissionRepository.findAllById(List.of(REQ)))
                .thenReturn(List.of(new VPSubmission(REQ, token("mdl", deviceResponse(mdl())), null, null, null, null, null, false)));

        when(requestService.getLatestAuthorizationRequestFor(TXN)).thenReturn(recorded(mdlQuery(null), NONCE, ENCRYPTION_PUBLIC_JWK));
        assertEquals(VPResultStatus.SUCCESS, ((VPTokenResultDto) service.getVPResult(TXN)).getVpResultStatus());

        when(requestService.getLatestAuthorizationRequestFor(TXN)).thenReturn(recorded(mdlQuery(null), "replayed-nonce-0123456789", ENCRYPTION_PUBLIC_JWK));
        assertEquals(VPResultStatus.FAILED, ((VPTokenResultDto) service.getVPResult(TXN)).getVpResultStatus());
    }
}
