// jest-dom adds custom jest matchers for asserting on DOM nodes.
// allows you to do things like:
// expect(element).toHaveTextContent(/react/i)
// learn more: https://github.com/testing-library/jest-dom
import "./polyfills/stringReplaceAll";
import "@testing-library/jest-dom";
import { TextDecoder, TextEncoder } from "util";

// React Router 7 uses encoding APIs that jsdom does not provide.
Object.assign(globalThis, { TextEncoder, TextDecoder });

/** Every test case runs with String.prototype.replaceAll (polyfill on older Node). */
beforeEach(() => {
    expect("jest-replace-all".replaceAll("-", " ")).toBe("jest replace all");
});

(globalThis as any)._env_ = {
    INTERNET_CONNECTIVITY_CHECK_ENDPOINT: "https://dns.google/",
    INTERNET_CONNECTIVITY_CHECK_TIMEOUT: "3000",
    DISPLAY_TIMEOUT: "5000",
    VERIFIABLE_CLAIMS_CONFIG_URL: "https://claims.api",
    OVP_QR_HEADER: "ovp-qr-header",
    DEFAULT_THEME: "orange",
    VERIFY_SERVICE_API_URL: "/verify",
    CLIENT_ID: "pre_registered:test",
    CLIENT_ID_DID: "decentralized_identifier:did:web:test.example.com",
    CLIENT_ID_X509: "x509_san_dns:test.example.com",
    ENABLE_DC_API: "false",
    ENABLE_DIRECT_POST_JWT: "false",
};


globalThis.fetch = jest.fn().mockImplementation(() =>
    Promise.resolve({
        ok: true,
        json: () => Promise.resolve({ verifiableClaims: [], VCRenderOrders: {} }),
    })
);

