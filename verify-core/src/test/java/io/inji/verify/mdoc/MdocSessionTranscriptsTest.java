package io.inji.verify.mdoc;

import com.nimbusds.jose.jwk.JWK;
import com.upokecenter.cbor.CBORObject;
import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.shared.Constants;
import org.junit.jupiter.api.Test;

import static io.inji.verify.testsupport.MdocTestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class MdocSessionTranscriptsTest {

    // OpenID4VP 1.0 Appendix B.2.6.1, non-normative example.
    private static final String SPEC_CLIENT_ID = "x509_san_dns:example.com";
    private static final String SPEC_NONCE = "exc7gBkxjx1rdc9udRrveKvSsJIq80avlXeLHhGwqtA";
    private static final String SPEC_RESPONSE_URI = "https://example.com/response";
    private static final String SPEC_SESSION_TRANSCRIPT_HEX =
            "83f6f682714f70656e494434565048616e646f7665725820048bc053c00442af9b8eed494cefdd9d95240d254b046b11b68013722aad38ac";

    private static AuthorizationRequestCreateResponse request(String responseMode, String publicJwk) {
        AuthorizationRequestResponseDto details = new AuthorizationRequestResponseDto(
                SPEC_CLIENT_ID, null, null, SPEC_NONCE, SPEC_RESPONSE_URI, false, false, responseMode, null);
        return new AuthorizationRequestCreateResponse("req_1", "txn_1", details, Long.MAX_VALUE, "kid", null, publicJwk);
    }

    @Test
    void jwkThumbprint_matchesSpecExample() throws Exception {
        byte[] thumbprint = JWK.parse(ENCRYPTION_PUBLIC_JWK).computeThumbprint("SHA-256").decode();
        assertEquals(ENCRYPTION_JWK_THUMBPRINT_HEX, toHex(thumbprint));
    }

    @Test
    void openId4VpHandoverTranscript_isByteForByteTheSpecExample() {
        CBORObject transcript = MdocSessionTranscripts.openId4VpHandoverTranscript(
                SPEC_CLIENT_ID, SPEC_NONCE, hex(ENCRYPTION_JWK_THUMBPRINT_HEX), SPEC_RESPONSE_URI);
        assertEquals(SPEC_SESSION_TRANSCRIPT_HEX, toHex(transcript.EncodeToBytes()));
    }

    @Test
    void directPostJwtRoute_buildsTheSpecTranscriptFromTheRecordedRequest() {
        CBORObject transcript = MdocSessionTranscripts.forAuthorizationRequest(
                request(Constants.RESPONSE_MODE_DIRECT_POST_JWT, ENCRYPTION_PUBLIC_JWK));
        assertEquals(SPEC_SESSION_TRANSCRIPT_HEX, toHex(transcript.EncodeToBytes()));
    }

    @Test
    void directPostJwtRoute_withoutRecordedEncryptionKey_failsNamingTheKey() {
        MdocHolderBindingException e = assertThrows(MdocHolderBindingException.class,
                () -> MdocSessionTranscripts.forAuthorizationRequest(request(Constants.RESPONSE_MODE_DIRECT_POST_JWT, null)));
        assertEquals(ErrorCode.RESPONSE_ENCRYPTION_KEY_UNAVAILABLE, e.getErrorCode());
    }

    @Test
    void routesOutOfScope_areRefusedByName_notGivenAnotherRoutesTranscript() {
        for (String mode : new String[]{Constants.RESPONSE_MODE_DIRECT_POST, Constants.RESPONSE_MODE_DC_API}) {
            MdocHolderBindingException e = assertThrows(MdocHolderBindingException.class,
                    () -> MdocSessionTranscripts.forAuthorizationRequest(request(mode, ENCRYPTION_PUBLIC_JWK)));
            assertEquals(ErrorCode.MDOC_SESSION_TRANSCRIPT_UNSUPPORTED, e.getErrorCode());
            assertTrue(e.getMessage().contains(mode));
        }
    }

    @Test
    void transcript_dependsOnEveryRecordedValue() {
        byte[] thumb = hex(ENCRYPTION_JWK_THUMBPRINT_HEX);
        String base = toHex(MdocSessionTranscripts.openId4VpHandoverTranscript(SPEC_CLIENT_ID, SPEC_NONCE, thumb, SPEC_RESPONSE_URI).EncodeToBytes());
        assertNotEquals(base, toHex(MdocSessionTranscripts.openId4VpHandoverTranscript("x509_san_dns:other.com", SPEC_NONCE, thumb, SPEC_RESPONSE_URI).EncodeToBytes()));
        assertNotEquals(base, toHex(MdocSessionTranscripts.openId4VpHandoverTranscript(SPEC_CLIENT_ID, "another-nonce", thumb, SPEC_RESPONSE_URI).EncodeToBytes()));
        assertNotEquals(base, toHex(MdocSessionTranscripts.openId4VpHandoverTranscript(SPEC_CLIENT_ID, SPEC_NONCE, null, SPEC_RESPONSE_URI).EncodeToBytes()));
        assertNotEquals(base, toHex(MdocSessionTranscripts.openId4VpHandoverTranscript(SPEC_CLIENT_ID, SPEC_NONCE, thumb, "https://example.com/other").EncodeToBytes()));
    }

    @Test
    void fixtureTranscript_agreesWithProduction() {
        // The test fixture builds transcripts on its own; both must agree for the holder-proof tests to mean anything.
        assertEquals(toHex(sessionTranscript(SPEC_CLIENT_ID, SPEC_NONCE, hex(ENCRYPTION_JWK_THUMBPRINT_HEX), SPEC_RESPONSE_URI).EncodeToBytes()),
                SPEC_SESSION_TRANSCRIPT_HEX);
    }
}
