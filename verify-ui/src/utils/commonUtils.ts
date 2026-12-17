import type { DcApiFallbackResponseMode, ResponseMode } from "@injistack/react-inji-verify-sdk";
import { Claim, LdpVc, MatchingVc, VcStatus} from "../types/data-types";
import { EXCLUDE_KEYS_SD_JWT_VC, getVCRenderOrders } from "./config";
import { getLanguageCodes } from "./i18n";

const isSafeKey = (key: string) =>
  key && key !== "__proto__" && key !== "constructor" && key !== "prototype";

type CredentialValue = string | string[] | undefined;

const findLanguageValue = (entries: any[], languageAliases: string[], fallbackAliases: string[]) => {
  const matchesLanguage = (entry: any, aliases: string[]) =>
    aliases.includes(entry?.["@language"]) || aliases.includes(entry?.language);
  return entries.find((entry) => matchesLanguage(entry, languageAliases))
    || entries.find((entry) => matchesLanguage(entry, fallbackAliases));
};

const getObjectValue = (credentialElement: any, currentLanguage: string): CredentialValue => {
  if ("value" in credentialElement) {
    return getValue(credentialElement.value, currentLanguage);
  }
  const values: string[] = [];
  for (const key of Object.keys(credentialElement)) {
    if (!isSafeKey(key)) continue;
    const nestedValue = getValue(credentialElement[key], currentLanguage);
    if (nestedValue === undefined) continue;
    values.push(...(Array.isArray(nestedValue) ? nestedValue : [nestedValue]));
  }
  return values.length > 0 ? values : undefined;
};

const getValue = (credentialElement: any, currentLanguage: string): CredentialValue => {
  if (credentialElement === null || credentialElement === undefined) {
    return undefined;
  }

  if (typeof credentialElement === "boolean") {
    return credentialElement ? "true" : "false";
  }

  const languageAliases = getLanguageCodes(currentLanguage);
  const fallbackAliases = getLanguageCodes("en");

  if (Array.isArray(credentialElement)) {
    const languageEntry = findLanguageValue(credentialElement, languageAliases, fallbackAliases);
    if (languageEntry) return languageEntry["@value"] ?? languageEntry.value;
  }
  if (typeof credentialElement === "object") {
    return getObjectValue(credentialElement, currentLanguage);
  }

  return String(credentialElement);
};

function createKeyValueEntry(key: string, rawValue: any, currentLanguage: string) {
  if (rawValue === undefined || rawValue === null) return null;

  const value = getValue(rawValue, currentLanguage);

  if (
    value === undefined ||
    value === null ||
    value === "" ||
    (Array.isArray(value) && value.length === 0)
  ) {
    return null;
  }

  return { key, value };
}

function processFields(order: string[], credential: any, currentLanguage: string): { key: string; value: any }[] {
  return order
    .map((key) => isSafeKey(key) ? createKeyValueEntry(key, credential?.[key], currentLanguage) : null)
    .filter((entry): entry is { key: string; value: any } => entry !== null);
}

function processFarmerLandCredential(credential: any, currentLanguage: string): { key: string; value: any }[] {
  return getVCRenderOrders().farmerLandCredentialRenderOrder
    .flatMap((keyEntry: any) => {
      if (typeof keyEntry === "string" && isSafeKey(keyEntry)) {
        const value = getValue(credential[keyEntry], currentLanguage);
        return value ? { key: keyEntry, value } : null;
      }

      if (typeof keyEntry === "object" && keyEntry !== null) {
        const [farmKey, farmOrder] = Object.entries(keyEntry)[0];
        if (!isSafeKey(farmKey)) return null;
        const farmObj = credential[farmKey];

        if (!farmObj) return null;

        return (farmOrder as string[])
          .map((farmField) => {
            if (!isSafeKey(farmField)) return null;
            const value = getValue(farmObj[farmField], currentLanguage);
            return value ? { key: farmField, value } : null;
          })
          .filter(
            (entry): entry is { key: string; value: any } => entry !== null
          );
      }

      return null;
    })
    .filter((entry: { key: string; value: any }) => entry !== null);
}

export const getDetailsOrder = (vc: any, currentLanguage: string): { key: string; value: any }[] => {
  // Validate and parse VC if it's a string
  let parsedVc = vc;

  if (typeof vc === "string") {
    try {
      parsedVc = JSON.parse(vc);
    } catch (e) {
      console.error("Failed to parse VC string:", e);
      return [];
    }
  }

  // Check if VC is null, undefined, or empty
  if (!parsedVc || (typeof parsedVc === "object" && Object.keys(parsedVc).length === 0)) {
    return [];
  }

  // Ensure parsedVc is a non-null object (not an array)
  if (Array.isArray(parsedVc)) {
    console.error("Invalid VC format: expected an object");
    return [];
  }
  if (typeof parsedVc !== "object" || parsedVc === null) {
    console.error("Invalid VC format: expected an object");
    return [];
  }

  const credential =
    parsedVc?.regularClaims && parsedVc?.disclosedClaims
      ? { ...parsedVc.regularClaims, ...parsedVc.disclosedClaims }
      : parsedVc?.credentialSubject ?? parsedVc;

  const type =
    parsedVc?.regularClaims && parsedVc?.disclosedClaims
      ? "SdJwtVC"
      : parsedVc?.type?.find((t: string) => t !== "VerifiableCredential");

  switch (type) {
    case "InsuranceCredential":
    case "LifeInsuranceCredential":
      return processFields(
        getVCRenderOrders().InsuranceCredentialRenderOrder,
        credential,
        currentLanguage
      );

    case "FarmerCredential":
      return processFields(
        getVCRenderOrders().farmerCredentialRenderOrder,
        credential,
        currentLanguage
      );

    case "MOSIPVerifiableCredential":
    case "MockVerifiableCredential":
      return processFields(
        getVCRenderOrders().MosipVerifiableCredentialRenderOrder,
        credential,
        currentLanguage
      );

    case "IncomeTaxAccountCredential":
      return processFields(
        getVCRenderOrders().IncomeTaxAccountCredentialRenderOrder,
        credential,
        currentLanguage
      );

    case "farmer":
      return processFarmerLandCredential(credential, currentLanguage);

    case "SdJwtVC":
      return Object.keys(credential)
        .filter(
          (key) =>
            key !== "id" &&
            isSafeKey(key) &&
            credential[key] !== null &&
            credential[key] !== undefined &&
            credential[key] !== "" &&
            !EXCLUDE_KEYS_SD_JWT_VC.includes(key.toLowerCase())
        )
        .map((key) => ({
          key,
          value: getValue(credential[key], currentLanguage),
        }));

    default:
      // Filter out unwanted keys and parse nested objects
      return Object.keys(credential)
        .filter(
          (key) =>
            key !== "id" &&
            isSafeKey(key) &&
            credential[key] != null &&
            credential[key] !== undefined &&
            credential[key] !== ""
        )
        .map((key) =>
          createKeyValueEntry(key, credential[key], currentLanguage),
        )
        .filter(
          (entry): entry is { key: string; value: any } => entry !== null,
        );
  }
};

const extractLocalTypeIdentifier = (typeValue: string): string => {
  const hashIndex = typeValue.lastIndexOf("#");
  if (hashIndex >= 0) {
    const localId = typeValue.substring(hashIndex + 1);
    return localId || typeValue;
  }
  const slashIndex = typeValue.lastIndexOf("/");
  if (slashIndex >= 0) {
    const localId = typeValue.substring(slashIndex + 1);
    return localId || typeValue;
  }
  return typeValue;
};

const credentialTypesMatch = (submittedType: string, configuredType: string): boolean => {
  if (!submittedType || !configuredType) {
    return false;
  }
  if (submittedType === configuredType) {
    return true;
  }

  const submittedLocal = extractLocalTypeIdentifier(submittedType);
  const configuredLocal = extractLocalTypeIdentifier(configuredType);

  return (
    submittedLocal === configuredLocal ||
    submittedType === configuredLocal ||
    submittedLocal === configuredType
  );
};

const appendConfiguredTypes = (configuredTypes: string[], values: readonly unknown[]) => {
  for (const value of values) {
    if (typeof value === "string" && value) configuredTypes.push(value);
  }
};

const getConfiguredTypeValuesFromClaim = (selectedClaim: Claim): string[] => {
  const configuredTypes: string[] = [];
  for (const credentialDefinition of selectedClaim.dcqlQuery?.credentials ?? []) {
    for (const typeGroup of credentialDefinition.meta?.type_values ?? []) {
      appendConfiguredTypes(configuredTypes, typeGroup);
    }
    appendConfiguredTypes(configuredTypes, credentialDefinition.meta?.vct_values ?? []);
  }
  return configuredTypes;
};

const credentialMatchesClaim = (credential: any, selectedClaim: Claim): boolean => {
  const submittedType = getCredentialType(credential);
  const configuredTypes = getConfiguredTypeValuesFromClaim(selectedClaim);

  return configuredTypes.some((configuredType) =>
    credentialTypesMatch(submittedType, configuredType),
  );
};

export const calculateVerifiedClaims = (
  selectedClaims: Claim[],
  verificationSubmissionResult: MatchingVc[]
) => verificationSubmissionResult;

export const getDcqlCredentialQueryCount = (claims: Claim[]): number =>
  claims.reduce(
    (count, selectedClaim) =>
      count + (selectedClaim.dcqlQuery?.credentials?.length ?? 0),
    0,
  );

export const getTotalCredentialCount = (
  verifiedVcs: MatchingVc[],
  unverifiedClaims: Claim[],
  originalSelectedClaims: Claim[],
): number => {
  const dcqlQueryCount = getDcqlCredentialQueryCount(originalSelectedClaims);
  const submittedOrMissingCount =
    verifiedVcs.length + getDcqlCredentialQueryCount(unverifiedClaims);

  return Math.max(dcqlQueryCount, submittedOrMissingCount);
};

export const calculateUnverifiedClaims = (
  originalSelectedClaims: Claim[],
  verificationSubmissionResult: { vc: LdpVc | object; vcStatus: VcStatus }[]
): Claim[] => {
  return originalSelectedClaims.filter((selectedClaim) => {
    return !verificationSubmissionResult.some(
      (vcResult) => credentialMatchesClaim(vcResult.vc, selectedClaim),
    );
  });
};

const extractType = (type: any): string | undefined => {
  if (!type) return undefined;
  if (typeof type === "string")
    return type === "VerifiableCredential" ? undefined : type;
  if (typeof type === "object" && "_value" in type) {
    return type._value === "VerifiableCredential" ? undefined : type._value;
  }
  return String(type);
};

const findType = (types: any[]): string | undefined =>
  types?.map((type) => extractType(type)).find((t) => t !== undefined);

export const getCredentialType = (credential: any): string => {
  const sdType = credential?.regularClaims?.vct || credential?.regularClaims?.type;

  if (sdType) {
    if (Array.isArray(sdType)) {
      const type = findType(sdType);
      if (type) return type;
    } else {
      const type = extractType(sdType);
      if (type) return type;
    }
  }

  if (Array.isArray(credential?.type)) {
    const type = findType(credential.type);
    if (type) return type;
  }

  return "verifiableCredential";
};

/**
 * client_id for VC verification (QR scan / upload). For the OpenID4VP client_id, use
 * {@link getVpClientId}.
 */
export const getClientId = () => globalThis._env_?.CLIENT_ID;

export const CLIENT_ID_PREFIX_PRE_REGISTERED = "pre_registered";
export const CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER = "decentralized_identifier";
export const CLIENT_ID_PREFIX_X509_SAN_DNS = "x509_san_dns";

/**
 * client_id prefixes whose OpenID4VP requests are signed (sent by request_uri).
 * TODO: import these and isSignedRequestScheme from the SDK once it exports them.
 */
export const SIGNED_CLIENT_ID_PREFIXES = [
  CLIENT_ID_PREFIX_DECENTRALIZED_IDENTIFIER,
  CLIENT_ID_PREFIX_X509_SAN_DNS,
] as const;

export const isSignedRequestScheme = (clientId?: string): boolean =>
  typeof clientId === "string" &&
  SIGNED_CLIENT_ID_PREFIXES.some((prefix) => clientId.startsWith(`${prefix}:`));

/**
 * client_id for an OpenID4VP request. Several claims always use CLIENT_ID_DID; a single claim
 * uses the client_id for its configured `clientIdPrefix` (CLIENT_ID_DID by default).
 */
export const getVpClientId = (isSingleVc: boolean, clientIdPrefix?: string): string => {
  if (!isSingleVc) {
    return globalThis._env_.CLIENT_ID_DID;
  }
  if (clientIdPrefix === CLIENT_ID_PREFIX_PRE_REGISTERED) {
    return globalThis._env_.CLIENT_ID;
  }
  if (clientIdPrefix === CLIENT_ID_PREFIX_X509_SAN_DNS) {
    return globalThis._env_.CLIENT_ID_X509;
  }
  return globalThis._env_.CLIENT_ID_DID;
};

/**
 * Non-DC-API response_mode: `direct_post.jwt` (encrypted wallet response) when
 * ENABLE_DIRECT_POST_JWT is "true" and the client_id is signed, otherwise `direct_post`. An unsigned
 * (pre_registered) client_id can't carry the encryption key, so it stays on `direct_post`.
 */
const getDirectPostResponseMode = (clientId: string | undefined): DcApiFallbackResponseMode => {
  if (globalThis._env_?.ENABLE_DIRECT_POST_JWT === "true") {
    if (isSignedRequestScheme(clientId)) {
      return "direct_post.jwt";
    }
    console.info(
      `ENABLE_DIRECT_POST_JWT is true, but client_id "${clientId}" is not a signed client_id (${SIGNED_CLIENT_ID_PREFIXES.join(" / ")}); using direct_post.`
    );
  }
  return "direct_post";
};

/**
 * OpenID4VP response_mode to pass to the SDK, checked in this order:
 * 1. Same-device, ENABLE_DC_API "true" and no web wallet selected: `dc_api`. The SDK checks
 *    browser support and falls back to the mode from getDcApiFallbackResponseMode itself.
 * 2. ENABLE_DIRECT_POST_JWT "true" and a signed client_id: `direct_post.jwt` (encrypted wallet
 *    response). An unsigned (pre_registered) client_id can't carry the encryption key, so it
 *    stays on `direct_post`.
 * 3. Otherwise `direct_post`.
 */
export const getResponseMode = (
  clientId: string | undefined,
  isSameDevice: boolean,
  webWalletBaseUrl?: string
): ResponseMode => {
  if (isSameDevice && globalThis._env_?.ENABLE_DC_API === "true" && !webWalletBaseUrl) {
    return "dc_api";
  }
  return getDirectPostResponseMode(clientId);
};

/**
 * Mode the SDK uses instead of `dc_api` when the browser has no DC API support, so the response
 * stays encrypted there too: `direct_post.jwt` under the same rule as getResponseMode, otherwise
 * `direct_post`. Only meaningful when getResponseMode returned `dc_api`.
 */
export const getDcApiFallbackResponseMode = (clientId: string | undefined): DcApiFallbackResponseMode =>
  getDirectPostResponseMode(clientId);

export const isVPSubmissionSupported = () => {
  const value = globalThis._env_?.VP_SUBMISSION_SUPPORTED;
  return value?.toLowerCase() === "true";
};

export const vcVerificationV2Request = {
    skipStatusChecks: false,
    statusCheckFilters: ["revocation"],
    includeClaims: true
};

/** Derives status from the shared verification response contract, regardless of credential format. */
export const vcStatusFromVerificationResponse = (verificationResponse: any): VcStatus | undefined => {
  if (!verificationResponse || typeof verificationResponse !== "object") {
    return undefined;
  }
  if (verificationResponse.verificationStatus) {
    return verificationResponse.verificationStatus;
  }
  if (verificationResponse.vcResults?.[0]?.vcStatus) {
    return verificationResponse.vcResults[0].vcStatus;
  }
  if (verificationResponse.vpResultStatus) {
    return verificationResponse.vpResultStatus;
  }
  if (!verificationResponse.schemaAndSignatureCheck) {
    return undefined;
  }
  if (!verificationResponse.schemaAndSignatureCheck.valid) {
    return "INVALID";
  }
  if (verificationResponse.expiryCheck?.valid === false) {
    return "EXPIRED";
  }
  const statusCheck = Array.isArray(verificationResponse.statusCheck) ? verificationResponse.statusCheck : Array.isArray(verificationResponse.statusChecks)
                      ? verificationResponse.statusChecks
                      : [];
  for (const status of statusCheck) {
    if (status?.purpose === "revocation" && status.valid === false && status.error == null) {
      return "REVOKED";
    }
  }
  return verificationResponse.allChecksSuccessful ? "SUCCESS" : "INVALID";
};

export const vpVerificationRequest = {
    skipStatusChecks: false,
    statusCheckFilters: ["revocation"],
    includeClaims: true
};

