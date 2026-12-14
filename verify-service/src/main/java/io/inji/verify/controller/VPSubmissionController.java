package io.inji.verify.controller;

import io.inji.verify.dto.core.ErrorDto;
import io.inji.verify.dto.submission.DcApiVpSubmissionRequestDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.InvalidVpTokenException;
import io.inji.verify.exception.RedirectUriGenerationException;
import io.inji.verify.exception.VPAlreadySubmittedException;
import io.inji.verify.exception.InvalidDirectPostJwtResponseException;
import io.inji.verify.exception.ResponseEncryptionKeyUnavailableException;
import io.inji.verify.exception.DirectPostJwtKeyException;
import io.inji.verify.exception.SignedResponseNotAllowedException;
import io.inji.verify.exception.UnsupportedResponseEncryptionException;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.services.VerifiablePresentationSubmissionService;
import io.inji.verify.shared.Constants;
import io.inji.verify.utils.SubmissionOriginExtractor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.inji.verify.shared.Constants.VP_DC_API_SUBMISSION_URI;
import static io.inji.verify.shared.Constants.VP_DIRECT_POST_SUBMISSION_URI;
import static io.inji.verify.shared.Constants.VP_DIRECT_POST_JWT_SUBMISSION_URI;

/**
 * Controller to handle Verifiable Presentation (VP) submission requests.
 * This controller validates incoming VP submissions and processes them according to the VP request details.
 */
@RestController
@Slf4j
public class VPSubmissionController {

    private static final Set<String> ALLOWED_PARAMS = Set.of("vp_token", "state", "error", "error_description");

    final VerifiablePresentationSubmissionService verifiablePresentationSubmissionService;

    public VPSubmissionController(VerifiablePresentationSubmissionService verifiablePresentationSubmissionService) {
        this.verifiablePresentationSubmissionService = verifiablePresentationSubmissionService;
    }

    /**
     * Endpoint to handle VP submission via POST request. Validates the incoming
     * request
     *
     * @param vpToken          - The vp_token parameter from the request, which may
     *                         be null or empty
     * @param state            - The state parameter from the request, which is
     *                         required and must not be empty
     * @param error            - The error parameter from the request, which may be
     *                         null or empty
     * @param errorDescription - The error_description parameter from the request,
     *                         which may be null or empty
     * @param request          - The HttpServletRequest object containing the
     *                         request parameters to be validated
     * @return
     */
    @Operation(summary = "Submit Verifiable Presentation (VP) in response to a VP request. Validates the submission and processes it according to the VP request details.")
    @ApiResponse(
            responseCode = "200",
            description = "VP submission processed successfully. If a response code was generated, the response will include a redirect_uri for the client to be redirected to."
    )
    @PostMapping(path = VP_DIRECT_POST_SUBMISSION_URI, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Object> submitVP(
            @Parameter(description = "The vp_token containing the Verifiable Presentation data. This parameter is optional but either this or the error parameter must be provided. If provided, it must be a valid JSON object with specific structure rules.")
            @RequestParam(value = "vp_token", required = false) String vpToken,
            @Parameter(description = "The state parameter from the request, which is required and must not be empty.")
            @RequestParam(value = "state", required = true) String state,
            @Parameter(description = "The error parameter from the request, which may be null or empty.")
            @RequestParam(value = "error", required = false) String error,
            @Parameter(description = "The error_description parameter from the request, which may be null or empty.")
            @RequestParam(value = "error_description", required = false) String errorDescription,
            HttpServletRequest request) {

        // Log incoming request parameters
        log.debug("Received VP submission with state: {}, error: {}, error_description: {}", state, error,
                errorDescription);
        logVpTokenLength("VP", vpToken);

        try {
            for (String key : request.getParameterMap().keySet()) {
                if (!ALLOWED_PARAMS.contains(key)) {
                    throw new VPRequestValidationException(ErrorCode.UNKNOWN_PARAMETER, "Invalid parameter: " + sanitizeParamName(key));
                }
            }

            // No origin on this endpoint; requests of any other response_mode are refused with RESPONSE_MODE_MISMATCH.
            Map<String, Object> response = verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    vpToken, state, error, errorDescription, Constants.RESPONSE_MODE_DIRECT_POST, Optional.empty());
            return ResponseEntity.status(HttpStatus.OK).body(response);
        } catch (VPRequestValidationException | VPAlreadySubmittedException | InvalidVpTokenException
                 | RedirectUriGenerationException e) {
            return toErrorResponse(e, state);
        }
    }

    @Operation(summary = "Submit an encrypted Verifiable Presentation (VP) response (direct_post.jwt). Decrypts and validates the submission and processes it according to the VP request details.")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "VP submission processed successfully. If a response code was generated, the response will include a redirect_uri for the client to be redirected to."),
            @ApiResponse(
                    responseCode = "400",
                    description = "The submission was rejected as invalid_request: unknown, repeated or excess parameters; 'response' sent together with other parameters; neither 'response' nor 'error' provided; response is a signed JWS or not a valid JWE or cannot be decrypted; unsupported JWE header; state mismatch; no matching, expired, already submitted or wrong-response_mode VP request; or an invalid vp_token.",
                    content = @Content(schema = @Schema(implementation = ErrorDto.class))),
            @ApiResponse(
                    responseCode = "413",
                    description = "The request body exceeds the maximum allowed response size.",
                    content = @Content(schema = @Schema(implementation = ErrorDto.class))),
            @ApiResponse(
                    responseCode = "500",
                    description = "Server-side fault: response encryption is not configured, the stored response encryption key is unavailable, or the redirect_uri could not be built.",
                    content = @Content(schema = @Schema(implementation = ErrorDto.class)))
    })
    @PostMapping(path = VP_DIRECT_POST_JWT_SUBMISSION_URI, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<?> submitDirectPostJwt(
            @Parameter(description = "The encrypted response as a compact JWE (five dot-separated base64url parts) whose payload carries the vp_token, or error, plus the state. Must not be a signed JWS. Optional, but either this or the error parameter must be provided. When sent, no other parameter may be sent.")
            @RequestParam(value = "response", required = false) String response,
            @Parameter(description = "The state parameter. Used only when 'response' is not sent; otherwise the state inside the JWE is used.")
            @RequestParam(value = "state", required = false) String state,
            @Parameter(description = "The error parameter. Used only when 'response' is not sent; required in that case.")
            @RequestParam(value = "error", required = false) String error,
            @Parameter(description = "The error_description parameter. Used only when 'response' is not sent.")
            @RequestParam(value = "error_description", required = false) String errorDescription,
            HttpServletRequest request) {

        try {
            Map<String, String[]> params = request.getParameterMap();
            for (Map.Entry<String, String[]> entry : params.entrySet()) {
                String key = entry.getKey();
                if (!Constants.DIRECT_POST_JWT_ALLOWED_PARAMS.contains(key)) {
                    throw new VPRequestValidationException(ErrorCode.UNKNOWN_PARAMETER, "Invalid parameter: " + sanitizeParamName(key));
                }
                // Repeated parameters are already rejected by DirectPostJwtSizeLimitFilter.
            }
            if (params.containsKey("response") && params.size() > 1) {
                throw new VPRequestValidationException(ErrorCode.UNKNOWN_PARAMETER,
                        "'response' must not be sent together with any other parameter");
            }
            if (!StringUtils.hasText(response) && !StringUtils.hasText(error)) {
                throw new VPRequestValidationException(ErrorCode.EITHER_VP_TOKEN_OR_ERROR_REQUIRED);
            }

            // Requests of any other response_mode are refused with RESPONSE_MODE_MISMATCH.
            Map<String, Object> result = verifiablePresentationSubmissionService.submitEncryptedVerifiablePresentation(
                    response, state, error, errorDescription);
            return ResponseEntity.status(HttpStatus.OK).body(result);
        } catch (VPRequestValidationException | VPAlreadySubmittedException | InvalidVpTokenException
                 | RedirectUriGenerationException | DirectPostJwtKeyException
                 | ResponseEncryptionKeyUnavailableException | InvalidDirectPostJwtResponseException e) {
            return toErrorResponse(e, state);
        }
    }


    @Operation(summary = "Submit Verifiable Presentation via Digital Credentials API (JSON). Correlates with requestId; no response_code/redirect_uri.")
    @ApiResponse(responseCode = "200", description = "VP submission accepted (empty body).")
    @PostMapping(path = VP_DC_API_SUBMISSION_URI, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> submitVpDcApi(
            @Valid @RequestBody DcApiVpSubmissionRequestDto body,
            HttpServletRequest request) {
        if (body == null || !StringUtils.hasText(body.getRequestId())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(new ErrorDto(ErrorCode.INVALID_REQUEST_ID_MISSING));
        }

        String requestId = body.getRequestId();
        String error = body.getError();
        String errorDescription = body.getErrorDescription();
        final String vpToken;
        if (body.getVpToken() != null && !body.getVpToken().isNull()) {
            vpToken = body.getVpToken().toString();
        } else {
            vpToken = null;
        }

        log.debug("Received DC API VP submission with requestId: {}, error: {}", requestId, error);
        logVpTokenLength("DC API VP", vpToken);

        try {
            // Same service entry + DCQL validation pipeline as direct-post; stored response_mode
            // drives origin checks and redirect_uri generation.
            verifiablePresentationSubmissionService.submitVerifiablePresentation(
                    vpToken, requestId, error, errorDescription, Constants.RESPONSE_MODE_DC_API, SubmissionOriginExtractor.from(request));
            return ResponseEntity.ok().build();
        } catch (VPRequestValidationException | VPAlreadySubmittedException | InvalidVpTokenException
                 | RedirectUriGenerationException e) {
            return toErrorResponse(e, requestId);
        }
    }

    private void logVpTokenLength(String label, String vpToken) {
        if (StringUtils.hasText(vpToken)) {
            log.debug("Received {} submission with vp_token length: {}", label, vpToken.length());
        }
    }

    private ResponseEntity<Object> toErrorResponse(Exception e, String correlationId) {
        if (e instanceof DirectPostJwtKeyException ex) {
            // Already logged as an operational fault by the submission service.
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorDto(ex.getErrorCode()));
        }
        if (e instanceof ResponseEncryptionKeyUnavailableException) {
            // Already logged as an operational fault by the submission service.
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorDto(ErrorCode.RESPONSE_ENCRYPTION_KEY_UNAVAILABLE));
        }
        if (e instanceof SignedResponseNotAllowedException) {
            // Already logged (without content) by the decoder.
            return badRequest(ErrorCode.SIGNED_RESPONSE_NOT_ALLOWED, null);
        }
        if (e instanceof UnsupportedResponseEncryptionException) {
            return badRequest(ErrorCode.UNSUPPORTED_RESPONSE_ENCRYPTION, null);
        }
        if (e instanceof InvalidDirectPostJwtResponseException) {
            // Already logged (requestId, kid, alg, enc, outcome) by the decoder.
            return badRequest(ErrorCode.INVALID_ENCRYPTED_RESPONSE, null);
        }
        if (e instanceof VPRequestValidationException ex) {
            log.error("VP submission validation error: {}", ex.getMessage());
            return badRequest(ex.getErrorCode(), ex.getMessage());
        }
        if (e instanceof VPAlreadySubmittedException ex) {
            log.debug("VP submission already exists for {}: {}", correlationId, ex.getMessage());
            return badRequest(ErrorCode.VP_ALREADY_SUBMITTED, null);
        }
        if (e instanceof InvalidVpTokenException ex) {
            log.error("Invalid VP token structure for {}: {}", correlationId, ex.getMessage());
            return badRequest(ErrorCode.VP_TOKEN_NOT_VALID_JSON_OBJECT, null);
        }
        // only RedirectUriGenerationException left
        log.error("Failed to build redirect_uri: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorDto(ErrorCode.REDIRECT_URI_NOT_FOUND));
    }

    private static ResponseEntity<Object> badRequest(ErrorCode errorCode, String message) {
        ErrorDto body = message != null
                ? new ErrorDto(errorCode.getErrorCode(), message)
                : new ErrorDto(errorCode);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    /**
     * Sanitizes an untrusted request parameter name before it is echoed back in an error
     * message: characters outside {@code A-Z}, {@code a-z}, {@code 0-9}, underscore, hyphen,
     * and period are replaced with underscores, and the result is truncated to 64 characters.
     */
    private static String sanitizeParamName(String key) {
        if (key == null) {
            return "";
        }
        String sanitized = key.replaceAll("[^A-Za-z0-9_.-]", "_");
        return sanitized.length() > 64 ? sanitized.substring(0, 64) : sanitized;
    }


}
