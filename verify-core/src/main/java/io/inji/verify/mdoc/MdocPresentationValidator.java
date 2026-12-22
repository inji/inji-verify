package io.inji.verify.mdoc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.upokecenter.cbor.CBORObject;
import com.upokecenter.cbor.CBORType;
import io.inji.verify.dto.dcql.ClaimQueryDto;
import io.inji.verify.dto.dcql.CredentialQueryDto;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.exception.VPRequestValidationException;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks the {@code vp_token} entries of an {@code mso_mdoc} credential query against that query,
 * at submission time and before any signature is checked (BR-4):
 * <ul>
 *   <li>each entry is a base64url {@code DeviceResponse} of a supported version, with status 0;</li>
 *   <li>the documents, counted across all entries, respect {@code multiple};</li>
 *   <li>each document's {@code docType} equals {@code meta.doctype_value} and the MSO docType;</li>
 *   <li>when holder binding is required, a {@code deviceSignature} is present ({@code deviceMac}
 *       is refused by name);</li>
 *   <li>every requested {@code [namespace, element]} is present (or one {@code claim_sets} option
 *       is satisfied), constrained values match, and no unrequested element was returned.</li>
 * </ul>
 * Refusals name the offending path, docType or status, never a data element value (BR-8).
 */
public final class MdocPresentationValidator {

    private MdocPresentationValidator() {
    }

    public static void validate(CredentialQueryDto query, JsonNode submittedCredentials, boolean holderBindingRequired) {
        List<MdocDeviceResponse.Document> documents = new ArrayList<>();
        for (JsonNode submitted : submittedCredentials) {
            documents.addAll(parseAndCheckContainer(submitted).getDocuments());
        }
        if (!Boolean.TRUE.equals(query.getMultiple()) && documents.size() > 1) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MULTIPLE_CREDENTIALS_NOT_ALLOWED);
        }
        String doctypeValue = query.getMeta() != null ? query.getMeta().getDoctypeValue() : null;
        for (MdocDeviceResponse.Document document : documents) {
            validateDocType(document, doctypeValue);
            if (holderBindingRequired) {
                validateDeviceSignedPresent(document);
            }
            validateClaims(query, document, elementsOf(document, holderBindingRequired));
        }
    }

    /**
     * Decodes one {@code vp_token} entry and checks container, version and status. Shared with the
     * result-time routing so both read the same thing as a {@code DeviceResponse}.
     */
    public static MdocDeviceResponse parseAndCheckContainer(JsonNode submitted) {
        if (submitted == null || !submitted.isTextual()) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH);
        }
        MdocDeviceResponse response;
        try {
            response = MdocDeviceResponse.parse(submitted.asText());
        } catch (MdocFormatException e) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH,
                    ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH.getErrorMessage()
                            + " Presentation could not be processed: " + e.getMessage() + ".");
        }
        if (response.getStatus() != 0) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_STATUS_ERROR,
                    "Wallet reported status " + response.getStatus() + "." + describeDocumentErrors(response));
        }
        if (!MdocDeviceResponse.SUPPORTED_VERSIONS.contains(response.getVersion())) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_VERSION_UNSUPPORTED,
                    ErrorCode.VP_TOKEN_MDOC_VERSION_UNSUPPORTED.getErrorMessage()
                            + " Version: " + sanitize(response.getVersion()) + ". Supported: "
                            + String.join(", ", MdocDeviceResponse.SUPPORTED_VERSIONS) + ".");
        }
        if (response.getDocuments().isEmpty()) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_NO_DOCUMENTS,
                    ErrorCode.VP_TOKEN_MDOC_NO_DOCUMENTS.getErrorMessage() + describeDocumentErrors(response));
        }
        return response;
    }

    /** documentErrors surfaced, so a declined document is distinguishable from a wallet fault. */
    private static String describeDocumentErrors(MdocDeviceResponse response) {
        if (response.getDocumentErrors().isEmpty()) {
            return "";
        }
        StringBuilder detail = new StringBuilder(" Wallet documentErrors:");
        response.getDocumentErrors().forEach((docType, code) ->
                detail.append(' ').append(sanitize(docType)).append('=').append(code).append(';'));
        return detail.toString();
    }

    private static void validateDocType(MdocDeviceResponse.Document document, String doctypeValue) {
        if (doctypeValue == null || !doctypeValue.equals(document.getDocType())) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_DOCTYPE_MISMATCH,
                    "vp_token mso_mdoc document " + document.getIndex() + " docType '" + sanitize(document.getDocType())
                            + "' does not match the requested doctype_value '" + sanitize(doctypeValue) + "'.");
        }
        if (!document.getDocType().equals(document.getMsoDocType())) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_DOCTYPE_MISMATCH,
                    "vp_token mso_mdoc document " + document.getIndex() + " docType does not match the docType "
                            + "in its Mobile Security Object.");
        }
    }

    private static void validateDeviceSignedPresent(MdocDeviceResponse.Document document) {
        if (document.usesDeviceMac()) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_DEVICE_AUTH_UNSUPPORTED,
                    "Device binding method not supported: deviceMac.");
        }
        if (!document.hasDeviceSigned() || document.getDeviceSignature() == null) {
            throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_MISSING_DEVICE_SIGNED);
        }
    }

    /**
     * Elements the query is checked against: issuer-signed ones, plus device-signed ones when holder
     * binding is required (only then is the device signature over them verified). An element may not
     * be both issuer-signed and device-signed: the query would otherwise be checked against one value
     * while the result shows the other.
     */
    private static Map<String, Map<String, CBORObject>> elementsOf(MdocDeviceResponse.Document document,
                                                                   boolean includeDeviceSigned) {
        Map<String, Map<String, CBORObject>> elements = new LinkedHashMap<>();
        document.getIssuerSignedElements().forEach((ns, items) -> elements.put(ns, new LinkedHashMap<>(items)));
        if (includeDeviceSigned) {
            document.getDeviceSignedElements().forEach((ns, items) -> {
                Map<String, CBORObject> target = elements.computeIfAbsent(ns, k -> new LinkedHashMap<>());
                for (Map.Entry<String, CBORObject> item : items.entrySet()) {
                    if (target.putIfAbsent(item.getKey(), item.getValue()) != null) {
                        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH,
                                ErrorCode.VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH.getErrorMessage()
                                        + " Data element is both issuer-signed and device-signed: ["
                                        + sanitize(ns) + ", " + sanitize(item.getKey()) + "].");
                    }
                }
            });
        }
        return elements;
    }

    private static void validateClaims(CredentialQueryDto query, MdocDeviceResponse.Document document,
                                       Map<String, Map<String, CBORObject>> elements) {
        List<ClaimQueryDto> claims = query.getClaims() == null ? List.of() : query.getClaims();

        // Nothing returned may fall outside the claims of the query (any claim_sets option).
        for (Map.Entry<String, Map<String, CBORObject>> ns : elements.entrySet()) {
            for (String element : ns.getValue().keySet()) {
                boolean requested = claims.stream().anyMatch(c -> pathIs(c, ns.getKey(), element));
                if (!requested) {
                    throw new VPRequestValidationException(ErrorCode.VP_TOKEN_MDOC_UNREQUESTED_CLAIM,
                            ErrorCode.VP_TOKEN_MDOC_UNREQUESTED_CLAIM.getErrorMessage()
                                    + " Path: [" + sanitize(ns.getKey()) + ", " + sanitize(element) + "]");
                }
            }
        }
        if (claims.isEmpty()) {
            return;
        }

        boolean hasClaimSets = query.getClaimSets() != null && !query.getClaimSets().isEmpty();
        if (!hasClaimSets) {
            for (ClaimQueryDto claim : claims) {
                String failure = describeFailure(claim, document, elements);
                if (failure != null) {
                    ErrorCode code = failure.startsWith("value") ? ErrorCode.VP_TOKEN_CLAIM_VALUE_MISMATCH
                            : ErrorCode.VP_TOKEN_CLAIM_NOT_FOUND;
                    throw new VPRequestValidationException(code,
                            "vp_token mso_mdoc document " + document.getIndex() + ": " + failure);
                }
            }
            return;
        }

        Map<String, ClaimQueryDto> claimById = new HashMap<>();
        claims.stream().filter(c -> c.getId() != null).forEach(c -> claimById.put(c.getId(), c));
        StringBuilder detail = new StringBuilder();
        for (int i = 0; i < query.getClaimSets().size(); i++) {
            List<String> option = query.getClaimSets().get(i);
            String optionFailure = null;
            for (String claimId : option) {
                ClaimQueryDto claim = claimById.get(claimId);
                optionFailure = claim == null ? "unknown claim id '" + claimId + "'"
                        : describeFailure(claim, document, elements);
                if (optionFailure != null) {
                    break;
                }
            }
            if (optionFailure == null) {
                return;
            }
            detail.append(" Option ").append(i + 1).append(' ').append(option).append(": ").append(optionFailure).append('.');
        }
        throw new VPRequestValidationException(ErrorCode.VP_TOKEN_CLAIM_SETS_NOT_SATISFIED,
                ErrorCode.VP_TOKEN_CLAIM_SETS_NOT_SATISFIED.getErrorMessage() + detail);
    }

    /** null if the claim is present and, where constrained, matches; else a reason without values. */
    private static String describeFailure(ClaimQueryDto claim, MdocDeviceResponse.Document document,
                                          Map<String, Map<String, CBORObject>> elements) {
        String namespace = (String) claim.getPath().get(0);
        String element = (String) claim.getPath().get(1);
        String path = "[" + sanitize(namespace) + ", " + sanitize(element) + "]";
        Map<String, CBORObject> nsElements = elements.get(namespace);
        CBORObject value = nsElements == null ? null : nsElements.get(element);
        if (value == null) {
            Long walletError = document.getErrors().getOrDefault(namespace, Map.of()).get(element);
            return "required data element " + path + " not found"
                    + (walletError != null ? " (wallet reported error code " + walletError + ")" : "");
        }
        if (claim.getValues() != null && !valueMatches(toJson(value), claim.getValues())) {
            return "value of data element " + path + " does not match any of the requested values";
        }
        return null;
    }

    private static boolean pathIs(ClaimQueryDto claim, String namespace, String element) {
        List<Object> path = claim.getPath();
        return path != null && path.size() == 2 && namespace.equals(path.get(0)) && element.equals(path.get(1));
    }

    /** DCQL value matching: type-exact, after conversion of the CBOR value to JSON. */
    static boolean valueMatches(JsonNode node, List<Object> values) {
        for (Object value : values) {
            if (value == null && node.isNull()) return true;
            if (value instanceof String s && node.isTextual() && node.asText().equals(s)) return true;
            if (value instanceof Boolean b && node.isBoolean() && node.booleanValue() == b) return true;
            if ((value instanceof Integer || value instanceof Long) && node.isIntegralNumber()
                    && node.bigIntegerValue().equals(BigInteger.valueOf(((Number) value).longValue()))) return true;
        }
        return false;
    }

    /**
     * CBOR to JSON per RFC 8949 Section 6.1, as OpenID4VP 1.0 Section 6.3 requires before comparing
     * {@code values}: byte strings become base64url without padding, tags other than bignums are
     * dropped (so a tdate or full-date compares as its text), undefined becomes null.
     */
    static JsonNode toJson(CBORObject value) {
        JsonNodeFactory f = JsonNodeFactory.instance;
        if (value == null || value.isNull() || value.isUndefined()) {
            return f.nullNode();
        }
        if (value.isTagged()) {
            if ((value.HasMostOuterTag(2) || value.HasMostOuterTag(3)) && value.isNumber()) {
                return f.numberNode(new BigInteger(value.AsNumber().toString()));
            }
            if (value.HasMostOuterTag(24) && value.UntagOne().getType() == CBORType.ByteString) {
                return f.textNode(Base64.getUrlEncoder().withoutPadding().encodeToString(value.UntagOne().GetByteString()));
            }
            return toJson(value.UntagOne());
        }
        return switch (value.getType()) {
            case TextString -> f.textNode(value.AsString());
            case Boolean -> f.booleanNode(value.AsBoolean());
            case Integer -> f.numberNode(new BigInteger(value.AsNumber().toString()));
            case FloatingPoint -> {
                double d = value.AsDouble();
                yield Double.isFinite(d) ? f.numberNode(d) : f.nullNode();
            }
            case ByteString -> f.textNode(Base64.getUrlEncoder().withoutPadding().encodeToString(value.GetByteString()));
            case Array -> {
                ArrayNode array = f.arrayNode();
                for (int i = 0; i < value.size(); i++) {
                    array.add(toJson(value.get(i)));
                }
                yield array;
            }
            case Map -> {
                ObjectNode object = f.objectNode();
                for (CBORObject key : value.getKeys()) {
                    String name = key.getType() == CBORType.TextString ? key.AsString() : key.ToJSONString();
                    object.set(name, toJson(value.get(key)));
                }
                yield object;
            }
            default -> f.nullNode();
        };
    }

    /** Identifiers echoed in refusals are single-line and bounded. */
    private static String sanitize(String value) {
        if (value == null) {
            return "null";
        }
        String singleLine = value.replaceAll("[\\r\\n]", "_");
        return singleLine.length() > 64 ? singleLine.substring(0, 64) + "..." : singleLine;
    }
}
