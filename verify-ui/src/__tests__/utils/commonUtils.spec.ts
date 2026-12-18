import {
  calculateVerifiedClaims,
  calculateUnverifiedClaims,
  getClientId,
  getCredentialType,
  getDetailsOrder,
  getDcqlCredentialQueryCount,
  getResponseMode,
  getDcApiFallbackResponseMode,
  getVpClientId,
  getTotalCredentialCount,
  isSignedRequestScheme,
  isVPSubmissionSupported,
  vcStatusFromVerificationResponse,
} from "../../utils/commonUtils";
import { Claim, DcqlCredentialQuery, MatchingVc } from "../../types/data-types";

jest.mock("../../utils/i18n", () => ({
  getLanguageCodes: jest.fn(() => ["en"]),
}));

jest.mock("../../utils/config", () => ({
  EXCLUDE_KEYS_SD_JWT_VC: ["excluded"],
  getVCRenderOrders: jest.fn(() => ({
    InsuranceCredentialRenderOrder: ["name", "active", "nested", "empty"],
    farmerCredentialRenderOrder: ["name"],
    MosipVerifiableCredentialRenderOrder: ["name"],
    IncomeTaxAccountCredentialRenderOrder: ["name"],
    farmerLandCredentialRenderOrder: ["farmerName", { land: ["district", "acres", "empty"] }],
  })),
}));

const buildClaim = (
  name: string,
  type: string,
  credentials: DcqlCredentialQuery[]
): Claim => ({
  name,
  type,
  logo: "/assets/cert.png",
  dcqlQuery: { credentials },
});

const ldpVc = (credentialType: string) => ({
  type: ["VerifiableCredential", credentialType],
});

const matchingResult = (
  vc: object,
  vcStatus: MatchingVc["vcStatus"] = "SUCCESS"
): MatchingVc => ({ vc, vcStatus });

describe("commonUtils credential matching", () => {
  describe("getCredentialType", () => {
    test("returns non-VerifiableCredential type from ldp_vc type array", () => {
      expect(getCredentialType(ldpVc("InsuranceCredential"))).toBe(
        "InsuranceCredential"
      );
    });

    test("returns full IRI when wallet submits absolute type identifier", () => {
      const iri =
        "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential";
      expect(getCredentialType(ldpVc(iri))).toBe(iri);
    });

    test("returns vct from SD-JWT regularClaims", () => {
      expect(
        getCredentialType({
          regularClaims: { vct: "MockVerifiableCredential_SD_JWT" },
        })
      ).toBe("MockVerifiableCredential_SD_JWT");
    });

    test("returns credential type when type is a single string", () => {
      expect(getCredentialType({ type: "InsuranceCredential" })).toBe(
        "InsuranceCredential"
      );
    });

    test("returns credential type when type contains JSON-LD @value object", () => {
      expect(
        getCredentialType({
          type: [
            { "@value": "VerifiableCredential" },
            { "@value": "InsuranceCredential" },
          ],
        })
      ).toBe("InsuranceCredential");
    });

    test("returns credential type when type contains value object", () => {
      expect(
        getCredentialType({
          type: [
            { value: "VerifiableCredential" },
            { value: "InsuranceCredential" },
          ],
        })
      ).toBe("InsuranceCredential");
    });

    test("returns credential type when single type object with @value is provided", () => {
      expect(
        getCredentialType({
          type: { "@value": "InsuranceCredential" },
        })
      ).toBe("InsuranceCredential");
    });
  });

  describe("calculateVerifiedClaims", () => {
    test("matches submitted credential against IRI type_values using # separator", () => {
      const selectedClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [
              [
                "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential",
              ],
            ],
          },
        },
      ]);

      const result = calculateVerifiedClaims(
        [selectedClaim],
        [matchingResult(ldpVc("InsuranceCredential"))]
      );

      expect(result).toHaveLength(1);
      expect(result[0].vcStatus).toBe("SUCCESS");
    });

    test("matches submitted credential against IRI type_values using / separator", () => {
      const selectedClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [
              ["https://example.org/context/InsuranceCredential"],
            ],
          },
        },
      ]);

      const result = calculateVerifiedClaims(
        [selectedClaim],
        [matchingResult(ldpVc("InsuranceCredential"))]
      );

      expect(result).toHaveLength(1);
    });

    test("matches relative configured type against submitted absolute IRI", () => {
      const selectedClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["InsuranceCredential"]],
          },
        },
      ]);

      const result = calculateVerifiedClaims(
        [selectedClaim],
        [
          matchingResult(
            ldpVc(
              "https://example.org/context.json#InsuranceCredential"
            )
          ),
        ]
      );

      expect(result).toHaveLength(1);
    });

    test("matches when top-level claim type differs from dcql type_values", () => {
      const selectedClaim = buildClaim("Health Insurance", "HealthCredential", [
        {
          id: "health_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [
              [
                "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential",
              ],
            ],
          },
        },
      ]);

      const result = calculateVerifiedClaims(
        [selectedClaim],
        [matchingResult(ldpVc("InsuranceCredential"))]
      );

      expect(result).toHaveLength(1);
    });

    test("matches any credential definition within a multi-credential claim", () => {
      const selectedClaim = buildClaim(
        "MOSIP ID + Health Insurance",
        "MOSIPVerifiableCredential",
        [
          {
            id: "mosip_verifiable_credential_id",
            format: "ldp_vc",
            meta: {
              type_values: [
                [
                  "https://inji.github.io/inji-config/contexts/mosip-identity-context.json#MOSIPVerifiableCredential",
                ],
              ],
            },
          },
          {
            id: "health_insurance_credential_id",
            format: "ldp_vc",
            meta: {
              type_values: [
                [
                  "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential",
                ],
              ],
            },
          },
        ]
      );

      const mosipResult = calculateVerifiedClaims(
        [selectedClaim],
        [matchingResult(ldpVc("MOSIPVerifiableCredential"))]
      );
      const insuranceResult = calculateVerifiedClaims(
        [selectedClaim],
        [matchingResult(ldpVc("InsuranceCredential"))]
      );

      expect(mosipResult).toHaveLength(1);
      expect(insuranceResult).toHaveLength(1);
    });

    test("matches when any configured type value in a type_values group matches", () => {
      const selectedClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [
              [
                "https://www.w3.org/2018/credentials#VerifiableCredential",
                "MOSIPVerifiableCredential",
              ],
            ],
          },
        },
      ]);

      const result = calculateVerifiedClaims(
        [selectedClaim],
        [matchingResult(ldpVc("MOSIPVerifiableCredential"))]
      );

      expect(result).toHaveLength(1);
    });

    test("matches SD-JWT credentials using vct_values", () => {
      const selectedClaim = buildClaim(
        "Mock Identity (SD JWT)",
        "MockVerifiableCredential_SD_JWT",
        [
          {
            id: "mock_identity_sd_jwt_credential_id",
            format: "vc+sd-jwt",
            meta: {
              vct_values: ["MockVerifiableCredential_SD_JWT"],
            },
          },
        ]
      );

      const result = calculateVerifiedClaims(
        [selectedClaim],
        [
          matchingResult({
            regularClaims: { vct: "MockVerifiableCredential_SD_JWT" },
          }),
        ]
      );

      expect(result).toHaveLength(1);
    });

    test("returns only selected claims that have matching submissions", () => {
      const insuranceClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [
              [
                "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential",
              ],
            ],
          },
        },
      ]);
      const mosipClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [
              [
                "https://inji.github.io/inji-config/contexts/mosip-identity-context.json#MOSIPVerifiableCredential",
              ],
            ],
          },
        },
      ]);

      const result = calculateVerifiedClaims(
        [insuranceClaim, mosipClaim],
        [matchingResult(ldpVc("InsuranceCredential"))]
      );

      expect(result).toHaveLength(1);
      expect(getCredentialType(result[0].vc)).toBe("InsuranceCredential");
    });

    test("returns all credentials from service without deduplicating by type", () => {
      const selectedClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["InsuranceCredential"]],
          },
        },
      ]);

      const submissions = [
        matchingResult(ldpVc("InsuranceCredential"), "INVALID"),
        matchingResult(ldpVc("InsuranceCredential"), "SUCCESS"),
      ];

      const result = calculateVerifiedClaims([selectedClaim], submissions);

      expect(result).toEqual(submissions);
    });

    test("returns all service credentials when dcql query has multiple: true", () => {
      const selectedClaim = buildClaim("Health Insurance", "InsuranceCredential", [
        {
          id: "health_insurance_credential_id",
          format: "ldp_vc",
          multiple: true,
          meta: {
            type_values: [
              [
                "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential",
              ],
            ],
          },
        },
      ]);

      const result = calculateVerifiedClaims(
        [selectedClaim],
        [
          matchingResult({
            id: "urn:uuid:policy-1",
            type: ["VerifiableCredential", "InsuranceCredential"],
          }),
          matchingResult({
            id: "urn:uuid:policy-2",
            type: ["VerifiableCredential", "InsuranceCredential"],
          }),
        ]
      );

      expect(result).toHaveLength(2);
    });

    test("passes through service credentials even when type does not match selected claim", () => {
      const selectedClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["MOSIPVerifiableCredential"]],
          },
        },
      ]);

      const submissions = [matchingResult(ldpVc("InsuranceCredential"))];

      const result = calculateVerifiedClaims([selectedClaim], submissions);

      expect(result).toEqual(submissions);
    });

    test("passes through credentials whose type IRIs end with trailing delimiters", () => {
      const selectedClaim = buildClaim("Context A", "ContextA", [
        {
          id: "context_a_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["https://example.org/context-a#"]],
          },
        },
      ]);

      const hashSubmissions = [matchingResult(ldpVc("https://example.org/context-b#"))];
      const slashSubmissions = [matchingResult(ldpVc("https://example.org/context-d/"))];

      const hashResult = calculateVerifiedClaims(
        [selectedClaim],
        hashSubmissions
      );
      const slashResult = calculateVerifiedClaims(
        [buildClaim("Context C", "ContextC", [
          {
            id: "context_c_credential_id",
            format: "ldp_vc",
            meta: {
              type_values: [["https://example.org/context-c/"]],
            },
          },
        ])],
        slashSubmissions
      );

      expect(hashResult).toEqual(hashSubmissions);
      expect(slashResult).toEqual(slashSubmissions);
    });

    test("passes through credentials when dcql type_values are absent", () => {
      const selectedClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: {},
        },
      ]);

      const submissions = [matchingResult(ldpVc("MOSIPVerifiableCredential"))];

      const result = calculateVerifiedClaims([selectedClaim], submissions);

      expect(result).toEqual(submissions);
    });
  });

  describe("calculateUnverifiedClaims", () => {
    test("returns claims with no matching submitted credential", () => {
      const insuranceClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["InsuranceCredential"]],
          },
        },
      ]);
      const mosipClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["MOSIPVerifiableCredential"]],
          },
        },
      ]);

      const unverified = calculateUnverifiedClaims(
        [insuranceClaim, mosipClaim],
        [matchingResult(ldpVc("InsuranceCredential"))]
      );

      expect(unverified).toHaveLength(1);
      expect(unverified[0].name).toBe("MOSIP ID");
    });

    test("returns empty when every selected claim has a matching submission", () => {
      const insuranceClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["InsuranceCredential"]],
          },
        },
      ]);
      const mosipClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["MOSIPVerifiableCredential"]],
          },
        },
      ]);

      const unverified = calculateUnverifiedClaims(
        [insuranceClaim, mosipClaim],
        [
          matchingResult(ldpVc("InsuranceCredential")),
          matchingResult(ldpVc("MOSIPVerifiableCredential")),
        ]
      );

      expect(unverified).toHaveLength(0);
    });

    test("treats claim as verified when dcql type_values match even if top-level type differs", () => {
      const healthClaim = buildClaim("Health Insurance", "HealthCredential", [
        {
          id: "health_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [
              [
                "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential",
              ],
            ],
          },
        },
      ]);

      const unverified = calculateUnverifiedClaims(
        [healthClaim],
        [matchingResult(ldpVc("InsuranceCredential"))]
      );

      expect(unverified).toHaveLength(0);
    });

    test("returns all claims when no submissions match configured dcql type values", () => {
      const insuranceClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["InsuranceCredential"]],
          },
        },
      ]);
      const mosipClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: {
            type_values: [["MOSIPVerifiableCredential"]],
          },
        },
      ]);

      const unverified = calculateUnverifiedClaims(
        [insuranceClaim, mosipClaim],
        [matchingResult(ldpVc("RegistrationReceiptCredential"))]
      );

      expect(unverified).toHaveLength(2);
    });
  });

  describe("getTotalCredentialCount", () => {
    test("uses dcql credentials array length across selected claims", () => {
      const insuranceClaim = buildClaim("Life Insurance", "InsuranceCredential", [
        {
          id: "life_insurance_credential_id",
          format: "ldp_vc",
          meta: { type_values: [["InsuranceCredential"]] },
        },
      ]);
      const mosipClaim = buildClaim("MOSIP ID", "MOSIPVerifiableCredential", [
        {
          id: "mosip_verifiable_credential_id",
          format: "ldp_vc",
          meta: { type_values: [["MOSIPVerifiableCredential"]] },
        },
      ]);

      expect(
        getTotalCredentialCount(
          [matchingResult(ldpVc("MOSIPVerifiableCredential"))],
          [insuranceClaim],
          [insuranceClaim, mosipClaim]
        )
      ).toBe(2);
    });

    test("counts multiple submitted credentials for a single multiple:true query", () => {
      const insuranceClaim = buildClaim("Health Insurance", "InsuranceCredential", [
        {
          id: "health_insurance_credential_id",
          format: "ldp_vc",
          multiple: true,
          meta: {
            type_values: [
              [
                "https://inji.github.io/inji-config/contexts/insurance-context.json#InsuranceCredential",
              ],
            ],
          },
        },
      ]);

      expect(
        getTotalCredentialCount(
          [
            matchingResult({
              id: "urn:uuid:policy-1",
              type: ["VerifiableCredential", "InsuranceCredential"],
            }),
            matchingResult({
              id: "urn:uuid:policy-2",
              type: ["VerifiableCredential", "InsuranceCredential"],
            }),
          ],
          [],
          [insuranceClaim]
        )
      ).toBe(2);
    });
  });

  describe("getDetailsOrder", () => {
    let consoleErrorSpy: jest.SpyInstance;

    beforeEach(() => {
      consoleErrorSpy = jest.spyOn(console, "error").mockImplementation(() => undefined);
    });

    afterEach(() => consoleErrorSpy.mockRestore());

    test("returns an empty list for invalid credential input", () => {
      expect(getDetailsOrder("not json", "en")).toEqual([]);
      expect(getDetailsOrder(null, "en")).toEqual([]);
      expect(getDetailsOrder([], "en")).toEqual([]);
      expect(getDetailsOrder("text", "en")).toEqual([]);
    });

    test("orders insurance fields and resolves language, booleans and nested values", () => {
      const vc = {
        type: ["VerifiableCredential", "InsuranceCredential"],
        credentialSubject: {
          name: [{ "@language": "en", "@value": "Test User" }],
          active: true,
          nested: { value: "Nested value" },
          empty: "",
        },
      };

      expect(getDetailsOrder(JSON.stringify(vc), "en")).toEqual([
        { key: "name", value: "Test User" },
        { key: "active", value: "true" },
        { key: "nested", value: "Nested value" },
      ]);
    });

    test("orders farmer land fields and ignores empty fields", () => {
      const vc = {
        type: ["VerifiableCredential", "farmer"],
        credentialSubject: {
          farmerName: "Ravi",
          land: { district: "Mysuru", acres: 2, empty: "" },
        },
      };

      expect(getDetailsOrder(vc, "en")).toEqual([
        { key: "farmerName", value: "Ravi" },
        { key: "district", value: "Mysuru" },
        { key: "acres", value: "2" },
      ]);
    });

    test("filters SD-JWT internal fields and keeps visible claims", () => {
      expect(
        getDetailsOrder(
          {
            regularClaims: { type: "MockVerifiableCredential" },
            disclosedClaims: { id: "hidden", excluded: "hidden", name: "Ravi", score: 5 },
          },
          "en",
        ),
      ).toEqual([
        { key: "type", value: "MockVerifiableCredential" },
        { key: "name", value: "Ravi" },
        { key: "score", value: "5" },
      ]);
    });

    test("uses default ordering for nested object values", () => {
      expect(
        getDetailsOrder(
          { credentialSubject: { id: "hidden", address: { city: "Bengaluru", state: "Karnataka" } } },
          "en",
        ),
      ).toEqual([{ key: "address", value: ["Bengaluru", "Karnataka"] }]);
    });

    test("handles language fallback, arrays, protected keys, and null values", () => {
      expect(
        getDetailsOrder(
          {
            credentialSubject: {
              preferredName: [
                { "@language": "fr", "@value": "Jean" },
                { language: "en", value: "John" },
              ],
              noValue: null,
              nested: { value: ["one", "two"] },
              __proto__: "ignored",
            },
          },
          "de",
        ),
      ).toEqual([
        { key: "preferredName", value: "John" },
        { key: "nested", value: ["one", "two"] },
      ]);
    });

    test("covers the supported credential render orders", () => {
      expect(
        getDetailsOrder(
          { type: ["VerifiableCredential", "LifeInsuranceCredential"], credentialSubject: { name: "Life" } },
          "en",
        ),
      ).toEqual([{ key: "name", value: "Life" }]);
      expect(
        getDetailsOrder(
          { type: ["VerifiableCredential", "MOSIPVerifiableCredential"], credentialSubject: { name: "Mosip" } },
          "en",
        ),
      ).toEqual([{ key: "name", value: "Mosip" }]);
      expect(
        getDetailsOrder(
          { type: ["VerifiableCredential", "IncomeTaxAccountCredential"], credentialSubject: { name: "Tax" } },
          "en",
        ),
      ).toEqual([{ key: "name", value: "Tax" }]);
    });

    test("handles credential with single string type without throwing TypeError", () => {
      const vc = {
        type: "InsuranceCredential",
        credentialSubject: {
          name: "Test User",
          active: true,
        },
      };

      const result = getDetailsOrder(vc, "en");
      expect(result).toEqual([
        { key: "name", value: "Test User" },
        { key: "active", value: "true" },
      ]);
    });

    test("handles credential with JSON-LD expanded type objects without throwing", () => {
      const vc = {
        type: [
          { "@value": "VerifiableCredential" },
          { "@value": "InsuranceCredential" },
        ],
        credentialSubject: {
          name: "Test User",
          active: true,
        },
      };

      const result = getDetailsOrder(vc, "en");
      expect(result).toEqual([
        { key: "name", value: "Test User" },
        { key: "active", value: "true" },
      ]);
    });
  });

  describe("small helper functions", () => {
    test("counts all configured DCQL credentials", () => {
      expect(
        getDcqlCredentialQueryCount([
          buildClaim("One", "OneCredential", [{ id: "one", format: "ldp_vc", meta: { type_values: [["VerifiableCredential"]] } }]),
          buildClaim("Two", "TwoCredential", [
            { id: "two", format: "ldp_vc", meta: { type_values: [["VerifiableCredential"]] } },
            { id: "three", format: "ldp_vc", meta: { type_values: [["VerifiableCredential"]] } },
          ]),
        ]),
      ).toBe(3);
    });

    test("reads client and VP submission settings from the environment", () => {
      (globalThis as any)._env_ = { CLIENT_ID: "inji-verify", VP_SUBMISSION_SUPPORTED: "TRUE" };
      expect(getClientId()).toBe("inji-verify");
      expect(isVPSubmissionSupported()).toBe(true);

      (globalThis as any)._env_.VP_SUBMISSION_SUPPORTED = "false";
      expect(isVPSubmissionSupported()).toBe(false);
    });

    test("handles missing environment values", () => {
      delete (globalThis as any)._env_;
      expect(getClientId()).toBeUndefined();
      expect(isVPSubmissionSupported()).toBe(false);
    });

    test("derives the result status from a full verification body", () => {
      expect(
        vcStatusFromVerificationResponse({
          allChecksSuccessful: true,
          schemaAndSignatureCheck: { valid: true, error: null },
          expiryCheck: { valid: true },
          statusCheck: [],
          claims: { "org.iso.18013.5.1": { family_name: "Cooper" } },
        }),
      ).toBe("SUCCESS");
      expect(
        vcStatusFromVerificationResponse({
          verificationStatus: "EXPIRED",
        }),
      ).toBe("EXPIRED");
      expect(
        vcStatusFromVerificationResponse({
          schemaAndSignatureCheck: { valid: false },
        }),
      ).toBe("INVALID");
      expect(
        vcStatusFromVerificationResponse({
          schemaAndSignatureCheck: { valid: true },
          expiryCheck: { valid: false },
        }),
      ).toBe("EXPIRED");
      expect(
        vcStatusFromVerificationResponse({
          schemaAndSignatureCheck: { valid: true },
          statusCheck: [{ purpose: "revocation", valid: false, error: null }],
        }),
      ).toBe("REVOKED");
    });

    // One row per format and outcome, each shaped like the /v2/vc-verification body that
    // format actually produces (claims shape, status entries, expiry handling).
    const signatureFailure = { valid: false, error: { errorCode: "ERR_SIGNATURE_VERIFICATION_FAILED", errorMessage: "Verification Failed" } };
    test.each([
      ["ldp_vc", "SUCCESS", {
        allChecksSuccessful: true, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: true },
        statusCheck: [{ purpose: "revocation", valid: true, error: null }],
        claims: { credentialSubject: { email: "a@b.c" } },
      }],
      ["ldp_vc", "REVOKED", {
        allChecksSuccessful: false, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: true },
        statusCheck: [{ purpose: "revocation", valid: false, error: null }],
        claims: { credentialSubject: { email: "a@b.c" } },
      }],
      ["ldp_vc", "INVALID", {
        allChecksSuccessful: false, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: true },
        statusCheck: [{ purpose: "revocation", valid: false, error: { errorCode: "ERR_STATUS_RETRIEVAL", errorMessage: "status list unreachable" } }],
        claims: {},
      }],
      ["vc+sd-jwt", "EXPIRED", {
        allChecksSuccessful: false, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: false },
        statusCheck: [], claims: { vct: "IdentityCredential", given_name: "Ada" },
      }],
      ["dc+sd-jwt", "SUCCESS", {
        allChecksSuccessful: true, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: true },
        statusCheck: [], claims: { vct: "IdentityCredential", given_name: "Ada" },
      }],
      ["dc+sd-jwt", "INVALID", {
        allChecksSuccessful: false, schemaAndSignatureCheck: signatureFailure, expiryCheck: null, statusCheck: [], claims: {},
      }],
      ["cwt_vc", "SUCCESS", {
        allChecksSuccessful: true, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: true },
        statusCheck: [], claims: { "1": "Ada", "4": "1985-04-29" },
      }],
      ["cwt_vc", "INVALID", {
        allChecksSuccessful: false, schemaAndSignatureCheck: signatureFailure, expiryCheck: null, statusCheck: [], claims: {},
      }],
      ["mso_mdoc", "SUCCESS", {
        allChecksSuccessful: true, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: true },
        statusCheck: [], claims: { "org.iso.18013.5.1": { family_name: "Cooper" } },
      }],
      ["mso_mdoc", "EXPIRED", {
        allChecksSuccessful: false, schemaAndSignatureCheck: { valid: true, error: null }, expiryCheck: { valid: false },
        statusCheck: [], claims: { "org.iso.18013.5.1": { family_name: "Cooper" } },
      }],
      ["mso_mdoc", "INVALID", {
        allChecksSuccessful: false,
        schemaAndSignatureCheck: { valid: false, error: { errorCode: "ERR_INVALID_DATE_MSO", errorMessage: "invalid validUntil / validFrom in the MSO of the credential" } },
        expiryCheck: null, statusCheck: [], claims: {},
      }],
    ])("derives %s status %s from its verification body", (_format, expected, body) => {
      expect(vcStatusFromVerificationResponse(body)).toBe(expected);
    });

    test("extracts credential types from object and fallback forms", () => {
      expect(
        getCredentialType({ regularClaims: { type: [{ _value: "VerifiableCredential" }, { _value: "CustomType" }] } }),
      ).toBe("CustomType");
      expect(
        getCredentialType({ regularClaims: { type: { _value: "ObjectType" } } }),
      ).toBe("ObjectType");
      expect(getCredentialType({ type: [{ _value: "VerifiableCredential" }] })).toBe(
        "verifiableCredential",
      );
      expect(getCredentialType({ type: [42] })).toBe("42");
      expect(getCredentialType({ regularClaims: { vct: "VerifiableCredential" } })).toBe(
        "verifiableCredential",
      );
    });
  });
});

describe("isSignedRequestScheme / getResponseMode / getDcApiFallbackResponseMode", () => {
  const did = "decentralized_identifier:did:web:test.example.com";
  const x509 = "x509_san_dns:test.example.com";

  beforeEach(() => {
    (window as any)._env_ = { ...((window as any)._env_ ?? {}), ENABLE_DIRECT_POST_JWT: "false", ENABLE_DC_API: "false" };
  });

  it("treats only decentralized_identifier: and x509_san_dns: as signed", () => {
    expect(isSignedRequestScheme(did)).toBe(true);
    expect(isSignedRequestScheme(x509)).toBe(true);
    expect(isSignedRequestScheme("pre_registered_client")).toBe(false);
    expect(isSignedRequestScheme("redirect_uri:https://verify.example.com")).toBe(false);
    expect(isSignedRequestScheme("x509_san_dnsfoo")).toBe(false);
    expect(isSignedRequestScheme(undefined)).toBe(false);
  });

  it("returns direct_post.jwt only when the flag is true and the client_id is signed", () => {
    (window as any)._env_.ENABLE_DIRECT_POST_JWT = "true";
    expect(getResponseMode(did, false)).toBe("direct_post.jwt");
    expect(getResponseMode(x509, true)).toBe("direct_post.jwt");

    (window as any)._env_.ENABLE_DIRECT_POST_JWT = "false";
    expect(getResponseMode(did, false)).toBe("direct_post");

    delete (window as any)._env_.ENABLE_DIRECT_POST_JWT;
    expect(getResponseMode(did, false)).toBe("direct_post");
  });

  it("uses direct_post when direct_post.jwt is skipped for a pre_registered client_id", () => {
    (window as any)._env_.ENABLE_DIRECT_POST_JWT = "true";
    expect(getResponseMode("pre_registered_client", false)).toBe("direct_post");
  });

  it("returns dc_api only on same-device without a web wallet", () => {
    (window as any)._env_.ENABLE_DC_API = "true";
    expect(getResponseMode(did, true)).toBe("dc_api");
    expect(getResponseMode("pre_registered_client", true)).toBe("dc_api");
    expect(getResponseMode(did, true, "https://wallet.example.org")).toBe("direct_post");
    expect(getResponseMode(did, false)).toBe("direct_post");
  });

  it("prefers dc_api on same-device and uses direct_post.jwt elsewhere when both flags are true", () => {
    (window as any)._env_.ENABLE_DC_API = "true";
    (window as any)._env_.ENABLE_DIRECT_POST_JWT = "true";
    expect(getResponseMode(did, true)).toBe("dc_api");
    expect(getResponseMode(did, true, "https://wallet.example.org")).toBe("direct_post.jwt");
    expect(getResponseMode(did, false)).toBe("direct_post.jwt");
  });

  it("returns direct_post when neither flag is true", () => {
    expect(getResponseMode(did, true)).toBe("direct_post");
    expect(getResponseMode(did, false)).toBe("direct_post");
  });

  it("keeps the DC API fallback encrypted only when ENABLE_DIRECT_POST_JWT is true and the client_id is signed", () => {
    (window as any)._env_.ENABLE_DC_API = "true";
    (window as any)._env_.ENABLE_DIRECT_POST_JWT = "true";
    expect(getResponseMode(did, true)).toBe("dc_api");
    expect(getDcApiFallbackResponseMode(did)).toBe("direct_post.jwt");
    expect(getDcApiFallbackResponseMode(x509)).toBe("direct_post.jwt");
    expect(getDcApiFallbackResponseMode("pre_registered_client")).toBe("direct_post");

    (window as any)._env_.ENABLE_DIRECT_POST_JWT = "false";
    expect(getDcApiFallbackResponseMode(did)).toBe("direct_post");
  });
});

describe("getVpClientId", () => {
  beforeEach(() => {
    (window as any)._env_ = {
      ...((window as any)._env_ ?? {}),
      CLIENT_ID: "pre_registered_client",
      CLIENT_ID_DID: "decentralized_identifier:did:web:test.example.com",
      CLIENT_ID_X509: "x509_san_dns:test.example.com",
    };
  });

  it("uses CLIENT_ID_DID for several claims, whatever the prefix", () => {
    expect(getVpClientId(false, "pre_registered")).toBe("decentralized_identifier:did:web:test.example.com");
  });

  it("picks the client_id from the prefix for a single claim", () => {
    expect(getVpClientId(true, "pre_registered")).toBe("pre_registered_client");
    expect(getVpClientId(true, "x509_san_dns")).toBe("x509_san_dns:test.example.com");
    expect(getVpClientId(true, "decentralized_identifier")).toBe("decentralized_identifier:did:web:test.example.com");
    expect(getVpClientId(true, undefined)).toBe("decentralized_identifier:did:web:test.example.com");
  });
});
