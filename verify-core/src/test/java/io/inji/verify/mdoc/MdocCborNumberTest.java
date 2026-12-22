package io.inji.verify.mdoc;

import com.upokecenter.cbor.CBORObject;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * CBOR integers wrapped in a tag report type Integer but are not numbers, and bignums (tags 2 and 3)
 * report type ByteString; both must be handled without an unchecked exception.
 */
class MdocCborNumberTest {

    private static String encode(CBORObject root) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(root.EncodeToBytes());
    }

    @Test
    void should_rejectAsFormatError_when_statusIsATaggedInteger() {
        CBORObject root = CBORObject.NewMap()
                .Add("version", "1.0")
                .Add("status", CBORObject.FromObjectAndTag(0, 1));

        MdocFormatException e = assertThrows(MdocFormatException.class, () -> MdocDeviceResponse.parse(encode(root)));
        assertEquals("DeviceResponse status must be an unsigned integer", e.getMessage());
    }

    @Test
    void should_rejectAsFormatError_when_documentErrorCodeIsATaggedInteger() {
        CBORObject root = CBORObject.NewMap()
                .Add("version", "1.0")
                .Add("status", 0)
                .Add("documentErrors", CBORObject.NewArray()
                        .Add(CBORObject.NewMap().Add("org.iso.18013.5.1.mDL", CBORObject.FromObjectAndTag(0, 1))));

        assertThrows(MdocFormatException.class, () -> MdocDeviceResponse.parse(encode(root)));
    }

    @Test
    void should_convertToJsonNumber_when_valueIsABignum() {
        CBORObject positive = CBORObject.FromObjectAndTag(new byte[]{0x2a}, 2);
        CBORObject negative = CBORObject.FromObjectAndTag(new byte[]{0x2a}, 3);

        assertEquals(BigInteger.valueOf(42), MdocPresentationValidator.toJson(positive).bigIntegerValue());
        assertEquals(BigInteger.valueOf(-43), MdocPresentationValidator.toJson(negative).bigIntegerValue());
    }
}
