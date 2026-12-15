package io.inji.verify.services;

import java.util.Map;
import java.util.Optional;

import org.springframework.transaction.annotation.Transactional;

import io.inji.verify.dto.VerificationSessionRequestDto;
import io.inji.verify.dto.result.VPVerificationResultDto;
import io.inji.verify.dto.result.VerificationRequestDto;
import io.inji.verify.exception.CredentialStatusCheckException;
import io.inji.verify.exception.InvalidTransactionIdException;
import io.inji.verify.exception.InvalidVpTokenException;
import io.inji.verify.exception.RedirectUriGenerationException;
import io.inji.verify.exception.ResponseCodeException;
import io.inji.verify.exception.TokenMatchingFailedException;
import io.inji.verify.exception.VPAlreadySubmittedException;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.exception.VPSubmissionNotFoundException;
import io.inji.verify.exception.VPSubmissionWalletError;
import io.inji.verify.exception.VPVerificationException;
import io.inji.verify.exception.VPWithoutProofException;
import jakarta.validation.Valid;

public interface VerifiablePresentationSubmissionService {

    /**
     * Submits a Verifiable Presentation (VP) in response to a VP request. Validates the submission
     * and processes it according to the stored authorization request. The same pipeline serves
     * {@code direct_post}, {@code direct_post.jwt} and {@code dc_api}.
     * <p>
     * The submission is accepted only on the endpoint matching the {@code response_mode} the VP
     * request was created with. On a mismatch it fails with {@code RESPONSE_MODE_MISMATCH}, nothing
     * is saved and the request stays open.
     *
     * @param vpToken          The vp_token parameter from the request, which may be null or empty
     * @param state            The state / requestId parameter from the request, which is required and must not be empty
     * @param error            The error parameter from the request, which may be null or empty
     * @param errorDescription The error_description parameter from the request, which may be null or empty
     * @param endpointResponseMode The response mode of the endpoint that received the submission:
     *                         {@code direct_post}, {@code direct_post.jwt} or {@code dc_api}. The controller sets
     *                         it; it is not a request parameter
     * @param submissionOrigin Raw Origin/Referer from the web layer (required for DC API sessions)
     * @return the response body: empty if no response code was required, or containing a
     * {@code redirect_uri} entry if one was generated. For {@code dc_api}, typically empty
     * (HTTP 200 with no body).
     * @throws VPRequestValidationException {@code RESPONSE_MODE_MISMATCH} if {@code endpointResponseMode}
     *                                      differs from the request's response mode, among other validation failures
     */
    Map<String, Object> submitVerifiablePresentation(
            String vpToken,
            String state,
            String error,
            String errorDescription,
            String endpointResponseMode,
            Optional<String> submissionOrigin)
            throws VPRequestValidationException, RedirectUriGenerationException, VPAlreadySubmittedException, InvalidVpTokenException;

    /**
     * Submits a direct_post.jwt response. If {@code response} is present it is an encrypted JWE: the
     * VP request is resolved from its {@code kid}, it is decrypted, and the vp_token, error,
     * error_description and state are taken from the decrypted payload (the other parameters are
     * ignored). If {@code response} is absent, the plain {@code state}, {@code error} and
     * {@code error_description} parameters are used. Either way the submission then goes through
     * the same pipeline as {@code direct_post}.
     *
     * @param response         The encrypted JWE from the {@code response} parameter, may be null or empty
     * @param state            The state parameter, used only when {@code response} is absent
     * @param error            The error parameter, used only when {@code response} is absent
     * @param errorDescription The error_description parameter, used only when {@code response} is absent
     * @return the response body: empty, or containing a {@code redirect_uri} entry if one was generated
     */
    Map<String, Object> submitEncryptedVerifiablePresentation(
            String response,
            String state,
            String error,
            String errorDescription)
            throws VPRequestValidationException, RedirectUriGenerationException, VPAlreadySubmittedException, InvalidVpTokenException;
    /**
     * Resolves a transactionId to its VP submission result. Looks up the request IDs for the
     * transactionId internally; if none are found, falls back to checking for a VC submission
     * result before giving up.
     */
    Object getVPResult(String transactionId) throws InvalidTransactionIdException, VPSubmissionWalletError, CredentialStatusCheckException, VPWithoutProofException, VPSubmissionNotFoundException, ResponseCodeException;

    /**
     * Resolves a transactionId to its VP submission result. Looks up the request IDs for the
     * transactionId internally.
     */
    VPVerificationResultDto getVPResultV2(@Valid VerificationRequestDto request, String transactionId) throws InvalidTransactionIdException, VPSubmissionNotFoundException, ResponseCodeException, VPSubmissionWalletError, TokenMatchingFailedException, InvalidVpTokenException, VPWithoutProofException, VPVerificationException;

    /**
     * Resolves a transactionId (from the session cookie) to its VP submission result.
     */
    @Transactional
    VPVerificationResultDto getVPSessionResults(VerificationSessionRequestDto request, String transactionId) throws InvalidTransactionIdException, VPSubmissionNotFoundException, ResponseCodeException, VPSubmissionWalletError, TokenMatchingFailedException, InvalidVpTokenException, VPWithoutProofException, VPVerificationException;
}
