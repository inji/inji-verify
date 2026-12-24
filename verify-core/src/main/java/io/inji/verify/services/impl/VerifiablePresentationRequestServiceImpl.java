package io.inji.verify.services.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.Ed25519Signer;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.util.Base64;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.inji.verify.dto.authorizationrequest.AuthorizationRequestResponseDto;
import io.inji.verify.dto.authorizationrequest.VPRequestCreateDto;
import io.inji.verify.dto.authorizationrequest.VPRequestResponseDto;
import io.inji.verify.dto.authorizationrequest.VPRequestStatusDto;
import io.inji.verify.dto.client.ClientMetadataDto;
import io.inji.verify.dto.dcql.ClaimQueryDto;
import io.inji.verify.dto.dcql.CredentialQueryDto;
import io.inji.verify.dto.dcql.DCQLQueryDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.enums.VPRequestStatus;
import io.inji.verify.exception.JWTCreationException;
import io.inji.verify.exception.DirectPostJwtKeyException;
import io.inji.verify.exception.VPRequestNotFoundException;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.models.AuthorizationRequestCreateResponse;
import io.inji.verify.models.VPSubmission;
import io.inji.verify.repository.AuthorizationRequestCreateResponseRepository;
import io.inji.verify.repository.VPSubmissionRepository;
import io.inji.verify.services.KeyManagementService;
import io.inji.verify.services.DirectPostJwtKeyService;
import io.inji.verify.services.DirectPostJwtKeyService.DirectPostJwtKey;
import io.inji.verify.shared.Constants;
import io.inji.verify.services.VerifiablePresentationRequestService;
import io.inji.verify.utils.OriginAudienceResolver;
import io.inji.verify.utils.SecurityUtils;
import io.inji.verify.utils.Utils;
import io.inji.verify.validator.DcqlValidator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataAccessException;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.async.DeferredResult;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.text.ParseException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.NoSuchElementException;
import java.util.Date;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import static io.inji.verify.shared.Constants.VP_FORMATS_SUPPORTED;

@Service
@Slf4j
public class VerifiablePresentationRequestServiceImpl implements VerifiablePresentationRequestService {

    final AuthorizationRequestCreateResponseRepository authorizationRequestCreateResponseRepository;
    final VPSubmissionRepository vpSubmissionRepository;
    final KeyManagementService<OctetKeyPair> keyManagementService;
    final ObjectMapper objectMapper;
    final DcqlValidator dcqlValidator;
    final DirectPostJwtKeyService directPostJwtKeyService;

    @Value("${inji.vp-request.long-polling-timeout}")
    Long defaultTimeout;

    @Value("${inji.vp-submission.base-url}")
    String verifyServiceBaseUrl;

    @Value("${inji.did.verify.public.key.uri}")
    String verifyPublicKeyURI;

    /**
     * The DNS name a x509_san_dns client_id is expected to claim for this deployment. Declared
     * independently of inji.vp-submission.base-url (which can churn in dev, e.g. behind a tunnel)
     * — every deployment sets this once to match its own certificate's SAN, the same way
     * inji.did.verify.uri is independently declared for kid mode. Default matches the SAN baked
     * into the bundled sample keystore (test.p12).
     */
    @Value("${inji.verify.x509-san-dns.host:test.example.com}")
    String x509SanDnsHost = "test.example.com";

    ConcurrentHashMap<String, DeferredResult<VPRequestStatusDto>> vpRequestStatusListeners = new ConcurrentHashMap<>();

    private static final int MAX_ECHOED_VALUE_LENGTH = 32;
    private static final Pattern NONCE_PATTERN = Pattern.compile("^[A-Za-z0-9\\-._~]{16,}$");
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "0.0.0.0");
    private static final Pattern DNS_NAME_PATTERN = Pattern.compile(
            "^(?=.{1,253}$)(?!-)[A-Za-z0-9-]{1,63}(?<!-)(\\.(?!-)[A-Za-z0-9-]{1,63}(?<!-)){0,126}$");

    public VerifiablePresentationRequestServiceImpl(
            AuthorizationRequestCreateResponseRepository authorizationRequestCreateResponseRepository,
            VPSubmissionRepository vpSubmissionRepository,
            KeyManagementService<OctetKeyPair> keyManagementService,
            ObjectMapper objectMapper,
            DcqlValidator dcqlValidator,
            DirectPostJwtKeyService directPostJwtKeyService) {
        this.authorizationRequestCreateResponseRepository = authorizationRequestCreateResponseRepository;
        this.vpSubmissionRepository = vpSubmissionRepository;
        this.keyManagementService = keyManagementService;
        this.objectMapper = objectMapper;
        this.dcqlValidator = dcqlValidator;
        this.directPostJwtKeyService = directPostJwtKeyService;
    }

    @Override
    public VPRequestResponseDto createAuthorizationRequest(VPRequestCreateDto vpRequestCreate, Optional<String> submissionOrigin) {
        log.info("Creating authorization request");
        dcqlValidator.validate(vpRequestCreate.getDcqlQuery());
        validateX509SanDnsHost(vpRequestCreate.getClientId());
        validateHttpsForX509SanDns(vpRequestCreate.getClientId());
        validateCertificateChainConfigured(vpRequestCreate.getClientId());
        String transactionId = vpRequestCreate.getTransactionId() != null ? vpRequestCreate.getTransactionId() : Utils.generateID(Constants.TRANSACTION_ID_PREFIX);
        String requestId = Utils.generateID(Constants.REQUEST_ID_PREFIX);
        long expiresAt = Instant.now().plusSeconds(Constants.DEFAULT_EXPIRY).toEpochMilli();
        String nonce;
        if (StringUtils.hasText(vpRequestCreate.getNonce())) {
            if (!NONCE_PATTERN.matcher(vpRequestCreate.getNonce()).matches()) {
                throw new VPRequestValidationException(ErrorCode.NONCE_INVALID);
            }
            nonce = vpRequestCreate.getNonce();
        } else {
            nonce = SecurityUtils.generateNonce();
        }
        boolean responseCodeValidationRequired = vpRequestCreate.isResponseCodeValidationRequired();
        String responseMode = StringUtils.hasText(vpRequestCreate.getResponseMode())
                ? vpRequestCreate.getResponseMode()
                : Constants.RESPONSE_MODE_DIRECT_POST;
        if (!Constants.SUPPORTED_RESPONSE_MODES.contains(responseMode)) {
            throw new VPRequestValidationException(ErrorCode.INVALID_RESPONSE_MODE,
                    "Unsupported response mode: " + sanitizeForMessage(responseMode) + ". Supported: "
                            + String.join(", ", Constants.SUPPORTED_RESPONSE_MODES) + ".");
        }

        boolean isDcApi = Constants.RESPONSE_MODE_DC_API.equals(responseMode);
        boolean isDirectPostJwt = Constants.RESPONSE_MODE_DIRECT_POST_JWT.equals(responseMode);
        // dc_api: the wallet must be able to authenticate the verifier through a signed request.
        // direct_post.jwt: the public encryption key goes in client_metadata of the signed Request
        // Object; an unsigned request could have that key swapped by an attacker.
        validateMdocRequirements(vpRequestCreate.getDcqlQuery(), isDirectPostJwt);
        applyIntentToRetain(vpRequestCreate.getDcqlQuery());
        if (isDcApi) {
            requireSignedClientId(vpRequestCreate.getClientId(), responseMode, ErrorCode.DC_API_REQUIRES_SIGNED_CLIENT_ID);
        } else if (isDirectPostJwt) {
            requireSignedClientId(vpRequestCreate.getClientId(), responseMode, ErrorCode.DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID);
        }
        List<String> expectedOrigins = null;
        String responseUri;
        if (isDcApi) {
            if (responseCodeValidationRequired) {
                throw new VPRequestValidationException(ErrorCode.DC_API_RESPONSE_CODE_NOT_SUPPORTED);
            }
            String verifierOrigin = OriginAudienceResolver.canonicalize(submissionOrigin.orElse(null))
                    .orElseThrow(() -> new VPRequestValidationException(ErrorCode.VERIFIER_ORIGIN_REQUIRED));
            expectedOrigins = List.of(verifierOrigin);
            responseUri = verifyServiceBaseUrl + Constants.VP_DC_API_SUBMISSION_URI;
        } else if (isDirectPostJwt) {
            responseUri = verifyServiceBaseUrl + Constants.VP_DIRECT_POST_JWT_SUBMISSION_URI;
        } else {
            responseUri = verifyServiceBaseUrl + Constants.VP_DIRECT_POST_SUBMISSION_URI;
            responseUri = validateAndResolveRedirectUriClientId(vpRequestCreate.getClientId(), responseUri);
        }

        // direct_post.jwt: a new key pair per request; its public key is sent in client_metadata.
        DirectPostJwtKey encryptionKey = isDirectPostJwt ? directPostJwtKeyService.generateKey() : null;

        AuthorizationRequestResponseDto authorizationRequestResponseDto = new AuthorizationRequestResponseDto(
                vpRequestCreate.getClientId(),
                vpRequestCreate.getDcqlQuery(),
                null,
                nonce,
                responseUri,
                false,
                responseCodeValidationRequired,
                responseMode,
                expectedOrigins
        );

        AuthorizationRequestCreateResponse authorizationRequestCreateResponse = encryptionKey == null
                ? new AuthorizationRequestCreateResponse(requestId, transactionId, authorizationRequestResponseDto, expiresAt)
                : new AuthorizationRequestCreateResponse(requestId, transactionId, authorizationRequestResponseDto, expiresAt,
                        encryptionKey.kid(), encryptionKey.wrappedPrivateKey(), encryptionKey.publicJwk());
        try {
            authorizationRequestCreateResponseRepository.save(authorizationRequestCreateResponse);
        } catch (DataAccessException e) {
            if (encryptionKey == null) {
                throw e;
            }
            log.error("Failed to save authorization request with response encryption key, requestId={}: {}",
                    requestId, e.getClass().getSimpleName());
            throw new DirectPostJwtKeyException(ErrorCode.RESPONSE_ENCRYPTION_KEY_GENERATION_FAILED);
        }
        log.info("Authorization request created with responseMode={}", responseMode);

        String clientId = vpRequestCreate.getClientId();
        if (isSignedRequestScheme(clientId)) {
            String requestUri = verifyServiceBaseUrl + Constants.VP_REQUEST_URI + "/" + requestId;
            return new VPRequestResponseDto(transactionId, requestId, null, expiresAt, requestUri, isDcApi ? responseUri : null);
        }
        return new VPRequestResponseDto(transactionId, requestId, authorizationRequestResponseDto, expiresAt, null, null);
    }

    private static boolean requestsMdoc(DCQLQueryDto dcqlQuery) {
        return dcqlQuery != null && dcqlQuery.getCredentials() != null && dcqlQuery.getCredentials().stream()
                .anyMatch(cq -> Constants.FORMAT_MSO_MDOC.equals(cq.getFormat()));
    }

    /**
     * An mso_mdoc request needs an encrypted response: the encryption key's thumbprint is part of the
     * session transcript the holder signs. direct_post, dc_api and a missing response mode are refused.
     * The signed client_id this needs is enforced by the existing direct_post.jwt rule.
     * An ISO 18013-5 DeviceResponse always carries the holder proof, so
     * require_cryptographic_holder_binding: false is refused for mso_mdoc.
     */
    private static void validateMdocRequirements(DCQLQueryDto dcqlQuery, boolean isDirectPostJwt) {
        if (!requestsMdoc(dcqlQuery)) {
            return;
        }
        if (!isDirectPostJwt) {
            throw new VPRequestValidationException(ErrorCode.MDOC_REQUIRES_ENCRYPTED_RESPONSE);
        }
        boolean holderBindingWaived = dcqlQuery.getCredentials().stream()
                .anyMatch(cq -> Constants.FORMAT_MSO_MDOC.equals(cq.getFormat())
                        && Boolean.FALSE.equals(cq.getRequire_cryptographic_holder_binding()));
        if (holderBindingWaived) {
            throw new VPRequestValidationException(ErrorCode.MDOC_REQUIRES_HOLDER_BINDING);
        }
    }

    /**
     * intent_to_retain is set by the service, not the caller: true on every mso_mdoc claim, and
     * removed from claims of other formats, for which it is not defined.
     */
    private static void applyIntentToRetain(DCQLQueryDto dcqlQuery) {
        if (dcqlQuery == null || dcqlQuery.getCredentials() == null) {
            return;
        }
        for (CredentialQueryDto credential : dcqlQuery.getCredentials()) {
            if (credential.getClaims() == null) {
                continue;
            }
            boolean isMdoc = Constants.FORMAT_MSO_MDOC.equals(credential.getFormat());
            for (ClaimQueryDto claim : credential.getClaims()) {
                claim.setIntentToRetain(isMdoc ? Boolean.TRUE : null);
            }
        }
    }

    private static boolean isSignedRequestScheme(String clientId) {
        return clientId != null && Constants.SIGNED_CLIENT_ID_PREFIXES.stream()
                .anyMatch(prefix -> clientId.startsWith(prefix + ":"));
    }

    /**
     * Rejects a {@code responseMode} that needs a signed Request Object when the client_id is not
     * one of {@link Constants#SIGNED_CLIENT_ID_PREFIXES}.
     */
    private static void requireSignedClientId(String clientId, String responseMode, ErrorCode errorCode) {
        if (isSignedRequestScheme(clientId)) {
            return;
        }
        throw new VPRequestValidationException(errorCode,
                "Response mode " + responseMode + " is not supported with client identifier prefix "
                        + sanitizeForMessage(getClientIdPrefix(clientId)) + ". Supported: "
                        + String.join(", ", Constants.SIGNED_CLIENT_ID_PREFIXES) + ".");
    }

    /** Caller-supplied value for error messages and logs: CR/LF removed and length capped. */
    private static String sanitizeForMessage(String value) {
        String singleLine = value.replaceAll("[\r\n]", "_");
        return singleLine.length() > MAX_ECHOED_VALUE_LENGTH
                ? singleLine.substring(0, MAX_ECHOED_VALUE_LENGTH) + "..."
                : singleLine;
    }

    /**
     * Per OpenID4VP 1.0 Section 5.9, the Client Identifier Prefix is the part before the first
     * ':'; a client_id without ':' is pre-registered.
     */
    private static String getClientIdPrefix(String clientId) {
        int colon = clientId == null ? -1 : clientId.indexOf(':');
        return colon > 0 ? clientId.substring(0, colon) : Constants.CLIENT_ID_PREFIX_PRE_REGISTERED;
    }

    /**
     * Per OpenID4VP 1.0, a {@code redirect_uri:} client_id is the Verifier {@code response_uri}
     * (direct_post). Extract that URI, reject empty/malformed/non-HTTPS values, and reject a URI
     * that does not match this deployment's submission URL — otherwise a spec-compliant wallet
     * would POST the VP to an attacker-controlled endpoint.
     */
    private String validateAndResolveRedirectUriClientId(String clientId, String serviceResponseUri) {
        String prefix = Constants.CLIENT_ID_PREFIX_REDIRECT_URI + ":";
        if (clientId == null || !clientId.startsWith(prefix)) {
            return serviceResponseUri;
        }
        String claimedUri = clientId.substring(prefix.length());
        if (!StringUtils.hasText(claimedUri)) {
            throw new VPRequestValidationException(ErrorCode.CLIENT_ID_REDIRECT_URI_INVALID,
                    "client_id value after the redirect_uri: prefix must not be empty.");
        }
        if (!isAbsoluteHttpsUri(claimedUri)) {
            throw new VPRequestValidationException(ErrorCode.CLIENT_ID_REDIRECT_URI_INVALID,
                    "client_id value '" + claimedUri + "' after the redirect_uri: prefix is not a "
                            + "well-formed absolute https URI.");
        }
        if (!claimedUri.equals(serviceResponseUri)) {
            throw new VPRequestValidationException(ErrorCode.CLIENT_ID_REDIRECT_URI_MISMATCH,
                    "client_id URI '" + claimedUri + "' does not match this deployment's response_uri "
                            + "('" + serviceResponseUri + "').");
        }
        return claimedUri;
    }

    private static boolean isAbsoluteHttpsUri(String value) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return uri.isAbsolute()
                    && scheme != null
                    && host != null
                    && !host.isEmpty()
                    && "https".equalsIgnoreCase(scheme);
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Per OpenID4VP 1.0 5.9.3: unless the wallet already trusts this client_id via some
     * allowlist, the DNS name in an x509_san_dns client_id must match this deployment's declared
     * identity. Compared against the independently-configured inji.verify.x509-san-dns.host
     * (not derived from inji.vp-submission.base-url, which can churn in dev — e.g. behind a
     * tunnel — independently of what identity this deployment's certificate actually asserts).
     * Checked at request-creation time (cheap, string-only) rather than at JWT-sign time.
     */
    private void validateX509SanDnsHost(String clientId) {
        String prefix = Constants.CLIENT_ID_PREFIX_X509_SAN_DNS + ":";
        if (clientId == null || !clientId.startsWith(prefix)) {
            return;
        }
        String claimedDns = clientId.substring(prefix.length());
        if (!DNS_NAME_PATTERN.matcher(claimedDns).matches()) {
            throw new VPRequestValidationException(ErrorCode.CLIENT_ID_DNS_NAME_INVALID,
                    "client_id value '" + claimedDns + "' after the x509_san_dns: prefix is not a "
                            + "syntactically valid DNS name.");
        }
        if (x509SanDnsHost == null || !x509SanDnsHost.equalsIgnoreCase(claimedDns)) {
            throw new VPRequestValidationException(ErrorCode.CLIENT_ID_HOST_MISMATCH,
                    "client_id DNS name '" + claimedDns + "' does not match this deployment's configured "
                            + "inji.verify.x509-san-dns.host ('" + x509SanDnsHost + "').");
        }
    }

    /**
     * request_uri delivers a signed JWT the wallet trusts implicitly (its own certificate chain
     * is embedded right there in the response) — plaintext HTTP would let a network attacker
     * substitute or tamper with it in transit. Enforced for x509_san_dns specifically (not
     * decentralized_identifier, to avoid changing behavior for existing deployments of that
     * scheme); skipped for loopback hosts so local dev keeps working over plain HTTP.
     */
    private void validateHttpsForX509SanDns(String clientId) {
        String prefix = Constants.CLIENT_ID_PREFIX_X509_SAN_DNS + ":";
        if (clientId == null || !clientId.startsWith(prefix) || verifyServiceBaseUrl == null) {
            return;
        }
        URI baseUri;
        try {
            baseUri = URI.create(verifyServiceBaseUrl);
        } catch (IllegalArgumentException e) {
            // Fail closed, not open: this check exists specifically to keep an insecure/broken
            // request_uri endpoint from being handed to a wallet for x509_san_dns requests.
            throw new VPRequestValidationException(ErrorCode.REQUEST_URI_INSECURE,
                    "inji.vp-submission.base-url ('" + verifyServiceBaseUrl + "') is not a valid URI.");
        }
        String host = baseUri.getHost();
        if (host == null || host.isEmpty()) {
            throw new VPRequestValidationException(ErrorCode.REQUEST_URI_INSECURE,
                    "inji.vp-submission.base-url ('" + verifyServiceBaseUrl + "') must be an absolute URL "
                            + "with a host for the x509_san_dns client_id scheme.");
        }
        boolean isLocal = LOCAL_HOSTS.contains(host.toLowerCase());
        if (!isLocal && !"https".equalsIgnoreCase(baseUri.getScheme())) {
            throw new VPRequestValidationException(ErrorCode.REQUEST_URI_INSECURE,
                    "inji.vp-submission.base-url ('" + verifyServiceBaseUrl + "') must use https for the "
                            + "x509_san_dns client_id scheme outside local/dev environments.");
        }
    }

    /**
     * Fails fast at request-creation time if this deployment's keystore has no certificate chain
     * configured for x509_san_dns, rather than only surfacing that at JWT-signing time (when the
     * wallet fetches request_uri). The signing-time check in createAndSignAuthorizationRequestJwt
     * stays in place too, since the keystore could theoretically change between request creation
     * and the wallet's fetch.
     */
    private void validateCertificateChainConfigured(String clientId) {
        String prefix = Constants.CLIENT_ID_PREFIX_X509_SAN_DNS + ":";
        if (clientId == null || !clientId.startsWith(prefix)) {
            return;
        }
        X509Certificate[] certChain;
        try {
            certChain = keyManagementService.getCertificateChain();
        } catch (RuntimeException e) {
            log.error("Could not read a signing certificate chain for x509_san_dns client_id: {}", e.getMessage());
            throw new VPRequestValidationException(ErrorCode.CLIENT_ID_CERTIFICATE_CHAIN_MISSING);
        }
        if (certChain == null || certChain.length == 0) {
            log.error("Keystore returned an empty certificate chain for x509_san_dns client_id");
            throw new VPRequestValidationException(ErrorCode.CLIENT_ID_CERTIFICATE_CHAIN_MISSING);
        }
    }

    @Override
    public VPRequestStatusDto getCurrentRequestStatus(String requestId) {
        VPSubmission vpSubmission = vpSubmissionRepository.findById(requestId).orElse(null);

        if (vpSubmission != null) {
            return new VPRequestStatusDto(VPRequestStatus.VP_SUBMITTED);
        }
        Long expiresAt = authorizationRequestCreateResponseRepository.findById(requestId).map(AuthorizationRequestCreateResponse::getExpiresAt).orElse(null);
        if (expiresAt == null) {
            return null;
        }
        if (Instant.now().toEpochMilli() > expiresAt) {
            return new VPRequestStatusDto(VPRequestStatus.EXPIRED);
        }
        return new VPRequestStatusDto(VPRequestStatus.ACTIVE);
    }

    @Override
    public List<String> getLatestRequestIdFor(String transactionId) {
        return authorizationRequestCreateResponseRepository.findAllByTransactionIdOrderByExpiresAtDesc(transactionId).stream().map(AuthorizationRequestCreateResponse::getRequestId).toList();
    }

    @Override
    public AuthorizationRequestCreateResponse getLatestAuthorizationRequestFor(String transactionId) {
        try {
            String requestId = getLatestRequestIdFor(transactionId).getFirst();
            return authorizationRequestCreateResponseRepository.findById(requestId).orElse(null);
        }catch (NoSuchElementException e){
            return null;
        }
    }

    private void registerVpRequestStatusListener(String requestId, DeferredResult<VPRequestStatusDto> result) {
        vpRequestStatusListeners.put(requestId, result);
    }

    @Override
    public void invokeVpRequestStatusListener(String requestId) {
        Optional.ofNullable(vpRequestStatusListeners.get(requestId)).ifPresent(vpRequestStatusDtoDeferredResult -> {
            vpRequestStatusDtoDeferredResult.setResult(new VPRequestStatusDto(VPRequestStatus.VP_SUBMITTED));
            vpRequestStatusListeners.remove(requestId);
        });
    }

    @Override
    public DeferredResult<VPRequestStatusDto> getStatus(String requestId) {
        return authorizationRequestCreateResponseRepository
                .findById(requestId)
                .map(authorizationRequestCreateResponse -> {
                    long expiresAt = authorizationRequestCreateResponse.getExpiresAt();
                    long timeToExpiry = expiresAt - Instant.now().toEpochMilli();
                    Long timeOut = timeToExpiry > defaultTimeout ? defaultTimeout : timeToExpiry;
                    DeferredResult<VPRequestStatusDto> result = new DeferredResult<>(timeOut);
                    VPRequestStatusDto currentRequestStatus = getCurrentRequestStatus(requestId);

                    if (currentRequestStatus.getStatus() == VPRequestStatus.EXPIRED) {
                        result.setResult(new VPRequestStatusDto(VPRequestStatus.EXPIRED));
                        return result;
                    }

                    if (currentRequestStatus.getStatus() == VPRequestStatus.VP_SUBMITTED) {
                        result.setResult(new VPRequestStatusDto(VPRequestStatus.VP_SUBMITTED));
                        return result;
                    }

                    result.onTimeout(() -> result.setResult(getCurrentRequestStatus(requestId)));
                    // cleanup on timeout
                    result.onTimeout(() -> {
                        vpRequestStatusListeners.remove(requestId);
                        result.setResult(getCurrentRequestStatus(requestId));
                    });

                    // cleanup on completion
                    result.onCompletion(() ->
                            vpRequestStatusListeners.remove(requestId)
                    );
                    
                    registerVpRequestStatusListener(requestId, result);
                    return result;
                })
                .orElseGet(() -> {
                    DeferredResult<VPRequestStatusDto> result = new DeferredResult<>();
                    result.setErrorResult(new VPRequestNotFoundException());
                    return result;
                });
    }

    @Override
    public String getVPRequestJwt(String requestId) throws VPRequestNotFoundException {
        return authorizationRequestCreateResponseRepository
                .findById(requestId)
                .map(authorizationRequestCreateResponse -> {
                    AuthorizationRequestResponseDto details = authorizationRequestCreateResponse.getAuthorizationDetails();
                    String verifierDid = details.getClientId();
                    String state = authorizationRequestCreateResponse.getRequestId();
                    return createAndSignAuthorizationRequestJwt(verifierDid, authorizationRequestCreateResponse.getAuthorizationDetails(), state,
                            authorizationRequestCreateResponse.getResponseEncryptionPublicJwk());
                })
                .orElseThrow(VPRequestNotFoundException::new);
    }

    private String createAndSignAuthorizationRequestJwt(String verifierDid, AuthorizationRequestResponseDto authorizationRequest, String state,
                                                        String encryptionPublicJwk) {

        try {

            String issuer = verifierDid != null
                    ? verifierDid.replaceFirst("^(" + Constants.CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER
                            + "|" + Constants.CLIENT_ID_PREFIX_X509_SAN_DNS + "):", "")
                    : verifierDid;
            boolean isDcApi = Constants.RESPONSE_MODE_DC_API.equals(authorizationRequest.getResponseMode());

            JWTClaimsSet.Builder claimsBuilder = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .audience(Constants.AUD_SELF_ISSUED)
                    .issueTime(Date.from(Instant.now()))
                    .claim("client_id", verifierDid)
                    .jwtID(UUID.randomUUID().toString())
                    .claim("response_type", authorizationRequest.getResponseType())
                    .claim("response_mode", authorizationRequest.getResponseMode())
                    .claim("nonce", authorizationRequest.getNonce());

            if (isDcApi) {
                claimsBuilder.claim("expected_origins", authorizationRequest.getExpectedOrigins());
            } else {
                claimsBuilder
                        .claim("state", state)
                        .claim("response_uri", authorizationRequest.getResponseUri());
            }

            if (verifierDid != null && isSignedRequestScheme(verifierDid)) {
                claimsBuilder.claim(
                        "client_metadata",
                        buildClientMetadata(authorizationRequest.getResponseMode(), encryptionPublicJwk)
                );
            }

            // DCQL-only: never emit presentation_definition / presentation_definition_uri claims (spec).
            if (authorizationRequest.getDcqlQuery() != null) {
                String dcqlQueryJson = objectMapper.writeValueAsString(authorizationRequest.getDcqlQuery());
                claimsBuilder.claim("dcql_query", JSONObjectUtils.parse(dcqlQueryJson));
            }

            JWTClaimsSet claimsSet = claimsBuilder.build();

            JWSHeader.Builder jwsHeaderBuilder = new JWSHeader.Builder(JWSAlgorithm.EdDSA)
                    .type(new JOSEObjectType("oauth-authz-req+jwt"));

            // Which header this JWT gets is derived entirely from the client_id scheme itself,
            // so the header always matches what's actually claimed. A deployment can serve both
            // schemes side by side — decentralized_identifier:... requests get kid, x509_san_dns:...
            // requests get x5c — since both simply need the same underlying Ed25519 key dressed
            // differently in the header.
            if (verifierDid != null && verifierDid.startsWith(Constants.CLIENT_ID_PREFIX_X509_SAN_DNS + ":")) {
                X509Certificate[] certChain;
                try {
                    certChain = keyManagementService.getCertificateChain();
                } catch (RuntimeException e) {
                    // e.g. no cert configured in the keystore for this deployment — fail clearly
                    // rather than letting a raw exception escape or serving a broken JWT.
                    log.error("Could not read a signing certificate chain for x509_san_dns client_id: {}", e.getMessage());
                    throw new JWTCreationException();
                }
                if (certChain == null || certChain.length == 0) {
                    log.error("Keystore returned an empty certificate chain for x509_san_dns client_id");
                    throw new JWTCreationException();
                }
                for (X509Certificate cert : certChain) {
                    validateCertNotExpired(cert);
                }
                validateSanMatchesIssuer(issuer, certChain[0]);
                jwsHeaderBuilder.x509CertChain(toBase64CertChain(certChain));
            } else {
                jwsHeaderBuilder.keyID(verifyPublicKeyURI);
            }

            JWSHeader jwsHeader = jwsHeaderBuilder.build();
            SignedJWT signedJWT = new SignedJWT(jwsHeader, claimsSet);
            JWSSigner signer = new Ed25519Signer(keyManagementService.getKeyPair());

            signedJWT.sign(signer);
            return signedJWT.serialize();
        } catch (ParseException | JOSEException | JsonProcessingException | CertificateEncodingException
                 | CertificateParsingException e) {
            log.error("Error generating JWT: {}", e.getMessage());
            throw new JWTCreationException();
        }
    }

    /**
     * client_metadata for a signed Request Object. For direct_post.jwt it also carries the request's
     * public encryption key ({@code jwks}) and the accepted {@code enc} values (OpenID4VP 1.0
     * Section 8.3). Serialized with Jackson so these fields are left out, not sent as null, for
     * other response modes.
     */
    private Map<String, Object> buildClientMetadata(String responseMode, String encryptionPublicJwk)
            throws ParseException, JsonProcessingException {
        ClientMetadataDto clientMetadata = new ClientMetadataDto(VP_FORMATS_SUPPORTED);
        if (Constants.RESPONSE_MODE_DIRECT_POST_JWT.equals(responseMode)) {
            if (!StringUtils.hasText(encryptionPublicJwk)) {
                log.error("direct_post.jwt request has no stored response encryption public key");
                throw new JWTCreationException();
            }
            // toPublicJWK() makes sure no private key material can ever be sent.
            JWK publicJwk = JWK.parse(encryptionPublicJwk).toPublicJWK();
            clientMetadata = new ClientMetadataDto(
                    VP_FORMATS_SUPPORTED,
                    new JWKSet(publicJwk).toJSONObject(),
                    directPostJwtKeyService.getEncValuesSupported());
        }
        return JSONObjectUtils.parse(objectMapper.writeValueAsString(clientMetadata));
    }

    /**
     * Base64-DER-encodes a leaf-first cert chain for the {@code x5c} header, used instead of
     * {@code kid} when the client_id uses the {@code x509_san_dns} scheme.
     */
    private List<Base64> toBase64CertChain(X509Certificate[] certChain) throws CertificateEncodingException {
        List<Base64> x5c = new ArrayList<>(certChain.length);
        for (X509Certificate cert : certChain) {
            x5c.add(Base64.encode(cert.getEncoded()));
        }
        return x5c;
    }

    /**
     * A signing cert past its notAfter (or not yet at its notBefore) must never be embedded in an
     * x5c header — any spec-compliant wallet validates the cert chain itself and would reject the
     * request anyway, so failing fast here surfaces the real cause (an unrotated/misconfigured
     * keystore) instead of a downstream wallet-side rejection that's hard to diagnose.
     */
    private void validateCertNotExpired(X509Certificate leafCert) {
        try {
            leafCert.checkValidity();
        } catch (CertificateExpiredException | CertificateNotYetValidException e) {
            log.error("Signing certificate is not currently valid: {}", e.getMessage());
            throw new JWTCreationException();
        }
    }

    /**
     * The {@code x509_san_dns} scheme requires the client_id's DNS name (the {@code iss}/issuer
     * value here, prefix already stripped) to actually be present in the signing certificate's
     * Subject Alternative Names — otherwise a wallet validating the cert against the claimed
     * identity would reject it anyway. Catches keystore/client_id drift at sign time rather than
     * producing a JWT no compliant wallet would trust.
     */
    private void validateSanMatchesIssuer(String issuer, X509Certificate leafCert) throws CertificateParsingException {
        Collection<List<?>> sanEntries = leafCert.getSubjectAlternativeNames();
        boolean matches = sanEntries != null && sanEntries.stream()
                .filter(entry -> entry.size() >= 2 && Integer.valueOf(2).equals(entry.get(0))) // type 2 = dNSName
                .anyMatch(entry -> issuer.equalsIgnoreCase(String.valueOf(entry.get(1))));
        if (!matches) {
            log.error("client_id DNS name '{}' not found in signing certificate's Subject Alternative Names", issuer);
            throw new JWTCreationException();
        }
    }
}
