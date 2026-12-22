# VC Format: ISO mdoc / mDL (`mso_mdoc`)

Inji Verify supports ISO/IEC 18013-5 mobile documents (mdocs), including the mobile driving licence (mDL), on the **scan and upload** path and over **OpenID4VP 1.0** (cross-device and same-device, with an encrypted `direct_post.jwt` response).

| Format identifier | Specification | Status |
|---|---|---|
| `mso_mdoc` | [ISO/IEC 18013-5](https://www.iso.org/standard/69084.html) | Supported for scan, upload, and `POST /v2/vc-verification` |
| `mso_mdoc` | [OpenID4VP 1.0 Appendix B.2](https://openid.net/specs/openid-4-verifiable-presentations-1_0.html#appendix-B.2) | Supported over OpenID4VP with `response_mode` `direct_post.jwt` and an `x509_san_dns` or `decentralized_identifier` client. See [OpenID4VP Presentation](#openid4vp-presentation) |

> **Out of scope:** mdoc over the Digital Credentials API (`dc_api` / `dc_api.jwt`), proximity (in-person) presentation, and the ISO 18013-7 `presentation_definition` request scheme.

---

## Index

1. [What is an mdoc?](#what-is-an-mdoc)
2. [Detection](#detection)
3. [Issuer Signature and Expiry](#issuer-signature-and-expiry)
4. [VC Verification API](#vc-verification-api)
5. [Integration with Scan and Upload](#integration-with-scan-and-upload)
6. [UI Decoding](#ui-decoding)
7. [OpenID4VP Presentation](#openid4vp-presentation)
8. [Limitations](#limitations)

---

## What is an mdoc?

An mdoc is a CBOR credential. Claims are grouped into named namespaces, and integrity is split across:

- a COSE_Sign1 `issuerAuth` over the Mobile Security Object (MSO)
- a digest in that MSO for every disclosed data element

For an mDL, `docType` is typically `org.iso.18013.5.1.mDL` and the standard namespace is `org.iso.18013.5.1`.

Inji Verify accepts the credential as a **base64url-encoded CBOR** string. That string may encode a bare document (`issuerSigned` / `issuerAuth` + `nameSpaces`) or a presentation with a `documents` array. For a `documents` array, only `documents[0]` is verified and used for claims; all subsequent documents are ignored, matching the verification library's behavior.

---

## Detection

`POST /v2/vc-verification` auto-detects format from the credential content. An mdoc is recognised **before** CWT and JSON-LD:

1. the string is not empty, not JSON (`{` / `[`), and contains no `.` (so it is not an SD-JWT)
2. base64url decoding succeeds
3. the first CBOR item is a map that contains `documents`, `issuerSigned`, or both `issuerAuth` and `nameSpaces`

An mdoc whose decoded size is larger than `inji.verify.mso-mdoc.max-size` (bytes, default `1048576`; env `INJI_VERIFY_MSO_MDOC_MAX_SIZE`) is still detected as an mdoc, then refused with `Credential exceeds the maximum supported size`. The size is the decoded byte length, not the number of base64url characters.

### Configuration

| Property | Env variable | Default | Meaning |
|---|---|---|---|
| `inji.verify.mso-mdoc.strict-profile` | `INJI_VERIFY_MSO_MDOC_STRICT_PROFILE` | `false` | Passed to vc-verifier as `mdocStrictProfile`. `false` relaxes only two mDL checks: the Document Signer certificate KeyUsage/EKU (ISO 18013-5 Table B.3) and the mDL element types (ISO Table 5). Every other mDL check always runs. Keep `false`, written out in every environment, until Inji Certify issues conformant mDLs ([inji-certify#1132](https://github.com/inji/inji-certify/issues/1132), [#1147](https://github.com/inji/inji-certify/issues/1147)); then set `true`. |
| `inji.verify.mso-mdoc.max-size` | `INJI_VERIFY_MSO_MDOC_MAX_SIZE` | `1048576` | Maximum decoded mdoc size in bytes; must be greater than zero, otherwise the service fails to start |
| `inji.verify.mso-mdoc.claims-with-meta-data` | `INJI_VERIFY_MSO_MDOC_CLAIMS_WITH_META_DATA` | empty | Comma-separated `<namespace>.<element>` entries removed from `claims`; each entry removes that element from that namespace only. Namespaces and element identifiers may contain dots, so every split of an entry is tried against the namespaces in the credential. If more than one split matches (for example namespaces `org.iso` and `org.iso.18013.5.1` with elements `18013.5.1.age` and `age`), every matching element is removed. |

---

## Issuer Signature and Expiry

| Check | Source | Notes |
|---|---|---|
| Signature | COSE_Sign1 `issuerAuth` inside `issuerSigned` | ES256 (COSE `alg` -7, P-256), as given by the `issuerAuth` COSE `alg` header. ES256 is the only algorithm tested against real mDLs. The certificate chain is not validated; a valid signature from an untrusted or self-signed certificate can still show as verified. |
| Data-element integrity | MSO digests | Performed by the verification library. A changed element returns `ERR_LIKELY_TAMPERED` in `schemaAndSignatureCheck` |
| mDL data elements | `org.iso.18013.5.1` namespace | Checked by the verification library before the signature: mandatory elements (when the whole namespace is disclosed), `driving_privileges`, Latin-1 text, age claims, `issue_date` not after `validFrom`, and element types (strict profile only). A failure returns `ERR_INVALID_MDL_ELEMENT` (or `ERR_INVALID_ISSUE_DATE`) |
| MSO validity | `validFrom` and `validUntil` | Checked by the verification library ([inji/vc-verifier#300](https://github.com/inji/vc-verifier/issues/300)). A future `validFrom` fails `schemaAndSignatureCheck`. An expired `validUntil` that otherwise verifies gives `schemaAndSignatureCheck.valid: true` and `expiryCheck.valid: false`. |
| Revocation | — | Not supported; `statusCheck` is empty |
| Holder / device binding | — | Not applicable on scan and upload. Checked over OpenID4VP, see [Holder proof](#holder-proof) |

---

## VC Verification API

```http
POST /v2/vc-verification
Content-Type: application/json

{
  "verifiableCredential": "<base64url CBOR mdoc>",
  "skipStatusChecks": false,
  "statusCheckFilters": ["revocation"],
  "includeClaims": true
}
```

Example success response:

```json
{
  "allChecksSuccessful": true,
  "schemaAndSignatureCheck": { "valid": true, "error": null },
  "expiryCheck": { "valid": true },
  "statusCheck": [],
  "claims": {
    "org.iso.18013.5.1": {
      "family_name": "Cooper",
      "given_name": "Gorge",
      "birth_date": "1985-04-29",
      "document_number": "DL2154189532"
    }
  }
}
```

When `includeClaims` is `true`, `claims` contains:

- issuer-signed data elements grouped by namespace and keyed by `elementIdentifier`
- dates as text: `tdate` (tag 0) exactly as sent, keeping its offset (for example `2024-05-03T23:30:00-05:00`; it is not converted to UTC, which could change the date); epoch dates (tag 1) as ISO-8601 UTC instants (for example `2024-05-03T08:00:00Z`); `full-date` (tag 1004) unchanged (for example `1985-04-29`)
- CBOR `null` and `undefined` as `null`
- binary values, including `portrait`, as standard Base64
- decimal fractions (tag 4) as numbers

A namespace that is not an item array, an item without a text `elementIdentifier` or without `elementValue`, a repeated `elementIdentifier` within one namespace, or two namespace keys with the same name (for example `1` and `"1"`) is rejected as an invalid credential.

The service returns namespace data elements only; it does not read or return `docType` from the document or signed MSO. Each namespace has a nested claim object, so elements with the same identifier remain separate without renaming.
Claims are extracted by decoding the submitted credential string again (`Utils.extractClaims`), separately from the `vc-verifier` verification call.

A credential that cannot be decoded is rejected with HTTP 400 and Spring Boot's default error body, as for the other formats: a corrupt mdoc, an mdoc with an empty `documents` array, or an mdoc larger than `inji.verify.mso-mdoc.max-size`.

Fixed test samples (valid, shapes B and C, tampered, bad signature, empty `documents`, corrupt CBOR, expired, not yet valid) are in [`verify-core/src/test/resources/mdl-samples`](../../verify-core/src/test/resources/mdl-samples/README.md), with their `validUntil` dates. The Postman collection also has an Inji Certify-issued mDL for interop (valid until 2028-10-14); it fails today, see [Limitations](#limitations).

---

## Integration with Scan and Upload

1. The user scans or uploads a QR that embeds the base64url mdoc.
2. The SDK posts the credential string to `POST /v2/vc-verification`.
3. The backend verifies it as `mso_mdoc` and returns the check outcomes.
4. The UI requests the verification response with `includeClaims: true`. The result screen does not read its `claims` field.
5. The result screen shows a translated **Mobile Document** title in the result header and namespace-grouped claims decoded locally from the credential. The `inji.verify.mso-mdoc.claims-with-meta-data` setting does not remove entries from this display.

See [VC_Verification.md](./VC_Verification.md) for the shared scan and upload flow.

---

## UI Decoding

The UI decodes the credential into a namespace-grouped claim map matching the backend (for example `{ "org.iso.18013.5.1": { "family_name": "..." } }`). It does not read `docType` from the credential; the result screen shows **Mobile Document** as the displayed `docType`. Shape preference matches the library: `documents`, then `issuerSigned`, then `issuerAuth` + `nameSpaces`. When `documents` is present, only the first document is used; later documents are ignored. The result card and expanded view reuse the existing details grid, displaying element identifiers qualified by their namespace. Dates read the same as the backend: a `tdate` (tag 0) is shown exactly as sent, and an epoch date (tag 1) as an ISO-8601 UTC instant (to millisecond precision). JPEG and PNG `portrait` / `signature_usual_mark` values are shown as images; other image encodings (such as JPEG 2000) are shown as `image (N bytes)`.

---

## OpenID4VP Presentation

A relying party can ask a wallet for an mdoc with the same DCQL query, validation pipeline and result structure as `ldp_vc` and SD-JWT. Three things differ: the shape of the query, the encrypted response, and the two proofs checked per document.

### Request

```json
POST /v2/vp-session-request
{
  "clientId": "x509_san_dns:verify.example.com",
  "responseMode": "direct_post.jwt",
  "dcqlQuery": {
    "credentials": [{
      "id": "mdl",
      "format": "mso_mdoc",
      "meta": { "doctype_value": "org.iso.18013.5.1.mDL" },
      "claims": [
        { "path": ["org.iso.18013.5.1", "family_name"] },
        { "path": ["org.iso.18013.5.1", "age_over_18"], "values": [true] }
      ]
    }]
  }
}
```

| Rule | Refusal (`errorCode` / message) |
|---|---|
| `meta.doctype_value` is required and non-blank | `dcql_query_meta_doctype_required` |
| `meta.vct_values` / `meta.type_values` are not allowed with `mso_mdoc`, and `doctype_value` is not allowed with any other format | `dcql_query_meta_not_matching_format` |
| Each `claims[].path` is exactly `[namespace, element identifier]`: two non-blank strings. No wildcard (`null`), no index, no addressing into a structured value | `dcql_query_claim_path_invalid`, message `Invalid claim path: <path>. ...` |
| `responseMode` must be `direct_post.jwt` (omitted, `direct_post` and `dc_api` are refused) | `invalid_request`, *This credential format requires an encrypted response...* |
| `clientId` must use the `x509_san_dns` or `decentralized_identifier` prefix (`redirect_uri` and pre-registered clients are refused) | `invalid_request`, *This credential format requires a cryptographically identified client...* |

The service sets `intent_to_retain: true` on every `mso_mdoc` claim; a value sent by the caller is ignored. It is removed from claims of other formats. It is a request-side signal only and is never used to accept or reject a response.

Because the client is signed, the request is always delivered by `request_uri` (a by-value request is never produced), so the QR stays small whatever the query size. The signed Request Object's `client_metadata.vp_formats_supported` advertises:

```json
"mso_mdoc": {
  "issuerauth_alg_values": [-7],
  "deviceauth_alg_values": [-7, -9, -35, -51, -36, -52, -8, -19]
}
```

`issuerauth_alg_values` lists what the credential verifier checks (ES256). `deviceauth_alg_values` lists the holder signatures checked: ES256/ESP256, ES384/ESP384, ES512/ESP512 and EdDSA/Ed25519. `deviceMac` is not supported.

An `mso_mdoc` query can be combined with `ldp_vc` and SD-JWT queries in one DCQL query; every credential is returned in the same result set.

### Response

The wallet returns, encrypted (`direct_post.jwt`), one base64url `DeviceResponse` per `vp_token` array entry:

```json
{ "mdl": ["<base64url CBOR DeviceResponse>"] }
```

Entries of an `mso_mdoc` query are routed by the format the query declared, to the mdoc path only: a `DeviceResponse` is never read as an SD-JWT or sent to the LDP `PresentationVerifier`.

At submission, before any signature is checked, each entry is checked against the query. A failure is refused to the wallet and recorded against the request, as for the other formats:

| Check | Refusal |
|---|---|
| Decodes as a `DeviceResponse` (CBOR map, within `inji.verify.mso-mdoc.max-size`) | `VP_TOKEN_CREDENTIAL_FORMAT_MISMATCH` (*Presentation could not be processed: ...*) |
| `status` is `0` | `VP_TOKEN_MDOC_STATUS_ERROR`, *Wallet reported status N.*, plus any `documentErrors` |
| `version` is `1.0` | `VP_TOKEN_MDOC_VERSION_UNSUPPORTED`, naming the version |
| At least one document | `VP_TOKEN_MDOC_NO_DOCUMENTS`, plus any `documentErrors` (for example `org.iso.18013.5.1.mDL=0`) |
| Documents counted across all entries of the query respect `multiple` | `VP_TOKEN_MULTIPLE_CREDENTIALS_NOT_ALLOWED` |
| Document `docType` equals `doctype_value`, and equals the `docType` inside the MSO | `VP_TOKEN_MDOC_DOCTYPE_MISMATCH`, naming the mismatch |
| Every requested `[namespace, element]` is present, or one `claim_sets` option is satisfied | `VP_TOKEN_CLAIM_NOT_FOUND` (naming the path and any error code the wallet reported for it in `errors`), or `VP_TOKEN_CLAIM_SETS_NOT_SATISFIED` |
| A value constrained by `values` matches, after the CBOR value is converted to JSON (RFC 8949 Section 6.1: a `full-date` or `tdate` compares as its text, a byte string as unpadded base64url) and compared type-exactly | `VP_TOKEN_CLAIM_VALUE_MISMATCH`, naming the path but not the value |
| No element was returned that the query did not request (a query without `claims` accepts no elements) | `VP_TOKEN_MDOC_UNREQUESTED_CLAIM`, naming the path |
| When holder binding is required: a `deviceSigned` with a `deviceSignature` | `VP_TOKEN_MDOC_MISSING_DEVICE_SIGNED`; `deviceMac` is refused as `VP_TOKEN_MDOC_DEVICE_AUTH_UNSUPPORTED` (*Device binding method not supported: deviceMac.*) |

Elements the holder declined to share are not a mismatch as long as the query (or one `claim_sets` option) is still satisfied. Refusals never include claim values.

### Holder proof

When `require_cryptographic_holder_binding` is `true` (the default), the holder proof is checked when the result is fetched:

1. The `SessionTranscript` is built from the values recorded when the request was created, never from the response: the full `client_id` (with its prefix), the `nonce`, the RFC 7638 SHA-256 thumbprint of the response-encryption public key sent in `client_metadata.jwks`, and the `response_uri` (OpenID4VP 1.0 Appendix B.2.6.1):

   ```
   SessionTranscript     = [ null, null, ["OpenID4VPHandover", sha-256(OpenID4VPHandoverInfoBytes)] ]
   OpenID4VPHandoverInfo = [ client_id, nonce, jwkThumbprint, response_uri ]
   ```

2. `deviceSignature` (a COSE_Sign1 with a detached payload) is verified over `DeviceAuthenticationBytes = #6.24(bstr .cbor ["DeviceAuthentication", SessionTranscript, docType, DeviceNameSpacesBytes])` with `deviceKey` from the MSO. `alg` must be in the protected header.
3. Every device-signed element must be covered by `keyAuthorizations` in the MSO (its namespace, or the element under `dataElements`). Without `keyAuthorizations`, no device-signed element is authorised.

The transcript depends on the delivery route. Only `direct_post.jwt` has one here; another response mode is refused by name (`MDOC_SESSION_TRANSCRIPT_UNSUPPORTED`) rather than given a transcript defined for a different route. Cross-device QR, same-device link, redirect and server-to-server (`/v2/vp-request`) requests all use `direct_post.jwt` and the same `response_uri`, so they share this transcript.

The outcome is reported in the existing `holderProofCheck` field:

| Situation | `holderProofCheck` |
|---|---|
| Signature verifies | `{ "valid": true }` |
| Response made for another request (other `nonce`, `client_id`, key or `response_uri`), or signature tampered | `valid: false`, `MDOC_DEVICE_SIGNATURE_INVALID`. The computed transcript is logged at DEBUG level only |
| Response-encryption public key no longer recorded | `valid: false`, `RESPONSE_ENCRYPTION_KEY_UNAVAILABLE` |
| Device-signed element outside `keyAuthorizations` | `valid: false`, `MDOC_DEVICE_KEY_NOT_AUTHORIZED`, naming the element |
| Unsupported algorithm, key type or curve | `valid: false`, `MDOC_DEVICE_SIGNATURE_ALG_UNSUPPORTED` or `MDOC_DEVICE_KEY_UNSUPPORTED`, naming it |
| `require_cryptographic_holder_binding: false` | field absent (`null`), never reported as passed. `deviceSigned` is then ignored |

### Result

The result endpoints (`/vp-session-results`, `/v2/vp-results/{transactionId}`) return **one entry in `credentialResults` per document**, whether the documents came in one `DeviceResponse` or in several entries:

- `schemaAndSignatureCheck`, `expiryCheck`, `statusCheck` come from the issuer proof, run per document through the same verifier as scan and upload.
- `claims` (with `includeClaims: true`) are the issuer-signed elements grouped by namespace and element identifier, as for scan and upload.
- `holderProofCheck` is as described above; `allChecksSuccessful` requires both proofs.
- `verifiableCredential` keeps the base64url CBOR form: the `vp_token` entry exactly as received when it holds one document, otherwise a `DeviceResponse` holding only that document (every signed structure inside it is kept byte for byte).

The legacy `GET /vp-result/{transactionId}` reports a document whose holder proof fails as `INVALID`.

---

## Limitations

| Topic | Behaviour |
|---|---|
| Signature algorithm | ES256 only (from the COSE `alg` header); other algorithms are not tested or supported |
| OpenID4VP | Supported with `direct_post.jwt` only. `dc_api` / `dc_api.jwt` (and their own transcript) are not supported |
| Device authentication | `deviceSignature` only; `deviceMac` is refused by name |
| Device-signed claims | Checked against `keyAuthorizations` and the query, but not included in `claims` |
| Issuer trust | Not enforced; certificate-chain validation is out of scope until IACA trust-anchor support ships. Even an mdoc signed by a self-signed certificate can show as verified. |
| Multi-document submissions | Scan and upload: only `documents[0]` is verified and used for displayed claims, matching the library. OpenID4VP: every document is verified and returned as its own result. |
| Inji Certify mDLs | Current Certify mDLs lack the ISO mandatory mDL elements ([inji-certify#1123](https://github.com/inji/inji-certify/issues/1123)), so they fail with `ERR_INVALID_MDL_ELEMENT` even with the strict profile off |
| Revocation | Not checked; `statusCheck` is `[]` |
| Device check | Not performed on scan and upload; performed over OpenID4VP |
| Oversized input | Documents larger than `inji.verify.mso-mdoc.max-size` decoded bytes (default 1 MiB) are rejected |
