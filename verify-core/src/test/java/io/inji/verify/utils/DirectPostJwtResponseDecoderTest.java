package io.inji.verify.utils;

import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.ECDHEncrypter;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.InvalidDirectPostJwtResponseException;
import io.inji.verify.exception.InvalidEncryptedResponseException;
import io.inji.verify.exception.ResponseEncryptionKeyUnavailableException;
import io.inji.verify.exception.ResponseEncryptionNotConfiguredException;
import io.inji.verify.exception.SignedResponseNotAllowedException;
import io.inji.verify.exception.UnsupportedResponseEncryptionException;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.key.PrivateKeyWrapper;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import io.inji.verify.shared.Constants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Uses real P-256 keys, a real {@link PrivateKeyWrapper} and real nimbus JWE
 * encryption; only the request repository (lookup by kid) is mocked.
 */
class DirectPostJwtResponseDecoderTest {

    private static final String KID = "kid-123";
    private static final String REQUEST_ID = "request-123";
    private static final String SIGNED_CLIENT_ID =
            Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER + ":did:web:verifier.example.com";
    private static final String WRAPPING_KEY =
            Base64.getEncoder().encodeToString(new byte[32]);

    private AuthorizationRequestCreateResponseRepository repository;
    private PrivateKeyWrapper wrapper;
    private DirectPostJwtResponseDecoder decoder;
    private ECKey verifierKey;

    @BeforeEach
    void setUp() throws Exception {
        repository = mock(AuthorizationRequestCreateResponseRepository.class);
        wrapper = new PrivateKeyWrapper(WRAPPING_KEY);
        decoder = new DirectPostJwtResponseDecoder(List.of("A128GCM", "A256GCM"), wrapper, repository);
        verifierKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
        stubRequest(wrapper.wrap(verifierKey.toJSONString(), KID));
    }

    // ---- helpers ----

    private void stubRequest(String wrappedKey) {
        AuthorizationRequestCreateResponse request = new AuthorizationRequestCreateResponse(
                REQUEST_ID, "tx-1", directPostJwtDetails(Constants.RESPONSE_MODE_DIRECT_POST_JWT),
                Long.MAX_VALUE, KID, wrappedKey, verifierKey.toPublicJWK().toJSONString());
        when(repository.findByResponseEncryptionKid(anyString())).thenReturn(Optional.of(request));
    }

    private static AuthorizationRequestResponseDto directPostJwtDetails(String mode) {
        return directPostJwtDetails(SIGNED_CLIENT_ID, mode);
    }

    private static AuthorizationRequestResponseDto directPostJwtDetails(String clientId, String mode) {
        return new AuthorizationRequestResponseDto(
                clientId, null, null, "nonce", "https://resp.example/post",
                false, false, mode, null);
    }

    private static JWEHeader.Builder headerBuilder(String kid, EncryptionMethod enc) {
        return new JWEHeader.Builder(JWEAlgorithm.ECDH_ES, enc).keyID(kid);
    }

    private String encrypt(JWEHeader header, Payload payload, ECKey recipient) throws Exception {
        JWEObject jwe = new JWEObject(header, payload);
        jwe.encrypt(new ECDHEncrypter(recipient.toECPublicKey()));
        return jwe.serialize();
    }

    private String encryptJson(Map<String, Object> claims) throws Exception {
        return encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                new Payload(claims), verifierKey);
    }

    private static Map<String, Object> validClaims() {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("state", REQUEST_ID);
        claims.put("vp_token", Map.of("query1", List.of("credential")));
        return claims;
    }

    /**
     * Builds a compact JWE string from a hand-written header (body parts are placeholders), for
     * header-rule tests. Header checks run before any decryption, so rejected headers never reach it.
     */
    private String responseWithHeader(Map<String, Object> overrides, String... removed) throws Exception {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "ECDH-ES");
        header.put("enc", "A128GCM");
        header.put("kid", KID);
        header.put("epk", verifierKey.toPublicJWK().toJSONObject());
        header.putAll(overrides);
        for (String r : removed) {
            header.remove(r);
        }
        String json = com.nimbusds.jose.util.JSONObjectUtils.toJSONString(header);
        String encodedHeader = Base64URL.encode(json.getBytes(StandardCharsets.UTF_8)).toString();
        return encodedHeader + ".AA.AA.AA.AA";
    }

    // ---- constructor ----

    @Test
    void constructorIgnoresBlankEncValuesAndTrimsOthers() throws Exception {
        DirectPostJwtResponseDecoder d = new DirectPostJwtResponseDecoder(
                List.of(" A256GCM ", " ", ""), wrapper, repository);

        String allowed = encrypt(headerBuilder(KID, EncryptionMethod.A256GCM).build(),
                new Payload(validClaims()), verifierKey);
        String notAllowed = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                new Payload(validClaims()), verifierKey);

        assertEquals(REQUEST_ID, d.decode(allowed).get("state"));
        assertThrows(UnsupportedResponseEncryptionException.class, () -> d.decode(notAllowed));
    }

    // ---- decode(): input shape ----

    @Nested
    class InputShape {
        @Test
        void rejectsNullBlankAndEmpty() {
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(null));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(""));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode("   "));
        }

        @Test
        void rejectsBareJwsAsSignedResponse() {
            assertThrows(SignedResponseNotAllowedException.class, () -> decoder.decode("aaa.bbb.ccc"));
        }

        @Test
        void rejectsWrongNumberOfParts() {
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode("a.b"));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode("a.b.c.d"));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode("a.b.c.d.e.f"));
        }

        @Test
        void rejectsFivePartsThatAreNotAValidJwe() {
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode("a.b.c.d.e"));
        }
    }

    // ---- header rules (verifyJweHeader, exercised through decode) ----

    @Nested
    class HeaderRules {
        private void assertUnsupported(String response) {
            assertThrows(UnsupportedResponseEncryptionException.class, () -> decoder.decode(response));
        }

        @Test
        void acceptsValidHeader() throws Exception {
            assertEquals(REQUEST_ID, decoder.decode(encryptJson(validClaims())).get("state"));
        }

        @Test
        void rejectsCtyJwtAsSigned() throws Exception {
            String upper = responseWithHeader(Map.of("cty", "JWT"));
            String lower = responseWithHeader(Map.of("cty", "jwt"));
            assertThrows(SignedResponseNotAllowedException.class, () -> decoder.decode(upper));
            assertThrows(SignedResponseNotAllowedException.class, () -> decoder.decode(lower));
        }

        @Test
        void rejectsNonEcdhEsAlg() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("alg", "ECDH-ES+A128KW")));
        }

        @Test
        void rejectsDisallowedEnc() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("enc", "A192GCM")));
        }

        @Test
        void rejectsMissingEmptyAndOverlongKid() throws Exception {
            assertUnsupported(responseWithHeader(Map.of(), "kid"));
            assertUnsupported(responseWithHeader(Map.of("kid", "")));
            assertUnsupported(responseWithHeader(Map.of("kid", "k".repeat(65))));
        }

        @Test
        void acceptsKidOfMaximumLength() throws Exception {
            String longKid = "k".repeat(64);
            stubRequest(wrapper.wrap(verifierKey.toJSONString(), longKid));
            String response = encrypt(headerBuilder(longKid, EncryptionMethod.A128GCM).build(),
                    new Payload(validClaims()), verifierKey);

            assertEquals(REQUEST_ID, decoder.decode(response).get("state"));
        }

        @Test
        void rejectsMissingEpk() throws Exception {
            assertUnsupported(responseWithHeader(Map.of(), "epk"));
        }

        @Test
        void rejectsEpkOnOtherCurve() throws Exception {
            ECKey p384 = new ECKeyGenerator(Curve.P_384).generate();
            assertUnsupported(responseWithHeader(Map.of("epk", p384.toPublicJWK().toJSONObject())));
        }

        @Test
        void rejectsZip() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("zip", "DEF")));
        }

        @Test
        void rejectsCrit() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("crit", List.of("exp"), "exp", 1)));
        }
    }

    // ---- request resolution by kid (resolveRequestByEncryptionKid, exercised through decode) ----

    @Nested
    class ResolveRequestByEncryptionKid {

        private AuthorizationRequestCreateResponse request(String mode, long expiresAt, String privateKey) {
            return request(SIGNED_CLIENT_ID, mode, expiresAt, privateKey);
        }

        private AuthorizationRequestCreateResponse request(String clientId, String mode, long expiresAt, String privateKey) {
            return new AuthorizationRequestCreateResponse(
                    REQUEST_ID, "tx", directPostJwtDetails(clientId, mode), expiresAt, KID, privateKey, verifierKey.toPublicJWK().toJSONString());
        }

        private ErrorCode errorOfDecode() throws Exception {
            String response = encryptJson(validClaims());
            return assertThrows(VPRequestValidationException.class, () -> decoder.decode(response)).getErrorCode();
        }

        @Test
        void validRequest_isResolvedAndDecoded() throws Exception {
            when(repository.findByResponseEncryptionKid(KID)).thenReturn(Optional.of(
                    request(Constants.RESPONSE_MODE_DIRECT_POST_JWT, Instant.now().toEpochMilli() + 60_000,
                            wrapper.wrap(verifierKey.toJSONString(), KID))));

            assertEquals(REQUEST_ID, decoder.decode(encryptJson(validClaims())).get("state"));
        }

        @Test
        void unknownKid_throwsNoMatchingRequest() throws Exception {
            when(repository.findByResponseEncryptionKid(KID)).thenReturn(Optional.empty());

            assertEquals(ErrorCode.NO_MATCHING_VP_REQUEST, errorOfDecode());
        }

        @Test
        void nonDirectPostJwtMode_throwsResponseModeMismatch() throws Exception {
            when(repository.findByResponseEncryptionKid(KID)).thenReturn(Optional.of(
                    request(Constants.RESPONSE_MODE_DIRECT_POST, Instant.now().toEpochMilli() + 60_000, "wrapped")));

            assertEquals(ErrorCode.RESPONSE_MODE_MISMATCH, errorOfDecode());
        }

        @Test
        void unsignedClientId_throwsSignedClientIdRequired() throws Exception {
            when(repository.findByResponseEncryptionKid(KID)).thenReturn(Optional.of(
                    request("https://verifier.example.com", Constants.RESPONSE_MODE_DIRECT_POST_JWT,
                            Instant.now().toEpochMilli() + 60_000, "wrapped")));

            assertEquals(ErrorCode.DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID, errorOfDecode());
        }

        @Test
        void expiredRequest_throwsVpRequestExpired() throws Exception {
            when(repository.findByResponseEncryptionKid(KID)).thenReturn(Optional.of(
                    request(Constants.RESPONSE_MODE_DIRECT_POST_JWT, Instant.now().toEpochMilli() - 1_000, "wrapped")));

            assertEquals(ErrorCode.VP_REQUEST_EXPIRED, errorOfDecode());
        }

        @Test
        void privateKeyAlreadyCleared_throwsVpAlreadySubmitted() throws Exception {
            when(repository.findByResponseEncryptionKid(KID)).thenReturn(Optional.of(
                    request(Constants.RESPONSE_MODE_DIRECT_POST_JWT, Instant.now().toEpochMilli() + 60_000, null)));

            assertEquals(ErrorCode.VP_ALREADY_SUBMITTED, errorOfDecode());
        }
    }

    // ---- decode(): key resolution and unwrapping ----

    @Nested
    class KeyHandling {
        @Test
        void propagatesRequestValidationFailureFromKidLookup() throws Exception {
            when(repository.findByResponseEncryptionKid(anyString())).thenReturn(Optional.empty());

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> decoder.decode(encryptJson(validClaims())));
            assertEquals(ErrorCode.NO_MATCHING_VP_REQUEST, ex.getErrorCode());
        }

        @Test
        void failsWhenWrappingKeyNotConfigured() {
            DirectPostJwtResponseDecoder unconfigured = new DirectPostJwtResponseDecoder(
                    List.of("A128GCM"), new PrivateKeyWrapper(""), repository);

            assertThrows(ResponseEncryptionNotConfiguredException.class,
                    () -> unconfigured.decode(encryptJson(validClaims())));
        }

        @Test
        void failsWhenStoredKeyIsCorrupted() throws Exception {
            stubRequest(Base64.getEncoder().encodeToString(new byte[40]));

            assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> decoder.decode(encryptJson(validClaims())));
        }

        @Test
        void failsWhenStoredKeyIsTooShortToUnwrap() throws Exception {
            stubRequest("AAAA");

            assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> decoder.decode(encryptJson(validClaims())));
        }

        @Test
        void failsWhenStoredKeyWasWrappedForDifferentKid() throws Exception {
            stubRequest(wrapper.wrap(verifierKey.toJSONString(), "other-kid"));

            assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> decoder.decode(encryptJson(validClaims())));
        }

        @Test
        void failsWhenUnwrappedKeyIsBlank() throws Exception {
            PrivateKeyWrapper mockWrapper = mock(PrivateKeyWrapper.class);
            when(mockWrapper.isConfigured()).thenReturn(true);
            when(mockWrapper.unwrap(any(), any())).thenReturn("  ");
            DirectPostJwtResponseDecoder d = new DirectPostJwtResponseDecoder(
                    List.of("A128GCM"), mockWrapper, repository);

            assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> d.decode(encryptJson(validClaims())));
        }
    }

    // ---- decode(): decryption and payload ----

    @Nested
    class DecryptionAndPayload {
        @Test
        void decryptsValidVpTokenResponse() throws Exception {
            Map<String, Object> result = decoder.decode(encryptJson(validClaims()));

            assertEquals(REQUEST_ID, result.get("state"));
            assertInstanceOf(Map.class, result.get("vp_token"));
        }

        @Test
        void trimsSurroundingWhitespaceOfResponse() throws Exception {
            Map<String, Object> result = decoder.decode("  " + encryptJson(validClaims()) + "\n");

            assertEquals(REQUEST_ID, result.get("state"));
        }

        @Test
        void acceptsWalletErrorResponse() throws Exception {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("state", REQUEST_ID);
            claims.put("error", "access_denied");
            claims.put("error_description", "user declined");

            Map<String, Object> result = decoder.decode(encryptJson(claims));

            assertEquals("access_denied", result.get("error"));
        }

        @Test
        void failsDecryptionWithDifferentPrivateKey() throws Exception {
            ECKey otherKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload(validClaims()), otherKey);

            assertThrows(InvalidDirectPostJwtResponseException.class, () -> decoder.decode(response));
        }

        @Test
        void rejectsJweWrappingAJws() throws Exception {
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload("aaaa.bbbb.cccc"), verifierKey);

            assertThrows(SignedResponseNotAllowedException.class, () -> decoder.decode(response));
        }

        @Test
        void rejectsPayloadThatIsNotJsonObject() throws Exception {
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload("just some text"), verifierKey);

            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(response));
        }

        @Test
        void rejectsEmptyJsonObject() throws Exception {
            assertThrows(InvalidDirectPostJwtResponseException.class,
                    () -> decoder.decode(encryptJson(new LinkedHashMap<>())));
        }

        @Test
        void rejectsStateMismatch() throws Exception {
            Map<String, Object> claims = validClaims();
            claims.put("state", "someone-else");

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> decoder.decode(encryptJson(claims)));
            assertEquals(ErrorCode.STATE_MISMATCH, ex.getErrorCode());
        }
    }

    // ---- payload rules (verifyPayload, exercised through decode) ----

    @Nested
    class PayloadRules {
        private Map<String, Object> claims(Object... kv) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 0; i < kv.length; i += 2) {
                m.put((String) kv[i], kv[i + 1]);
            }
            return m;
        }

        private Map<String, Object> decodeClaims(Map<String, Object> claims) throws Exception {
            return decoder.decode(encryptJson(claims));
        }

        @Test
        void rejectsMissingState() throws Exception {
            String response = encryptJson(claims("vp_token", Map.of("a", 1)));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> decoder.decode(response));
            assertEquals(ErrorCode.STATE_MISMATCH, ex.getErrorCode());
        }

        @Test
        void rejectsNonStringState() throws Exception {
            String response = encryptJson(claims("state", 42, "vp_token", Map.of("a", 1)));
            assertThrows(VPRequestValidationException.class, () -> decoder.decode(response));
        }

        @Test
        void rejectsNeitherVpTokenNorError() throws Exception {
            String response = encryptJson(claims("state", REQUEST_ID, "other", "x"));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(response));
        }

        @Test
        void rejectsVpTokenThatIsNotAnObject() throws Exception {
            String stringToken = encryptJson(claims("state", REQUEST_ID, "vp_token", "string"));
            String listToken = encryptJson(claims("state", REQUEST_ID, "vp_token", List.of("a")));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(stringToken));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(listToken));
        }

        @Test
        void rejectsNonStringError() throws Exception {
            String response = encryptJson(claims("state", REQUEST_ID, "error", 1));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(response));
        }

        @Test
        void rejectsNonStringErrorDescription() throws Exception {
            String response = encryptJson(
                    claims("state", REQUEST_ID, "error", "access_denied", "error_description", 5));
            assertThrows(InvalidEncryptedResponseException.class, () -> decoder.decode(response));
        }

        @Test
        void acceptsErrorWithoutDescription() throws Exception {
            Map<String, Object> result = decodeClaims(claims("state", REQUEST_ID, "error", "access_denied"));
            assertEquals("access_denied", result.get("error"));
        }
    }
}
