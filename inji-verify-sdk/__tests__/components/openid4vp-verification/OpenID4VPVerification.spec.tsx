beforeEach(() => {
    global.fetch = jest.fn();
});
beforeEach(() => {
    jest.clearAllMocks();
});

import React from "react";
import "@testing-library/jest-dom";
import {
  render,
  screen,
  waitFor,
  fireEvent,
  act,
  cleanup
} from "@testing-library/react";
import OpenID4VPVerification from "../../../src/components/openid4vp-verification/OpenID4VPVerification";

jest.mock("qrcode.react", () => ({
  QRCodeSVG: ({ value }: { value: string }) => (
    <div data-testid="ovp-qr" data-qr={value} />
  ),
}));

const mockFetchError = (message = "Failed to fetch") => {
  global.fetch = jest.fn(() => Promise.reject(new Error(message))) as jest.Mock;
};

describe("OpenID4VPVerification UI Tests", () => {
  const verifyServiceUrl = "https://example.com/verify";
  const protocol = "testopenid4vp://";
  const dcqlQuery = {
    credentials: [{ id: "id-1", format: "dc+sd-jwt", meta: {}, claims: [] }],
  };
  const onVPReceived = jest.fn();
  const onVPProcessed = jest.fn();
  const onQrCodeExpired = jest.fn();
  const onError = jest.fn();
  const qrCodeStyles = {
    size: 150,
    level: "H",
    bgColor: "#f0f0f0",
    fgColor: "#333",
    margin: 5,
    borderRadius: 5,
  };
  const triggerElement = <button>Verify</button>;

  const authorizationDetails = () => {
    return {
      responseType: "vp_token",
      responseMode: "direct_post",
      clientId: "test-client",
      dcqlQuery,
      responseUri: "https://example.com/response",
      nonce: "nonce",
      iat: 1,
    };
  };

  beforeEach(() => {
    jest.clearAllMocks();
    cleanup();
    // Mock window.location for each test (jsdom may not have hash/search)
    Object.defineProperty(window, "location", {
      value: {
        origin: "https://client.example.com",
        search: "",
        hash: "",
        href: "https://client.example.com/",
        pathname: "/",
      },
      writable: true,
    });
  });

  afterEach(() => {
    cleanup();
  });

  // Helper function to render the component with common props
  const renderComponent = (
    props: Partial<React.ComponentProps<typeof OpenID4VPVerification>> = {}
  ) => {
    const {
      onVPReceived: received,
      onVPProcessed: processed,
      onQrCodeExpired: qrExpired = onQrCodeExpired,
      onError: errorCb = onError,
      clientId = "test-client",
      dcqlQuery: dq = dcqlQuery,
      ...rest
    } = props;

    const vpCallback =
      processed != null
        ? { onVPProcessed: processed }
        : { onVPReceived: received ?? onVPReceived };

    return render(
      <OpenID4VPVerification
        verifyServiceUrl={verifyServiceUrl}
        protocol={protocol}
        clientId={clientId}
        dcqlQuery={dq}
        onQrCodeExpired={qrExpired}
        onError={errorCb}
        {...rest}
        {...vpCallback}
      />
    );
  };

  it("should render the trigger element", () => {
    renderComponent({
      onVPReceived,
      onQrCodeExpired,
      onError,
      triggerElement,
    });
    expect(screen.getByRole("button", { name: "Verify" })).toBeInTheDocument();
  });

  it("should indicate QR code expiry after a timeout (mocking status)", async () => {
    const fetchMock = jest
      .fn()
      // First call: createRequest
      .mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: "mock-txn-id",
          requestId: "mock-req-id",
          authorizationDetails: authorizationDetails(),
        }),
      })
      // Second call: status polling
      .mockResolvedValueOnce({
        status: 200,
        json: async () => ({ status: "EXPIRED" }),
      });

    global.fetch = fetchMock;

    renderComponent({
      onVPReceived,
      onQrCodeExpired,
      onError,
      triggerElement,
      isSameDeviceFlowEnabled: false,
    });

    fireEvent.click(screen.getByRole("button", { name: "Verify" }));

    await waitFor(() => expect(onQrCodeExpired).toHaveBeenCalled(), {
      timeout: 10000,
    });
  }, 15000);

  it("should handle API error during request creation", async () => {
    const consoleErrorMock = jest
      .spyOn(console, "error")
      .mockImplementation(() => {});
    mockFetchError("Failed to create request");

    renderComponent({
      onVPReceived,
      onQrCodeExpired,
      onError,
      triggerElement,
      isSameDeviceFlowEnabled: false,
    });

    // Wait for the button to render
    await waitFor(() => screen.getByRole("button", { name: "Verify" }));

    fireEvent.click(screen.getByRole("button", { name: "Verify" }));

    await waitFor(() =>
      expect(onError).toHaveBeenCalledWith(
        new Error("Failed to create request")
      )
    );

    expect(screen.queryByRole("img")).toBeNull();
    consoleErrorMock.mockRestore();
  });

  it("should display the QR code after successful request", async () => {
    const mockTransactionId = "mock-txn-id";
    const mockRequestId = "mock-req-id";

    const fetchMock = jest
      .fn()
      .mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: mockTransactionId,
          requestId: mockRequestId,
          authorizationDetails: authorizationDetails(),
        }),
      })
      .mockResolvedValue({
        status: 200,
        json: async () => ({ status: "PENDING" }),
      });

    global.fetch = fetchMock;

    renderComponent({
      clientId: "test-client",
      isSameDeviceFlowEnabled: false,
      onVPReceived,
      onQrCodeExpired,
      onError,
      triggerElement,
    });

    fireEvent.click(screen.getByRole("button", { name: "Verify" }));

    await waitFor(() => {
      expect(screen.getByTestId("ovp-qr")).toBeInTheDocument();
    });
  });

  it("should handle onVPReceived after VP_SUBMITTED status", async () => {
    const mockTransactionId = "mock-txn-id";
    const mockRequestId = "mock-req-id";

    const fetchMock = jest
      .fn()
      .mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: mockTransactionId,
          requestId: mockRequestId,
          authorizationDetails: authorizationDetails(),
        }),
      })
      .mockResolvedValueOnce({
        status: 200,
        json: async () => ({ status: "VP_SUBMITTED" }),
      })
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        json: async () => ({ credentialResults: [], transactionId: mockTransactionId }),
      });

    global.fetch = fetchMock;

    const onVPReceived = jest.fn();
    const onQrCodeExpired = jest.fn();
    const onError = jest.fn();

    renderComponent({
      onVPReceived,
      onQrCodeExpired,
      onError,
      triggerElement: <button>Verify</button>,
      isSameDeviceFlowEnabled: false,
    });

    fireEvent.click(screen.getByRole("button", { name: "Verify" }));

    await waitFor(() => {
      expect(onVPReceived).toHaveBeenCalledWith(mockTransactionId); // Expect txnId
    });
  });

    it("should throw error if both onVPReceived and onVPProcessed are provided", async () => {
        const errorMessage =
            "Both onVPReceived and onVPProcessed cannot be provided simultaneously";
        const consoleErrorMock = jest
            .spyOn(console, "error")
            .mockImplementation(() => {});

        class ErrorBoundary extends React.Component<
            { children: React.ReactNode },
            { error: Error | null }
        > {
            constructor(props: any) {
                super(props);
                this.state = { error: null };
            }

            static getDerivedStateFromError(error: Error) {
                return { error };
            }

            render() {
                if (this.state.error) {
                    return (
                        <div data-testid="error-message">{this.state.error.message}</div>
                    );
                }
                return this.props.children;
            }
        }

        render(
            <ErrorBoundary>
                <OpenID4VPVerification
                    verifyServiceUrl="https://example.com/verify"
                    clientId="test-client"
                    protocol="testopenid4vp://"
                    dcqlQuery={dcqlQuery}
                    onVPReceived={jest.fn()}
                    onVPProcessed={jest.fn()}
                    onQrCodeExpired={jest.fn()}
                    onError={jest.fn()}
                    triggerElement={<button>Verify</button>}
                />
            </ErrorBoundary>
        );

        await waitFor(() => {
            expect(screen.getByTestId("error-message")).toHaveTextContent(
                errorMessage
            );
        });

        consoleErrorMock.mockRestore();
    });

    it("should handle VP result with dcqlQuery and summariseResults=true", async () => {
        const mockTransactionId = "mock-txn-id";
        const mockRequestId = "mock-req-id";

        const fetchMock = jest
            .fn()
            .mockResolvedValueOnce({
                ok: true,
                status: 201,
                json: async () => ({
                    transactionId: mockTransactionId,
                    requestId: mockRequestId,
                    authorizationDetails: authorizationDetails(),
                }),
            })
            .mockResolvedValueOnce({
                ok: true,
                status: 200,
                json: async () => ({ status: "VP_SUBMITTED" }),
            })
            .mockResolvedValueOnce({
                ok: true,
                status: 200,
                json: async () => ({
                    credentialResults: [
                        {
                            verifiableCredential: JSON.stringify({ id: "vc1" }),
                            allChecksSuccessful: true,
                        },
                        {
                            verifiableCredential: JSON.stringify({ id: "vc2" }),
                            allChecksSuccessful: false,
                            expiryCheck: { valid: false },
                        },
                    ],
                }),
            });

        global.fetch = fetchMock as jest.Mock;

        const onVPProcessed = jest.fn();

        render(
            <OpenID4VPVerification
                verifyServiceUrl="https://example.com/verify"
                clientId="test-client"
                protocol="testopenid4vp://"
                dcqlQuery={{ credentials: [{ id: "email_input", format: "dc+sd-jwt", meta: {}, claims: [] }] }}
                isSameDeviceFlowEnabled={false}
                onVPProcessed={onVPProcessed}
                onQrCodeExpired={jest.fn()}
                onError={jest.fn()}
                triggerElement={<button>Verify</button>}
                vpVerificationRequest={{}}
                summariseResults={true}
            />
        );

        fireEvent.click(screen.getByRole("button", { name: "Verify" }));

        await waitFor(() => {
            expect(onVPProcessed).toHaveBeenCalledTimes(1);
        });

        const result = onVPProcessed.mock.calls[0][0];

        expect(Array.isArray(result)).toBe(true);
        expect(result.length).toBeGreaterThan(0);

        const response = result[0].verificationResponse;

        expect(response).toMatchObject({
            vpResultStatus: "INVALID",
        });

        expect(response.vcResults).toEqual(
            expect.arrayContaining([
                expect.objectContaining({
                    vc: { id: "vc1" },
                    vcStatus: "SUCCESS",
                }),
                expect.objectContaining({
                    vc: { id: "vc2" },
                    vcStatus: "EXPIRED",
                }),
            ])
        );
    });

  it("should generate QR code using dcql_query", async () => {
    const mockTransactionId = "txn789";
    const mockRequestId = "req789";
    global.fetch = jest
      .fn()
      .mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: mockTransactionId,
          requestId: mockRequestId,
          authorizationDetails: authorizationDetails(),
        }),
      })
      .mockResolvedValueOnce({
        status: 200,
        json: async () => ({ status: "PENDING" }),
      }) as jest.Mock;
  
    render(
      <OpenID4VPVerification
        verifyServiceUrl="https://example.com"
        clientId="test-client"
        protocol="testopenid4vp://"
        dcqlQuery={dcqlQuery}
        isSameDeviceFlowEnabled={false}
        onVPProcessed={onVPProcessed}
        onQrCodeExpired={jest.fn()}
        onError={jest.fn()}
        triggerElement={<button>Verify</button>}
      />
    );
  
    fireEvent.click(screen.getByRole("button", { name: "Verify" }));
  
    await waitFor(() => {
      const qrHost = screen.getByTestId("ovp-qr");
      expect(qrHost).toBeInTheDocument();
      const qrValue = qrHost.getAttribute("data-qr");
      expect(qrValue).toBeTruthy();
      expect(qrValue as string).toContain("dcql_query=");
    });
  });

  it("should include the full client_metadata in the QR for the redirect_uri client_id flow", async () => {
    global.fetch = jest
      .fn()
      .mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: "txn-redirect",
          requestId: "req-redirect",
          authorizationDetails: authorizationDetails(),
        }),
      })
      .mockResolvedValue({
        status: 200,
        json: async () => ({ status: "PENDING" }),
      }) as jest.Mock;

    render(
      <OpenID4VPVerification
        verifyServiceUrl="https://example.com"
        clientId="redirect_uri:https://example.com/response"
        protocol="testopenid4vp://"
        dcqlQuery={dcqlQuery}
        isSameDeviceFlowEnabled={false}
        onVPProcessed={onVPProcessed}
        onQrCodeExpired={jest.fn()}
        onError={jest.fn()}
        triggerElement={<button>Verify</button>}
      />
    );

    fireEvent.click(screen.getByRole("button", { name: "Verify" }));

    const qrValue = await waitFor(() => {
      const value = screen.getByTestId("ovp-qr").getAttribute("data-qr");
      expect(value).toBeTruthy();
      return value as string;
    });

    const params = new URLSearchParams(qrValue.split("?")[1]);
    expect(params.get("client_id")).toBe("redirect_uri:https://example.com/response");
    expect(JSON.parse(params.get("client_metadata") as string)).toEqual({
      vp_formats_supported: {
        ldp_vc: {
          proof_type_values: [
            "Ed25519Signature2018",
            "Ed25519Signature2020",
            "RsaSignature2018",
            "EcdsaSecp256k1Signature2019",
            "EcdsaSecp256r1Signature2019",
            "JsonWebSignature2020",
            "DataIntegrityProof",
          ],
          cryptosuite_values: ["eddsa-rdfc-2022", "ecdsa-rdfc-2019"],
        },
        "dc+sd-jwt": {
          "sd-jwt_alg_values": ["RS256", "ES256", "ES256K", "EdDSA", "PS256"],
          "kb-jwt_alg_values": ["RS256", "ES256", "ES256K", "EdDSA", "PS256"],
        },
      },
    });
  });

  describe("cross-device QR", () => {
    const didClientId = "decentralized_identifier:did:web:example.com";
    const originalUserAgent = navigator.userAgent;
    const originalDigitalCredential = window.DigitalCredential;
    const originalCredentials = navigator.credentials;

    const mockMobileDcApi = () => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value:
          "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1",
      });
      window.DigitalCredential = {
        userAgentAllowsProtocol: jest.fn(() => true),
      } as unknown as typeof DigitalCredential;
      const get = jest.fn().mockResolvedValue({
        protocol: "openid4vp-v1-signed",
        data: { vp_token: { cred: "token" } },
      });
      Object.defineProperty(navigator, "credentials", {
        configurable: true,
        value: { get },
      });
      return get;
    };

    afterEach(() => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value: originalUserAgent,
      });
      Object.defineProperty(navigator, "credentials", {
        configurable: true,
        value: originalCredentials,
      });
      if (originalDigitalCredential === undefined) {
        delete (window as { DigitalCredential?: unknown }).DigitalCredential;
      } else {
        window.DigitalCredential = originalDigitalCredential;
      }
    });

    it("falls back to direct_post for the QR when responseMode is dc_api", async () => {
      const credentialsGet = mockMobileDcApi();
      const fetchMock = jest
        .fn()
        .mockResolvedValueOnce({
          status: 201,
          json: async () => ({
            transactionId: "txn-qr",
            requestId: "req-qr",
            authorizationDetails: authorizationDetails(),
          }),
        })
        .mockResolvedValue({
          status: 200,
          json: async () => ({ status: "PENDING" }),
        });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "dc_api",
        isSameDeviceFlowEnabled: false,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(screen.getByTestId("ovp-qr")).toBeInTheDocument();
      });
      expect(credentialsGet).not.toHaveBeenCalled();
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post");
    });

    it("uses dcApiFallbackResponseMode direct_post.jwt for the QR when responseMode is dc_api", async () => {
      const credentialsGet = mockMobileDcApi();
      const fetchMock = jest
        .fn()
        .mockResolvedValueOnce({
          status: 201,
          json: async () => ({
            transactionId: "txn-qr-jwt",
            requestId: "req-qr-jwt",
            authorizationDetails: authorizationDetails(),
          }),
        })
        .mockResolvedValue({
          status: 200,
          json: async () => ({ status: "PENDING" }),
        });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "dc_api",
        dcApiFallbackResponseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: false,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(screen.getByTestId("ovp-qr")).toBeInTheDocument();
      });
      expect(credentialsGet).not.toHaveBeenCalled();
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post.jwt");
    });

    it("ignores dcApiFallbackResponseMode when responseMode is not dc_api", async () => {
      const fetchMock = jest
        .fn()
        .mockResolvedValueOnce({
          status: 201,
          json: async () => ({
            transactionId: "txn-ignored",
            requestId: "req-ignored",
            authorizationDetails: authorizationDetails(),
          }),
        })
        .mockResolvedValue({
          status: 200,
          json: async () => ({ status: "PENDING" }),
        });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "direct_post",
        dcApiFallbackResponseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: false,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(screen.getByTestId("ovp-qr")).toBeInTheDocument();
      });
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post");
    });

    it("sends responseMode direct_post when no responseMode is passed", async () => {
      const fetchMock = jest
        .fn()
        .mockResolvedValueOnce({
          status: 201,
          json: async () => ({
            transactionId: "txn-default",
            requestId: "req-default",
            authorizationDetails: authorizationDetails(),
          }),
        })
        .mockResolvedValue({
          status: 200,
          json: async () => ({ status: "PENDING" }),
        });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        isSameDeviceFlowEnabled: false,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(screen.getByTestId("ovp-qr")).toBeInTheDocument();
      });
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post");
    });

    it("sends responseMode direct_post.jwt when the prop is set with a signed clientId", async () => {
      const fetchMock = jest
        .fn()
        .mockResolvedValueOnce({
          status: 201,
          json: async () => ({
            transactionId: "txn-jwt",
            requestId: "req-jwt",
            requestUri: "https://example.com/verify/v2/vp-request/req-jwt",
          }),
        })
        .mockResolvedValue({
          status: 200,
          json: async () => ({ status: "PENDING" }),
        });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: false,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(screen.getByTestId("ovp-qr")).toBeInTheDocument();
      });
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post.jwt");
      // QR content is unchanged: the wallet reads response_mode and jwks from the signed request object.
      const qr = screen.getByTestId("ovp-qr").getAttribute("data-qr") ?? "";
      expect(qr).toContain("request_uri=");
      expect(qr).not.toContain("response_mode");
      expect(onError).not.toHaveBeenCalled();
    });

    it("calls onError and creates no request for direct_post.jwt with an unsigned clientId", async () => {
      const fetchMock = jest.fn();
      global.fetch = fetchMock;

      renderComponent({
        clientId: "pre_registered_client",
        responseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: false,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(onError).toHaveBeenCalledWith(
          expect.objectContaining({ errorCode: "DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID" }),
        );
      });
      expect(fetchMock).not.toHaveBeenCalled();
      expect(screen.queryByTestId("ovp-qr")).not.toBeInTheDocument();
      // The trigger is still shown so the user can retry.
      expect(screen.getByRole("button", { name: "Verify" })).toBeInTheDocument();
    });
  });

  describe("same-device web wallet", () => {
    const didClientId = "decentralized_identifier:did:web:example.com";
    const originalUserAgent = navigator.userAgent;
    const originalDigitalCredential = window.DigitalCredential;
    const originalCredentials = navigator.credentials;

    afterEach(() => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value: originalUserAgent,
      });
      Object.defineProperty(navigator, "credentials", {
        configurable: true,
        value: originalCredentials,
      });
      if (originalDigitalCredential === undefined) {
        delete (window as { DigitalCredential?: unknown }).DigitalCredential;
      } else {
        window.DigitalCredential = originalDigitalCredential;
      }
    });

    it("throws when responseMode dc_api and webWalletBaseUrl are both set", async () => {
      const errorMessage =
        "responseMode dc_api and webWalletBaseUrl cannot be used together. Choose either Digital Credentials API or a web wallet redirect.";
      const consoleErrorMock = jest
        .spyOn(console, "error")
        .mockImplementation(() => {});

      class ErrorBoundary extends React.Component<
        { children: React.ReactNode },
        { error: Error | null }
      > {
        constructor(props: { children: React.ReactNode }) {
          super(props);
          this.state = { error: null };
        }

        static getDerivedStateFromError(error: Error) {
          return { error };
        }

        render() {
          if (this.state.error) {
            return (
              <div data-testid="error-message">{this.state.error.message}</div>
            );
          }
          return this.props.children;
        }
      }

      render(
        <ErrorBoundary>
          <OpenID4VPVerification
            verifyServiceUrl="https://example.com/verify"
            clientId={didClientId}
            protocol="testopenid4vp://"
            dcqlQuery={dcqlQuery}
            onVPReceived={jest.fn()}
            onQrCodeExpired={jest.fn()}
            onError={jest.fn()}
            responseMode="dc_api"
            webWalletBaseUrl="https://wallet.example.com"
            isSameDeviceFlowEnabled={true}
            triggerElement={<button>Verify</button>}
          />
        </ErrorBoundary>,
      );

      await waitFor(() => {
        expect(screen.getByTestId("error-message")).toHaveTextContent(
          errorMessage,
        );
      });

      consoleErrorMock.mockRestore();
    });

    it("redirects to webWalletBaseUrl on mobile when responseMode is direct_post", async () => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value:
          "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1",
      });

      global.fetch = jest.fn().mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: "txn-ww",
          requestId: "req-ww",
          authorizationDetails: authorizationDetails(),
        }),
      }) as jest.Mock;

      Object.defineProperty(window, "location", {
        configurable: true,
        writable: true,
        value: {
          origin: "https://client.example.com",
          search: "",
          hash: "",
          href: "https://client.example.com/",
          pathname: "/",
        },
      });

      renderComponent({
        clientId: didClientId,
        responseMode: "direct_post",
        isSameDeviceFlowEnabled: true,
        webWalletBaseUrl: "https://wallet.example.com",
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(window.location.href).toContain(
          "https://wallet.example.com/authorize?",
        );
      });
    });

    it("sends responseMode direct_post.jwt on same-device web wallet redirect", async () => {
      const fetchMock = jest.fn().mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: "txn-ww-jwt",
          requestId: "req-ww-jwt",
          requestUri: "https://example.com/verify/v2/vp-request/req-ww-jwt",
        }),
      });
      global.fetch = fetchMock as jest.Mock;

      renderComponent({
        clientId: didClientId,
        responseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: true,
        webWalletBaseUrl: "https://wallet.example.com",
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(window.location.href).toContain("https://wallet.example.com/authorize?");
      });
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post.jwt");
    });

    it("redirects to webWalletBaseUrl on desktop when responseMode is direct_post", async () => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value:
          "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.7559.59 Safari/537.36",
      });

      global.fetch = jest.fn().mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: "txn-ww-desktop",
          requestId: "req-ww-desktop",
          authorizationDetails: authorizationDetails(),
        }),
      }) as jest.Mock;

      Object.defineProperty(window, "location", {
        configurable: true,
        writable: true,
        value: {
          origin: "https://client.example.com",
          search: "",
          hash: "",
          href: "https://client.example.com/",
          pathname: "/",
        },
      });

      renderComponent({
        clientId: didClientId,
        responseMode: "direct_post",
        isSameDeviceFlowEnabled: true,
        webWalletBaseUrl: "https://wallet.example.com",
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(window.location.href).toContain(
          "https://wallet.example.com/authorize?",
        );
      });
    });

    it("reports DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID on desktop without webWalletBaseUrl for an unsigned clientId", async () => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value:
          "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.7559.59 Safari/537.36",
      });
      const fetchMock = jest.fn();
      global.fetch = fetchMock;

      renderComponent({
        clientId: "pre_registered_client",
        responseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: true,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(onError).toHaveBeenCalledWith(
          expect.objectContaining({ errorCode: "DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID" }),
        );
      });
      expect(onError).not.toHaveBeenCalledWith(
        expect.objectContaining({ errorCode: "MISSING_WEB_WALLET_BASE_URL" }),
      );
      expect(onError).toHaveBeenCalledTimes(1);
      expect(fetchMock).not.toHaveBeenCalled();
    });

    it("does not create a VP request on desktop without webWalletBaseUrl", async () => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value:
          "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.7559.59 Safari/537.36",
      });
      const fetchMock = jest.fn();
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "direct_post",
        isSameDeviceFlowEnabled: true,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(onError).toHaveBeenCalledWith(
          expect.objectContaining({ errorCode: "MISSING_WEB_WALLET_BASE_URL" }),
        );
      });
      expect(fetchMock).not.toHaveBeenCalled();
    });
  });

  describe("same-device DC API", () => {
    const didClientId = "decentralized_identifier:did:web:example.com";
    const originalUserAgent = navigator.userAgent;
    const originalDigitalCredential = window.DigitalCredential;
    const originalCredentials = navigator.credentials;

    afterEach(() => {
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value: originalUserAgent,
      });
      Object.defineProperty(navigator, "credentials", {
        configurable: true,
        value: originalCredentials,
      });
      if (originalDigitalCredential === undefined) {
        delete (window as { DigitalCredential?: unknown }).DigitalCredential;
      } else {
        window.DigitalCredential = originalDigitalCredential;
      }
    });

    it("uses the DC API when responseMode is dc_api and the browser supports it", async () => {
      window.DigitalCredential = {
        userAgentAllowsProtocol: jest.fn(() => true),
      } as unknown as typeof DigitalCredential;
      const credentialsGet = jest.fn().mockResolvedValue({
        protocol: "openid4vp-v1-signed",
        data: { vp_token: { cred: "token" } },
      });
      Object.defineProperty(navigator, "credentials", {
        configurable: true,
        value: { get: credentialsGet },
      });

      const fetchMock = jest
        .fn()
        // vp-session-request
        .mockResolvedValueOnce({
          status: 201,
          json: async () => ({
            transactionId: "txn-dc",
            requestId: "req-dc",
            requestUri: "https://example.com/verify/v2/vp-request/req-dc",
            responseUri: "https://example.com/verify/v2/vp-submission/direct-post",
          }),
        })
        // signed request JWT
        .mockResolvedValueOnce({ ok: true, text: async () => "signed.jwt.value" })
        // DC API submission
        .mockResolvedValueOnce({ ok: true, json: async () => ({}) })
        // vp-session-results
        .mockResolvedValue({
          status: 200,
          ok: true,
          json: async () => ({ transactionId: "txn-dc", credentialResults: [] }),
        });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "dc_api",
        isSameDeviceFlowEnabled: true,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(credentialsGet).toHaveBeenCalled();
      });
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("dc_api");
      expect(credentialsGet.mock.calls[0][0].digital.requests[0].data.request).toBe("signed.jwt.value");
    });

    it("falls back to deep-link with direct_post when responseMode is dc_api but unsupported", async () => {
      delete (window as { DigitalCredential?: unknown }).DigitalCredential;
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value:
          "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1",
      });

      const fetchMock = jest.fn().mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: "txn-fallback",
          requestId: "req-fallback",
          authorizationDetails: authorizationDetails(),
        }),
      });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "dc_api",
        isSameDeviceFlowEnabled: true,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(window.location.href).toContain("testopenid4vp://authorize?");
      });
      expect(onError).not.toHaveBeenCalled();
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post");
    });

    it("falls back to deep-link with dcApiFallbackResponseMode direct_post.jwt when dc_api is unsupported", async () => {
      delete (window as { DigitalCredential?: unknown }).DigitalCredential;
      Object.defineProperty(navigator, "userAgent", {
        configurable: true,
        value:
          "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1",
      });

      const fetchMock = jest.fn().mockResolvedValueOnce({
        status: 201,
        json: async () => ({
          transactionId: "txn-fallback-jwt",
          requestId: "req-fallback-jwt",
          authorizationDetails: authorizationDetails(),
        }),
      });
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "dc_api",
        dcApiFallbackResponseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: true,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(window.location.href).toContain("testopenid4vp://authorize?");
      });
      expect(onError).not.toHaveBeenCalled();
      const sessionBody = JSON.parse(fetchMock.mock.calls[0][1].body);
      expect(sessionBody.responseMode).toBe("direct_post.jwt");
    });

    it("reports DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID when dcApiFallbackResponseMode is direct_post.jwt with an unsigned clientId", async () => {
      const fetchMock = jest.fn();
      global.fetch = fetchMock;

      renderComponent({
        clientId: "pre_registered_client",
        responseMode: "dc_api",
        dcApiFallbackResponseMode: "direct_post.jwt",
        isSameDeviceFlowEnabled: true,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(onError).toHaveBeenCalledWith(
          expect.objectContaining({ errorCode: "DIRECT_POST_JWT_REQUIRES_SIGNED_CLIENT_ID" }),
        );
      });
      expect(fetchMock).not.toHaveBeenCalled();
    });

    it("does not surface DC_API_NOT_SUPPORTED when falling back on desktop without a web wallet", async () => {
      delete (window as { DigitalCredential?: unknown }).DigitalCredential;
      const fetchMock = jest.fn();
      global.fetch = fetchMock;

      renderComponent({
        clientId: didClientId,
        responseMode: "dc_api",
        isSameDeviceFlowEnabled: true,
        triggerElement,
      });

      fireEvent.click(screen.getByRole("button", { name: "Verify" }));

      await waitFor(() => {
        expect(onError).toHaveBeenCalledWith(
          expect.objectContaining({ errorCode: "MISSING_WEB_WALLET_BASE_URL" }),
        );
      });
      expect(onError).not.toHaveBeenCalledWith(
        expect.objectContaining({ errorCode: "DC_API_NOT_SUPPORTED" }),
      );
      expect(fetchMock).not.toHaveBeenCalled();
    });
  });
});
