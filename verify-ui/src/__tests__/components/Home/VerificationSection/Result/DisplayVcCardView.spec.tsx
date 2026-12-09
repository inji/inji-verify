import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import DisplayVcCardView from "../../../../../components/Home/VerificationSection/Result/DisplayVcCardView";
import { decodeSdJwtToken } from "../../../../../utils/decodeSdJwt";

jest.mock("../../../../../utils/misc", () => ({
  convertToId: (value: string) => value.toLowerCase(),
  convertToTitleCase: (value: string) =>
    value.replace(/([a-z])([A-Z])/g, "$1 $2"),
}));
jest.mock("../../../../../utils/theme-utils", () => ({
  VectorDown: () => <span data-testid="down" />,
  VectorUp: () => <span data-testid="up" />,
}));
jest.mock("../../../../../utils/decodeSdJwt", () => ({
  decodeSdJwtToken: jest.fn(),
}));
jest.mock("../../../../../utils/commonUtils", () => ({
  getCredentialType: (credential: any) => {
    const type =
      credential?.regularClaims?.vct ??
      credential?.regularClaims?.type ??
      credential?.type;
    if (Array.isArray(type)) {
      return type.find((value) => value !== "VerifiableCredential") ?? type[0];
    }
    return type ?? "HealthInsurance";
  },
}));
jest.mock("../../../../../utils/config", () => ({
  backgroundColorMapping: { SUCCESS: "bg-green" },
  borderColorMapping: { SUCCESS: "border-green" },
  textColorMapping: { SUCCESS: "text-green" },
}));
jest.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (value: string) => value }),
}));
jest.mock("../../../../../components/Home/VerificationSection/Result/DisplayVcDetailView", () => ({
  __esModule: true,
  default: ({ vc }: { vc: any }) => (
    <div data-testid="detail-view">{vc?.id ?? "Detail View"}</div>
  ),
}));
jest.mock("../../../../../components/Home/VerificationSection/Result/DisplayVcDetailsModal", () => ({
  __esModule: true,
  default: ({ isOpen }: { isOpen: boolean }) =>
    isOpen ? <div data-testid="details-modal" /> : null,
}));

describe("DisplayVcCardView", () => {
  let consoleErrorSpy: jest.SpyInstance;

  beforeEach(() => {
    consoleErrorSpy = jest.spyOn(console, "error").mockImplementation(() => {});
  });

  afterEach(() => {
    consoleErrorSpy.mockRestore();
    jest.clearAllMocks();
  });

  test("expands a credential card and renders its details", async () => {
    render(
      <DisplayVcCardView
        vc={{ family_name: "Server-verified" }}
        vcStatus="SUCCESS"
        view={false}
      />,
    );
    await waitFor(() => expect(screen.getByText("Health Insurance")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button"));
    expect(screen.getByTestId("detail-view")).toBeInTheDocument();
  });

  test("renders an already-open card without a toggle icon", async () => {
    render(
      <DisplayVcCardView
        vc={{ family_name: "Server-verified" }}
        vcStatus="SUCCESS"
        view={true}
      />,
    );
    await waitFor(() => expect(screen.getByTestId("detail-view")).toBeInTheDocument());
    expect(screen.queryByTestId("down")).not.toBeInTheDocument();
  });

  test("resolves the credential type from SD-JWT vct", async () => {
    (decodeSdJwtToken as jest.Mock).mockResolvedValueOnce({
      regularClaims: { vct: "InsuranceCredential" },
      disclosedClaims: {},
    });

    render(
      <DisplayVcCardView
        vc="valid.sd.jwt"
        vcStatus="SUCCESS"
        view={false}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText("Insurance Credential")).toBeInTheDocument();
    });
  });

  test("resolves the credential type from SD-JWT regularClaims.type", async () => {
    (decodeSdJwtToken as jest.Mock).mockResolvedValueOnce({
      regularClaims: { type: ["VerifiableCredential", "FarmerCredential"] },
      disclosedClaims: {},
    });

    render(
      <DisplayVcCardView
        vc="valid.sd.jwt.without.vct"
        vcStatus="SUCCESS"
        view={false}
      />,
    );

    await waitFor(() => {
      expect(screen.getByText("Farmer Credential")).toBeInTheDocument();
    });
  });

  test("logs an SD-JWT decoding error without crashing", async () => {
    const decodeError = new Error("Malformed SD-JWT");
    (decodeSdJwtToken as jest.Mock).mockRejectedValueOnce(decodeError);

    render(
      <DisplayVcCardView
        vc="invalid.sd.jwt"
        vcStatus="INVALID"
        view={false}
      />,
    );

    await waitFor(() => {
      expect(consoleErrorSpy).toHaveBeenCalledWith(
        "Failed to decode credential claims:",
        decodeError,
      );
    });
  });

  test("clears the previous credential title and details when the next SD-JWT fails to decode", async () => {
    const validVc = {
      id: "previous credential",
      type: ["VerifiableCredential", "InsuranceCredential"],
      credentialSubject: { name: "Alice" },
    };
    const { rerender } = render(
      <DisplayVcCardView vc={validVc} vcStatus="SUCCESS" view={false} />,
    );

    await waitFor(() => {
      expect(screen.getByText("Insurance Credential")).toBeInTheDocument();
    });
    fireEvent.click(screen.getByRole("button"));
    await waitFor(() => {
      expect(screen.getByText("previous credential")).toBeInTheDocument();
    });
    expect(screen.getByTestId("detail-view")).toBeInTheDocument();

    (decodeSdJwtToken as jest.Mock).mockRejectedValueOnce(
      new Error("Malformed SD-JWT")
    );
    rerender(
      <DisplayVcCardView
        vc="invalid.sd.jwt"
        vcStatus="SUCCESS"
        view={false}
      />,
    );

    await waitFor(() => {
      expect(screen.queryByText("Insurance Credential")).not.toBeInTheDocument();
      expect(screen.queryByText("previous credential")).not.toBeInTheDocument();
      expect(screen.queryByTestId("detail-view")).not.toBeInTheDocument();
    });
  });
});
