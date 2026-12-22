package io.inji.verify.testsupport;

import com.upokecenter.cbor.CBORObject;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds ISO/IEC 18013-5 DeviceResponses the way a wallet would, for tests. The issuer signature
 * is a placeholder (the issuer proof is the credential verifier's job and is mocked where needed);
 * the device signature is real, made with a freshly generated device key over a SessionTranscript
 * built here directly from the OpenID4VP 1.0 Appendix B.2.6.1 definition, independently of the
 * production code.
 */
public final class MdocTestFixtures {

    public static final String MDL_DOCTYPE = "org.iso.18013.5.1.mDL";
    public static final String MDL_NAMESPACE = "org.iso.18013.5.1";

    public static final String CLIENT_ID = "x509_san_dns:verify.example.com";
    public static final String NONCE = "nonce-0123456789abcdef";
    public static final String RESPONSE_URI = "https://verify.example.com/v1/verify/v2/vp-submission/direct-post-jwt";
    /** The OpenID4VP 1.0 Appendix B.2.6.1 example encryption key. */
    public static final String ENCRYPTION_PUBLIC_JWK = "{\"kty\":\"EC\",\"crv\":\"P-256\","
            + "\"x\":\"DxiH5Q4Yx3UrukE2lWCErq8N8bqC9CHLLrAwLz5BmE0\","
            + "\"y\":\"XtLM4-3h5o3HUH0MHVJV0kyq0iBlrBwlh8qEDMZ4-Pc\",\"use\":\"enc\",\"alg\":\"ECDH-ES\",\"kid\":\"1\"}";
    /** RFC 7638 SHA-256 thumbprint of {@link #ENCRYPTION_PUBLIC_JWK}, as given in the spec example. */
    public static final String ENCRYPTION_JWK_THUMBPRINT_HEX = "4283ec927ae0f208daaa2d026a814f2b22dca52cf85ffa8f3f8626c6bd669047";

    private MdocTestFixtures() {
    }

    /** SessionTranscript for direct_post.jwt, straight from the spec CDDL. */
    public static CBORObject sessionTranscript(String clientId, String nonce, byte[] jwkThumbprint, String responseUri) {
        try {
            CBORObject info = CBORObject.NewArray().Add(clientId).Add(nonce)
                    .Add(jwkThumbprint == null ? CBORObject.Null : CBORObject.FromObject(jwkThumbprint))
                    .Add(responseUri);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(info.EncodeToBytes());
            return CBORObject.NewArray().Add(CBORObject.Null).Add(CBORObject.Null)
                    .Add(CBORObject.NewArray().Add("OpenID4VPHandover").Add(CBORObject.FromObject(hash)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The transcript a wallet builds for a request recorded with the default fixture values. */
    public static CBORObject defaultSessionTranscript() {
        return sessionTranscript(CLIENT_ID, NONCE, hex(ENCRYPTION_JWK_THUMBPRINT_HEX), RESPONSE_URI);
    }

    public static DocumentBuilder document() {
        return new DocumentBuilder();
    }

    public static String deviceResponse(CBORObject... documents) {
        return deviceResponse("1.0", 0, null, documents);
    }

    public static String deviceResponse(String version, int status, Map<String, Integer> documentErrors, CBORObject... documents) {
        CBORObject root = CBORObject.NewMap().Add("version", version);
        if (documents.length > 0) {
            CBORObject docs = CBORObject.NewArray();
            for (CBORObject d : documents) {
                docs.Add(d);
            }
            root.Add("documents", docs);
        }
        if (documentErrors != null) {
            CBORObject errors = CBORObject.NewMap();
            documentErrors.forEach(errors::Add);
            root.Add("documentErrors", CBORObject.NewArray().Add(errors));
        }
        root.Add("status", status);
        return base64Url(root.EncodeToBytes());
    }

    public static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static byte[] hex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public enum DeviceKeyType { P256, P384, ED25519 }

    public static final class DocumentBuilder {
        private String docType = MDL_DOCTYPE;
        private String msoDocType = MDL_DOCTYPE;
        private final Map<String, Map<String, CBORObject>> issuerElements = new LinkedHashMap<>();
        private final Map<String, Map<String, CBORObject>> deviceElements = new LinkedHashMap<>();
        private final Map<String, Map<String, Integer>> errors = new LinkedHashMap<>();
        private DeviceKeyType keyType = DeviceKeyType.P256;
        private Integer alg;
        private CBORObject keyAuthorizations;
        private boolean withDeviceSigned = true;
        private boolean useDeviceMac;
        private boolean corruptSignature;
        private boolean noAlgInProtectedHeader;
        private CBORObject transcript = defaultSessionTranscript();

        public DocumentBuilder docType(String value) { this.docType = value; this.msoDocType = value; return this; }
        public DocumentBuilder msoDocType(String value) { this.msoDocType = value; return this; }
        public DocumentBuilder element(String ns, String element, Object value) {
            issuerElements.computeIfAbsent(ns, k -> new LinkedHashMap<>()).put(element, CBORObject.FromObject(value));
            return this;
        }
        public DocumentBuilder element(String ns, String element, CBORObject value) {
            issuerElements.computeIfAbsent(ns, k -> new LinkedHashMap<>()).put(element, value);
            return this;
        }
        public DocumentBuilder deviceElement(String ns, String element, Object value) {
            deviceElements.computeIfAbsent(ns, k -> new LinkedHashMap<>()).put(element, CBORObject.FromObject(value));
            return this;
        }
        public DocumentBuilder walletError(String ns, String element, int code) {
            errors.computeIfAbsent(ns, k -> new LinkedHashMap<>()).put(element, code);
            return this;
        }
        public DocumentBuilder keyType(DeviceKeyType value) { this.keyType = value; return this; }
        public DocumentBuilder alg(int value) { this.alg = value; return this; }
        public DocumentBuilder keyAuthorizations(CBORObject value) { this.keyAuthorizations = value; return this; }
        public DocumentBuilder withoutDeviceSigned() { this.withDeviceSigned = false; return this; }
        public DocumentBuilder deviceMac() { this.useDeviceMac = true; return this; }
        public DocumentBuilder corruptSignature() { this.corruptSignature = true; return this; }
        public DocumentBuilder noAlgInProtectedHeader() { this.noAlgInProtectedHeader = true; return this; }
        public DocumentBuilder signedOver(CBORObject value) { this.transcript = value; return this; }

        public CBORObject build() {
            try {
                KeyPair deviceKey = generate(keyType);
                CBORObject deviceKeyInfo = CBORObject.NewMap().Add("deviceKey", coseKey(deviceKey, keyType));
                if (keyAuthorizations != null) {
                    deviceKeyInfo.Add("keyAuthorizations", keyAuthorizations);
                }
                CBORObject mso = CBORObject.NewMap()
                        .Add("version", "1.0")
                        .Add("digestAlgorithm", "SHA-256")
                        .Add("valueDigests", CBORObject.NewMap())
                        .Add("deviceKeyInfo", deviceKeyInfo)
                        .Add("docType", msoDocType);
                CBORObject msoBytes = CBORObject.FromObjectAndTag(mso.EncodeToBytes(), 24);
                CBORObject issuerAuth = CBORObject.NewArray()
                        .Add(CBORObject.FromObject(CBORObject.NewMap().Add(1, -7).EncodeToBytes()))
                        .Add(CBORObject.NewMap())
                        .Add(CBORObject.FromObject(msoBytes.EncodeToBytes()))
                        .Add(CBORObject.FromObject(new byte[64]));

                CBORObject nameSpaces = CBORObject.NewMap();
                int digestId = 0;
                for (Map.Entry<String, Map<String, CBORObject>> ns : issuerElements.entrySet()) {
                    CBORObject items = CBORObject.NewArray();
                    for (Map.Entry<String, CBORObject> el : ns.getValue().entrySet()) {
                        CBORObject item = CBORObject.NewMap()
                                .Add("digestID", digestId++)
                                .Add("random", CBORObject.FromObject(new byte[16]))
                                .Add("elementIdentifier", el.getKey())
                                .Add("elementValue", el.getValue());
                        items.Add(CBORObject.FromObjectAndTag(item.EncodeToBytes(), 24));
                    }
                    nameSpaces.Add(ns.getKey(), items);
                }
                CBORObject document = CBORObject.NewMap()
                        .Add("docType", docType)
                        .Add("issuerSigned", CBORObject.NewMap().Add("nameSpaces", nameSpaces).Add("issuerAuth", issuerAuth));

                if (withDeviceSigned) {
                    CBORObject deviceNameSpaces = CBORObject.NewMap();
                    deviceElements.forEach((ns, els) -> {
                        CBORObject m = CBORObject.NewMap();
                        els.forEach(m::Add);
                        deviceNameSpaces.Add(ns, m);
                    });
                    CBORObject deviceNameSpacesBytes = CBORObject.FromObjectAndTag(deviceNameSpaces.EncodeToBytes(), 24);
                    CBORObject deviceAuth;
                    if (useDeviceMac) {
                        deviceAuth = CBORObject.NewMap().Add("deviceMac", CBORObject.NewArray()
                                .Add(CBORObject.FromObject(CBORObject.NewMap().Add(1, 5).EncodeToBytes()))
                                .Add(CBORObject.NewMap()).Add(CBORObject.Null).Add(CBORObject.FromObject(new byte[32])));
                    } else {
                        deviceAuth = CBORObject.NewMap().Add("deviceSignature",
                                deviceSignature(deviceKey, deviceNameSpacesBytes));
                    }
                    document.Add("deviceSigned", CBORObject.NewMap()
                            .Add("nameSpaces", deviceNameSpacesBytes)
                            .Add("deviceAuth", deviceAuth));
                }
                if (!errors.isEmpty()) {
                    CBORObject e = CBORObject.NewMap();
                    errors.forEach((ns, els) -> {
                        CBORObject m = CBORObject.NewMap();
                        els.forEach(m::Add);
                        e.Add(ns, m);
                    });
                    document.Add("errors", e);
                }
                return document;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        private CBORObject deviceSignature(KeyPair deviceKey, CBORObject deviceNameSpacesBytes) throws Exception {
            int algorithm = alg != null ? alg : (keyType == DeviceKeyType.ED25519 ? -8 : keyType == DeviceKeyType.P384 ? -35 : -7);
            byte[] protectedHeader = noAlgInProtectedHeader
                    ? CBORObject.NewMap().EncodeToBytes()
                    : CBORObject.NewMap().Add(1, algorithm).EncodeToBytes();
            CBORObject deviceAuthentication = CBORObject.NewArray()
                    .Add("DeviceAuthentication").Add(transcript).Add(docType).Add(deviceNameSpacesBytes);
            byte[] payload = CBORObject.FromObjectAndTag(deviceAuthentication.EncodeToBytes(), 24).EncodeToBytes();
            byte[] toBeSigned = CBORObject.NewArray().Add("Signature1")
                    .Add(CBORObject.FromObject(protectedHeader))
                    .Add(CBORObject.FromObject(new byte[0]))
                    .Add(CBORObject.FromObject(payload)).EncodeToBytes();

            byte[] signature;
            if (keyType == DeviceKeyType.ED25519) {
                Signature s = Signature.getInstance("Ed25519");
                s.initSign(deviceKey.getPrivate());
                s.update(toBeSigned);
                signature = s.sign();
            } else {
                Signature s = Signature.getInstance(keyType == DeviceKeyType.P384 ? "SHA384withECDSA" : "SHA256withECDSA");
                s.initSign(deviceKey.getPrivate());
                s.update(toBeSigned);
                signature = derToRaw(s.sign(), keyType == DeviceKeyType.P384 ? 48 : 32);
            }
            if (corruptSignature) {
                signature[0] ^= 0x01;
            }
            return CBORObject.NewArray()
                    .Add(CBORObject.FromObject(protectedHeader))
                    .Add(CBORObject.NewMap())
                    .Add(CBORObject.Null)
                    .Add(CBORObject.FromObject(signature));
        }
    }

    private static KeyPair generate(DeviceKeyType type) throws Exception {
        if (type == DeviceKeyType.ED25519) {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec(type == DeviceKeyType.P384 ? "secp384r1" : "secp256r1"));
        return g.generateKeyPair();
    }

    private static CBORObject coseKey(KeyPair keyPair, DeviceKeyType type) {
        if (type == DeviceKeyType.ED25519) {
            byte[] spki = keyPair.getPublic().getEncoded();
            byte[] x = Arrays.copyOfRange(spki, spki.length - 32, spki.length);
            return CBORObject.NewMap().Add(1, 1).Add(-1, 6).Add(-2, CBORObject.FromObject(x));
        }
        int size = type == DeviceKeyType.P384 ? 48 : 32;
        ECPublicKey pub = (ECPublicKey) keyPair.getPublic();
        return CBORObject.NewMap().Add(1, 2).Add(-1, type == DeviceKeyType.P384 ? 2 : 1)
                .Add(-2, CBORObject.FromObject(fixed(pub.getW().getAffineX(), size)))
                .Add(-3, CBORObject.FromObject(fixed(pub.getW().getAffineY(), size)));
    }

    private static byte[] fixed(BigInteger value, int size) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[size];
        int copy = Math.min(raw.length, size);
        System.arraycopy(raw, raw.length - copy, out, size - copy, copy);
        return out;
    }

    /** DER ECDSA signature to COSE r || s. */
    private static byte[] derToRaw(byte[] der, int size) {
        int offset = 2;
        if ((der[1] & 0xff) == 0x81) {
            offset = 3;
        }
        int rLen = der[offset + 1];
        byte[] r = Arrays.copyOfRange(der, offset + 2, offset + 2 + rLen);
        int sOffset = offset + 2 + rLen;
        int sLen = der[sOffset + 1];
        byte[] s = Arrays.copyOfRange(der, sOffset + 2, sOffset + 2 + sLen);
        byte[] out = new byte[2 * size];
        byte[] rf = fixed(new BigInteger(1, r), size);
        byte[] sf = fixed(new BigInteger(1, s), size);
        System.arraycopy(rf, 0, out, 0, size);
        System.arraycopy(sf, 0, out, size, size);
        return out;
    }
}
