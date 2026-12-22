package io.inji.verify.shared;

import io.inji.verify.dto.client.LdpVc;
import io.inji.verify.dto.client.MsoMdoc;
import io.inji.verify.dto.client.VpFormatsSupported;
import io.inji.verify.dto.client.SdJwt;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

public final class Constants {

    private Constants() {
    }

    private static final List<String> SD_JWT_SUPPORTED_ALGORITHMS = Arrays.asList(
            "RS256",
            "ES256",
            "ES256K",
            "EdDSA");

    // COSE algorithm identifiers (RFC 9053 / RFC 9864).
    public static final int COSE_ALG_ES256 = -7;
    public static final int COSE_ALG_ES384 = -35;
    public static final int COSE_ALG_ES512 = -36;
    public static final int COSE_ALG_EDDSA = -8;
    public static final int COSE_ALG_ESP256 = -9;
    public static final int COSE_ALG_ESP384 = -51;
    public static final int COSE_ALG_ESP512 = -52;
    public static final int COSE_ALG_ED25519 = -19;

    /** Issuer signature algorithms the mdoc credential verifier (vc-verifier) checks. */
    private static final List<Integer> MDOC_ISSUERAUTH_ALG_VALUES = List.of(COSE_ALG_ES256);
    /** Holder (DeviceSignature) algorithms checked by MdocDeviceAuthVerifier. deviceMac is not supported. */
    public static final List<Integer> MDOC_DEVICEAUTH_ALG_VALUES = List.of(
            COSE_ALG_ES256, COSE_ALG_ESP256,
            COSE_ALG_ES384, COSE_ALG_ESP384,
            COSE_ALG_ES512, COSE_ALG_ESP512,
            COSE_ALG_EDDSA, COSE_ALG_ED25519);

    public static final int DEFAULT_EXPIRY = 300;

    public static final String VP_DIRECT_POST_SUBMISSION_URI = "/v2/vp-submission/direct-post";
    public static final String VP_DIRECT_POST_JWT_SUBMISSION_URI = "/v2/vp-submission/direct-post-jwt";
    public static final String VP_DC_API_SUBMISSION_URI = "/vp-submission/dc-api";
    /** @deprecated use {@link #VP_DIRECT_POST_SUBMISSION_URI} */
    @Deprecated
    public static final String VP_RESPONSE_SUBMISSION_URI = VP_DIRECT_POST_SUBMISSION_URI;
    public static final String VP_REQUEST_URI = "/v2/vp-request";
    public static final String RESPONSE_TYPE =  "vp_token";
    public static final String RESPONSE_MODE_DIRECT_POST =  "direct_post";
    public static final String RESPONSE_MODE_DIRECT_POST_JWT = "direct_post.jwt";
    public static final String RESPONSE_MODE_DC_API = "dc_api";
    /** The only form parameters accepted by the direct_post.jwt endpoint, each at most once. */
    public static final Set<String> DIRECT_POST_JWT_ALLOWED_PARAMS =
            Set.of("response", "state", "error", "error_description");
    public static final List<String> SUPPORTED_RESPONSE_MODES = List.of(RESPONSE_MODE_DIRECT_POST, RESPONSE_MODE_DIRECT_POST_JWT, RESPONSE_MODE_DC_API);
    public static final String COOKIE_NAME = "transaction_id";

    public static final String TRANSACTION_ID_PREFIX = "txn";
    public static final String REQUEST_ID_PREFIX = "req";

    // client_id scheme prefixes (OpenID4VP). A clientId starting with decentralized_identifier:
    // or x509_san_dns: triggers the by-reference (request_uri) signed-JWT flow; the prefix also
    // dictates which JWT header the signed request must use.
    public static final String CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER = "decentralized_identifier";
    public static final String CLIENT_ID_PREFIX_X509_SAN_DNS = "x509_san_dns";
    // Prefixes whose requests are signed (sent by request_uri). dc_api and direct_post.jwt require one.
    public static final List<String> SIGNED_CLIENT_ID_PREFIXES =
            List.of(CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER, CLIENT_ID_PREFIX_X509_SAN_DNS);
    // redirect_uri: prefix — unsigned by-value Authorization Request. The URI after the prefix is
    // the Verifier response_uri (direct_post), must be absolute HTTPS, and must match this
    // deployment's submission URL.
    public static final String CLIENT_ID_PREFIX_REDIRECT_URI = "redirect_uri";
    // Not a real prefix: per OpenID4VP 1.0 Section 5.9, a client_id without ':' is pre-registered.
    // Used only to name the prefix in error messages.
    public static final String CLIENT_ID_PREFIX_PRE_REGISTERED = "pre_registered";

    // Fixed symbolic `aud` value for Self-Issued OpenID Provider v2 (Static Discovery), per
    // OpenID4VP 1.0 5.8: mandatory on every signed Request Object we produce, since we have no
    // way to negotiate Dynamic Discovery with a wallet (that requires the POST-based Request URI
    // Method's wallet_metadata, which we don't implement). Not configurable — this is a spec-fixed
    // constant, not deployment-specific data.
    public static final String AUD_SELF_ISSUED = "https://self-issued.me/v2";
    public static final String RSA_SIGNATURE_2018 = "RsaSignature2018";
    public static final String ED25519_SIGNATURE_2018 = "Ed25519Signature2018";
    public static final String ED25519_SIGNATURE_2020 = "Ed25519Signature2020";
    public static final VpFormatsSupported VP_FORMATS_SUPPORTED = new VpFormatsSupported(new LdpVc(Arrays.asList(
            ED25519_SIGNATURE_2018,
            ED25519_SIGNATURE_2020,
            RSA_SIGNATURE_2018
    )), new SdJwt(SD_JWT_SUPPORTED_ALGORITHMS,
            SD_JWT_SUPPORTED_ALGORITHMS), 
        new SdJwt(SD_JWT_SUPPORTED_ALGORITHMS,
            SD_JWT_SUPPORTED_ALGORITHMS),
        new MsoMdoc(MDOC_ISSUERAUTH_ALG_VALUES, MDOC_DEVICEAUTH_ALG_VALUES));

    // Credential formats
    public static final String FORMAT_LDP_VC = "ldp_vc";
    public static final String FORMAT_DC_SD_JWT = "dc+sd-jwt";
    public static final String FORMAT_VC_SD_JWT = "vc+sd-jwt";
    public static final String FORMAT_MSO_MDOC = "mso_mdoc";

    // LDP VC type values
    public static final String LDP_TYPE_VERIFIABLE_PRESENTATION = "VerifiablePresentation";
    public static final String LDP_TYPE_VERIFIABLE_CREDENTIAL = "VerifiableCredential";

    // JSON KEYS
    public static final String KEY_PROOF = "proof";
    public static final String KEY_TYPE = "type";
    public static final String KEY_JWS = "jws";
    public static final String KEY_VERIFICATION_METHOD = "verificationMethod";
    public static final String KEY_VERIFIABLE_CREDENTIAL = "verifiableCredential";
    public static final String KEY_CREDENTIAL = "credential";
    public static final String KEY_CREDENTIAL_SUBJECT = "credentialSubject";
    public static final String KEY_ISSUER_AUTH = "issuerAuth";
    public static final String KEY_NAMESPACES = "nameSpaces";
    public static final String KEY_ISSUER_SIGNED = "issuerSigned";
    public static final String KEY_DOCUMENTS = "documents";
    public static final String KEY_ELEMENT_IDENTIFIER = "elementIdentifier";
    public static final String KEY_ELEMENT_VALUE = "elementValue";
    public static final String KEY_DOC_TYPE = "docType";
    public static final String KEY_DEVICE_SIGNED = "deviceSigned";
    public static final String KEY_DEVICE_AUTH = "deviceAuth";
    public static final String KEY_DEVICE_SIGNATURE = "deviceSignature";
    public static final String KEY_DEVICE_MAC = "deviceMac";
    public static final String KEY_DEVICE_KEY_INFO = "deviceKeyInfo";
    public static final String KEY_DEVICE_KEY = "deviceKey";
    public static final String KEY_KEY_AUTHORIZATIONS = "keyAuthorizations";
    public static final String KEY_DATA_ELEMENTS = "dataElements";
    public static final String KEY_VERSION = "version";
    public static final String KEY_STATUS = "status";
    public static final String KEY_ERRORS = "errors";
    public static final String KEY_DOCUMENT_ERRORS = "documentErrors";

    // STATUS PURPOSE
    public static final String STATUS_PURPOSE_REVOKED = "revocation";
}
