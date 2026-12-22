package io.inji.verify.mdoc;

import com.upokecenter.cbor.CBOREncodeOptions;
import com.upokecenter.cbor.CBORObject;
import com.upokecenter.cbor.CBORType;
import io.inji.verify.shared.Constants;
import io.inji.verify.utils.Utils;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A decoded ISO/IEC 18013-5 {@code DeviceResponse}, as carried base64url-encoded in an OpenID4VP
 * {@code vp_token} entry for the {@code mso_mdoc} format (OpenID4VP 1.0 Appendix B.2.5).
 * <p>
 * Parsing is structural only: no signature is checked here. The issuer proof is checked per
 * document by the existing mdoc credential verifier, and the holder proof by
 * {@link MdocDeviceAuthVerifier}.
 * <pre>
 * DeviceResponse = { "version": tstr, ? "documents": [+ Document],
 *                    ? "documentErrors": [+ {DocType => ErrorCode}], "status": uint }
 * Document = { "docType": DocType, "issuerSigned": IssuerSigned,
 *              ? "deviceSigned": DeviceSigned, ? "errors": {NameSpace => {DataElementIdentifier => ErrorCode}} }
 * </pre>
 */
public final class MdocDeviceResponse {

    /** DeviceResponse versions this Verifier processes (ISO/IEC 18013-5 Section 8.3.2.1.2.2). */
    public static final List<String> SUPPORTED_VERSIONS = List.of("1.0");

    private static final int CBOR_TAG_ENCODED_CBOR = 24;
    private static final int CBOR_TAG_COSE_SIGN1 = 18;
    private static final CBOREncodeOptions STRICT = new CBOREncodeOptions("allowduplicatekeys=false");

    private final String version;
    private final long status;
    private final List<Document> documents;
    private final Map<String, Long> documentErrors;

    private MdocDeviceResponse(String version, long status, List<Document> documents, Map<String, Long> documentErrors) {
        this.version = version;
        this.status = status;
        this.documents = documents;
        this.documentErrors = documentErrors;
    }

    /**
     * Decodes a base64url {@code DeviceResponse}. Only the container, {@code version} and
     * {@code status} are required to be well formed when {@code status} is non-zero, so the
     * caller can refuse with the wallet's status rather than a format error.
     *
     * @throws MdocFormatException if the input is not a {@code DeviceResponse}
     */
    public static MdocDeviceResponse parse(String base64Url) {
        CBORObject root = decodeRoot(base64Url);
        if (root.getType() != CBORType.Map) {
            throw new MdocFormatException("DeviceResponse must be a CBOR map");
        }
        String version = requireText(root, Constants.KEY_VERSION, "DeviceResponse");
        CBORObject statusItem = root.get(Constants.KEY_STATUS);
        if (statusItem == null || statusItem.getType() != CBORType.Integer || !statusItem.isNumber()
                || !statusItem.AsNumber().CanFitInInt64()
                || statusItem.AsNumber().IsNegative()) {
            throw new MdocFormatException("DeviceResponse status must be an unsigned integer");
        }
        long status = statusItem.AsNumber().ToInt64Checked();

        Map<String, Long> documentErrors = parseDocumentErrors(root.get(Constants.KEY_DOCUMENT_ERRORS));

        List<Document> documents = new ArrayList<>();
        CBORObject documentsItem = root.get(Constants.KEY_DOCUMENTS);
        if (documentsItem != null) {
            if (documentsItem.getType() != CBORType.Array) {
                throw new MdocFormatException("DeviceResponse documents must be an array");
            }
            for (int i = 0; i < documentsItem.size(); i++) {
                documents.add(Document.parse(documentsItem.get(i), i));
            }
        }
        return new MdocDeviceResponse(version, status, Collections.unmodifiableList(documents), documentErrors);
    }

    /** True if the input is a base64url CBOR {@code DeviceResponse} container (documents not inspected). */
    public static boolean looksLikeDeviceResponse(String value) {
        try {
            CBORObject root = decodeRoot(value);
            return root.getType() == CBORType.Map
                    && root.ContainsKey(Constants.KEY_VERSION)
                    && root.ContainsKey(Constants.KEY_STATUS);
        } catch (MdocFormatException e) {
            return false;
        }
    }

    private static CBORObject decodeRoot(String base64Url) {
        if (base64Url == null) {
            throw new MdocFormatException("DeviceResponse is missing");
        }
        String trimmed = base64Url.trim();
        if (trimmed.isEmpty() || trimmed.indexOf('.') >= 0 || trimmed.charAt(0) == '{' || trimmed.charAt(0) == '[') {
            throw new MdocFormatException("DeviceResponse must be base64url-encoded CBOR");
        }
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(trimmed);
        } catch (IllegalArgumentException e) {
            throw new MdocFormatException("DeviceResponse must be base64url-encoded CBOR");
        }
        if (bytes.length > Utils.getMaxMdocSizeBytes()) {
            throw new MdocFormatException("DeviceResponse exceeds the maximum supported size");
        }
        try {
            // DecodeFromBytes refuses trailing bytes after the first item.
            return CBORObject.DecodeFromBytes(bytes, STRICT);
        } catch (RuntimeException e) {
            throw new MdocFormatException("DeviceResponse is not valid CBOR", e);
        }
    }

    private static Map<String, Long> parseDocumentErrors(CBORObject item) {
        if (item == null) {
            return Map.of();
        }
        if (item.getType() != CBORType.Array) {
            throw new MdocFormatException("DeviceResponse documentErrors must be an array");
        }
        Map<String, Long> errors = new LinkedHashMap<>();
        for (int i = 0; i < item.size(); i++) {
            CBORObject entry = item.get(i);
            if (entry.getType() != CBORType.Map) {
                throw new MdocFormatException("DeviceResponse documentErrors entries must be maps");
            }
            for (CBORObject key : entry.getKeys()) {
                CBORObject code = entry.get(key);
                if (key.getType() != CBORType.TextString || code.getType() != CBORType.Integer
                        || !code.isNumber() || !code.AsNumber().CanFitInInt64()) {
                    throw new MdocFormatException("DeviceResponse documentErrors must map a docType to an error code");
                }
                errors.put(key.AsString(), code.AsNumber().ToInt64Checked());
            }
        }
        return Collections.unmodifiableMap(errors);
    }

    public String getVersion() {
        return version;
    }

    public long getStatus() {
        return status;
    }

    public List<Document> getDocuments() {
        return documents;
    }

    /** docType to ISO error code, for documents the wallet did not return. Empty if absent. */
    public Map<String, Long> getDocumentErrors() {
        return documentErrors;
    }

    /**
     * One document of a {@code DeviceResponse}, with the parts needed for query validation and
     * holder-proof verification decoded once.
     */
    public static final class Document {
        private final int index;
        private final CBORObject raw;
        private final String docType;
        private final CBORObject mso;
        private final String msoDocType;
        private final Map<String, Map<String, CBORObject>> issuerSignedElements;
        private final CBORObject deviceSigned;
        private final CBORObject deviceNameSpacesBytes;
        private final Map<String, Map<String, CBORObject>> deviceSignedElements;
        private final CBORObject deviceSignature;
        private final boolean deviceMac;
        private final Map<String, Map<String, Long>> errors;

        private Document(int index, CBORObject raw, String docType, CBORObject mso, String msoDocType,
                         Map<String, Map<String, CBORObject>> issuerSignedElements, CBORObject deviceSigned,
                         CBORObject deviceNameSpacesBytes, Map<String, Map<String, CBORObject>> deviceSignedElements,
                         CBORObject deviceSignature, boolean deviceMac, Map<String, Map<String, Long>> errors) {
            this.index = index;
            this.raw = raw;
            this.docType = docType;
            this.mso = mso;
            this.msoDocType = msoDocType;
            this.issuerSignedElements = issuerSignedElements;
            this.deviceSigned = deviceSigned;
            this.deviceNameSpacesBytes = deviceNameSpacesBytes;
            this.deviceSignedElements = deviceSignedElements;
            this.deviceSignature = deviceSignature;
            this.deviceMac = deviceMac;
            this.errors = errors;
        }

        static Document parse(CBORObject item, int index) {
            String where = "Document " + index;
            if (item.getType() != CBORType.Map) {
                throw new MdocFormatException(where + " must be a CBOR map");
            }
            String docType = requireText(item, Constants.KEY_DOC_TYPE, where);

            CBORObject issuerSigned = item.get(Constants.KEY_ISSUER_SIGNED);
            if (issuerSigned == null || issuerSigned.getType() != CBORType.Map) {
                throw new MdocFormatException(where + " issuerSigned is missing or not a map");
            }
            CBORObject mso = decodeMso(issuerSigned.get(Constants.KEY_ISSUER_AUTH), where);
            CBORObject msoDocTypeItem = mso.get(Constants.KEY_DOC_TYPE);
            if (msoDocTypeItem == null || msoDocTypeItem.getType() != CBORType.TextString) {
                throw new MdocFormatException(where + " Mobile Security Object has no docType");
            }
            Map<String, Map<String, CBORObject>> issuerElements =
                    parseIssuerNameSpaces(issuerSigned.get(Constants.KEY_NAMESPACES), where);

            CBORObject deviceSigned = item.get(Constants.KEY_DEVICE_SIGNED);
            CBORObject deviceNameSpacesBytes = null;
            Map<String, Map<String, CBORObject>> deviceElements = Map.of();
            CBORObject deviceSignature = null;
            boolean deviceMac = false;
            if (deviceSigned != null) {
                if (deviceSigned.getType() != CBORType.Map) {
                    throw new MdocFormatException(where + " deviceSigned must be a map");
                }
                deviceNameSpacesBytes = deviceSigned.get(Constants.KEY_NAMESPACES);
                if (deviceNameSpacesBytes == null || !isEncodedCbor(deviceNameSpacesBytes)) {
                    throw new MdocFormatException(where + " deviceSigned nameSpaces must be tag-24 encoded CBOR");
                }
                deviceElements = parseDeviceNameSpaces(decodeEncodedCbor(deviceNameSpacesBytes, where), where);
                CBORObject deviceAuth = deviceSigned.get(Constants.KEY_DEVICE_AUTH);
                if (deviceAuth == null || deviceAuth.getType() != CBORType.Map) {
                    throw new MdocFormatException(where + " deviceSigned deviceAuth is missing or not a map");
                }
                deviceSignature = deviceAuth.get(Constants.KEY_DEVICE_SIGNATURE);
                deviceMac = deviceAuth.ContainsKey(Constants.KEY_DEVICE_MAC);
                if (deviceSignature != null && deviceMac) {
                    throw new MdocFormatException(where + " deviceAuth must contain either deviceSignature or deviceMac, not both");
                }
            }

            return new Document(index, item, docType, mso, msoDocTypeItem.AsString(), issuerElements,
                    deviceSigned, deviceNameSpacesBytes, deviceElements, deviceSignature, deviceMac,
                    parseElementErrors(item.get(Constants.KEY_ERRORS), where));
        }

        /** {@code issuerAuth} is a COSE_Sign1 whose payload is {@code MobileSecurityObjectBytes}. */
        private static CBORObject decodeMso(CBORObject issuerAuth, String where) {
            CBORObject coseSign1 = untagCoseSign1(issuerAuth);
            if (coseSign1 == null || coseSign1.getType() != CBORType.Array || coseSign1.size() != 4
                    || coseSign1.get(2).getType() != CBORType.ByteString) {
                throw new MdocFormatException(where + " issuerAuth is not a COSE_Sign1 with an attached payload");
            }
            CBORObject payload;
            try {
                payload = CBORObject.DecodeFromBytes(coseSign1.get(2).GetByteString(), STRICT);
            } catch (RuntimeException e) {
                throw new MdocFormatException(where + " issuerAuth payload is not valid CBOR", e);
            }
            CBORObject mso = isEncodedCbor(payload) ? decodeEncodedCbor(payload, where) : payload;
            if (mso.getType() != CBORType.Map) {
                throw new MdocFormatException(where + " Mobile Security Object must be a map");
            }
            return mso;
        }

        private static Map<String, Map<String, CBORObject>> parseIssuerNameSpaces(CBORObject nameSpaces, String where) {
            if (nameSpaces == null) {
                return Map.of();
            }
            if (nameSpaces.getType() != CBORType.Map) {
                throw new MdocFormatException(where + " issuerSigned nameSpaces must be a map");
            }
            Map<String, Map<String, CBORObject>> result = new LinkedHashMap<>();
            for (CBORObject nsKey : nameSpaces.getKeys()) {
                if (nsKey.getType() != CBORType.TextString) {
                    throw new MdocFormatException(where + " issuerSigned namespace names must be text");
                }
                CBORObject items = nameSpaces.get(nsKey);
                if (items.getType() != CBORType.Array) {
                    throw new MdocFormatException(where + " issuerSigned namespace must hold an array of items");
                }
                Map<String, CBORObject> elements = new LinkedHashMap<>();
                for (int i = 0; i < items.size(); i++) {
                    CBORObject itemBytes = items.get(i);
                    if (!isEncodedCbor(itemBytes)) {
                        throw new MdocFormatException(where + " IssuerSignedItem must be tag-24 encoded CBOR");
                    }
                    CBORObject signedItem = decodeEncodedCbor(itemBytes, where);
                    CBORObject identifier = signedItem.getType() == CBORType.Map
                            ? signedItem.get(Constants.KEY_ELEMENT_IDENTIFIER) : null;
                    if (identifier == null || identifier.getType() != CBORType.TextString
                            || !signedItem.ContainsKey(Constants.KEY_ELEMENT_VALUE)) {
                        throw new MdocFormatException(where + " IssuerSignedItem must have a text elementIdentifier and an elementValue");
                    }
                    if (elements.put(identifier.AsString(), signedItem.get(Constants.KEY_ELEMENT_VALUE)) != null) {
                        throw new MdocFormatException(where + " has a duplicate data element in namespace " + nsKey.AsString());
                    }
                }
                result.put(nsKey.AsString(), Collections.unmodifiableMap(elements));
            }
            return Collections.unmodifiableMap(result);
        }

        /** {@code DeviceNameSpaces = {NameSpace => {DataElementIdentifier => DataElementValue}}}. */
        private static Map<String, Map<String, CBORObject>> parseDeviceNameSpaces(CBORObject nameSpaces, String where) {
            if (nameSpaces.getType() != CBORType.Map) {
                throw new MdocFormatException(where + " deviceSigned nameSpaces must be a map");
            }
            Map<String, Map<String, CBORObject>> result = new LinkedHashMap<>();
            for (CBORObject nsKey : nameSpaces.getKeys()) {
                CBORObject items = nameSpaces.get(nsKey);
                if (nsKey.getType() != CBORType.TextString || items.getType() != CBORType.Map) {
                    throw new MdocFormatException(where + " deviceSigned nameSpaces must map a namespace to a map of elements");
                }
                Map<String, CBORObject> elements = new LinkedHashMap<>();
                for (CBORObject elementKey : items.getKeys()) {
                    if (elementKey.getType() != CBORType.TextString) {
                        throw new MdocFormatException(where + " deviceSigned data element identifiers must be text");
                    }
                    elements.put(elementKey.AsString(), items.get(elementKey));
                }
                result.put(nsKey.AsString(), Collections.unmodifiableMap(elements));
            }
            return Collections.unmodifiableMap(result);
        }

        private static Map<String, Map<String, Long>> parseElementErrors(CBORObject errors, String where) {
            if (errors == null) {
                return Map.of();
            }
            if (errors.getType() != CBORType.Map) {
                throw new MdocFormatException(where + " errors must be a map");
            }
            Map<String, Map<String, Long>> result = new LinkedHashMap<>();
            for (CBORObject nsKey : errors.getKeys()) {
                CBORObject items = errors.get(nsKey);
                if (nsKey.getType() != CBORType.TextString || items.getType() != CBORType.Map) {
                    throw new MdocFormatException(where + " errors must map a namespace to a map of error codes");
                }
                Map<String, Long> codes = new LinkedHashMap<>();
                for (CBORObject elementKey : items.getKeys()) {
                    CBORObject code = items.get(elementKey);
                    if (elementKey.getType() != CBORType.TextString || code.getType() != CBORType.Integer
                            || !code.isNumber() || !code.AsNumber().CanFitInInt64()) {
                        throw new MdocFormatException(where + " errors must map a data element to an error code");
                    }
                    codes.put(elementKey.AsString(), code.AsNumber().ToInt64Checked());
                }
                result.put(nsKey.AsString(), Collections.unmodifiableMap(codes));
            }
            return Collections.unmodifiableMap(result);
        }

        public int getIndex() {
            return index;
        }

        public String getDocType() {
            return docType;
        }

        /** The decoded Mobile Security Object (structure only, not signature-checked). */
        public CBORObject getMso() {
            return mso;
        }

        public String getMsoDocType() {
            return msoDocType;
        }

        /** namespace to element identifier to the CBOR element value, from {@code issuerSigned}. */
        public Map<String, Map<String, CBORObject>> getIssuerSignedElements() {
            return issuerSignedElements;
        }

        public boolean hasDeviceSigned() {
            return deviceSigned != null;
        }

        /** {@code DeviceNameSpacesBytes}, the tag-24 item exactly as received; null if no deviceSigned. */
        public CBORObject getDeviceNameSpacesBytes() {
            return deviceNameSpacesBytes;
        }

        /** namespace to element identifier to the CBOR element value, from {@code deviceSigned}. */
        public Map<String, Map<String, CBORObject>> getDeviceSignedElements() {
            return deviceSignedElements;
        }

        /** The {@code deviceSignature} COSE_Sign1, or null. */
        public CBORObject getDeviceSignature() {
            return deviceSignature;
        }

        public boolean usesDeviceMac() {
            return deviceMac;
        }

        /** namespace to element identifier to ISO error code, for elements the wallet did not return. */
        public Map<String, Map<String, Long>> getErrors() {
            return errors;
        }

        /**
         * This document alone, as a base64url {@code DeviceResponse}, for the credential verifier,
         * which reads only the first document. The document's own bytes are re-encoded from the
         * decoded tree; every signed structure inside it is a byte string and is kept as received.
         */
        public String toSingleDocumentDeviceResponse(String version) {
            CBORObject single = CBORObject.NewMap()
                    .Add(Constants.KEY_VERSION, version)
                    .Add(Constants.KEY_DOCUMENTS, CBORObject.NewArray().Add(raw))
                    .Add(Constants.KEY_STATUS, 0);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(single.EncodeToBytes());
        }
    }

    static boolean isEncodedCbor(CBORObject item) {
        return item != null && item.HasMostOuterTag(CBOR_TAG_ENCODED_CBOR)
                && item.UntagOne().getType() == CBORType.ByteString;
    }

    static CBORObject decodeEncodedCbor(CBORObject item, String where) {
        try {
            return CBORObject.DecodeFromBytes(item.UntagOne().GetByteString(), STRICT);
        } catch (RuntimeException e) {
            throw new MdocFormatException(where + " contains tag-24 data that is not valid CBOR", e);
        }
    }

    /** COSE_Sign1 may arrive with or without its CBOR tag (18). */
    static CBORObject untagCoseSign1(CBORObject item) {
        if (item == null) {
            return null;
        }
        return item.HasMostOuterTag(CBOR_TAG_COSE_SIGN1) ? item.UntagOne() : item;
    }

    private static String requireText(CBORObject map, String key, String where) {
        CBORObject value = map.get(key);
        if (value == null || value.getType() != CBORType.TextString) {
            throw new MdocFormatException(where + " " + key + " is missing or not text");
        }
        return value.AsString();
    }
}
