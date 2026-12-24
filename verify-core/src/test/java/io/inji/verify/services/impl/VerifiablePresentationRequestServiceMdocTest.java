package io.inji.verify.services.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.gen.OctetKeyPairGenerator;
import com.nimbusds.jwt.SignedJWT;
import io.inji.verify.dto.authorizationrequest.VPRequestCreateDto;
import io.inji.verify.dto.authorizationrequest.VPRequestResponseDto;
import io.inji.verify.dto.dcql.ClaimQueryDto;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import io.inji.verify.repository.VPSubmissionRepository;
import io.inji.verify.services.KeyManagementService;
import io.inji.verify.shared.Constants;
import io.inji.verify.testsupport.TestCertUtil;
import io.inji.verify.validator.DcqlValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Request creation for mso_mdoc: direct_post.jwt with a signed (DID or x509_san_dns) client, holder binding, intent_to_retain, client metadata. */
class VerifiablePresentationRequestServiceMdocTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TEST_WRAPPING_KEY = "VU38wtjQqpoYu4I4C/Uy9fcLcJmlpiNm6kgE9dRZRR0=";
    private static final String DID_CLIENT_ID = "decentralized_identifier:did:web:verify.example.com";
    // Matches service.x509SanDnsHost's default.
    private static final String X509_CLIENT_ID = "x509_san_dns:test.example.com";

    private AuthorizationRequestCreateResponseRepository repository;
    private KeyManagementService<OctetKeyPair> keyManagementService;
    private VerifiablePresentationRequestServiceImpl service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repository = mock(AuthorizationRequestCreateResponseRepository.class);
        keyManagementService = mock(KeyManagementService.class);
        when(repository.save(any(AuthorizationRequestCreateResponse.class))).thenAnswer(i -> i.getArgument(0));
        service = new VerifiablePresentationRequestServiceImpl(repository, mock(VPSubmissionRepository.class),
                keyManagementService, MAPPER, new DcqlValidator(),
                new DirectPostJwtKeyServiceImpl(new PrivateKeyWrapper(TEST_WRAPPING_KEY), "A128GCM,A256GCM"));
        service.verifyPublicKeyURI = "did:web:verify.example.com#key-0";
        service.verifyServiceBaseUrl = "https://verify.example.com/v1/verify";
    }

    private static DCQLQueryDto mdlQuery(String claimExtras) throws Exception {
        return mdlQuery(claimExtras, null);
    }

    private static DCQLQueryDto mdlQuery(String claimExtras, String credentialExtras) throws Exception {
        return MAPPER.readValue("{\"credentials\":["
                + "{\"id\":\"mdl\",\"format\":\"mso_mdoc\",\"meta\":{\"doctype_value\":\"org.iso.18013.5.1.mDL\"},"
                + (credentialExtras != null ? credentialExtras + "," : "")
                + "\"claims\":[{\"path\":[\"org.iso.18013.5.1\",\"family_name\"]" + (claimExtras != null ? "," + claimExtras : "") + "},"
                + "{\"path\":[\"org.iso.18013.5.1\",\"birth_date\"]}]},"
                + "{\"id\":\"pid\",\"format\":\"dc+sd-jwt\",\"meta\":{\"vct_values\":[\"pid\"]},"
                + "\"claims\":[{\"path\":[\"given_name\"],\"intent_to_retain\":true}]}]}", DCQLQueryDto.class);
    }

    private VPRequestResponseDto create(String clientId, String responseMode, DCQLQueryDto query) {
        return service.createAuthorizationRequest(
                new VPRequestCreateDto(clientId, "tx1", null, query, false, responseMode), Optional.empty());
    }

    private AuthorizationRequestCreateResponse saved() {
        ArgumentCaptor<AuthorizationRequestCreateResponse> captor = ArgumentCaptor.forClass(AuthorizationRequestCreateResponse.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @ParameterizedTest
    @ValueSource(strings = {Constants.RESPONSE_MODE_DIRECT_POST, Constants.RESPONSE_MODE_DC_API})
    void mdoc_withoutAnEncryptedResponse_isRefusedNamingTheRequirement(String responseMode) throws Exception {
        DCQLQueryDto query = mdlQuery(null);
        VPRequestValidationException e = assertThrows(VPRequestValidationException.class,
                () -> service.createAuthorizationRequest(new VPRequestCreateDto(DID_CLIENT_ID, "tx1", null, query, false, responseMode),
                        Optional.of("https://verify.example.com")));
        assertEquals(ErrorCode.MDOC_REQUIRES_ENCRYPTED_RESPONSE, e.getErrorCode());
        assertTrue(e.getMessage().contains("encrypted response"));
        verify(repository, never()).save(any());
    }

    @Test
    void mdoc_withoutAResponseMode_defaultsToDirectPost_andIsRefused() throws Exception {
        DCQLQueryDto query = mdlQuery(null);
        assertEquals(ErrorCode.MDOC_REQUIRES_ENCRYPTED_RESPONSE, assertThrows(VPRequestValidationException.class,
                () -> create(DID_CLIENT_ID, null, query)).getErrorCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"redirect_uri:https://verify.example.com/v1/verify/v2/vp-submission/direct-post", "pre-registered-client"})
    void mdoc_withAnUnsignedClient_isRefusedByTheExistingDirectPostJwtRule(String clientId) throws Exception {
        DCQLQueryDto query = mdlQuery(null);
        VPRequestValidationException e = assertThrows(VPRequestValidationException.class,
                () -> create(clientId, Constants.RESPONSE_MODE_DIRECT_POST_JWT, query));
        assertEquals(ErrorCode.DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID, e.getErrorCode());
        verify(repository, never()).save(any());
    }

    @Test
    void mdoc_withHolderBindingWaived_isRefusedNamingTheRequirement() throws Exception {
        DCQLQueryDto query = mdlQuery(null, "\"require_cryptographic_holder_binding\":false");
        VPRequestValidationException e = assertThrows(VPRequestValidationException.class,
                () -> create(DID_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, query));
        assertEquals(ErrorCode.MDOC_REQUIRES_HOLDER_BINDING, e.getErrorCode());
        assertTrue(e.getMessage().contains("requires holder binding"));
        verify(repository, never()).save(any());
    }

    @Test
    void mdoc_withHolderBindingRequiredExplicitly_isCreated() throws Exception {
        DCQLQueryDto query = mdlQuery(null, "\"require_cryptographic_holder_binding\":true");
        assertDoesNotThrow(() -> create(DID_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, query));
    }

    @Test
    void mdoc_withDirectPostJwtAndASignedClient_isCreated_andDeliveredByRequestUri() throws Exception {
        VPRequestResponseDto response = create(DID_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, mdlQuery(null));

        assertNotNull(response.getRequestUri());
        assertNull(response.getAuthorizationDetails(), "a signed request is never sent by value");
        AuthorizationRequestCreateResponse saved = saved();
        // #2272 needs these to verify the holder proof: client_id, nonce, response_uri and the encryption key.
        assertNotNull(saved.getResponseEncryptionPublicJwk(), "the key whose thumbprint enters the transcript is recorded");
        assertEquals(Constants.RESPONSE_MODE_DIRECT_POST_JWT, saved.getAuthorizationDetails().getResponseMode());
        assertEquals(DID_CLIENT_ID, saved.getAuthorizationDetails().getClientId());
        assertNotNull(saved.getAuthorizationDetails().getNonce());
        assertNotNull(saved.getAuthorizationDetails().getResponseUri());
    }

    @Test
    void mdoc_withDirectPostJwtAndAnX509SanDnsClient_isCreated_andDeliveredByRequestUri() throws Exception {
        when(keyManagementService.getCertificateChain()).thenReturn(new X509Certificate[]{
                TestCertUtil.generateSelfSignedCert(KeyPairGenerator.getInstance("Ed25519").generateKeyPair(), "test.example.com")});

        VPRequestResponseDto response = create(X509_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, mdlQuery(null));

        assertNotNull(response.getRequestUri());
        assertNull(response.getAuthorizationDetails(), "a signed request is never sent by value");
        AuthorizationRequestCreateResponse saved = saved();
        assertNotNull(saved.getResponseEncryptionPublicJwk());
        assertEquals(X509_CLIENT_ID, saved.getAuthorizationDetails().getClientId());
    }

    @Test
    void intentToRetain_isTrueOnEveryMdocClaim_evenWhenTheCallerSentFalse_andRemovedFromOtherFormats() throws Exception {
        create(DID_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, mdlQuery("\"intent_to_retain\":false"));

        DCQLQueryDto stored = saved().getAuthorizationDetails().getDcqlQuery();
        List<ClaimQueryDto> mdocClaims = stored.getCredentials().get(0).getClaims();
        assertTrue(mdocClaims.stream().allMatch(c -> Boolean.TRUE.equals(c.getIntentToRetain())));
        assertNull(stored.getCredentials().get(1).getClaims().get(0).getIntentToRetain());
    }

    @Test
    void signedRequestObject_carriesTheMdocQuery_andAdvertisesMsoMdoc() throws Exception {
        create(DID_CLIENT_ID, Constants.RESPONSE_MODE_DIRECT_POST_JWT, mdlQuery(null));
        AuthorizationRequestCreateResponse saved = saved();
        when(repository.findById(saved.getRequestId())).thenReturn(Optional.of(saved));
        when(keyManagementService.getKeyPair()).thenReturn(new OctetKeyPairGenerator(Curve.Ed25519).generate());

        var claims = SignedJWT.parse(service.getVPRequestJwt(saved.getRequestId())).getJWTClaimsSet();

        @SuppressWarnings("unchecked")
        Map<String, Object> mdl = (Map<String, Object>) ((List<Object>) claims.getJSONObjectClaim("dcql_query").get("credentials")).get(0);
        assertEquals("mso_mdoc", mdl.get("format"));
        assertEquals(Map.of("doctype_value", "org.iso.18013.5.1.mDL"), mdl.get("meta"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mdlClaims = (List<Map<String, Object>>) mdl.get("claims");
        assertTrue(mdlClaims.stream().allMatch(c -> Boolean.TRUE.equals(c.get("intent_to_retain"))));

        @SuppressWarnings("unchecked")
        Map<String, Object> formats = (Map<String, Object>) claims.getJSONObjectClaim("client_metadata").get("vp_formats_supported");
        assertEquals(Map.of("issuerauth_alg_values", List.of(-7L), "deviceauth_alg_values", List.of(-7L)), formats.get("mso_mdoc"));
        assertEquals(Constants.RESPONSE_MODE_DIRECT_POST_JWT, claims.getStringClaim("response_mode"));
    }

    @Test
    void requestsWithoutMdoc_areUnaffected() throws Exception {
        DCQLQueryDto sdJwtOnly = MAPPER.readValue(
                "{\"credentials\":[{\"id\":\"pid\",\"format\":\"dc+sd-jwt\",\"meta\":{\"vct_values\":[\"pid\"]}}]}", DCQLQueryDto.class);
        assertDoesNotThrow(() -> create("pre-registered-client", Constants.RESPONSE_MODE_DIRECT_POST, sdJwtOnly));
    }
}
