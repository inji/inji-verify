# INJI VERIFY SDK

**Repository:** [github.com/mosip/inji-verify](https://github.com/mosip/inji-verify)

Inji Verify SDK provides ready-to-use **React components** to integrate [OpenID4VP](https://openid.net/specs/openid-4-verifiable-presentations-1_0.html)-based **Verifiable Credential (VC) and Verifiable Presentation (VP) verification** into any React TypeScript web application.

## Index

1. [Pre-requisites](#pre-requisites)
2. [Usage Guide](#usage-guide)
   - [Install](#step-1-install-the-package)
   - [Choose Verification Method](#step-3-choose-verification-method)
   - [Verification Response](#verification-response)
3. [Detailed Component Guide](#detailed-component-guide)
   - [Option A: QR Code Verification](#option-a-qr-code-verification-scan--upload)
     - [Verification Response](#verification-response-1)
   - [Option B: OpenID4VP Verification](#option-b-openid4vp-verification)
     - [Cross-device flow](#1-cross-device-flow-qr-code-scan-from-another-device)
     - [Same Device Flow with Mobile Wallet](#2-same-device-flow-with-mobile-wallet)
     - [Same Device Flow with Web Wallet](#3-same-device-flow-with-web-wallet)
     - [Digital Credentials API (DC API)](#4-digital-credentials-api-dc-api)
     - [Server-to-server callback](#5-server-to-server-callback-onvpreceived)
     - [Verification Response](#verification-response-2)
     - [DCQL Query](#dcql-query)
     - [`require_cryptographic_holder_binding`](#require_cryptographic_holder_binding)
4. [Component Options Reference](#️-component-options-reference)
5. [Important Limitations](#️-important-limitations)

---

## Pre-requisites

### What You Need:

1. **A React project** (TypeScript recommended)
2. **A verification backend** - You need a server that can verify credentials
3. **Camera permissions** - For QR scanning features
4. **Digital Credentials API (optional)** - For same-device DC API flow: a capable browser and a signed-request `clientId` (`decentralized_identifier:` or `x509_san_dns:`)

### Backend Requirements:

Your backend must support the OpenID4VP protocol. You can either:

- Use the official `inji-verify-service`
- Build your own following [this specification](https://openid.net/specs/openid-4-verifiable-presentations-1_0.html)

**Important:** Your backend URL should look like:

```
https://your-backend.com/v1/verify
```

> **Note**
>
> - The SDK uses a session-based verification flow internally.
> - Session handling, redirects, and result fetching are managed by the SDK.
> - No manual handling of `transactionId` or browser storage is required.
## Usage Guide

### Step 1: Install the Package

```bash
npm i @injistack/react-inji-verify-sdk
```

### Step 2: Import & Usage

```javascript
import {
  OpenID4VPVerification,
  QRCodeVerification,
} from "@injistack/react-inji-verify-sdk";
```

### Step 3: Choose Verification Method

**Option A: QR Code Verification (Scan & Upload)**

```javascript
function MyApp() {
  return (
    <QRCodeVerification
        triggerElement={triggerElement} //UI element used to start verification.
        verifyServiceUrl="https://your-backend.com/v1/verify"
        isEnableScan={false}
        onVCProcessed={(result) => {
            console.log("Verification complete:", result);
            // Handle the verification result here
        }}
        onError={(error) => {
            console.log("Something went wrong:", error);
        }}
        clientId="did:example:123456789" // DID example
    />
  );
}
```

**Option B: OpenID4VP Verification**

```javascript
function MyApp() {
  return (
    <OpenID4VPVerification
        triggerElement={<button>Show QR for Wallet Scan</button>}
        verifyServiceUrl="https://your-backend.com/v1/verify"
        clientId="did:example:123456789" // DID example
        dcqlQuery={{
            credentials: [{ id: "id_card", format: "ldp_vc", meta: {} }]
        }}
        isSameDeviceFlowEnabled={false} // QR code flow
        onVPProcessed={(result) => {
            console.log("VP processed:", result);
        }}
        onQrCodeExpired={() => {
            console.log("QR code expired - ask user to retry");
        }}
        onError={(error) => {
            console.error("Verification error:", error);
        }}
    />
  );
}
```

For Digital Credentials API verification, set `responseMode="dc_api"` with a signed-request `clientId` (`decentralized_identifier:…` or `x509_san_dns:…`) and omit `webWalletBaseUrl`. When `isSameDeviceFlowEnabled={true}`, the browser mediates wallet selection through the Digital Credentials API and may display its own QR for cross-device presentation on supported desktop browsers. When `isSameDeviceFlowEnabled={false}`, the SDK uses its OpenID4VP QR with `direct_post`. See [Digital Credentials API (DC API)](#4-digital-credentials-api-dc-api).

## Verification Response

Once verification is complete, the response depends on the `summariseResults` attribute (default = true)

If `summariseResults = true`, the response will be:

#### For QRCodeVerification (Upload / Scan):


```javascript
{
    "verificationStatus":"STATUS"
}
```
#### For OpenID4VPVerification:
```javascript
{
  "vcResults": [
    {
      "vc": { /* Your verified credential data */ },
      "vcStatus": "SUCCESS" // or "INVALID", "EXPIRED", "REVOKED"
    }
  ],
  "vpResultStatus": "SUCCESS" // Overall verification status
}
```

> **Security Recommendation**
>
> Avoid consuming results directly from VPProcessed or VCProcessed.
> Instead, use VPReceived or VCReceived events to capture the transactionId, then retrieve the verification results securely from your backend's verification service endpoint.
> This ensures data integrity and prevents reliance on client-side verification data for final decisions.

## Detailed Component Guide
The following sections provide advanced usage and detailed configuration for each component.
> The package should already be installed as described in the Usage Guide.

### Option A: QR Code Verification (Scan & Upload)

The QRCodeVerification component enables end-to-end Verifiable Credential (VC) verification using QR codes in Inji-Verify. It supports both camera-based scanning and file upload for QR code verification.

**Perfect for:** Scanning QR codes from documents, or uploading QR codes (PNG, JPEG, JPG, PDF) within the supported size range of 10 KB to 5 MB.

Follow these steps to integrate:

#### Import & Usage

```javascript
import {QRCodeVerification} from "@injistack/react-inji-verify-sdk";
```

#### 1. Uploading a Verifiable Credential (VC) for verification

a. Client-side handling (onVCProcessed)

```javascript
function MyApp() {
  return (
  <QRCodeVerification 
      triggerElement={triggerElement} //UI element used to start verification.
      verifyServiceUrl="https://your-backend.com/v1/verify"
      isEnableScan={false}
      onVCProcessed={(result) => {
        console.log("Verification complete:", result);
        // Handle the verification result here
      }}
      onError={(error) => {
        console.log("Something went wrong:", error);
      }}
      clientId="did:example:123456789" // DID example
    />
  );
}
```
b. Server-to-server handling (onVCReceived)
```javascript
function MyApp() {
  return (
  <QRCodeVerification 
      triggerElement={triggerElement}
      verifyServiceUrl="https://your-backend.com/v1/verify"
      isEnableScan={false}
      onVCReceived={(transactionId) => {
          //using the transactionId, one can securely fetch the result from service
          console.log("VC received transactionId:", transactionId);
      }}
      onError={(error) => {
        console.log("Something went wrong:", error);
      }}
      clientId="client-12345" // non-DID example
    />
  );
}
```

> 🔁 **Verification Handling Modes**
>
> **Client-side Handling (`onVCProcessed` / `onVPProcessed`)**
> - SDK returns verification result directly to frontend
> - Faster and simple
>
> **Server-to-server Handling (`onVCReceived` / `onVPReceived`)**
> - SDK returns only `transactionId`
> - Backend fetches result securely

####  2. Scanning a Verifiable Credential (VC) Using Device Camera

a. Client-side handling (onVCProcessed)

```javascript
function MyApp() {
  return (
  <QRCodeVerification
      scannerActive={scannerActive}
      verifyServiceUrl="https://your-backend.com/v1/verify"
      isEnableUpload={false}
      onClose={onClose} // invoked when scanner is closed 
      onVCProcessed={(result) => {
        console.log("Verification complete:", result);
        // Handle the verification result here
      }}
      onError={(error) => {
        console.log("Something went wrong:", error);
      }}
      clientId="did:example:123456789" // DID example
    />
  );
}
```
b. Server-to-server handling (onVCReceived)

```javascript
function MyApp() {
  return (
  <QRCodeVerification
      scannerActive={scannerActive}
      verifyServiceUrl="https://your-backend.com/v1/verify"
      isEnableUpload={false}
      onClose={onClose} // invoked when scanner is closed 
      onVCReceived={(transactionId) => {
          //using the transactionId, one can securely fetch the result from service
          console.log("VC received transactionId:", transactionId);
      }}
      onError={(error) => {
        console.log("Something went wrong:", error);
      }}
      clientId="did:example:123456789" // DID example
    />
  );
}
```

### Verification Response

Once VC Verification is complete, the response depends on the `summariseResults` attribute (default = true)

If `summariseResults = true`, the response will be:

```javascript
{
    "verificationStatus":"STATUS"
}
```

If `summariseResults = false`, the response will be:

```javascript
{
    "allChecksSuccessful": true, 
    "schemaAndSignatureCheck": { "valid": true, "error": null },
    "expiryCheck": { "valid": true },
    "statusCheck": [
        { "purpose": "revocation", "valid": true, "error": null }
    ], 
    "claims": {...}
}
```

#### Response Fields Summary

| Property                  | Type    | Description                                               |
|---------------------------|---------|-----------------------------------------------------------|
| `vc`                           | object  | The VC that has been verified                                       |
| `allChecksSuccessful`          | boolean | Final aggregated validation flag                                    |
| `schemaAndSignatureCheck`      | object  | Schema and signature validation result                              |
| `schemaAndSignatureCheck.valid`| boolean | If false, credential signature or schema is invalid                 |
| `schemaAndSignatureCheck.error`| object  | Non-null if the check could not be performed                        |
| `expiryCheck`                  | object  | Expiry validation result                                            |
| `expiryCheck.valid`            | boolean | If false, the credential is EXPIRED                                 |
| `statusCheck`                  | array   | Contains revocation and other status validations                    |
| `statusCheck[].purpose`        | string  | Identifies purpose (e.g., "revocation")                             |
| `statusCheck[].valid`          | boolean | If false for revocation and `error` is null → credential is revoked |
| `statusCheck[].error`          | object  | Non-null if the status check could not be performed (e.g. status list unreachable) |
| `claims`                       | object  | Includes all claims from credentialSubject                          |

### Option B: OpenID4VP Verification
OpenID4VPVerification Component verifies Verifiable Presentations securely using OpenID4VP standards for both cross-device and same-device flows. Same-device presentation can use a native wallet deep link, a web wallet redirect, or the [W3C Digital Credentials API](https://www.w3.org/TR/digital-credentials/) (`responseMode="dc_api"`).

**Perfect for:** Integrating with digital wallets (like mobile ID apps) and browser-mediated credential sharing

Follow these steps to integrate:

#### Import & Usage

```javascript
import {OpenID4VPVerification} from "@injistack/react-inji-verify-sdk";
```

#### 1. Cross-device flow (QR code scan from another device)
```javascript
import { OpenID4VPVerification } from "@injistack/react-inji-verify-sdk";
export default function VerifyCrossDevice() {
    return (
        <OpenID4VPVerification
            triggerElement={<button>Show QR for Wallet Scan</button>}
            verifyServiceUrl="https://your-backend.com/v1/verify"
            clientId="did:example:123456789" // DID example
            dcqlQuery={{
                credentials: [{
                    id: "id_card",
                    format: "ldp_vc",
                    meta: { type_values: [["DriverLicenseCredential"]] },
                    claims: [{ path: ["name"] }]
                }]
            }}
            isSameDeviceFlowEnabled={false} // QR code flow
            onVPProcessed={(result) => {
                console.log("VP processed:", result);
            }}
            onQrCodeExpired={() => {
                console.log("QR code expired - ask user to retry");
            }}
            onError={(error) => {
                console.error("Verification error:", error);
            }}
        />
    );
}
```
```mermaid
sequenceDiagram
    autonumber
    participant UserBrowser as User Browser
    participant VerifierBackend as Verifier Backend
    participant MobileWallet as Wallet (Mobile)

    UserBrowser->>VerifierBackend: POST /v2/vp-session-request
    VerifierBackend-->>UserBrowser: Set HttpOnly Cookie (transaction_id) + authorization request
    UserBrowser->>UserBrowser: SDK generates QR code from authorization request
    UserBrowser->>MobileWallet: User scans QR code
    MobileWallet->>VerifierBackend: POST /v2/vp-submission/direct-post (vp_token)
    loop Long Polling
        UserBrowser->>VerifierBackend: GET /vp-request/{requestId}/status
        VerifierBackend-->>UserBrowser: ACTIVE
    end
    VerifierBackend-->>UserBrowser: VP_SUBMITTED
    UserBrowser->>VerifierBackend: POST /vp-session-results (Cookie auto-sent)
    VerifierBackend-->>UserBrowser: Verification result
```

#### 2. Same Device Flow with Mobile Wallet
Used when a native mobile wallet app is triggered via deep link.

```javascript
import { OpenID4VPVerification } from "@injistack/react-inji-verify-sdk";
export default function VerifySameDevice() {
    return (
        <OpenID4VPVerification
            triggerElement={<button>Verify with Wallet</button>}
            verifyServiceUrl="https://your-backend.com/v1/verify"
            clientId="client-12345" // non-DID example
            dcqlQuery={{
                credentials: [{
                    id: "id_card",
                    format: "ldp_vc",
                    meta: { type_values: [["DriverLicenseCredential"]] }
                }]
            }}
            isSameDeviceFlowEnabled={true} //default value
            // No webWalletBaseUrl → triggers mobile wallet via deep link
            onVPProcessed={(result) => {
                console.log("VP processed:", result);
            }}
            onError={(error) => {
                console.error("Verification error:", error);
            }}
        />
    );
}
```

```mermaid
sequenceDiagram
    autonumber
    participant UserBrowser as User Browser
    participant VerifierBackend as Verifier Backend
    participant MobileWallet as Mobile Wallet App

    UserBrowser->>VerifierBackend: POST /v2/vp-session-request
    VerifierBackend-->>UserBrowser: Set HttpOnly Cookie (transaction_id) + authorization request
    UserBrowser->>MobileWallet: Open via deep link
    MobileWallet->>VerifierBackend: POST /v2/vp-submission/direct-post (vp_token)
    Note right of MobileWallet: User switches back to browser
    loop Long Polling
        UserBrowser->>VerifierBackend: GET /vp-request/{requestId}/status
        VerifierBackend-->>UserBrowser: ACTIVE
    end
    VerifierBackend-->>UserBrowser: VP_SUBMITTED
    UserBrowser->>VerifierBackend: POST /vp-session-results (Cookie auto-sent)
    VerifierBackend-->>UserBrowser: Verification result
```

#### 3. Same Device Flow with Web Wallet 
Used when verification happens in a web-based wallet on the same device.

```javascript
import { OpenID4VPVerification } from "@injistack/react-inji-verify-sdk";
export default function VerifySameDevice() {
    return (
        <OpenID4VPVerification
            triggerElement={<button>Verify with Wallet</button>}
            verifyServiceUrl="https://your-backend.com/v1/verify"
            clientId="did:example:123456789" // DID example
            dcqlQuery={{
                credentials: [{
                    id: "id_card",
                    format: "ldp_vc",
                    meta: { type_values: [["DriverLicenseCredential"]] }
                }]
            }}
            isSameDeviceFlowEnabled={true} //default value
            webWalletBaseUrl="https://wallet.example.com" // required to support web-wallets 
            onVPProcessed={(result) => {
                console.log("VP processed:", result);
            }}
            onError={(error) => {
                console.error("Verification error:", error);
            }}
        />
    );
}
```

```mermaid
sequenceDiagram
    autonumber
    participant UserBrowser as User Browser
    participant VerifierBackend as Verifier Backend
    participant WebWallet as Web Wallet

    UserBrowser->>VerifierBackend: POST /v2/vp-session-request (responseCodeValidationRequired=true)
    VerifierBackend-->>UserBrowser: Set HttpOnly Cookie (transaction_id) + authorization request
    UserBrowser->>WebWallet: Open Web Wallet
    WebWallet->>VerifierBackend: POST /v2/vp-submission/direct-post (vp_token)
    VerifierBackend-->>WebWallet: response_code
    WebWallet-->>UserBrowser: Redirect with response_code
    UserBrowser->>VerifierBackend: POST /vp-session-results?response_code=... (Cookie auto-sent)
    VerifierBackend-->>UserBrowser: Verification result
```

> **NOTE**
>
> When `webWalletBaseUrl` is configured, the SDK redirects to that web wallet.
> In the absence of `webWalletBaseUrl`, the SDK falls back to a deep link to launch a native wallet if one is installed (mobile), unless DC API is enabled and supported (see below).
>
> `responseMode="dc_api"` and `webWalletBaseUrl` are **mutually exclusive** — setting both throws an error.

#### 4. Digital Credentials API (DC API)

Used when verification runs in a browser that supports the W3C Digital Credentials API. The SDK calls `navigator.credentials.get` and submits the wallet response to the verifier backend (`response_mode=dc_api`). When `isSameDeviceFlowEnabled={true}`, the browser mediates wallet selection through the Digital Credentials API and may display its own QR for cross-device presentation on supported desktop browsers. When `isSameDeviceFlowEnabled={false}`, the SDK uses its OpenID4VP QR with `direct_post`.

**Requirements:**
- `isSameDeviceFlowEnabled={true}` (default) — required for the SDK to enter the DC API path
- `responseMode="dc_api"`
- Do **not** set `webWalletBaseUrl`
- `clientId` must use a signed-request scheme: `decentralized_identifier:…` or `x509_san_dns:…`
- Browser must support Digital Credentials API with protocol `openid4vp-v1-signed` (Chrome 144.0.7559.59+ on Linux/Windows, or 144.0.7559.60+ on macOS; see CVE-2026-0904)

If DC API is requested but unsupported at runtime (browser or `clientId`), the SDK falls back to the deep-link / native-wallet path with `response_mode=direct_post` (or `direct_post.jwt` when `dcApiFallbackResponseMode="direct_post.jwt"`). On mobile, this can launch a native wallet without `webWalletBaseUrl` and without surfacing an error. On desktop, use another `responseMode` and configure `webWalletBaseUrl` to use the web-wallet / deep-link flow (otherwise the SDK reports `MISSING_WEB_WALLET_BASE_URL`). `responseMode="dc_api"` and `webWalletBaseUrl` cannot be used together.

```javascript
import { OpenID4VPVerification } from "@injistack/react-inji-verify-sdk";
export default function VerifyWithDcApi() {
    return (
        <OpenID4VPVerification
            triggerElement={<button>Verify with Digital Credentials API</button>}
            verifyServiceUrl="https://your-backend.com/v1/verify"
            // Signed-request client_id is required for DC API
            clientId="decentralized_identifier:did:web:verify.example.com"
            dcqlQuery={{
                credentials: [{
                    id: "id_card",
                    format: "ldp_vc",
                    meta: { type_values: [["DriverLicenseCredential"]] }
                }]
            }}
            isSameDeviceFlowEnabled={true}
            responseMode="dc_api"
            // Optional: timeout for JWT fetch + navigator.credentials.get (default 300000 ms)
            // dcApiTimeoutMs={300000}
            onVPProcessed={(result) => {
                console.log("VP processed:", result);
            }}
            onQrCodeExpired={() => {
                console.log("Authorization request expired");
            }}
            onError={(error) => {
                console.error("Verification error:", error);
            }}
        />
    );
}
```

```mermaid
sequenceDiagram
    autonumber
    participant User
    participant SDK as Verify UI (SDK)
    participant Service as verify-service
    participant DcApi as Browser DC API layer
    participant Wallet as Wallet (same device)

    SDK->>Service: POST /v2/vp-session-request<br/>(response_mode=dc_api, expected_origins)
    Service-->>SDK: requestId, requestUri, responseUri<br/>(+ Set-Cookie: transaction_id)
    SDK->>Service: GET {requestUri}
    Service-->>SDK: signed JWT (openid4vp-v1-signed)

    Note over SDK,DcApi: Requires user gesture (button click)
    SDK->>DcApi: navigator.credentials.get({ digital: {...} })
    DcApi->>Wallet: Deliver request + verified Origin
    Wallet->>User: Show credential chooser
    User->>Wallet: Select credential(s), approve
    Wallet-->>DcApi: DigitalCredential { vp_token } (or error)
    DcApi-->>SDK: Resolve promise with DigitalCredential

    alt Wallet returned vp_token
        SDK->>Service: POST {responseUri}<br/>{ requestId, vp_token }
        Note over Service: Validate structure, DCQL match,<br/>nonce, aud == origin:&lt;origin&gt;
        alt Validation passes
            Service-->>SDK: 200 OK
            SDK->>Service: POST /vp-session-results (Cookie auto-sent)
            Service-->>SDK: Verification result
            SDK->>User: Show result screen
        else Validation fails
            Service-->>SDK: 400 Bad Request
            SDK->>User: Show error in Verify UI<br/>(not sent back to Wallet)
        end
    else Wallet returned error
        SDK->>Service: POST {responseUri}<br/>{ requestId, error }
        SDK->>User: Show wallet-reported error
    end
```

> **NOTE**
>
> With `responseMode="dc_api"`, the browser mediates **same-device** wallet selection through the Digital Credentials API (`processDcAPIFlow()` runs only when `isSameDeviceFlowEnabled` is true).
>
> Cross-device presentation uses the SDK OpenID4VP QR (`isSameDeviceFlowEnabled={false}`). With `responseMode="dc_api"` that QR uses `response_mode=direct_post`, or the mode set by `dcApiFallbackResponseMode`. That is a separate flow from DC API.
>
> Audience checks for DC API use `origin:…` (from the verifier page origin) instead of `clientId`.

#### 5. Server-to-server callback (onVPReceived)
```javascript
import { OpenID4VPVerification } from "@injistack/react-inji-verify-sdk";

export default function VerifyServerToServer() {
    return (
        <OpenID4VPVerification
            triggerElement={<button>Start Verification</button>}
            verifyServiceUrl="https://your-backend.com/v1/verify"
            clientId="did:example:123456789" // DID example
            dcqlQuery={{
                credentials: [{
                    id: "id_card",
                    format: "ldp_vc",
                    meta: { type_values: [["DriverLicenseCredential"]] }
                }]
            }}
            isSameDeviceFlowEnabled={false}
            onVPReceived={(transactionId) => {
                //using the transactionId one can securely fetch the result from service
                console.log("VP received transactionId:", transactionId);
            }}
            onQrCodeExpired={() => {
                console.log("QR code expired");
            }}
            onError={(error) => {
                console.error("Verification error:", error);
            }}
        />
    );
}
```

### Verification Response

Once VP Verification is complete, the response depends on the `summariseResults` attribute (default = true)

If `summariseResults = true`, the response will be an array with one element per credential. Each element's `verificationResponse` contains the full `vcResults` list and the overall `vpResultStatus`:

```javascript
[
  {
    "vc": { /* credential-1 data */ },
    "verificationResponse": {
      "vcResults": [
        { "vc": { /* credential-1 data */ }, "vcStatus": "SUCCESS" }, // or "INVALID", "EXPIRED", "REVOKED"
        { "vc": { /* credential-2 data */ }, "vcStatus": "SUCCESS" }
      ],
      "vpResultStatus": "SUCCESS" // or "INVALID" — overall verification status
    }
  },
  {
    "vc": { /* credential-2 data */ },
    "verificationResponse": {
      "vcResults": [
        { "vc": { /* credential-1 data */ }, "vcStatus": "SUCCESS" },
        { "vc": { /* credential-2 data */ }, "vcStatus": "SUCCESS" }
      ],
      "vpResultStatus": "SUCCESS"
    }
  }
]
```

If `summariseResults = false`, the response will be:

```javascript
{
    "transactionId": "txn_11",
    "allChecksSuccessful": true,
    "credentialResults": [
        {
            "verifiableCredential": "{...}",
            "allChecksSuccessful": true,
            "holderProofCheck": { "valid": true, "error": null },
            "schemaAndSignatureCheck": { "valid": true, "error": null },
            "expiryCheck": { "valid": true },
            "statusCheck": [
                { "purpose": "revocation", "valid": true, "error": null }
            ],
            "claims": {...}
        }
    ]
}
```

#### Response Fields Summary

| Property                  | Type    | Description                                               |
|---------------------------|---------|-----------------------------------------------------------|
| `allChecksSuccessful`          | boolean | Final aggregated validation flag                                    |
| `verifiableCredential`         | string  | The VC that has been verified                                       |
| `holderProofCheck`             | object  | Holder binding result. `null` when `require_cryptographic_holder_binding=false` |
| `holderProofCheck.valid`       | boolean | If false, presenter does not own the credential                     |
| `holderProofCheck.error`       | object  | Non-null if the check could not be performed                        |
| `schemaAndSignatureCheck`      | object  | Schema and signature validation result                              |
| `schemaAndSignatureCheck.valid`| boolean | If false, credential signature or schema is invalid                 |
| `schemaAndSignatureCheck.error`| object  | Non-null if the check could not be performed                        |
| `expiryCheck`                  | object  | Expiry validation result                                            |
| `expiryCheck.valid`            | boolean | If false, the credential is EXPIRED                                 |
| `statusCheck`                  | array   | Contains revocation and other status validations                    |
| `statusCheck[].purpose`        | string  | Identifies purpose (e.g., "revocation")                             |
| `statusCheck[].valid`          | boolean | If false for revocation and `error` is null → credential is revoked |
| `statusCheck[].error`          | object  | Non-null if the status check could not be performed (e.g. status list unreachable) |
| `claims`                       | object  | Includes all claims from credentialSubject                          |

### DCQL Query:

The `dcqlQuery` prop describes which credentials to request from the wallet, following the [DCQL (Digital Credentials Query Language)](https://openid.net/specs/openid-4-verifiable-presentations-1_0.html) format.

> **Unsupported:** `trusted_authorities` is not currently supported. DCQL queries containing `trusted_authorities` will be rejected with `UNKNOWN_FIELD`.

**Minimal example — request a single ldp_vc:**

```javascript
dcqlQuery={{
  credentials: [{
    id: "id_card",
    format: "ldp_vc",
    meta: { type_values: [["DriverLicenseCredential"]] }
  }]
}}
```

**Request specific claims:**

```javascript
dcqlQuery={{
  credentials: [{
    id: "id_card",
    format: "dc+sd-jwt",
    meta: { vct_values: ["DriverLicenseCredential"] },
    claims: [
      { path: ["given_name"] },
      { path: ["birth_date"] }
    ]
  }]
}}
```

**Request an ISO mdoc / mDL (`mso_mdoc`):**

```javascript
<OpenID4VPVerification
  clientId="x509_san_dns:verify.example.com"   // or decentralized_identifier:…
  responseMode="direct_post.jwt"                // required for mso_mdoc
  dcqlQuery={{
    credentials: [{
      id: "mdl",
      format: "mso_mdoc",
      meta: { doctype_value: "org.iso.18013.5.1.mDL" },
      claims: [
        { path: ["org.iso.18013.5.1", "family_name"] },
        { path: ["org.iso.18013.5.1", "age_over_18"], values: [true] }
      ]
    }]
  }}
  // ...other props
/>
```

For `mso_mdoc`:
- `meta.doctype_value` is required, and `vct_values` / `type_values` are not allowed.
- Each claim `path` is exactly `[namespace, element]`.
- `responseMode` must be `direct_post.jwt`, with a signed `clientId` (`x509_san_dns` or `decentralized_identifier`). `direct_post` and `dc_api` are rejected.
- `require_cryptographic_holder_binding: false` is rejected: an mdoc presentation always carries the holder proof.
- The verifier service sets `intent_to_retain: true` on every mdoc claim.

**Request multiple credential types (OR logic via credential_sets):**

```javascript
dcqlQuery={{
  credentials: [
    { id: "mdl", format: "dc+sd-jwt", meta: { vct_values: ["DriverLicense"] } },
    { id: "pid", format: "ldp_vc",    meta: { type_values: [["PersonalID"]] } }
  ],
  credential_sets: [
    { options: [["mdl"], ["pid"]] }  // wallet can satisfy with either
  ]
}}
```

**`require_cryptographic_holder_binding` — holder binding control:**

Each credential entry in `dcqlQuery` supports a `require_cryptographic_holder_binding` flag (default `true`) that controls whether the wallet must prove it cryptographically owns the credential:

| Value | Behavior | `holderProofCheck` in result |
|---|---|---|
| `true` (default) | Wallet must wrap the VC in a signed VP. The verifier checks that the presenter owns the credential. | Populated — `valid: true` if holder proof passes |
| `false` | Wallet may submit the VC without a VP wrapper (bare VC). No holder binding check is performed. | `null` |

Format-specific behavior:
- **`ldp_vc`**: when `true`, wallet submits a JSON-LD VP with a `proof` field; when `false`, bare VC is accepted.
- **`dc+sd-jwt` / `vc+sd-jwt`**: when `true`, a KB-JWT (Key Binding JWT) is required, containing `aud`, `nonce`, `iat`, and `sd_hash`; when `false`, KB-JWT is skipped.

```javascript
dcqlQuery={{
  credentials: [{
    id: "id_card",
    format: "ldp_vc",
    meta: { type_values: [["DriverLicenseCredential"]] },
    require_cryptographic_holder_binding: false  // accept bare VC, skip holder check
  }]
}}
```

## 🎛️ Component Options Reference

### Common Props (Both Components)

| Property                     | Type          | Required | Description                                 |
|------------------------------|---------------| ----- |---------------------------------------------|
| `verifyServiceUrl`           | string        | ✅     | Backend verification URL                    |
| `onError`                    | function      | ✅     | Callback invoked when an error occurs       |
| `triggerElement`             | React element | ❌     | Custom button/element to start verification |
| `transactionId`              | string        | ❌     | Optional client-side tracking ID            |
| `clientId`                   | string        | ✅     | Client identifier  (DID or Non-DID)         |
| `summariseResults`           | boolean       | ❌     | Decides format of SDK Response              |

### QRCodeVerification Specific

| Property                  | Type     | Default | Description                                |
|---------------------------|----------|---------|--------------------------------------------|
| `onVCProcessed`           | function | -       | Get full results immediately               |
| `onVCReceived`            | function | -       | Get transaction ID only                    |
| `isEnableUpload`          | boolean  | true    | Allow file uploads                         |
| `isEnableScan`            | boolean  | true    | Allow camera scanning                      |
| `isEnableZoom`            | boolean  | true    | Allow camera zoom (for mobile and tablets) |
| `uploadButtonStyle`       | string   | -       | Custom upload button styling               |
| `isVPSubmissionSupported` | boolean  | false   | Toggle VP submission support               |
| `vcVerificationV2Request` | object   | -       | contains request body for VC Verification  |

### OpenID4VPVerification Specific

| Property                  | Type     | Default        | Description                               |
|---------------------------| -------- |----------------|-------------------------------------------|
| `dcqlQuery`               | object   | -              | DCQL query describing requested credentials (required) |
| `protocol`                | string   | "openid4vp://" | Protocol for QR codes / deep links (optional) |
| `onVPProcessed`           | function | -              | Get full results immediately              |
| `onVPReceived`            | function | -              | Get transaction ID only                   |
| `onQrCodeExpired`         | function | -              | Handle QR code / authorization request expiration |
| `isSameDeviceFlowEnabled` | boolean  | true           | Enable same-device flow (optional)        |
| `responseMode`            | `"direct_post"` \| `"direct_post.jwt"` \| `"dc_api"` | `"direct_post"` | OpenID4VP `response_mode`; decides the flow. `direct_post`: plain wallet response. `direct_post.jwt`: the wallet encrypts its response (OpenID4VP 1.0 Section 8.3); requires a signed-request `clientId` (`decentralized_identifier:` or `x509_san_dns:`), otherwise `onError` is called with `DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID` and no request is created. `dc_api`: same-device W3C Digital Credentials API when the browser and `clientId` support it; otherwise, and always for the cross-device QR, falls back to `direct_post`. The same-device fallback has no error on mobile, but on desktop without `webWalletBaseUrl` it reports `MISSING_WEB_WALLET_BASE_URL`. `dc_api` is mutually exclusive with `webWalletBaseUrl`. The QR / deep-link content does not change |
| `dcApiFallbackResponseMode` | `"direct_post"` \| `"direct_post.jwt"` | `"direct_post"` | Response mode used instead of `dc_api` when `responseMode="dc_api"` can't use the DC API (cross-device QR, or a browser / `clientId` without DC API support). Set `direct_post.jwt` to keep the wallet response encrypted on that path; it requires a signed-request `clientId`, otherwise `onError` is called with `DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID`. Ignored unless `responseMode` is `dc_api` |
| `dcApiTimeoutMs`          | number   | 300000         | Timeout (ms) for DC API JWT fetch and `navigator.credentials.get` |
| `webWalletBaseUrl`        | string   | -              | Base URL of a web wallet. Mutually exclusive with `responseMode="dc_api"` |
| `qrCodeStyles`            | object   | -              | Customize QR code appearance              |
| `vpVerificationRequest`   | object   | -              | contains request body for VP Verification |

## ⚠️ Important Limitations

- **React Only:** Won't work with Angular, Vue, or React Native
- **Backend Required:** You must have a verification service running
- **DCQL only:** `presentationDefinition` / `presentationDefinitionId` are not supported
- **DC API (`responseMode="dc_api"`):** Requires a signed-request `clientId` and a capable browser; cannot be combined with `webWalletBaseUrl`. Mediates same-device wallet selection via the Digital Credentials API. Cross-device presentation uses the SDK OpenID4VP QR path (`isSameDeviceFlowEnabled={false}`) with `direct_post`, or `dcApiFallbackResponseMode` when set
- **Encrypted response (`responseMode="direct_post.jwt"`):** Requires a signed-request `clientId`, and the verifier backend must have response encryption configured (the wrapping-key secret; see `deploy/inji-verify-service/README.md`)
- **Breaking change in `1.0.0-dev.14`:** the `enableDcApi` prop was removed. `responseMode` is the only flow input: replace `enableDcApi={true}` with `responseMode="dc_api"`, and drop `enableDcApi={false}`. The fallback to `direct_post` when the browser has no DC API support is unchanged