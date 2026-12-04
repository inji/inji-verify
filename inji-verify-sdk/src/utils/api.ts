import {
    AppError,
    DcApiSubmissionData,
    DcqlQuery,
    VPRequestBody, VPVerificationRequest,
} from "../components/openid4vp-verification/OpenID4VPVerification.types";
import { vcSubmissionBody, VCVerificationV2Request, VCVerificationV2Response} from "../components/qrcode-verification/QRCodeVerification.types";
import { QrData } from "../types/OVPSchemeQrData";
import { isCWT } from "./cborUtils";

const base64UrlEncode = (bytes: Uint8Array): string =>
  btoa(String.fromCharCode.apply(null, Array.from(bytes)))
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=/g, "");

const generateNonce = (): string => {
  if (!window.crypto?.getRandomValues) {
    throw new Error(
      "Web Crypto API is required. This SDK supports only browsers with crypto.getRandomValues()."
    );
  }

  const bytes = new Uint8Array(32);
  window.crypto.getRandomValues(bytes);
  return base64UrlEncode(bytes);
};

export const vcVerificationV2 = async (credential: unknown, url: string, config?: VCVerificationV2Request): Promise<VCVerificationV2Response> => {
    const vcString = isCWT(credential)
        ? (credential as string)
        : typeof credential === "string" ? credential : JSON.stringify(credential);

    const requestBody = {
        verifiableCredential: vcString,
        skipStatusChecks: config?.skipStatusChecks ?? false,
        statusCheckFilters: config?.statusCheckFilters ?? [],
        includeClaims: config?.includeClaims ?? false,
    };

    try {
        const response = await fetch(`${url}/v2/vc-verification`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(requestBody),
        });
        const data = await response.json();

        if (!response.ok) {
            throw new Error(data?.message || data?.error || `Verification failed with status ${response.status}`);
        }
        if (!data) {
            throw new Error("Verification response was empty or invalid JSON");
        }
        return data as VCVerificationV2Response;
    } catch (error) {
        console.error("V2 Verification Error:", error);
        throw error instanceof Error ? error : new Error("An unknown error occurred during verification");
    }
};

export const vcSubmission = async (
  credential: unknown,
  url: string,
  txnId?: string
) => {
  const requestBody: vcSubmissionBody = {
    vc: JSON.stringify(credential),
  };
  if (txnId) requestBody.transactionId = txnId;
  const requestOptions = {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    body: JSON.stringify(requestBody),
  };

  try {
    const response = await fetch(url + "/vc-submission", requestOptions);
    const data = await response.json();
    if (response.status !== 200) throw new Error(`Failed to Submit VC due to: ${ data.error || "Unknown Error" }`);
    return data.transactionId;
  } catch (error) {
    console.error(error);
    if (error instanceof Error) {
      throw Error(error.message);
    } else {
      throw new Error("An unknown error occurred");
    }
  }
};

export const isAppError = (error: unknown): error is AppError => (
  typeof error === 'object' &&
  error !== null &&
  'errorMessage' in error &&
  typeof (error as Record<string, unknown>).errorMessage === 'string'
);

export const vpRequestStatus = async (url: string, reqId: string, abortSignal = false) => {
  try {
    const response = await fetch(url + `/vp-request/${reqId}/status`, {
      signal: abortSignal ? AbortSignal.timeout(5000) : undefined
    });
    if (response.status !== 200) throw new Error("Failed to fetch status");
    const data = await response.json();
    return data;
  } catch (error) {
    console.error(error);
    if (error instanceof Error) {
      if (error.name === "TimeoutError") return error;
      throw Error(error.message);
    } else {
      throw new Error("An unknown error occurred");
    }
  }
};

export const vpSessionRequest = async (
  url: string,
  dcqlQuery: DcqlQuery,
  clientId: string,
  txnId?: string,
  responseCodeValidationRequired?: boolean,
  responseMode?: VPRequestBody["responseMode"]
) => {
  const requestBody: VPRequestBody = {
    clientId: clientId,
    nonce: generateNonce(),
    dcqlQuery,
  };
  if (txnId) requestBody.transactionId = txnId;
  if (responseCodeValidationRequired) {
    requestBody.responseCodeValidationRequired = true;
  }
  if (responseMode) {
    requestBody.responseMode = responseMode;
  }

  try {
    const response = await fetch(url + "/v2/vp-session-request", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
      },
      credentials: "include",
      // Keep an origin-bearing Referer as a best-effort fallback when Origin is stripped.
      referrerPolicy: "origin",
      body: JSON.stringify(requestBody),
    });
    if (response.status !== 201) {
      const errorData = await response.json().catch(() => ({}));
      const record = errorData as Record<string, unknown>;
      throw {
        errorCode: record.errorCode as string | undefined,
        errorMessage:
          (record.errorMessage as string) ||
          (record.error as string) ||
          "Failed to create VP request",
      } as AppError;
    }
    const data: QrData = await response.json();
    return data;
  } catch (error) {
    console.error(error);
    if (isAppError(error)) {
      throw error;
    }
    if (error instanceof Error) {
      throw Error(error.message);
    } else {
      throw new Error("An unknown error occurred");
    }
  }
};

export const getVpRequestJwt = async (requestUri: string, signal?: AbortSignal): Promise<string> => {
  try {
    const response = await fetch(requestUri, { signal });
    if (!response.ok) {
      const errorData = await response.json().catch(() => ({}));
      const record = errorData as Record<string, unknown>;
      throw {
        errorCode: (record.errorCode as string) || "NO_AUTH_REQUEST",
        errorMessage:
          (record.errorMessage as string) ||
          (record.error as string) ||
          "Failed to fetch authorization request JWT",
      } as AppError;
    }
    return await response.text();
  } catch (error) {
    if (isAppError(error)) {
      throw error;
    }
    if (error instanceof Error) {
      throw Error(error.message);
    } else {
      throw new Error("An unknown error occurred");
    }
  }
};

export const vpResultSubmission = async (responseUri: string, requestId: string, data: DcApiSubmissionData): Promise<void> => {
  try {
    const response = await fetch(responseUri, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
      },
      credentials: "include",
      referrerPolicy: "origin",
      body: JSON.stringify({ ...data, requestId }),
    });
    if (!response.ok) {
      const errorData = await response.json().catch(() => ({}));
      const record = errorData as Record<string, unknown>;
      throw {
        errorCode: (record.errorCode as string) || "DC_API_SUBMIT_FAILED",
        errorMessage:
          (record.errorMessage as string) ||
          (record.error as string) ||
          "Failed to submit DC API presentation",
      } as AppError;
    }
  } catch (error) {
    if (isAppError(error)) {
      throw error;
    }
    if (error instanceof Error) {
      throw Error(error.message);
    } else {
      throw new Error("An unknown error occurred");
    }
  }
};

/**
 * Public helper that calls the new `/vp-session-results` endpoint.
 *
 * This is the primary endpoint used by UI/SDK to fetch VP (and VC submission)
 * verification results for a session bound via the `transaction_id` HttpOnly cookie.
 */
export const vpSessionResults = async (
  url: string,
  responseCode?: string | null,
  config?: VPVerificationRequest,
) => {
  const requestBody = {
    responseCode: responseCode ?? undefined,
    skipStatusChecks: config?.skipStatusChecks ?? false,
    statusCheckFilters: config?.statusCheckFilters ?? [],
    includeClaims: config?.includeClaims ?? false,
  };

  try {
    const response = await fetch(`${url}/vp-session-results`, {
      method: "POST",
      credentials: "include",
      headers: {
        "Content-Type": "application/json",
      },
      body: JSON.stringify(requestBody),
    });
    if (!response.ok) {
      const errorData = await response.json().catch(() => ({}));
      throw {
        errorCode: (errorData as Record<string, unknown>).errorCode as
          | string
          | undefined,
        errorMessage:
          ((errorData as Record<string, unknown>).errorMessage as string) ||
          ((errorData as Record<string, unknown>).error as string) ||
          "Unknown error",
        transactionId: (errorData as Record<string, unknown>).transactionId as
          | string
          | undefined,
      } as AppError;
    }

    const data = await response.json();
    return data;
  } catch (error) {
    if (isAppError(error)) {
      throw error as AppError;
    }
    throw error;
  }
};