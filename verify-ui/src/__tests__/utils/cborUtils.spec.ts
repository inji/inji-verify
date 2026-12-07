import { decode, decodeMultiple, Tag } from "cbor-x";
import { decodeMappedData } from "@injistack/pixelpass";
import { extractMappedClaim, extractMdocDisplayClaims, isCWT, isMsoMdoc, uint8ArrayToHex } from "../../utils/cborUtils";

jest.mock("cbor-x", () => ({
  addExtension: jest.fn(),
  decode: jest.fn(),
  decodeMultiple: jest.fn(),
  Tag: class Tag {
    constructor(public value: unknown, public tag: number) {}
  },
}));

jest.mock("@injistack/pixelpass", () => ({
  decodeMappedData: jest.fn(),
}));

const mockDecode = decode as jest.MockedFunction<typeof decode>;
const mockDecodeMultiple = decodeMultiple as jest.MockedFunction<typeof decodeMultiple>;
const mockDecodeMappedData = decodeMappedData;

describe("cborUtils", () => {
  let consoleWarnSpy: jest.SpyInstance;

  beforeEach(() => {
    jest.clearAllMocks();
    consoleWarnSpy = jest.spyOn(console, "warn").mockImplementation(() => undefined);
  });

  afterEach(() => consoleWarnSpy.mockRestore());

  it("converts bytes to lowercase hexadecimal", () => {
    expect(uint8ArrayToHex(new Uint8Array([0, 15, 16, 255]))).toBe("000f10ff");
  });

  it("preserves every byte value when decoding base64url mdoc input", () => {
    const bytes = Uint8Array.from({ length: 256 }, (_, index) => index);
    const encoded = btoa(String.fromCodePoint(...Array.from(bytes)))
      .replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
    mockDecode.mockReturnValue({ issuerSigned: {} } as never);

    expect(isMsoMdoc(encoded)).toBe(true);
    expect(Array.from(mockDecode.mock.calls[0][0] as Uint8Array)).toEqual(Array.from(bytes));
  });

  it("recognises binary and valid hexadecimal CWT values", () => {
    expect(isCWT(new Uint8Array([1, 2]))).toBe(true);
    expect(isCWT(new Uint8Array([1, 2]).buffer)).toBe(true);
    expect(isCWT("A0ff")).toBe(true);
  });

  it("groups mdoc data elements by namespace for the result screen", () => {
    mockDecode.mockReturnValue({
      docType: "org.iso.18013.5.1.mDL",
      issuerSigned: {
        nameSpaces: {
          "org.iso.18013.5.1": [
            { elementIdentifier: "family_name", elementValue: "Cooper" },
            { elementIdentifier: "birth_date", elementValue: new Tag("1985-04-29", 1004) },
          ],
        },
      },
    } as never);

    expect(isMsoMdoc("omppc3N1ZXJBdXRo")).toBe(true);
    mockDecode.mockClear();
    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      "org.iso.18013.5.1": {
        family_name: "Cooper",
        birth_date: "1985-04-29",
      },
    });
    expect(mockDecode).toHaveBeenCalledTimes(1);
    expect(isMsoMdoc("header.payload.signature")).toBe(false);
  });

  it("keeps plain map values with tag and value keys and rejects duplicate identifiers", () => {
    mockDecode.mockReturnValue({
      issuerSigned: {
        nameSpaces: {
          "org.iso.18013.5.1": [
            { elementIdentifier: "note", elementValue: { tag: 1, value: "x", label: "important" } },
          ],
        },
      },
    } as never);
    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      "org.iso.18013.5.1": { note: { tag: 1, value: "x", label: "important" } },
    });

    mockDecode.mockReturnValue({
      issuerSigned: {
        nameSpaces: {
          "org.iso.18013.5.1": [
            { elementIdentifier: "family_name", elementValue: "Cooper" },
            { elementIdentifier: "family_name", elementValue: "Smith" },
          ],
        },
      },
    } as never);
    expect(() => extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toThrow(
      "Duplicate mdoc element identifier: org.iso.18013.5.1.family_name",
    );
  });

  it("recognizes a corrupt mdoc and reports an mdoc decoding error", () => {
    const raw = new Uint8Array([
      0xa1,
      0x6c,
      ...Array.from("issuerSigned", (character) => character.charCodeAt(0)),
    ]);
    const corruptMdoc = btoa(String.fromCharCode(...Array.from(raw)))
      .replace(/\+/g, "-")
      .replace(/\//g, "_")
      .replace(/=+$/, "");
    mockDecode.mockImplementation(() => {
      throw new Error("Invalid CBOR");
    });

    expect(isMsoMdoc(corruptMdoc)).toBe(true);
    expect(() => extractMdocDisplayClaims(corruptMdoc)).toThrow(
      "Failed to decode mdoc credential",
    );
  });

  it("uses document claims before issuerSigned and direct namespaces in mixed input", () => {
    mockDecode.mockReturnValue({
      documents: [{
        docType: "verified-document",
        issuerSigned: {
          nameSpaces: {
            verified: [{ elementIdentifier: "family_name", elementValue: "Verified" }],
          },
        },
      }],
      issuerSigned: {
        nameSpaces: {
          unverified: [{ elementIdentifier: "family_name", elementValue: "Unverified issuerSigned" }],
        },
      },
      issuerAuth: [],
      nameSpaces: {
        unverified: [{ elementIdentifier: "family_name", elementValue: "Unverified direct" }],
      },
    } as never);

    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      verified: { family_name: "Verified" },
    });
  });

  it("renders a decoded CBOR date instead of an empty object", () => {
    const birth = new Date("1985-04-29T00:00:00.000Z");
    mockDecode.mockReturnValue({
      docType: "org.iso.18013.5.1.mDL",
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": [
          { elementIdentifier: "birth_date", elementValue: birth },
        ],
      },
    } as never);

    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")["org.iso.18013.5.1"].birth_date).toBe(
      "1985-04-29T00:00:00Z",
    );
  });

  it("renders dates as the backend does and does not fail on an invalid date", () => {
    mockDecode.mockReturnValue({
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": [
          { elementIdentifier: "issue_date", elementValue: new Date("2024-05-03T08:00:00.500Z") },
          { elementIdentifier: "expiry_date", elementValue: new Date("2024-13-45T00:00:00Z") },
          { elementIdentifier: "family_name", elementValue: "Cooper" },
        ],
      },
    } as never);

    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      "org.iso.18013.5.1": {
        issue_date: "2024-05-03T08:00:00.500Z",
        expiry_date: "Invalid Date",
        family_name: "Cooper",
      },
    });
  });

  it("keeps colliding element identifiers in separate namespaces and omits docType", () => {
    mockDecode.mockReturnValue({
      docType: "org.iso.18013.5.1.mDL",
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": [
          { elementIdentifier: "family_name", elementValue: "First" },
        ],
        "org.iso.18013.5.1.custom": [
          { elementIdentifier: "family_name", elementValue: "Second" },
        ],
      },
    } as never);

    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      "org.iso.18013.5.1": { family_name: "First" },
      "org.iso.18013.5.1.custom": { family_name: "Second" },
    });
  });

  it("renders JPEG and PNG image fields as data URIs", () => {
    const jpeg = new Uint8Array([
      0xff, 0xd8, 0xff, 0xe0,
      ...Array.from({ length: 256 }, (_, index) => index),
      0xff, 0xd9,
    ]);
    const png = new Uint8Array([
      0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
      0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82,
    ]);
    mockDecode.mockReturnValue({
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": [
          { elementIdentifier: "portrait", elementValue: jpeg },
          { elementIdentifier: "signature_usual_mark", elementValue: png },
        ],
      },
    } as never);

    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      "org.iso.18013.5.1": {
        portrait: `data:image/jpeg;base64,${btoa(String.fromCharCode(...Array.from(jpeg)))}`,
        signature_usual_mark: `data:image/png;base64,${btoa(String.fromCharCode(...Array.from(png)))}`,
      },
    });
  });

  it("labels truncated JPEG and PNG image fields instead of returning a data URI", () => {
    // Valid magic bytes, but no JPEG end marker or PNG IEND chunk.
    const truncatedJpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10]);
    const truncatedPng = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00]);
    mockDecode.mockReturnValue({
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": [
          { elementIdentifier: "portrait", elementValue: truncatedJpeg },
          { elementIdentifier: "signature_usual_mark", elementValue: truncatedPng },
        ],
      },
    } as never);

    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      "org.iso.18013.5.1": {
        portrait: "image (6 bytes)",
        signature_usual_mark: "image (9 bytes)",
      },
    });
  });

  it("encodes binary values as Base64 and labels only image fields", () => {
    mockDecode.mockReturnValue({
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": [
          { elementIdentifier: "portrait", elementValue: new Uint8Array([1, 2, 3]) },
          { elementIdentifier: "signature_usual_mark", elementValue: new Uint8Array([4, 5]) },
          { elementIdentifier: "other_bytes", elementValue: new Uint8Array([6, 7, 8]) },
        ],
      },
    } as never);

    expect(extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toEqual({
      "org.iso.18013.5.1": {
        portrait: "image (3 bytes)",
        signature_usual_mark: "image (2 bytes)",
        other_bytes: btoa(String.fromCharCode(6, 7, 8)),
      },
    });
  });

  it("rejects malformed mdoc namespaces and items", () => {
    mockDecode.mockReturnValue({
      docType: "org.iso.18013.5.1.mDL",
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": { not: "an-array" },
      },
    } as never);
    expect(() => extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toThrow(
      "Invalid mdoc namespace: expected an item array",
    );

    mockDecode.mockReturnValue({
      docType: "org.iso.18013.5.1.mDL",
      issuerAuth: [],
      nameSpaces: {
        "org.iso.18013.5.1": [{ elementValue: "missing-identifier" }],
      },
    } as never);
    expect(() => extractMdocDisplayClaims("omppc3N1ZXJBdXRo")).toThrow(
      "Invalid mdoc issuer-signed item",
    );
  });

  it("rejects invalid CWT values", () => {
    expect(isCWT("")).toBe(false);
    expect(isCWT("abc")).toBe(false);
    expect(isCWT("zz")).toBe(false);
    expect(isCWT({})).toBe(false);
    expect(consoleWarnSpy).toHaveBeenCalledTimes(2);
  });

  it("extracts and maps a claim from a valid CWT", () => {
    const claimBytes = new Uint8Array([202, 254]);
    mockDecodeMultiple.mockReturnValue([
      { tag: 61, value: { value: ["protected", "unprotected", new Uint8Array([1]), "signature"] } },
    ] as never);
    mockDecode.mockReturnValue({ 169: claimBytes });
    mockDecodeMappedData.mockReturnValue({ fullName: "Test User" });

    expect(extractMappedClaim("a0", 169)).toEqual({ fullName: "Test User" });
    expect(mockDecodeMappedData).toHaveBeenCalledWith("cafe");
  });

  it.each([
    ["has no CBOR items", []],
    ["does not contain CWT tag 61", [{ tag: 1, value: {} }]],
    ["does not contain a valid COSE Sign1 array", [{ tag: 61, value: { value: [] } }]],
    ["does not contain a payload", [{ tag: 61, value: { value: [1, 2, null, 4] } }]],
  ])("throws when the CWT %s", (_description, decodedItems) => {
    mockDecodeMultiple.mockReturnValue(decodedItems as never);

    expect(() => extractMappedClaim("a0", 169)).toThrow();
  });

  it("throws when the requested claim is absent", () => {
    mockDecodeMultiple.mockReturnValue([
      { tag: 61, value: { value: [1, 2, new Uint8Array([1]), 4] } },
    ] as never);
    mockDecode.mockReturnValue({});

    expect(() => extractMappedClaim("a0", 169)).toThrow("Claim 169 not found in CWT");
  });
});
