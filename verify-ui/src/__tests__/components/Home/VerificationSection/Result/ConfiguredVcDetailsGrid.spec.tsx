import React from "react";
import { act, render, screen } from "@testing-library/react";
import ConfiguredVcDetailsGrid from "../../../../../components/Home/VerificationSection/Result/ConfiguredVcDetailsGrid";
import { getVCRenderOrders } from "../../../../../utils/config";
let mockResolveConfiguration: () => void;
jest.mock("../../../../../utils/config", () => ({
  claimsInitialization: new Promise<void>((resolve) => { mockResolveConfiguration = resolve; }),
  getVCRenderOrders: jest.fn(() => ({})),
}));
jest.mock("../../../../../utils/i18n", () => ({ getLanguageCodes: () => ["en"] }));
jest.mock("../../../../../components/commons/Loader", () => () => <div>Loading configuration</div>);
jest.mock("../../../../../components/Home/VerificationSection/Result/VcDetailsGrid", () =>
  ({ orderedDetails }: { orderedDetails: { key: string; value: string }[] }) =>
    <div data-testid="details">{orderedDetails.map(({ key, value }) => <p key={key}>{key}: {value}</p>)}</div>
);
test("waits for configuration and preserves its field selection and order across mounts", async () => {
  const vc = { type: ["VerifiableCredential", "LifeInsuranceCredential"], credentialSubject: { name: "Test User", active: true, extra: "Must stay hidden" } };
  const first = render(<ConfiguredVcDetailsGrid vc={vc} currentLanguage="en" />);
  expect(screen.getByText("Loading configuration")).toBeInTheDocument();
  expect(screen.queryByTestId("details")).not.toBeInTheDocument();
  (getVCRenderOrders as jest.Mock).mockReturnValue({ InsuranceCredentialRenderOrder: ["active", "name"] });
  await act(async () => { mockResolveConfiguration(); });
  expect(screen.getByTestId("details").textContent).toBe("active: truename: Test User");
  expect(screen.queryByText(/Must stay hidden/)).not.toBeInTheDocument();
  first.unmount();
  const second = render(<ConfiguredVcDetailsGrid vc={vc} currentLanguage="en" />);
  await act(async () => {});
  expect(screen.getByTestId("details").textContent).toBe("active: truename: Test User");
  second.unmount();
  (getVCRenderOrders as jest.Mock).mockReturnValue({});
  render(<ConfiguredVcDetailsGrid vc={vc} currentLanguage="en" />);
  await act(async () => {});
  expect(screen.getByTestId("details")).toBeEmptyDOMElement();
});
