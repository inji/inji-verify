package io.inji.verify.validator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.inji.verify.dto.dcql.*;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.VPRequestValidationException;
import io.inji.verify.shared.Constants;
import io.inji.verify.utils.Utils;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class DcqlValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Per DCQL spec: non-empty string of alphanumeric, underscore, or hyphen characters. */
    private static final java.util.regex.Pattern ID_PATTERN = java.util.regex.Pattern.compile("^[a-zA-Z0-9_-]+$");

    private static final Set<String> SUPPORTED_FORMATS = Set.of(
            Constants.FORMAT_DC_SD_JWT,
            Constants.FORMAT_VC_SD_JWT,
            Constants.FORMAT_LDP_VC,
            Constants.FORMAT_MSO_MDOC
    );

    private static boolean isSdJwtFormat(String format) {
        return Constants.FORMAT_DC_SD_JWT.equals(format) || Constants.FORMAT_VC_SD_JWT.equals(format);
    }

    public void validate(DCQLQueryDto query) {
        validateCredentialIds(query);
        validateCredentialSets(query);

        for (CredentialQueryDto credential : query.getCredentials()) {
            validateSupportedFormat(credential);
            validateCredentialMeta(credential);
            validateMdocHolderBinding(credential);
            validateMetaValues(credential.getMeta());
            validateClaimIds(credential);
            validateClaimPaths(credential);
            validateClaimValues(credential);
            validateClaimSets(credential);
        }
    }

    private static void validateCredentialIds(DCQLQueryDto query) {
        Set<String> credentialIds = new HashSet<>();

        for (CredentialQueryDto credential : query.getCredentials()) {
            String id = credential.getId();
            if (id == null || id.isBlank()) {
                throw new VPRequestValidationException(ErrorCode.DCQL_CREDENTIAL_ID_REQUIRED);
            }
            if (!ID_PATTERN.matcher(id).matches()) {
                throw new VPRequestValidationException(ErrorCode.DCQL_CREDENTIAL_ID_INVALID);
            }
            if (!credentialIds.add(id)) {
                throw new VPRequestValidationException(ErrorCode.DCQL_DUPLICATE_CREDENTIAL_ID);
            }
        }
    }

    private static void validateCredentialSets(DCQLQueryDto query) {
        if (query.getCredentialSets() == null) {
            return;
        }

        boolean anyRequired = query.getCredentialSets().stream()
                .anyMatch(CredentialSetQueryDto::isRequired);
        if (!anyRequired) {
            throw new VPRequestValidationException(ErrorCode.DCQL_ALL_CREDENTIAL_SETS_OPTIONAL);
        }

        Set<String> credentialIds = query.getCredentials()
                .stream()
                .map(CredentialQueryDto::getId)
                .collect(Collectors.toSet());

        for (CredentialSetQueryDto credentialSet : query.getCredentialSets()) {
            for (List<String> option : credentialSet.getOptions()) {
                for (String credentialId : option) {
                    if (!credentialIds.contains(credentialId)) {
                        throw new VPRequestValidationException(
                                ErrorCode.DCQL_CREDENTIAL_SET_UNKNOWN_CREDENTIAL_ID);
                    }
                }
            }
        }

        for (CredentialSetQueryDto credentialSet : query.getCredentialSets()) {
            for (List<String> option : credentialSet.getOptions()) {

                Set<String> uniqueIds = new HashSet<>();

                for (String credentialId : option) {
                    if (!uniqueIds.add(credentialId)) {
                        throw new VPRequestValidationException(
                                ErrorCode.DCQL_DUPLICATE_CREDENTIAL_ID);
                    }
                }
            }
        }
    }

    private static void validateClaimIds(CredentialQueryDto credential) {
        if (credential.getClaims() == null) {
            return;
        }

        Set<String> claimIds = new HashSet<>();

        if (credential.getClaimSets() != null) {
            for (ClaimQueryDto claim : credential.getClaims()) {
                if (claim.getId() == null || claim.getId().isBlank()) {
                    throw new VPRequestValidationException(
                            ErrorCode.DCQL_CLAIM_ID_REQUIRED);
                }
            }
        }

        for (ClaimQueryDto claim : credential.getClaims()) {
            String claimId = claim.getId();

            if (claimId == null || claimId.isBlank()) {
                continue;
            }

            if (!ID_PATTERN.matcher(claimId).matches()) {
                throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_ID_INVALID);
            }

            if (!claimIds.add(claimId)) {
                throw new VPRequestValidationException(ErrorCode.DCQL_DUPLICATE_CLAIM_ID);
            }
        }
    }

    /**
     * Per the DCQL spec:
     * - Each path element must be a non-blank string, null (wildcard), or a non-negative integer.
     * - The same claim path MUST NOT appear more than once within a single credential query,
     *   unless {@code claim_sets} is present — in that case duplicate paths are allowed because
     *   different claim IDs may intentionally alias the same path for use in separate options.
     */
    private static void validateClaimPaths(CredentialQueryDto credential) {
        if (credential.getClaims() == null) {
            return;
        }
        Set<List<Object>> seenPaths = new HashSet<>();
        boolean isMdoc = Constants.FORMAT_MSO_MDOC.equals(credential.getFormat());
        for (ClaimQueryDto claim : credential.getClaims()) {
            if (isMdoc) {
                validateMdocClaimPath(claim.getPath());
            }
            for (Object element : claim.getPath()) {
                if (element == null) continue; // null is valid (wildcard)
                if (element instanceof String) {
                    if (((String) element).isBlank()) {
                        throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_PATH_INVALID);
                    }
                    continue;
                }
                if (element instanceof Integer || element instanceof Long) {
                    long value = ((Number) element).longValue();
                    if (value < 0 || value > Integer.MAX_VALUE) {
                        throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_PATH_INVALID);
                    }
                    continue;
                }
                throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_PATH_INVALID);
            }
            // Duplicate paths are allowed when claim_sets is present, because different
            // claim IDs may intentionally alias the same path for use in separate options.
            boolean hasClaimSets = credential.getClaimSets() != null && !credential.getClaimSets().isEmpty();
            if (!hasClaimSets && !seenPaths.add(claim.getPath())) {
                throw new VPRequestValidationException(ErrorCode.DCQL_DUPLICATE_CLAIM_PATH);
            } else {
                seenPaths.add(claim.getPath());
            }
        }
    }

    /**
     * OpenID4VP 1.0 Section 7.2: a claims path pointer into an mdoc is exactly
     * {@code [namespace, data element identifier]}, both non-blank strings. No wildcard, no index
     * and no addressing into a structured value.
     */
    private static void validateMdocClaimPath(List<Object> path) {
        boolean valid = path != null && path.size() == 2
                && path.stream().allMatch(e -> e instanceof String str && !str.isBlank());
        if (!valid) {
            throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_PATH_INVALID,
                    "Invalid claim path: " + Utils.sanitizeForMessage(String.valueOf(path))
                            + ". An mso_mdoc claim path must be exactly [namespace, element identifier].");
        }
    }

    /**
     * An ISO 18013-5 DeviceResponse always carries the holder proof, so
     * require_cryptographic_holder_binding: false is refused for mso_mdoc.
     */
    private static void validateMdocHolderBinding(CredentialQueryDto credential) {
        if (Constants.FORMAT_MSO_MDOC.equals(credential.getFormat())
                && Boolean.FALSE.equals(credential.getRequire_cryptographic_holder_binding())) {
            throw new VPRequestValidationException(ErrorCode.MDOC_REQUIRES_HOLDER_BINDING);
        }
    }

    private static void validateSupportedFormat(CredentialQueryDto credential) {
        if (!SUPPORTED_FORMATS.contains(credential.getFormat())) {
            throw new VPRequestValidationException(ErrorCode.DCQL_CREDENTIAL_FORMAT_INVALID);
        }
    }

    private static void validateCredentialMeta(CredentialQueryDto credential) {
        CredentialMetaDto meta = credential.getMeta();

        switch (credential.getFormat()) {
            case Constants.FORMAT_DC_SD_JWT:
            case Constants.FORMAT_VC_SD_JWT:
                if (meta.getTypeValues() != null || meta.getDoctypeValue() != null) {
                    throw new VPRequestValidationException(
                            ErrorCode.DCQL_META_NOT_MATCHING_FORMAT);
                }
                break;

            case Constants.FORMAT_LDP_VC:
                if (meta.getVctValues() != null || meta.getDoctypeValue() != null) {
                    throw new VPRequestValidationException(
                            ErrorCode.DCQL_META_NOT_MATCHING_FORMAT);
                }
                break;

            case Constants.FORMAT_MSO_MDOC:
                if (meta.getVctValues() != null || meta.getTypeValues() != null) {
                    throw new VPRequestValidationException(
                            ErrorCode.DCQL_META_NOT_MATCHING_FORMAT);
                }
                if (meta.getDoctypeValue() == null || meta.getDoctypeValue().isBlank()) {
                    throw new VPRequestValidationException(ErrorCode.DCQL_META_DOCTYPE_REQUIRED);
                }
                break;
        }
    }

    private static void validateMetaValues(CredentialMetaDto meta) {
        if (meta.getVctValues() != null) {
            for (String vctValue : meta.getVctValues()) {
                if (vctValue == null || vctValue.isBlank()) {
                    throw new VPRequestValidationException(ErrorCode.DCQL_META_INVALID);
                }
            }
            if (meta.getVctValues().size() != new HashSet<>(meta.getVctValues()).size()) {
                throw new VPRequestValidationException(ErrorCode.DCQL_META_DUPLICATES);
            }
        }

        if (meta.getTypeValues() != null) {
            // Outer array must be non-empty
            if (meta.getTypeValues().isEmpty()) {
                throw new VPRequestValidationException(ErrorCode.DCQL_META_INVALID);
            }
            // Duplicate outer options not allowed
            if (meta.getTypeValues().size() != new HashSet<>(meta.getTypeValues()).size()) {
                throw new VPRequestValidationException(ErrorCode.DCQL_META_DUPLICATES);
            }
            for (List<String> option : meta.getTypeValues()) {
                // Each inner array must be non-null and non-empty
                if (option == null || option.isEmpty()) {
                    throw new VPRequestValidationException(ErrorCode.DCQL_META_INVALID);
                }
                // Duplicate types within a single inner array are not allowed
                if (option.size() != new HashSet<>(option).size()) {
                    throw new VPRequestValidationException(ErrorCode.DCQL_META_DUPLICATES);
                }
                for (String typeValue : option) {
                    if (typeValue == null || typeValue.isBlank()) {
                        throw new VPRequestValidationException(ErrorCode.DCQL_META_INVALID);
                    }
                    if (!isValidIri(typeValue)) {
                        throw new VPRequestValidationException(ErrorCode.DCQL_META_TYPE_VALUE_INVALID_IRI);
                    }
                }
            }
        }
    }

    /**
     * Returns true if the string is a valid IRI reference (absolute or relative).
     * Per the DCQL spec, if a type is not defined in any @context it remains unchanged
     * after JSON-LD processing — i.e. relative IRIs like "VerifiableCredential" or
     * "MockVerifiableCredential" are fully expanded types and are valid type_values entries.
     * Only rejects strings with characters illegal in an IRI (e.g. unencoded spaces).
     */
    private static boolean isValidIri(String value) {
        try {
            new URI(value);
            return true;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Validates that each element in a claim's {@code values} array is a string, integer (int or long),
     * boolean, or null. Floats/doubles and all other types are not permitted per the DCQL spec.
     */
    private static void validateClaimValues(CredentialQueryDto credential) {
        if (credential.getClaims() == null) {
            return;
        }
        for (ClaimQueryDto claim : credential.getClaims()) {
            if (claim.getValues() == null) {
                continue;
            }
            for (Object value : claim.getValues()) {
                if (value == null
                        || value instanceof String
                        || value instanceof Integer
                        || value instanceof Long
                        || value instanceof Boolean) {
                    continue;
                }
                throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_VALUES_INVALID);
            }
        }
    }

    private static void validateClaimSets(CredentialQueryDto credential) {
        if (credential.getClaimSets() == null) {
            return;
        }

        if (credential.getClaims() == null) {
            throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_SET_UNKNOWN_CLAIM_ID);
        }

        Set<String> claimIds = credential.getClaims()
                .stream()
                .map(ClaimQueryDto::getId)
                .filter(Objects::nonNull)
                .filter(id -> !id.isBlank())
                .collect(Collectors.toSet());

        for (List<String> claimSet : credential.getClaimSets()) {
            for (String claimId : claimSet) {
                if (!claimIds.contains(claimId)) {
                    throw new VPRequestValidationException(ErrorCode.DCQL_CLAIM_SET_UNKNOWN_CLAIM_ID);
                }
            }
        }
        //reject claim ids that are duplicated within a single claim set
        for (List<String> claimSet : credential.getClaimSets()) {
            Set<String> uniqueIds = new HashSet<>();

            for (String claimId : claimSet) {
                if (!uniqueIds.add(claimId)) {
                    throw new VPRequestValidationException(
                            ErrorCode.DCQL_DUPLICATE_CLAIM_ID);
                }
            }
        }
    }

    /**
     * Validates the vp_token against the DCQL query at submission time.
     *
     * A: vp_token keys must only contain credential ids declared in the DCQL query.
     * B: submitted ids must satisfy credential_sets; if absent, all declared ids must be present.
     * C: each submitted credential must match the format declared in its DCQL query entry.
     * D: if multiple=false (default), each credential array must contain exactly one element.
     * E: each element must satisfy require_cryptographic_holder_binding (default true):
     *      ldp_vc  — true: must be a VerifiablePresentation; false: must be a VerifiableCredential.
     *      sd-jwt  — true: KB-JWT required; false: KB-JWT optional (per IETF SD-JWT spec).
     * F: each ldp_vc element must satisfy meta.type_values if present (OR-of-ANDs per DCQL spec):
     *      at least one inner type array must be fully present in the credential's type field.
     *      When holderBindingRequired=true, type check is applied to each inner VC inside the VP.
     * G: each SD-JWT element must satisfy meta.vct_values if present:
     *      the vct claim must be present and exactly match one of the allowed values.
     * H: each ldp_vc element must satisfy all declared claims (credential.claims):
     *      - path is resolved within credentialSubject per DCQL §7.1.1 (string→object key,
     *        null→array wildcard, integer→array index; type mismatch aborts with error).
     *      - if values are declared, the resolved value must type-and-value match at least one
     *        declared value (OR). Matching is type-exact per DCQL spec (String/Boolean/Integer/Long/null).
     *      - when holderBindingRequired=true, all inner VCs inside the VP must satisfy requirements.
     *      - when claim_sets is present, at least one option must be fully satisfied (OR-of-ANDs).
     * I: each SD-JWT element must satisfy all declared claims (credential.claims):
     *      - only selectively disclosed claims are checked (§6.4.1: claims targets selectively
     *        disclosable claims; mandatory payload claims like iss/vct/iat are excluded).
     *      - path is resolved at the top level of the disclosed claims (no credentialSubject wrapper).
     *      - value matching uses the same type-exact rules as H.
     *      - when claim_sets is present, at least one option must be fully satisfied (OR-of-ANDs).
     */
    public void validateVpTokenAgainstDcql(DCQLQueryDto dcqlQuery, JsonNode vpTokenNode) {
        Map<String, CredentialQueryDto> dcqlCredentialQueries = dcqlQuery.getCredentials().stream()
                .collect(Collectors.toMap(CredentialQueryDto::getId, cq -> cq));

        validateNoUnknownCredentialIds(vpTokenNode, dcqlCredentialQueries.keySet());

        Set<String> submittedCredentialIds = fieldNamesAsSet(vpTokenNode);

        validateCredentialSetsSatisfied(dcqlQuery, submittedCredentialIds, dcqlCredentialQueries.keySet());

        for (String credentialId : submittedCredentialIds) {
            CredentialQueryDto matchingQuery = dcqlCredentialQueries.get(credentialId);
            if (matchingQuery == null) {
                continue; // already caught by validateNoUnknownCredentialIds
            }
            JsonNode submittedCredentials = vpTokenNode.get(credentialId);
            try {
                validateCredentialFormat(matchingQuery, submittedCredentials);
                validateMultipleConstraint(matchingQuery, submittedCredentials);

                boolean holderBindingRequired = isHolderBindingRequired(matchingQuery);

                validateHolderBinding(matchingQuery, submittedCredentials, holderBindingRequired);
                validateTypeValues(matchingQuery, submittedCredentials, holderBindingRequired);
                validateVctValues(matchingQuery, submittedCredentials);
                validateLdpClaims(matchingQuery, submittedCredentials, holderBindingRequired);
                validateSdJwtClaims(matchingQuery, submittedCredentials);
            } catch (VPRequestValidationException e) {
                throw e.withCredentialId(credentialId);
            }
        }
    }

    /** Collects the field names of a JSON object node into a Set. */
    private static Set<String> fieldNamesAsSet(JsonNode node) {
        Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    /** A: vp_token keys must only contain credential ids declared in the DCQL query. */
    private static void validateNoUnknownCredentialIds(JsonNode vpTokenNode, Set<String> requestedIds) {
        vpTokenNode.fieldNames().forEachRemaining(id -> {
            if (!requestedIds.contains(id)) {
                throw new VPRequestValidationException(ErrorCode.VP_TOKEN_UNKNOWN_CREDENTIAL_ID);
            }
        });
    }

    /** B: submitted ids must satisfy credential_sets; if absent, all declared ids must be present. */
    private static void validateCredentialSetsSatisfied(DCQLQueryDto dcqlQuery, Set<String> submittedIds, Set<String> requestedIds) {
        if (dcqlQuery.getCredentialSets() == null || dcqlQuery.getCredentialSets().isEmpty()) {
            for (String requestedId : requestedIds) {
                if (!submittedIds.contains(requestedId)) {
                    throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MISSING_CREDENTIAL_ID);
                }
            }
        } else {
            for (CredentialSetQueryDto credentialSet : dcqlQuery.getCredentialSets()) {
                if (!credentialSet.isRequired()) {
                    continue;
                }
                boolean anyOptionSatisfied = credentialSet.getOptions().stream()
                        .anyMatch(submittedIds::containsAll);
                if (!anyOptionSatisfied) {
                    throw new VPRequestValidationException(ErrorCode.VP_TOKEN_DCQL_NOT_SATISFIED);
                }
            }
        }
    }

    /** C: each submitted credential must match the format declared in its DCQL query entry. */
    private static void validateCredentialFormat(CredentialQueryDto matchingQuery, JsonNode submittedCredentials) {
        for (JsonNode submittedCredential : submittedCredentials) {
            switch (matchingQuery.getFormat()) {
                case Constants.FORMAT_LDP_VC:
                    if (!submittedCredential.isObject()
                            || (!Utils.isLdpFormat(submittedCredential, Constants.LDP_TYPE_VERIFIABLE_PRESENTATION)
                                && !Utils.isLdpFormat(submittedCredential, Constants.LDP_TYPE_VERIFIABLE_CREDENTIAL))) {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH);
                    }
                    break;
                case Constants.FORMAT_DC_SD_JWT:
                case Constants.FORMAT_VC_SD_JWT:
                    if (!submittedCredential.isTextual() || !Utils.isSdJwt(submittedCredential.asText())) {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH);
                    }
                    break;
                default:
                    break;
            }
        }
    }

    /** D: if multiple=false (default), each credential array must contain exactly one element. */
    private static void validateMultipleConstraint(CredentialQueryDto matchingQuery, JsonNode submittedCredentials) {
        if (!Boolean.TRUE.equals(matchingQuery.getMultiple()) && submittedCredentials.size() > 1) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MULTIPLE_CREDENTIALS_NOT_ALLOWED);
        }
    }

    /** Returns true if require_cryptographic_holder_binding is true (defaults to true per spec). */
    private static boolean isHolderBindingRequired(CredentialQueryDto matchingQuery) {
        return !Boolean.FALSE.equals(matchingQuery.getRequire_cryptographic_holder_binding());
    }

    /**
     * E: each element must satisfy require_cryptographic_holder_binding (default true):
     *      ldp_vc  — true: must be a VerifiablePresentation; false: must be a VerifiableCredential.
     *      sd-jwt  — true: cnf claim must be present AND KB-JWT required (per OpenID4VP §6.4.2 /
     *                IETF SD-JWT spec); SD-JWTs without a cnf claim do not support Holder Binding
     *                and cannot satisfy this requirement.
     *                false: KB-JWT optional.
     */
    private static void validateHolderBinding(CredentialQueryDto matchingQuery, JsonNode submittedCredentials, boolean holderBindingRequired) {
        switch (matchingQuery.getFormat()) {
            case Constants.FORMAT_LDP_VC:
                for (JsonNode submittedCredential : submittedCredentials) {
                    if (holderBindingRequired && !Utils.isLdpFormat(submittedCredential, Constants.LDP_TYPE_VERIFIABLE_PRESENTATION)) {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_EXPECTED_VERIFIABLE_PRESENTATION);
                    }
                    if (!holderBindingRequired && !Utils.isLdpFormat(submittedCredential, Constants.LDP_TYPE_VERIFIABLE_CREDENTIAL)) {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_EXPECTED_VERIFIABLE_CREDENTIAL);
                    }
                }
                break;
            case Constants.FORMAT_DC_SD_JWT:
            case Constants.FORMAT_VC_SD_JWT:
                if (holderBindingRequired) {
                    for (JsonNode submittedCredential : submittedCredentials) {
                        if (!Utils.hasSdJwtCnfClaim(submittedCredential.asText())) {
                            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_SD_JWT_MISSING_CNF);
                        }
                        if (!Utils.hasSdJwtKeyBinding(submittedCredential.asText())) {
                            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_SD_JWT_MISSING_KEY_BINDING);
                        }
                    }
                }
                break;
        }
    }

    /**
     * F: each ldp_vc element must satisfy meta.type_values if present (OR-of-ANDs per DCQL spec):
     *      at least one inner type array must be fully present in the credential's type field.
     *      When holderBindingRequired=true, types are checked against each inner VC inside the VP.
     *      All inner VCs must match — the wallet must not bundle mismatched credential types.
     */
    private static void validateTypeValues(CredentialQueryDto matchingQuery, JsonNode submittedCredentials, boolean holderBindingRequired) {
        if (!Constants.FORMAT_LDP_VC.equals(matchingQuery.getFormat())
                || matchingQuery.getMeta() == null
                || matchingQuery.getMeta().getTypeValues() == null
                || matchingQuery.getMeta().getTypeValues().isEmpty()) {
            return;
        }
        for (JsonNode submittedCredential : submittedCredentials) {
            if (!isTypeValuesSatisfied(matchingQuery, submittedCredential, holderBindingRequired)) {
                throw new VPRequestValidationException(ErrorCode.VP_TOKEN_META_TYPE_VALUES_MISMATCH);
            }
        }
    }

    private static boolean isTypeValuesSatisfied(CredentialQueryDto matchingQuery, JsonNode submittedCredential, boolean holderBindingRequired) {
        if (holderBindingRequired) {
            JsonNode vcArray = submittedCredential.get(Constants.KEY_VERIFIABLE_CREDENTIAL);
            if (vcArray == null || !vcArray.isArray() || vcArray.isEmpty()) {
                // VP without a verifiableCredential array is invalid
                return false;
            }
            for (JsonNode innerVc : vcArray) {
                Set<String> innerTypes = Utils.extractLdpTypes(innerVc);
                boolean innerVcMatchesTypeValues = matchingQuery.getMeta().getTypeValues().stream()
                        .anyMatch(option -> typeOptionMatches(option, innerTypes));
                if (!innerVcMatchesTypeValues) {
                    return false;
                }
            }
            return true;
        } else {
            Set<String> credentialTypes = Utils.extractLdpTypes(submittedCredential);
            return matchingQuery.getMeta().getTypeValues().stream()
                    .anyMatch(option -> typeOptionMatches(option, credentialTypes));
        }
    }

    /**
     * G: each SD-JWT element must satisfy meta.vct_values if present (per OpenID4VP spec):
     *      the vct claim must be present and match one of the allowed values (exact match only;
     *      type inheritance is not currently supported).
     */
    private static void validateVctValues(CredentialQueryDto matchingQuery, JsonNode submittedCredentials) {
        if (!isSdJwtFormat(matchingQuery.getFormat())
                || matchingQuery.getMeta() == null
                || matchingQuery.getMeta().getVctValues() == null
                || matchingQuery.getMeta().getVctValues().isEmpty()) {
            return;
        }
        for (JsonNode submittedCredential : submittedCredentials) {
            String vct = Utils.extractSdJwtVct(submittedCredential.asText());
            if (vct == null || !matchingQuery.getMeta().getVctValues().contains(vct)) {
                throw new VPRequestValidationException(ErrorCode.VP_TOKEN_SD_JWT_VCT_MISMATCH);
            }
        }
    }

    /**
     * H: each ldp_vc element must contain all declared claim paths.
     *    Paths are resolved within credentialSubject (e.g. ["name"] → credentialSubject.name).
     *    When holderBindingRequired=true, paths are resolved against each inner VC inside the VP.
     *    All inner VCs must satisfy the claim requirements.
     *    When claim_sets is present, at least one option (inner array of claim IDs) must be fully
     *    satisfied; otherwise all declared claims are required.
     */
    private static void validateLdpClaims(CredentialQueryDto matchingQuery, JsonNode submittedCredentials, boolean holderBindingRequired) {
        if (!Constants.FORMAT_LDP_VC.equals(matchingQuery.getFormat())
                || matchingQuery.getClaims() == null
                || matchingQuery.getClaims().isEmpty()) {
            return;
        }

        boolean hasClaimSets = matchingQuery.getClaimSets() != null && !matchingQuery.getClaimSets().isEmpty();

        for (JsonNode submittedCredential : submittedCredentials) {
            if (holderBindingRequired) {
                JsonNode vcArray = submittedCredential.get(Constants.KEY_VERIFIABLE_CREDENTIAL);
                if (vcArray == null || !vcArray.isArray()) {
                    throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MISSING_VERIFIABLE_CREDENTIAL);
                }
                for (JsonNode innerVc : vcArray) {
                    JsonNode subject = innerVc.path(Constants.KEY_CREDENTIAL_SUBJECT);
                    if (hasClaimSets) {
                        validateClaimsAgainstClaimSets(matchingQuery.getClaims(), matchingQuery.getClaimSets(), subject);
                    } else {
                        validateClaims(matchingQuery.getClaims(), subject);
                    }
                }
            } else {
                JsonNode subject = submittedCredential.path(Constants.KEY_CREDENTIAL_SUBJECT);
                if (hasClaimSets) {
                    validateClaimsAgainstClaimSets(matchingQuery.getClaims(), matchingQuery.getClaimSets(), subject);
                } else {
                    validateClaims(matchingQuery.getClaims(), subject);
                }
            }
        }
    }

    /**
     * I: each SD-JWT element must satisfy all declared claims (credential.claims).
     * Only selectively disclosed claims are checked — mandatory payload claims (iss, vct, iat, etc.)
     * are excluded. This reflects §6.4.1: DCQL claims target selectively disclosable claims.
     *
     * If {@code claims} is absent, no claim validation is performed and extra disclosures are ignored.
     * The DCQL spec places a MUST on the wallet not to over-disclose, but the verifier MUST NOT rely
     * on the wallet to enforce constraints (OpenID4VP §6.4): we use what we need and ignore the rest.
     * This is consistent with our handling of extra disclosures when claims are declared.
     *
     * When {@code claim_sets} is present, at least one option (inner array of claim IDs) must be
     * fully satisfied by the disclosed claims (OR-of-ANDs); otherwise all declared claims are required.
     */
    private static void validateSdJwtClaims(CredentialQueryDto matchingQuery, JsonNode submittedCredentials) {
        if (!isSdJwtFormat(matchingQuery.getFormat())) {
            return;
        }
        if (matchingQuery.getClaims() == null || matchingQuery.getClaims().isEmpty()) {
            return;
        }

        boolean hasClaimSets = matchingQuery.getClaimSets() != null && !matchingQuery.getClaimSets().isEmpty();

        for (JsonNode submittedCredential : submittedCredentials) {
            JsonNode disclosedClaims = sdJwtDisclosedClaimsAsJson(submittedCredential.asText());
            if (hasClaimSets) {
                validateClaimsAgainstClaimSets(matchingQuery.getClaims(), matchingQuery.getClaimSets(), disclosedClaims);
            } else {
                validateClaims(matchingQuery.getClaims(), disclosedClaims);
            }
        }
    }

    /** Returns all claims from an SD-JWT (payload non-SD claims + selectively disclosed claims) as a JsonNode. */
    private static JsonNode sdJwtDisclosedClaimsAsJson(String sdJwt) {
        try {
            Map<String, Object> allClaims = Utils.extractSdJwtClaims(sdJwt, null);
            ObjectNode result = MAPPER.createObjectNode();
            for (Map.Entry<String, Object> entry : allClaims.entrySet()) {
                putSdJwtClaim(result, entry.getKey(), claimValueToJsonNode(entry.getValue()));
            }
            return result;
        } catch (VPRequestValidationException e) {
            throw e;
        } catch (Exception e) {
            throw new VPRequestValidationException(ErrorCode.INVALID_VP_TOKEN);
        }
    }

    /**
     * Places an SD-JWT claim into the claims tree for DCQL path resolution.
     * <p>
     * Some wallets (e.g. Multipaz / CMWallet for EU PID) selectively disclose nested
     * JSON claims using a single dotted claim name such as {@code age_equal_or_over.18}
     * rather than a nested object {@code {"age_equal_or_over":{"18":true}}}. DCQL paths
     * for those claims are written as {@code ["age_equal_or_over","18"]}, so dotted names
     * are expanded into nested objects while the flat key is kept for single-segment paths.
     */
    private static void putSdJwtClaim(ObjectNode root, String claimName, JsonNode value) {
        if (claimName == null || claimName.isEmpty()) {
            return;
        }
        root.set(claimName, value);
        if (!claimName.contains(".")) {
            return;
        }
        String[] parts = claimName.split("\\.");
        ObjectNode current = root;
        for (int i = 0; i < parts.length - 1; i++) {
            String part = parts[i];
            JsonNode child = current.get(part);
            if (child != null && child.isObject()) {
                current = (ObjectNode) child;
            } else {
                ObjectNode next = MAPPER.createObjectNode();
                current.set(part, next);
                current = next;
            }
        }
        current.set(parts[parts.length - 1], value);
    }

    /**
     * Converts a disclosure claim value to a JsonNode, normalizing Double values that are
     * mathematically integers (e.g. 42.0 → IntNode(42)). This is necessary because some JSON
     * parsers (e.g. Gson) deserialize all JSON numbers as Double when the target type is Object.
     * Without this normalization, a JSON integer in a disclosure would produce a DoubleNode, which
     * would fail the type-exact integer match in claimValueMatches.
     */
    private static JsonNode claimValueToJsonNode(Object value) {
        // Preserve object-key identity for nested SD-JWT maps (e.g. age_equal_or_over with key 18).
        if (value instanceof Map<?, ?> map) {
            ObjectNode obj = MAPPER.createObjectNode();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                obj.set(String.valueOf(entry.getKey()), claimValueToJsonNode(entry.getValue()));
            }
            return obj;
        }
        if (value instanceof Double) {
            double d = (Double) value;
            if (d % 1.0 == 0.0 && d >= Long.MIN_VALUE && d <= (double) Long.MAX_VALUE) {
                long l = (long) d;
                return l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE
                        ? MAPPER.valueToTree((int) l)
                        : MAPPER.valueToTree(l);
            }
        }
        return MAPPER.valueToTree(value);
    }

    /**
     * Validates that at least one option (inner array of claim IDs) in {@code claimSets} is fully
     * satisfied by the given {@code root} node. Throws {@code VP_TOKEN_CLAIM_SETS_NOT_SATISFIED}
     * with a per-option failure reason if none pass, e.g.:
     * "... Option 1 [first_name, last_name]: claim 'last_name' (path: [last_name]) not found.
     *      Option 2 [given_name]: claim 'given_name' value mismatch (found: Alice, expected one of: [Bob])."
     */
    private static void validateClaimsAgainstClaimSets(List<ClaimQueryDto> claims,
                                                        List<List<String>> claimSets,
                                                        JsonNode root) {
        Map<String, ClaimQueryDto> claimById = new HashMap<>();
        for (ClaimQueryDto claim : claims) {
            if (claim.getId() != null) {
                claimById.put(claim.getId(), claim);
            }
        }
        StringBuilder detail = new StringBuilder();
        for (int i = 0; i < claimSets.size(); i++) {
            List<String> option = claimSets.get(i);
            String failure = describeOptionFailure(option, claimById, root);
            if (failure == null) {
                return; // this option is fully satisfied
            }
            detail.append(" Option ").append(i + 1).append(" ").append(option).append(": ").append(failure).append(".");
        }
        String fullMessage = ErrorCode.VP_TOKEN_CLAIM_SETS_NOT_SATISFIED.getErrorMessage() + detail;
        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_SETS_NOT_SATISFIED, fullMessage);
    }

    /**
     * Returns {@code null} if every claim in {@code option} is present and value-matched,
     * or a human-readable reason string describing the first failure found.
     * Path resolution errors count as "not satisfied" so the caller can try the next option.
     */
    private static String describeOptionFailure(List<String> option,
                                                 Map<String, ClaimQueryDto> claimById,
                                                 JsonNode root) {
        for (String claimId : option) {
            ClaimQueryDto claim = claimById.get(claimId);
            if (claim == null) {
                return "unknown claim id '" + claimId + "'";
            }
            try {
                List<JsonNode> resolved = resolvePath(claim.getPath(), root);
                if (resolved.isEmpty()) {
                    return "claim '" + claimId + "' (path: " + claim.getPath() + ") not found";
                }
                if (claim.getValues() != null && !claimValueMatches(resolved, claim.getValues())) {
                    String found = resolved.stream().map(JsonNode::asText).collect(Collectors.joining(", "));
                    return "claim '" + claimId + "' value mismatch (found: " + found
                            + ", expected one of: " + claim.getValues() + ")";
                }
            } catch (VPRequestValidationException e) {
                return "claim '" + claimId + "' (path: " + claim.getPath() + ") path type mismatch";
            }
        }
        return null; // all claims in this option satisfied
    }

    /**
     * Validates that all declared claim paths are present and, when {@code values} is specified,
     * that the resolved value matches at least one declared value.
     *
     * Claims listed in {@code claims} are always required — absence throws
     * {@code VP_TOKEN_CLAIM_NOT_FOUND}. When {@code values} is present and the claim IS found but
     * its value does not match, throws {@code VP_TOKEN_CLAIM_VALUE_MISMATCH}.
     *
     * Note: per DCQL spec §6.3, Verifiers MUST NOT rely on {@code values} as a security gate since
     * wallets may not always filter claims by value. Other security mechanisms should be employed.
     */
    private static void validateClaims(List<ClaimQueryDto> claims, JsonNode root) {
        for (ClaimQueryDto claim : claims) {
            String path = claim.getPath().toString();
            List<JsonNode> resolved = resolvePath(claim.getPath(), root);
            if (resolved.isEmpty()) {
                throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND,
                        ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND.getErrorMessage() + " Path: " + path);
            }
            if (claim.getValues() != null && !claimValueMatches(resolved, claim.getValues())) {
                String found = resolved.stream().map(JsonNode::asText).collect(Collectors.joining(", "));
                throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_VALUE_MISMATCH,
                        ErrorCode.VP_TOKEN_CLAIM_VALUE_MISMATCH.getErrorMessage()
                                + " Path: " + path + ", found: " + found + ", expected one of: " + claim.getValues());
            }
        }
    }

    /**
     * Walks the path one step at a time per DCQL §7.1.1:
     *   string  — key lookup in object;  abort (throw) if current node is not an object, skip if key absent.
     *   null    — wildcard over array elements; abort if current node is not an array.
     *   integer — index into array;       abort if current node is not an array, skip if out of bounds.
     * <p>
     * Additionally, when a numeric step is applied to an <em>object</em> (common when JSON
     * deserializes path element {@code "18"} vs {@code 18}, or when SD-JWT nested maps use
     * integer-looking keys such as {@code age_equal_or_over.18}), the step is treated as the
     * string object key {@code String.valueOf(n)}.
     * Returns all matched nodes, or an empty list if a key/index is absent at any step.
     */
    private static List<JsonNode> resolvePath(List<Object> path, JsonNode root) {
        List<JsonNode> current = List.of(root);
        for (Object step : path) {
            List<JsonNode> next = new ArrayList<>();
            for (JsonNode node : current) {
                if (step instanceof String) {
                    if (!node.isObject()) {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND,
                        ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND.getErrorMessage() + " Path: " + path);
                    }
                    JsonNode value = node.get((String) step);
                    if (value != null) next.add(value);
                } else if (step == null) {
                    if (!node.isArray()) {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND,
                        ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND.getErrorMessage() + " Path: " + path);
                    }
                    node.elements().forEachRemaining(next::add);
                } else if (step instanceof Number) {
                    int idx = ((Number) step).intValue();
                    if (node.isArray()) {
                        JsonNode value = node.get(idx);
                        if (value != null) next.add(value);
                    } else if (node.isObject()) {
                        // Numeric-looking object keys (e.g. age_equal_or_over["18"])
                        JsonNode value = node.get(String.valueOf(idx));
                        if (value != null) next.add(value);
                    } else {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND,
                        ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND.getErrorMessage() + " Path: " + path);
                    }
                } else {
                    throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND,
                        ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND.getErrorMessage() + " Path: " + path);
                }
            }
            current = next;
            if (current.isEmpty()) return current;
        }
        return current;
    }

    /**
     * Returns true if any resolved node matches any of the declared values (OR logic).
     * Per DCQL spec, both type and value must match exactly:
     *   null    → JSON null
     *   String  → JSON text node with identical string value
     *   Boolean → JSON boolean node with identical boolean value
     *   Integer/Long → JSON integral number node with identical numeric value
     */
    private static boolean claimValueMatches(List<JsonNode> resolved, List<Object> values) {
        for (JsonNode node : resolved) {
            for (Object value : values) {
                if (value == null   && node.isNull()) return true;
                if (value instanceof String  && node.isTextual()      && node.asText().equals(value)) return true;
                if (value instanceof Boolean && node.isBoolean()      && node.booleanValue() == (Boolean) value) return true;
                if (value instanceof Integer && node.isIntegralNumber() && node.asInt()  == (Integer) value) return true;
                if (value instanceof Long    && node.isIntegralNumber() && node.asLong() == (Long)    value) return true;
            }
        }
        return false;
    }

    /**
     * Returns true if all required types in one type_values option are satisfied by the
     * credential's type set. Supports exact match and IRI fragment match per DCQL spec.
     */
    private static boolean typeOptionMatches(List<String> requiredTypes, Set<String> credentialTypes) {
        for (String requiredType : requiredTypes) {
            boolean matched = credentialTypes.stream()
                    .anyMatch(ct -> Utils.ldpTypeMatches(ct, requiredType));
            if (!matched) return false;
        }
        return true;
    }

}
