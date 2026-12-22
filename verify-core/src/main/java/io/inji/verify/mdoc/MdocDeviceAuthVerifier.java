package io.inji.verify.mdoc;

import com.upokecenter.cbor.CBORObject;
import com.upokecenter.cbor.CBORType;
import io.inji.verify.enums.ErrorCode;
import io.inji.verify.shared.Constants;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Map;

/**
 * Verifies the holder proof of one mdoc document: the {@code deviceSignature} in
 * {@code deviceSigned.deviceAuth}, made with the device key bound in the Mobile Security Object
 * (ISO/IEC 18013-5 Section 9.1.3.6), over a {@code SessionTranscript} this Verifier built itself.
 * <pre>
 * DeviceAuthentication = [ "DeviceAuthentication", SessionTranscript, DocType, DeviceNameSpacesBytes ]
 * DeviceAuthenticationBytes = #6.24(bstr .cbor DeviceAuthentication)   ; detached COSE_Sign1 payload
 * </pre>
 * {@code deviceMac} is refused by name (BR-7), never treated as a signature failure.
 * The MSO is trusted here only because the issuer proof is checked on the same document by the
 * credential verifier; a document is reported successful only when both pass.
 */
@Slf4j
public final class MdocDeviceAuthVerifier {

    private static final String DEVICE_AUTHENTICATION = "DeviceAuthentication";
    private static final String SIGNATURE1 = "Signature1";

    private static final int COSE_HEADER_ALG = 1;
    private static final int COSE_KEY_KTY = 1;
    private static final int COSE_KEY_CRV = -1;
    private static final int COSE_KEY_X = -2;
    private static final int COSE_KEY_Y = -3;
    private static final int KTY_OKP = 1;
    private static final int KTY_EC2 = 2;
    private static final int CRV_P256 = 1;
    private static final int CRV_P384 = 2;
    private static final int CRV_P521 = 3;
    private static final int CRV_ED25519 = 6;

    /** DER prefix of an Ed25519 SubjectPublicKeyInfo (RFC 8410), followed by the 32-byte key. */
    private static final byte[] ED25519_SPKI_PREFIX = {
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    private MdocDeviceAuthVerifier() {
    }

    /**
     * @throws MdocHolderBindingException naming why the holder proof did not pass
     */
    public static void verify(MdocDeviceResponse.Document document, CBORObject sessionTranscript) {
        if (!document.hasDeviceSigned()) {
            throw new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_SIGNED_MISSING);
        }
        if (document.usesDeviceMac()) {
            throw new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_AUTH_METHOD_UNSUPPORTED,
                    ErrorCode.MDOC_DEVICE_AUTH_METHOD_UNSUPPORTED.getErrorMessage() + " Method: deviceMac.");
        }
        CBORObject coseSign1 = MdocDeviceResponse.untagCoseSign1(document.getDeviceSignature());
        if (coseSign1 == null) {
            throw new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_SIGNED_MISSING);
        }

        CBORObject deviceKeyInfo = document.getMso().get(Constants.KEY_DEVICE_KEY_INFO);
        if (deviceKeyInfo == null || deviceKeyInfo.getType() != CBORType.Map) {
            throw malformed("the Mobile Security Object has no deviceKeyInfo");
        }
        checkKeyAuthorizations(document.getDeviceSignedElements(), deviceKeyInfo.get(Constants.KEY_KEY_AUTHORIZATIONS));

        if (coseSign1.getType() != CBORType.Array || coseSign1.size() != 4
                || coseSign1.get(0).getType() != CBORType.ByteString
                || coseSign1.get(3).getType() != CBORType.ByteString) {
            throw malformed("deviceSignature is not a COSE_Sign1");
        }
        if (!coseSign1.get(2).isNull()) {
            throw malformed("deviceSignature payload must be detached");
        }
        byte[] protectedBytes = coseSign1.get(0).GetByteString();
        int alg = readAlgorithm(protectedBytes);

        DeviceKey deviceKey = readDeviceKey(deviceKeyInfo.get(Constants.KEY_DEVICE_KEY));
        SignatureScheme scheme = SignatureScheme.forAlgorithm(alg, deviceKey);

        byte[] detachedPayload = deviceAuthenticationBytes(sessionTranscript, document.getDocType(),
                document.getDeviceNameSpacesBytes()).EncodeToBytes();
        byte[] toBeSigned = CBORObject.NewArray()
                .Add(CBORObject.FromObject(SIGNATURE1))
                .Add(CBORObject.FromObject(protectedBytes))
                .Add(CBORObject.FromObject(new byte[0]))
                .Add(CBORObject.FromObject(detachedPayload))
                .EncodeToBytes();

        boolean valid;
        try {
            Signature verifier = Signature.getInstance(scheme.jcaName);
            verifier.initVerify(deviceKey.publicKey);
            verifier.update(toBeSigned);
            valid = verifier.verify(scheme.toJcaSignature(coseSign1.get(3).GetByteString()));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            valid = false;
        }
        if (!valid) {
            // Transcript only at debug: a refusal never discloses it (BR-8).
            log.debug("mdoc deviceSignature did not verify for document {}; SessionTranscript={}",
                    document.getIndex(), MdocSessionTranscripts.toHex(sessionTranscript));
            throw new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_SIGNATURE_INVALID);
        }
    }

    static CBORObject deviceAuthenticationBytes(CBORObject sessionTranscript, String docType,
                                                CBORObject deviceNameSpacesBytes) {
        CBORObject deviceAuthentication = CBORObject.NewArray()
                .Add(CBORObject.FromObject(DEVICE_AUTHENTICATION))
                .Add(sessionTranscript)
                .Add(CBORObject.FromObject(docType))
                .Add(deviceNameSpacesBytes);
        return CBORObject.FromObjectAndTag(deviceAuthentication.EncodeToBytes(), 24);
    }

    /**
     * Every device-signed element must be covered by {@code keyAuthorizations}: its whole namespace
     * listed in {@code nameSpaces}, or the element listed under {@code dataElements}. Without
     * {@code keyAuthorizations} the device key is authorised for no element.
     */
    static void checkKeyAuthorizations(Map<String, Map<String, CBORObject>> deviceSignedElements,
                                       CBORObject keyAuthorizations) {
        for (Map.Entry<String, Map<String, CBORObject>> namespace : deviceSignedElements.entrySet()) {
            for (String element : namespace.getValue().keySet()) {
                if (!isAuthorized(keyAuthorizations, namespace.getKey(), element)) {
                    throw new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_KEY_NOT_AUTHORIZED,
                            ErrorCode.MDOC_DEVICE_KEY_NOT_AUTHORIZED.getErrorMessage()
                                    + " Claim: [" + namespace.getKey() + ", " + element + "]");
                }
            }
        }
    }

    private static boolean isAuthorized(CBORObject keyAuthorizations, String namespace, String element) {
        if (keyAuthorizations == null || keyAuthorizations.getType() != CBORType.Map) {
            return false;
        }
        CBORObject nameSpaces = keyAuthorizations.get(Constants.KEY_NAMESPACES);
        if (nameSpaces != null && nameSpaces.getType() == CBORType.Array) {
            for (int i = 0; i < nameSpaces.size(); i++) {
                CBORObject ns = nameSpaces.get(i);
                if (ns.getType() == CBORType.TextString && ns.AsString().equals(namespace)) {
                    return true;
                }
            }
        }
        CBORObject dataElements = keyAuthorizations.get(Constants.KEY_DATA_ELEMENTS);
        if (dataElements != null && dataElements.getType() == CBORType.Map) {
            CBORObject elements = dataElements.get(namespace);
            if (elements != null && elements.getType() == CBORType.Array) {
                for (int i = 0; i < elements.size(); i++) {
                    CBORObject el = elements.get(i);
                    if (el.getType() == CBORType.TextString && el.AsString().equals(element)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** {@code alg} must be in the protected header, where the signature covers it. */
    private static int readAlgorithm(byte[] protectedBytes) {
        if (protectedBytes.length == 0) {
            throw unsupportedAlgorithm("none");
        }
        CBORObject header;
        try {
            header = CBORObject.DecodeFromBytes(protectedBytes);
        } catch (RuntimeException e) {
            throw malformed("deviceSignature protected header is not valid CBOR");
        }
        CBORObject alg = header.getType() == CBORType.Map ? header.get(CBORObject.FromObject(COSE_HEADER_ALG)) : null;
        if (alg == null) {
            throw unsupportedAlgorithm("none");
        }
        if (alg.getType() != CBORType.Integer || !alg.isNumber() || !alg.AsNumber().CanFitInInt32()) {
            throw unsupportedAlgorithm(alg.getType() == CBORType.TextString ? alg.AsString() : String.valueOf(alg));
        }
        return alg.AsInt32Value();
    }

    private record DeviceKey(PublicKey publicKey, int kty, int crv) {
    }

    private static DeviceKey readDeviceKey(CBORObject coseKey) {
        if (coseKey == null || coseKey.getType() != CBORType.Map) {
            throw malformed("the Mobile Security Object has no deviceKey");
        }
        int kty = intParam(coseKey, COSE_KEY_KTY);
        int crv = intParam(coseKey, COSE_KEY_CRV);
        byte[] x = bytesParam(coseKey, COSE_KEY_X);
        try {
            if (kty == KTY_EC2) {
                String curve = switch (crv) {
                    case CRV_P256 -> "secp256r1";
                    case CRV_P384 -> "secp384r1";
                    case CRV_P521 -> "secp521r1";
                    default -> throw unsupportedKey("EC2 curve " + crv);
                };
                byte[] y = bytesParam(coseKey, COSE_KEY_Y);
                AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
                parameters.init(new ECGenParameterSpec(curve));
                ECParameterSpec spec = parameters.getParameterSpec(ECParameterSpec.class);
                ECPoint point = new ECPoint(new BigInteger(1, x), new BigInteger(1, y));
                return new DeviceKey(KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, spec)), kty, crv);
            }
            if (kty == KTY_OKP && crv == CRV_ED25519) {
                if (x.length != 32) {
                    throw malformed("Ed25519 device key must be 32 bytes");
                }
                byte[] spki = Arrays.copyOf(ED25519_SPKI_PREFIX, ED25519_SPKI_PREFIX.length + 32);
                System.arraycopy(x, 0, spki, ED25519_SPKI_PREFIX.length, 32);
                return new DeviceKey(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(spki)), kty, crv);
            }
        } catch (GeneralSecurityException e) {
            throw malformed("deviceKey cannot be read");
        }
        throw unsupportedKey("kty " + kty + ", crv " + crv);
    }

    private static int intParam(CBORObject map, int label) {
        CBORObject value = map.get(CBORObject.FromObject(label));
        if (value == null || value.getType() != CBORType.Integer || !value.isNumber() || !value.AsNumber().CanFitInInt32()) {
            throw malformed("deviceKey parameter " + label + " is missing or not an integer");
        }
        return value.AsInt32Value();
    }

    private static byte[] bytesParam(CBORObject map, int label) {
        CBORObject value = map.get(CBORObject.FromObject(label));
        if (value == null || value.getType() != CBORType.ByteString) {
            throw malformed("deviceKey parameter " + label + " is missing or not a byte string");
        }
        return value.GetByteString();
    }

    /**
     * Supported DeviceSignature algorithms and the key each accepts. The polymorphic ES* values
     * accept any supported NIST curve; the fully specified ones (RFC 9864) only their own.
     */
    private enum SignatureScheme {
        ECDSA_SHA256("SHA256withECDSA", true),
        ECDSA_SHA384("SHA384withECDSA", true),
        ECDSA_SHA512("SHA512withECDSA", true),
        ED25519("Ed25519", false);

        private final String jcaName;
        private final boolean ecdsa;

        SignatureScheme(String jcaName, boolean ecdsa) {
            this.jcaName = jcaName;
            this.ecdsa = ecdsa;
        }

        static SignatureScheme forAlgorithm(int alg, DeviceKey key) {
            boolean ec2 = key.kty() == KTY_EC2;
            boolean ed25519 = key.kty() == KTY_OKP && key.crv() == CRV_ED25519;
            SignatureScheme scheme = switch (alg) {
                case Constants.COSE_ALG_ES256 -> ec2 ? ECDSA_SHA256 : null;
                case Constants.COSE_ALG_ES384 -> ec2 ? ECDSA_SHA384 : null;
                case Constants.COSE_ALG_ES512 -> ec2 ? ECDSA_SHA512 : null;
                case Constants.COSE_ALG_ESP256 -> ec2 && key.crv() == CRV_P256 ? ECDSA_SHA256 : null;
                case Constants.COSE_ALG_ESP384 -> ec2 && key.crv() == CRV_P384 ? ECDSA_SHA384 : null;
                case Constants.COSE_ALG_ESP512 -> ec2 && key.crv() == CRV_P521 ? ECDSA_SHA512 : null;
                case Constants.COSE_ALG_EDDSA, Constants.COSE_ALG_ED25519 -> ed25519 ? ED25519 : null;
                default -> throw unsupportedAlgorithm(String.valueOf(alg));
            };
            if (scheme == null) {
                throw new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED,
                        ErrorCode.MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED.getErrorMessage()
                                + " Algorithm " + alg + " does not match the device key type or curve.");
            }
            return scheme;
        }

        /** COSE ECDSA signatures are r || s; the JCA expects a DER SEQUENCE of two INTEGERs. */
        byte[] toJcaSignature(byte[] coseSignature) {
            if (!ecdsa) {
                return coseSignature;
            }
            if (coseSignature.length == 0 || coseSignature.length % 2 != 0) {
                throw new IllegalArgumentException("ECDSA signature must be r || s");
            }
            int half = coseSignature.length / 2;
            byte[] r = derInteger(Arrays.copyOfRange(coseSignature, 0, half));
            byte[] s = derInteger(Arrays.copyOfRange(coseSignature, half, coseSignature.length));
            ByteArrayOutputStream der = new ByteArrayOutputStream();
            der.write(0x30);
            writeDerLength(der, r.length + s.length);
            der.writeBytes(r);
            der.writeBytes(s);
            return der.toByteArray();
        }

        private static byte[] derInteger(byte[] unsigned) {
            byte[] value = new BigInteger(1, unsigned).toByteArray();
            ByteArrayOutputStream der = new ByteArrayOutputStream();
            der.write(0x02);
            writeDerLength(der, value.length);
            der.writeBytes(value);
            return der.toByteArray();
        }

        private static void writeDerLength(ByteArrayOutputStream out, int length) {
            if (length < 0x80) {
                out.write(length);
            } else if (length <= 0xff) {
                out.write(0x81);
                out.write(length);
            } else {
                out.write(0x82);
                out.write(length >> 8);
                out.write(length & 0xff);
            }
        }
    }

    private static MdocHolderBindingException malformed(String detail) {
        return new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_AUTH_MALFORMED,
                ErrorCode.MDOC_DEVICE_AUTH_MALFORMED.getErrorMessage() + " " + detail + ".");
    }

    private static MdocHolderBindingException unsupportedAlgorithm(String alg) {
        return new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED,
                ErrorCode.MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED.getErrorMessage() + " Algorithm: " + alg + ".");
    }

    private static MdocHolderBindingException unsupportedKey(String detail) {
        return new MdocHolderBindingException(ErrorCode.MDOC_DEVICE_KEY_UNSUPPORTED,
                ErrorCode.MDOC_DEVICE_KEY_UNSUPPORTED.getErrorMessage() + " " + detail + ".");
    }
}
