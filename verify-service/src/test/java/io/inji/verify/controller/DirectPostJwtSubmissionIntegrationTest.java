package io.inji.verify.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.ECDHEncrypter;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.dto.dcql.CredentialMetaDto;
import io.inji.verify.dto.dcql.CredentialQueryDto;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.models.VPSubmission;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import io.inji.verify.repository.VPSubmissionRepository;
import io.inji.verify.shared.Constants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Posts to the real {@code direct_post.jwt} endpoint through the whole stack: servlet filters
 * (size limit + body-backed parameters) -> controller -> real service, JWE decrypter and key
 * wrapper -> in-memory HSQLDB (the "local" profile). Nothing is mocked.
 */
@SpringBootTest(properties = {
        "inji.verify.response-encryption.wrapping-key=" + DirectPostJwtSubmissionIntegrationTest.WRAPPING_KEY,
        "server.tomcat.max-http-form-post-size=" + DirectPostJwtSubmissionIntegrationTest.MAX_FORM_BYTES
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
class DirectPostJwtSubmissionIntegrationTest {

    // base64 of 32 zero bytes
    static final String WRAPPING_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    static final int MAX_FORM_BYTES = 8192;

    private static final String CONTEXT_PATH = "/v1/verify";
    private static final String CLIENT_ID =
            Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private PrivateKeyWrapper privateKeyWrapper;
    @Autowired
    private AuthorizationRequestCreateResponseRepository requestRepository;
    @Autowired
    private VPSubmissionRepository submissionRepository;

    private MockHttpServletRequestBuilder directPostJwt(String formBody) {
        return post(CONTEXT_PATH + Constants.VP_DIRECT_POST_JWT_SUBMISSION_URI)
                .contextPath(CONTEXT_PATH)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content(formBody);
    }

    /** Stores a direct_post.jwt VP request wrapped under the same key the service unwraps with. */
    private ECKey givenStoredRequest(String requestId, String kid) throws Exception {
        ECKey verifierKey = new ECKeyGenerator(Curve.P_256).keyID(kid).generate();
        CredentialQueryDto query = new CredentialQueryDto("vc1", "ldp_vc",
                new CredentialMetaDto(null, null, null), false, false, null, null);
        AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                CLIENT_ID, new DCQLQueryDto(List.of(query), null), null, "nonce-" + requestId,
                "https://resp.example/post", false, false, Constants.RESPONSE_MODE_DIRECT_POST_JWT, null);
        requestRepository.save(new AuthorizationRequestCreateResponse(
                requestId, "tx-" + requestId, details, Instant.now().toEpochMilli() + 60_000, kid,
                privateKeyWrapper.wrap(verifierKey.toJSONString(), kid), verifierKey.toPublicJWK().toJSONString()));
        return verifierKey;
    }

    /** Encrypts {state, vp_token:{vc1:[credential]}} to the verifier key, as a wallet would. */
    private static String walletEncrypt(ECKey verifierKey, String kid, String state, Object credential) throws Exception {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("state", state);
        claims.put("vp_token", Map.of("vc1", List.of(credential)));
        JWEObject jwe = new JWEObject(
                new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, EncryptionMethod.A128GCM).keyID(kid).build(),
                new Payload(claims));
        jwe.encrypt(new ECDHEncrypter(verifierKey.toECPublicKey()));
        return jwe.serialize();
    }

    @Test
    void should_storeSubmission_when_encryptedResponseIsPostedToEndpoint() throws Exception {
        String requestId = "it-state-ok";
        String kid = "it-kid-ok";
        ECKey verifierKey = givenStoredRequest(requestId, kid);
        Map<String, Object> vc = new LinkedHashMap<>();
        vc.put("type", List.of("VerifiableCredential"));
        vc.put("credentialSubject", Map.of("name", "Alice"));
        String body = "response=" + walletEncrypt(verifierKey, kid, requestId, vc);

        mockMvc.perform(directPostJwt(body)).andExpect(status().isOk());

        VPSubmission submission = submissionRepository.findById(requestId).orElseThrow();
        assertNull(submission.getError());
        // the credential stored is the one the wallet encrypted
        JsonNode vpToken = objectMapper.readTree(submission.getVpToken());
        assertEquals(objectMapper.valueToTree(vc), vpToken.get("vc1").get(0));
        // the one-time decryption key is gone once the submission is stored
        assertNull(requestRepository.findById(requestId).orElseThrow().getResponseEncryptionPrivateKey());

        // the same response cannot be submitted twice
        MvcResult replay = mockMvc.perform(directPostJwt(body)).andExpect(status().isBadRequest()).andReturn();
        assertEquals(ErrorCode.VP_ALREADY_SUBMITTED.getErrorCode(),
                objectMapper.readTree(replay.getResponse().getContentAsString()).get("errorCode").asText());
    }

    @Test
    void should_return413AndStoreNothing_when_bodyExceedsFormPostLimit() throws Exception {
        String requestId = "it-state-big";
        String kid = "it-kid-big";
        ECKey verifierKey = givenStoredRequest(requestId, kid);
        String oversized = "response=" + walletEncrypt(verifierKey, kid, requestId, "x".repeat(MAX_FORM_BYTES));
        assertTrue(oversized.length() > MAX_FORM_BYTES);

        MvcResult result = mockMvc.perform(directPostJwt(oversized))
                .andExpect(status().isPayloadTooLarge()).andReturn();

        assertEquals(ErrorCode.RESPONSE_TOO_LARGE.getErrorCode(),
                objectMapper.readTree(result.getResponse().getContentAsString()).get("errorCode").asText());
        Optional<VPSubmission> stored = submissionRepository.findById(requestId);
        assertTrue(stored.isEmpty());
        // the request is still open: its decryption key was not consumed
        assertNotNull(requestRepository.findById(requestId).orElseThrow().getResponseEncryptionPrivateKey());
    }

    @Test
    void should_return400_when_responseIsSentWithAnotherParameter() throws Exception {
        String body = "response=a.b.c.d.e&state=it-state-extra";

        MvcResult result = mockMvc.perform(directPostJwt(body)).andExpect(status().isBadRequest()).andReturn();

        assertEquals(ErrorCode.UNKNOWN_PARAMETER.getErrorCode(),
                objectMapper.readTree(result.getResponse().getContentAsString()).get("errorCode").asText());
    }
}
