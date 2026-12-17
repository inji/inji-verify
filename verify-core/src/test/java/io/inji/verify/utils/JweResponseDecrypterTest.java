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
import io.inji.verify.exception.InvalidJweResponseException;
import io.inji.verify.exception.ResponseEncryptionKeyUnavailableException;
import io.inji.verify.exception.SignedResponseNotAllowedException;
import io.inji.verify.exception.UnsupportedResponseEncryptionException;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.services.DirectPostJwtKeyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Uses real P-256 keys and real nimbus JWE encryption. The only collaborator is the key service's
 * {@code enc} list; the key is supplied through a resolver lambda.
 */
class JweResponseDecrypterTest {

    private static final String KID = "kid-123";
    private static final String REQUEST_ID = "request-123";

    private JweResponseDecrypter decrypter;
    private ECKey verifierKey;
    private final AtomicInteger resolverCalls = new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        decrypter = decrypterAllowing(List.of("A128GCM", "A256GCM"));
        verifierKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
    }

    // ---- helpers ----

    private static JweResponseDecrypter decrypterAllowing(List<String> encValues) {
        DirectPostJwtKeyService keyService = mock(DirectPostJwtKeyService.class);
        when(keyService.getEncValuesSupported()).thenReturn(encValues);
        return new JweResponseDecrypter(keyService);
    }

    private Map<String, Object> decrypt(String response) {
        return decrypt(decrypter, response);
    }

    private Map<String, Object> decrypt(JweResponseDecrypter d, String response) {
        return d.decrypt(response, kid -> {
            resolverCalls.incrementAndGet();
            return new JweResponseDecrypter.DecryptionKey(verifierKey.toJSONString(), REQUEST_ID);
        });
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
    void should_onlyAllowEncValuesSupportedByKeyService_when_constructed() throws Exception {
        JweResponseDecrypter d = decrypterAllowing(List.of("A256GCM"));

        String allowed = encrypt(headerBuilder(KID, EncryptionMethod.A256GCM).build(),
                new Payload(validClaims()), verifierKey);
        String notAllowed = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                new Payload(validClaims()), verifierKey);

        assertEquals(REQUEST_ID, decrypt(d, allowed).get("state"));
        assertThrows(UnsupportedResponseEncryptionException.class, () -> decrypt(d, notAllowed));
    }

    // ---- decrypt(): our own key is unusable (server fault, 500) ----

    @Nested
    class KeyUnavailable {
        private Map<String, Object> decryptWithStoredKey(String privateJwk) throws Exception {
            String response = encryptJson(validClaims());
            return decrypter.decrypt(response,
                    kid -> new JweResponseDecrypter.DecryptionKey(privateJwk, REQUEST_ID));
        }

        @Test
        void should_throwKeyUnavailable_when_storedKeyIsNotJson() {
            ResponseEncryptionKeyUnavailableException e = assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> decryptWithStoredKey("not-a-jwk"));
            assertNotNull(e.getCause());
        }

        @Test
        void should_throwKeyUnavailable_when_storedKeyIsNotAnEcKey() {
            String octKey = "{\"kty\":\"oct\",\"k\":\"AAAAAAAAAAAAAAAAAAAAAA\"}";
            assertThrows(ResponseEncryptionKeyUnavailableException.class, () -> decryptWithStoredKey(octKey));
        }

        @Test
        void should_throwKeyUnavailable_when_storedKeyHasNoPrivatePart() {
            assertThrows(ResponseEncryptionKeyUnavailableException.class,
                    () -> decryptWithStoredKey(verifierKey.toPublicJWK().toJSONString()));
        }

        @Test
        void should_stillThrowInvalidJwe_when_walletEncryptedToADifferentKey() throws Exception {
            ECKey otherKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload(validClaims()), otherKey);

            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));
        }
    }

    // ---- decrypt(): input shape ----

    @Nested
    class InputShape {
        @Test
        void should_rejectResponse_when_nullBlankOrEmpty() {
            assertThrows(InvalidJweResponseException.class, () -> decrypt(null));
            assertThrows(InvalidJweResponseException.class, () -> decrypt(""));
            assertThrows(InvalidJweResponseException.class, () -> decrypt("   "));
        }

        @Test
        void should_rejectResponse_when_bareJwsIsGivenAsSignedResponse() {
            assertThrows(SignedResponseNotAllowedException.class, () -> decrypt("aaa.bbb.ccc"));
        }

        @Test
        void should_rejectResponse_when_numberOfPartsIsWrong() {
            assertThrows(InvalidJweResponseException.class, () -> decrypt("a.b"));
            assertThrows(InvalidJweResponseException.class, () -> decrypt("a.b.c.d"));
            assertThrows(InvalidJweResponseException.class, () -> decrypt("a.b.c.d.e.f"));
        }

        @Test
        void should_rejectResponse_when_fivePartsAreNotValidJwe() {
            assertThrows(InvalidJweResponseException.class, () -> decrypt("a.b.c.d.e"));
        }
    }

    // ---- header rules (verifyJweHeader, exercised through decrypt) ----

    @Nested
    class HeaderRules {
        private void assertUnsupported(String response) {
            assertThrows(UnsupportedResponseEncryptionException.class, () -> decrypt(response));
        }

        @Test
        void should_acceptResponse_when_headerIsValid() throws Exception {
            assertEquals(REQUEST_ID, decrypt(encryptJson(validClaims())).get("state"));
        }

        @Test
        void should_rejectResponse_when_ctyIsJwt() throws Exception {
            String upper = responseWithHeader(Map.of("cty", "JWT"));
            String lower = responseWithHeader(Map.of("cty", "jwt"));
            assertThrows(SignedResponseNotAllowedException.class, () -> decrypt(upper));
            assertThrows(SignedResponseNotAllowedException.class, () -> decrypt(lower));
        }

        @Test
        void should_rejectResponse_when_algIsNotEcdhEs() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("alg", "ECDH-ES+A128KW")));
        }

        @Test
        void should_rejectResponse_when_encIsDisallowed() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("enc", "A192GCM")));
        }

        @Test
        void should_rejectResponse_when_kidIsMissingEmptyOrOverlong() throws Exception {
            assertUnsupported(responseWithHeader(Map.of(), "kid"));
            assertUnsupported(responseWithHeader(Map.of("kid", "")));
            assertUnsupported(responseWithHeader(Map.of("kid", "k".repeat(65))));
        }

        @Test
        void should_acceptResponse_when_kidHasMaximumLength() throws Exception {
            String longKid = "k".repeat(64);
            String response = encrypt(headerBuilder(longKid, EncryptionMethod.A128GCM).build(),
                    new Payload(validClaims()), verifierKey);

            assertEquals(REQUEST_ID, decrypt(response).get("state"));
        }

        @Test
        void should_rejectResponse_when_epkIsMissing() throws Exception {
            assertUnsupported(responseWithHeader(Map.of(), "epk"));
        }

        @Test
        void should_rejectResponse_when_epkIsOnOtherCurve() throws Exception {
            ECKey p384 = new ECKeyGenerator(Curve.P_384).generate();
            assertUnsupported(responseWithHeader(Map.of("epk", p384.toPublicJWK().toJSONObject())));
        }

        @Test
        void should_rejectResponse_when_zipIsPresent() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("zip", "DEF")));
        }

        @Test
        void should_rejectResponse_when_critIsPresent() throws Exception {
            assertUnsupported(responseWithHeader(Map.of("crit", List.of("exp"), "exp", 1)));
        }
    }

    // ---- logging ----

    @Nested
    class Logging {
        private final ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(JweResponseDecrypter.class);
        private ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender;

        @BeforeEach
        void attach() {
            appender = new ch.qos.logback.core.read.ListAppender<>();
            appender.start();
            logger.addAppender(appender);
        }

        @org.junit.jupiter.api.AfterEach
        void detach() {
            logger.detachAppender(appender);
        }

        @Test
        void should_logRequestIdKidAlgEncAndOutcome_when_decryptSucceeds() throws Exception {
            decrypt(encryptJson(validClaims()));

            String msg = appender.list.get(appender.list.size() - 1).getFormattedMessage();
            assertEquals(ch.qos.logback.classic.Level.INFO, appender.list.get(appender.list.size() - 1).getLevel());
            assertTrue(msg.contains("requestId=" + REQUEST_ID), msg);
            assertTrue(msg.contains("kid=" + KID), msg);
            assertTrue(msg.contains("alg=ECDH-ES"), msg);
            assertTrue(msg.contains("enc=A128GCM"), msg);
            assertTrue(msg.contains("outcome=accepted"), msg);
        }

        @Test
        void should_logWithoutContent_when_decryptionFails() throws Exception {
            ECKey otherKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload(validClaims()), otherKey);

            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));

            var event = appender.list.get(appender.list.size() - 1);
            assertEquals(ch.qos.logback.classic.Level.WARN, event.getLevel());
            String msg = event.getFormattedMessage();
            assertTrue(msg.contains("outcome=decryption_failed"), msg);
            assertTrue(msg.contains("requestId=" + REQUEST_ID) && msg.contains("kid=" + KID), msg);
            assertFalse(msg.contains("vp_token"), msg);
        }

        @Test
        void should_neutraliseControlCharactersInLogs_when_kidContainsThem() throws Exception {
            ECKey key = new ECKeyGenerator(Curve.P_256).keyID("k\nforged").generate();
            String response = encrypt(headerBuilder("k\nforged", EncryptionMethod.A128GCM).build(),
                    new Payload(validClaims()), key);
            decrypter.decrypt(response, kid -> new JweResponseDecrypter.DecryptionKey(key.toJSONString(), REQUEST_ID));

            String msg = appender.list.get(appender.list.size() - 1).getFormattedMessage();
            assertFalse(msg.contains("\n"), msg);
            assertTrue(msg.contains("k_forged"), msg);
        }
    }

    // ---- key resolver contract ----

    @Nested
    class KeyResolver {
        @Test
        void should_passKidFromHeaderToResolver_when_decrypting() throws Exception {
            java.util.concurrent.atomic.AtomicReference<String> seen = new java.util.concurrent.atomic.AtomicReference<>();
            decrypter.decrypt(encryptJson(validClaims()), kid -> {
                seen.set(kid);
                return new JweResponseDecrypter.DecryptionKey(verifierKey.toJSONString(), REQUEST_ID);
            });
            assertEquals(KID, seen.get());
        }

        @Test
        void should_notCallResolver_when_headerIsRejected() throws Exception {
            assertThrows(UnsupportedResponseEncryptionException.class,
                    () -> decrypt(responseWithHeader(Map.of("alg", "ECDH-ES+A128KW"))));
            assertThrows(SignedResponseNotAllowedException.class, () -> decrypt("aaa.bbb.ccc"));
            assertEquals(0, resolverCalls.get());
        }

        @Test
        void should_propagateResolverExceptionUnchanged_when_resolverFails() throws Exception {
            String response = encryptJson(validClaims());
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> decrypter.decrypt(response, kid -> { throw new VPRequestValidationException(ErrorCode.NO_MATCHING_VP_REQUEST); }));
            assertEquals(ErrorCode.NO_MATCHING_VP_REQUEST, ex.getErrorCode());
        }

        @Test
        void should_takeExpectedStateFromResolver_when_decrypting() throws Exception {
            String response = encryptJson(validClaims());
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> decrypter.decrypt(response, kid ->
                            new JweResponseDecrypter.DecryptionKey(verifierKey.toJSONString(), "other-request")));
            assertEquals(ErrorCode.STATE_MISMATCH, ex.getErrorCode());
        }
    }

    // ---- decrypt(): decryption and payload ----

    @Nested
    class DecryptionAndPayload {
        @Test
        void should_decryptResponse_when_vpTokenResponseIsValid() throws Exception {
            Map<String, Object> result = decrypt(encryptJson(validClaims()));

            assertEquals(REQUEST_ID, result.get("state"));
            assertInstanceOf(Map.class, result.get("vp_token"));
        }

        @Test
        void should_trimWhitespace_when_responseIsSurroundedByWhitespace() throws Exception {
            Map<String, Object> result = decrypt("  " + encryptJson(validClaims()) + "\n");

            assertEquals(REQUEST_ID, result.get("state"));
        }

        @Test
        void should_acceptResponse_when_walletErrorResponseIsGiven() throws Exception {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("state", REQUEST_ID);
            claims.put("error", "access_denied");
            claims.put("error_description", "user declined");

            Map<String, Object> result = decrypt(encryptJson(claims));

            assertEquals("access_denied", result.get("error"));
        }

        @Test
        void should_decryptJwe_when_apuAndApvAreRealistic() throws Exception {
            // apu: random non-UTF-8 bytes (e.g. a wallet nonce); apv: a UTF-8 verifier nonce
            byte[] apuBytes = new byte[16];
            new java.security.SecureRandom().nextBytes(apuBytes);
            apuBytes[0] = (byte) 0xFF; // guarantee the value is not valid UTF-8 text
            Base64URL apu = Base64URL.encode(apuBytes);
            Base64URL apv = Base64URL.encode("verifier-nonce-123".getBytes(StandardCharsets.UTF_8));
            JWEHeader header = headerBuilder(KID, EncryptionMethod.A128GCM)
                    .agreementPartyUInfo(apu)
                    .agreementPartyVInfo(apv)
                    .build();
            String response = encrypt(header, new Payload(validClaims()), verifierKey);

            // the header really carries both values
            String headerJson = Base64URL.from(response.split("\\.")[0]).decodeToString();
            assertTrue(headerJson.contains("\"apu\":\"" + apu + "\""));
            assertTrue(headerJson.contains("\"apv\":\"" + apv + "\""));

            Map<String, Object> result = decrypt(response);

            assertEquals(REQUEST_ID, result.get("state"));
            assertEquals(Map.of("query1", List.of("credential")), result.get("vp_token"));
        }

        @Test
        void should_failDecryption_when_privateKeyIsDifferent() throws Exception {
            ECKey otherKey = new ECKeyGenerator(Curve.P_256).keyID(KID).generate();
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload(validClaims()), otherKey);

            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));
        }

        @Test
        void should_rejectResponse_when_jweWrapsAJws() throws Exception {
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload("aaaa.bbbb.cccc"), verifierKey);

            assertThrows(SignedResponseNotAllowedException.class, () -> decrypt(response));
        }

        @Test
        void should_rejectResponse_when_payloadIsNotJsonObject() throws Exception {
            String response = encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(),
                    new Payload("just some text"), verifierKey);

            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));
        }

        @Test
        void should_rejectResponse_when_jsonObjectIsEmpty() throws Exception {
            assertThrows(InvalidJweResponseException.class,
                    () -> decrypt(encryptJson(new LinkedHashMap<>())));
        }

        @Test
        void should_rejectResponse_when_stateMismatches() throws Exception {
            Map<String, Object> claims = validClaims();
            claims.put("state", "someone-else");

            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> decrypt(encryptJson(claims)));
            assertEquals(ErrorCode.STATE_MISMATCH, ex.getErrorCode());
        }
    }

    // ---- payload rules (verifyPayload, exercised through decrypt) ----

    @Nested
    class PayloadRules {
        private Map<String, Object> claims(Object... kv) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 0; i < kv.length; i += 2) {
                m.put((String) kv[i], kv[i + 1]);
            }
            return m;
        }

        private Map<String, Object> decryptClaims(Map<String, Object> claims) throws Exception {
            return decrypt(encryptJson(claims));
        }

        @Test
        void should_rejectResponse_when_stateIsMissing() throws Exception {
            String response = encryptJson(claims("vp_token", Map.of("a", 1)));
            VPRequestValidationException ex = assertThrows(VPRequestValidationException.class,
                    () -> decrypt(response));
            assertEquals(ErrorCode.STATE_MISMATCH, ex.getErrorCode());
        }

        @Test
        void should_rejectResponse_when_stateIsNotString() throws Exception {
            String response = encryptJson(claims("state", 42, "vp_token", Map.of("a", 1)));
            assertThrows(VPRequestValidationException.class, () -> decrypt(response));
        }

        @Test
        void should_rejectResponse_when_neitherVpTokenNorErrorIsPresent() throws Exception {
            String response = encryptJson(claims("state", REQUEST_ID, "other", "x"));
            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));
        }

        @Test
        void should_rejectResponse_when_vpTokenIsNotAnObject() throws Exception {
            String stringToken = encryptJson(claims("state", REQUEST_ID, "vp_token", "string"));
            String listToken = encryptJson(claims("state", REQUEST_ID, "vp_token", List.of("a")));
            assertThrows(InvalidJweResponseException.class, () -> decrypt(stringToken));
            assertThrows(InvalidJweResponseException.class, () -> decrypt(listToken));
        }

        @Test
        void should_rejectResponse_when_errorIsNotString() throws Exception {
            String response = encryptJson(claims("state", REQUEST_ID, "error", 1));
            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));
        }

        @Test
        void should_rejectResponse_when_errorDescriptionIsNotString() throws Exception {
            String response = encryptJson(
                    claims("state", REQUEST_ID, "error", "access_denied", "error_description", 5));
            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));
        }

        @Test
        void should_rejectResponse_when_errorDescriptionIsNotStringAndErrorIsAbsent() throws Exception {
            String response = encryptJson(claims("state", REQUEST_ID,
                    "vp_token", Map.of("cred1", List.of("a")), "error_description", 5));
            assertThrows(InvalidJweResponseException.class, () -> decrypt(response));
        }

        @Test
        void should_acceptResponse_when_errorHasNoDescription()throws Exception {
            Map<String, Object> result = decryptClaims(claims("state", REQUEST_ID, "error", "access_denied"));
            assertEquals("access_denied", result.get("error"));
        }
    }

    // ---- tampering with each part of the compact JWE: header . encrypted key . iv . ciphertext . tag ----

    /**
     * Every tamper keeps the JWE well-formed and its header rules satisfied (same kid, alg, enc, epk
     * curve), so the failure can only come from authenticated decryption. Bytes are changed after
     * base64url decoding: flipping a text character could hit unused trailing bits and change nothing.
     */
    @Nested
    class TamperedJwe {
        private String valid;

        @BeforeEach
        void buildValidJwe() throws Exception {
            valid = encryptJson(validClaims());
        }

        private String[] parts() {
            String[] parts = valid.split("\\.", -1);
            assertEquals(5, parts.length);
            assertEquals("", parts[1], "ECDH-ES direct has an empty encrypted-key part");
            return parts;
        }

        private String flipFirstByte(String base64Url) {
            byte[] bytes = Base64URL.from(base64Url).decode();
            bytes[0] ^= 0x01;
            return Base64URL.encode(bytes).toString();
        }

        private String withPart(int index, String replacement) {
            String[] parts = parts();
            parts[index] = replacement;
            return String.join(".", parts);
        }

        private String withHeader(java.util.function.Consumer<Map<String, Object>> change) throws Exception {
            Map<String, Object> header = new LinkedHashMap<>(
                    com.nimbusds.jose.util.JSONObjectUtils.parse(Base64URL.from(parts()[0]).decodeToString()));
            change.accept(header);
            String json = com.nimbusds.jose.util.JSONObjectUtils.toJSONString(header);
            return withPart(0, Base64URL.encode(json.getBytes(StandardCharsets.UTF_8)).toString());
        }

        /** Exact class, not a subclass: a signed or unsupported-header failure would map to another error code. */
        private void assertRejectedAsInvalidEncryptedResponse(String tampered) {
            assertNotEquals(valid, tampered, "the tamper must actually change the response");
            InvalidJweResponseException ex = assertThrows(
                    InvalidJweResponseException.class, () -> decrypt(tampered));
            assertEquals(InvalidJweResponseException.class, ex.getClass());
        }

        @Test
        void should_decrypt_when_jweIsUntampered() {
            assertEquals(REQUEST_ID, decrypt(valid).get("state"));
        }

        @Test
        void should_rejectResponse_when_headerHasExtraMember() throws Exception {
            assertRejectedAsInvalidEncryptedResponse(withHeader(h -> h.put("x-tamper", "1")));
        }

        @Test
        void should_rejectResponse_when_headerHasSameContentDifferentEncoding() throws Exception {
            // trailing whitespace is still the same JSON, but the encoded header is the AAD
            String json = Base64URL.from(parts()[0]).decodeToString() + " ";
            String reencoded = withPart(0, Base64URL.encode(json.getBytes(StandardCharsets.UTF_8)).toString());
            assertRejectedAsInvalidEncryptedResponse(reencoded);
        }

        @Test
        void should_rejectResponse_when_epkIsReplacedByAnotherKey() throws Exception {
            ECKey other = new ECKeyGenerator(Curve.P_256).generate();
            assertRejectedAsInvalidEncryptedResponse(
                    withHeader(h -> h.put("epk", other.toPublicJWK().toJSONObject())));
        }

        @Test
        void should_rejectResponse_when_ivIsTampered() {
            assertRejectedAsInvalidEncryptedResponse(withPart(2, flipFirstByte(parts()[2])));
        }

        @Test
        void should_rejectResponse_when_ciphertextIsTampered() {
            assertRejectedAsInvalidEncryptedResponse(withPart(3, flipFirstByte(parts()[3])));
        }

        @Test
        void should_rejectResponse_when_tagIsTampered() {
            assertRejectedAsInvalidEncryptedResponse(withPart(4, flipFirstByte(parts()[4])));
        }
    }

    // ---- duplicate member names in the decrypted payload ----

    /**
     * Payloads are hand-written JSON text: a Map-based Payload cannot hold duplicates. A duplicate and
     * malformed JSON produce the same exception, so every refused payload is paired with a clean twin
     * (same JSON without the duplicate) that must decrypt; that makes the duplicate the only possible
     * reason for the refusal. In each duplicate the last value is the valid one, so a parser that
     * keeps the last value would have accepted it.
     */
    @Nested
    class DuplicateMembers {

        private static final String VP_TOKEN = "\"vp_token\":{\"query1\":[\"credential\"]}";

        private String encryptRaw(String json) throws Exception {
            return encrypt(headerBuilder(KID, EncryptionMethod.A128GCM).build(), new Payload(json), verifierKey);
        }

        private void assertDuplicateRefused(String cleanTwin, String withDuplicate) throws Exception {
            assertEquals(REQUEST_ID, decrypt(encryptRaw(cleanTwin)).get("state"));

            int callsBefore = resolverCalls.get();
            String response = encryptRaw(withDuplicate);
            InvalidJweResponseException ex = assertThrows(
                    InvalidJweResponseException.class, () -> decrypt(response));
            assertEquals(InvalidJweResponseException.class, ex.getClass());
            // refused after decryption (the key was resolved), not at the header stage
            assertEquals(callsBefore + 1, resolverCalls.get());
        }

        @Test
        void should_decrypt_when_payloadHasNoDuplicates() throws Exception {
            Map<String, Object> result = decrypt(encryptRaw("{\"state\":\"" + REQUEST_ID + "\"," + VP_TOKEN + "}"));

            assertEquals(REQUEST_ID, result.get("state"));
            assertEquals(Map.of("query1", List.of("credential")), result.get("vp_token"));
        }

        @Test
        void should_refuseResponse_when_topLevelStateIsDuplicated() throws Exception {
            assertDuplicateRefused(
                    "{\"state\":\"" + REQUEST_ID + "\"," + VP_TOKEN + "}",
                    "{\"state\":\"wrong\",\"state\":\"" + REQUEST_ID + "\"," + VP_TOKEN + "}");
        }

        @Test
        void should_refuseResponse_when_queryIdInsideVpTokenIsDuplicated() throws Exception {
            assertDuplicateRefused(
                    "{\"state\":\"" + REQUEST_ID + "\",\"vp_token\":{\"query1\":[\"a\"],\"query2\":[\"b\"]}}",
                    "{\"state\":\"" + REQUEST_ID + "\",\"vp_token\":{\"query1\":[\"a\"],\"query1\":[\"b\"]}}");
        }

        @Test
        void should_refuseResponse_when_fieldInsideCredentialObjectInArrayIsDuplicated() throws Exception {
            String subject = "\"credentialSubject\":{\"name\":\"";
            assertDuplicateRefused(
                    "{\"state\":\"" + REQUEST_ID + "\",\"vp_token\":{\"query1\":[{\"type\":\"VerifiableCredential\","
                            + subject + "Alice\"}}]}}",
                    "{\"state\":\"" + REQUEST_ID + "\",\"vp_token\":{\"query1\":[{\"type\":\"VerifiableCredential\","
                            + subject + "Mallory\"}," + subject + "Alice\"}}]}}");
        }

        @Test
        void should_refuseResponse_when_duplicateMemberUsesUnicodeEscape() throws Exception {
            // "\u0073tate" is the member name "state"
            assertDuplicateRefused(
                    "{\"state\":\"" + REQUEST_ID + "\"," + VP_TOKEN + "}",
                    "{\"state\":\"wrong\",\"\\u0073tate\":\"" + REQUEST_ID + "\"," + VP_TOKEN + "}");
        }
    }
}
