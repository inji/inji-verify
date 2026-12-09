import React from "react";
import { render } from "@testing-library/react";
import Result from "../../../../../components/Home/VerificationSection/Result";
import { useVerificationFlowSelector } from "../../../../../redux/features/verification/verification.selector";
import { VerificationResult } from "../../../../../types/data-types";
import { extractMdocDisplayClaims, isCWT, isMsoMdoc } from "../../../../../utils/cborUtils";

jest.mock("iso-639-3", () => ({
  iso6393: [],
}));

jest.mock("../../../../../redux/hooks", () => ({
  useAppDispatch: jest.fn(),
}));

jest.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key: string) => key, i18n: { language: "en" } }),
  initReactI18next: {
    type: "3rdParty",
    init: jest.fn(),
  },
}));

jest.mock("../../../../../redux/features/verification/verification.selector", () => ({
  useVerificationFlowSelector: jest.fn(),
}));

jest.mock("../../../../../utils/cborUtils", () => ({
  isCWT: jest.fn(() => false),
  isMsoMdoc: jest.fn(() => false),
  extractMdocDisplayClaims: jest.fn(() => ({})),
  uint8ArrayToHex: () => "",
  extractMappedClaim: jest.fn(() => ({})),
}));

jest.mock(
  "../../../../../components/Home/VerificationSection/Result/DisplayVcDetailView",
  () => {
    const React = require("react");
    return {
      __esModule: true,
      default: ({ vc, isMdoc }: { vc?: Record<string, any>; isMdoc?: boolean }) =>
        React.createElement("div", {
          "data-testid": "vc-detail-view-mock",
          "data-family-name": vc?.["org.iso.18013.5.1"]?.family_name,
          "data-claim-keys": Object.keys(vc ?? {}).join(","),
          "data-is-mdoc": String(Boolean(isMdoc)),
        }),
    };
  }
);

jest.mock(
  "../../../../../components/Home/VerificationSection/Result/DisplayVcDetailsModal",
  () => {
    const React = require("react");
    return {
      __esModule: true,
      default: ({ vcType, isMdoc }: { vcType: string; isMdoc?: boolean }) =>
        React.createElement("div", {
          "data-testid": "vc-detail-modal-mock",
          "data-vc-type": vcType,
          "data-is-mdoc": String(Boolean(isMdoc)),
        }),
    };
  }
);

const mockVerificationSelector = (
  verificationResult: Omit<VerificationResult, "vc"> & {
    vc?: VerificationResult["vc"] | string;
  }
) => {
  (useVerificationFlowSelector as jest.Mock).mockImplementation(
    (selector: (state: any) => any) =>
      selector({
        method: "SCAN",
        activeScreen: 1,
        qrReadResult: { status: "SUCCESS" },
        verificationResult,
        alert: {},
        ovp: {},
      })
  );
};

const workingVc: any = {
  id: "did:example:123",
  type: ["VerifiableCredential", "LifeInsuranceCredential", "InsuranceCredential"],
  "@context": [],
  issuanceDate: "2024-05-03T09:00:17.194Z",
  expirationDate: "2024-06-02T09:00:17.174Z",
  issuer: "did:example:issuer",
  proof: {
    type: "Ed25519Signature2020",
    created: "2024-05-03T09:00:17Z",
    proofValue: "z-proof",
    proofPurpose: "assertionMethod",
    verificationMethod: "did:example:issuer#key-0",
  },
  credentialSubject: {
    email: "abhishek@gmail.com",
  },
};

describe("Vc Result", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    jest.mocked(isCWT).mockReturnValue(false);
    jest.mocked(isMsoMdoc).mockReturnValue(false);
  });

  test("VC Verification Successful", () => {
    mockVerificationSelector({ vc: workingVc, vcStatus: "SUCCESS" });

    const { container } = render(<Result />);

    const message = container.querySelector("#vc-result-display-message");
    expect(message).toBeInTheDocument();
    expect(message?.textContent).toBeTruthy();
    expect(container.querySelector("[data-testid='vc-detail-view-mock']")).toHaveAttribute("data-is-mdoc", "false");
    expect(container.querySelector("#vc-result-doc-type")).toBeNull();
  });

  test("shows mDL namespaces only, flagged as mdoc, with a translated title", () => {
    jest.mocked(isMsoMdoc).mockReturnValue(true);
    jest.mocked(extractMdocDisplayClaims).mockReturnValue({
      "org.iso.18013.5.1": { family_name: "Cooper" },
    });
    mockVerificationSelector({
      vc: "omppc3N1ZXJBdXRo",
      vcStatus: "SUCCESS",
    });

    const { container } = render(<Result />);

    const details = container.querySelector("[data-testid='vc-detail-view-mock']");
    expect(details).toHaveAttribute("data-family-name", "Cooper");
    expect(details).toHaveAttribute("data-claim-keys", "org.iso.18013.5.1");
    expect(details).toHaveAttribute("data-is-mdoc", "true");
    expect(container.querySelector("#vc-result-doc-type")?.textContent).toBe("ResultSummary:mobileDocument");
    const modal = container.querySelector("[data-testid='vc-detail-modal-mock']");
    expect(modal).toHaveAttribute("data-vc-type", "ResultSummary:mobileDocument");
    expect(modal).toHaveAttribute("data-is-mdoc", "true");
    expect(extractMdocDisplayClaims).toHaveBeenCalledWith("omppc3N1ZXJBdXRo");
  });

  test("VC Verification Failure", () => {
    mockVerificationSelector({ vc: workingVc, vcStatus: "INVALID" });

    const { container } = render(<Result />);

    const message = container.querySelector("#vc-result-display-message");
    expect(message).toBeInTheDocument();
    expect(message?.textContent).toBeTruthy();
  });

  test("correctly sets credentialType for single-item type array", () => {
    mockVerificationSelector({
      vc: {
        id: "did:example:single",
        type: ["InsuranceCredential"],
        credentialSubject: { email: "test@example.com" },
      },
      vcStatus: "SUCCESS",
    });

    const { container } = render(<Result />);

    const modal = container.querySelector("[data-testid='vc-detail-modal-mock']");
    expect(modal).toHaveAttribute("data-vc-type", "InsuranceCredential");
  });

  test("passes a string credential type to the details modal", () => {
    mockVerificationSelector({
      vc: { ...workingVc, type: "InsuranceCredential" },
      vcStatus: "SUCCESS",
    });

    const { container } = render(<Result />);
    const modal = container.querySelector("[data-testid='vc-detail-modal-mock']");

    expect(modal).toHaveAttribute("data-vc-type", "InsuranceCredential");
  });

  test("uses the credential type fallback when type is missing", () => {
    const vcWithoutType = { ...workingVc };
    delete vcWithoutType.type;
    mockVerificationSelector({ vc: vcWithoutType, vcStatus: "SUCCESS" });

    const { container } = render(<Result />);
    const modal = container.querySelector("[data-testid='vc-detail-modal-mock']");

    expect(modal).toHaveAttribute("data-vc-type", "verifiableCredential");
  });
});
