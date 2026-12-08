import React from "react";
import { render, screen, waitFor } from "@testing-library/react";
import VcSvgTemplate from "../../../../../components/Home/VerificationSection/Result/VcSvgTemplate";
import { fetchSvgTemplate } from "../../../../../utils/svg-template-utils";
import Mustache from "mustache";

jest.mock("../../../../../utils/svg-template-utils", () => ({
  fetchSvgTemplate: jest.fn(),
}));

jest.mock("qrcode", () => ({
  __esModule: true,
  default: { toDataURL: jest.fn(() => Promise.resolve("data:image/png;base64,qr")) },
}));

jest.mock("mustache", () => ({
  __esModule: true,
  default: { render: jest.fn((template: string) => template) },
}));

jest.mock("../../../../../components/commons/Loader", () => ({
  __esModule: true,
  default: () => <div data-testid="template-loader" />,
}));

const mockedFetch = fetchSvgTemplate as jest.MockedFunction<typeof fetchSvgTemplate>;
const mockedMustache = Mustache.render as jest.MockedFunction<typeof Mustache.render>;

describe("VcSvgTemplate", () => {
  const vc = { credentialSubject: { name: "Sandra" } } as any;

  beforeEach(() => {
    jest.clearAllMocks();
    mockedMustache.mockImplementation((template: string, view: any) =>
      template.replace("{{credentialSubject.name}}", view.credentialSubject.name)
    );
  });

  test("renders a fetched and sanitized SVG template", async () => {
    mockedFetch.mockResolvedValue('<svg><text>{{/credentialSubject/name}}</text><script>alert(1)</script></svg>');

    render(<VcSvgTemplate vc={vc} templateUrl="https://example.test/template.svg" />);

    await waitFor(() => expect(screen.getByText("Sandra")).toBeInTheDocument());
    expect(screen.queryByText("alert(1)")).not.toBeInTheDocument();
    expect(mockedFetch).toHaveBeenCalledWith("https://example.test/template.svg");
  });

  test("returns no content when a template URL is not provided", () => {
    const { container } = render(<VcSvgTemplate vc={vc} templateUrl="" />);
    expect(container.firstChild).toBeNull();
    expect(mockedFetch).not.toHaveBeenCalled();
  });

  test("reports template loading failures", async () => {
    const onError = jest.fn();
    mockedFetch.mockResolvedValue("");

    render(<VcSvgTemplate vc={vc} templateUrl="broken.svg" onError={onError} />);

    await waitFor(() => expect(onError).toHaveBeenCalledWith(expect.any(Error)));
  });

  test("reports fetch exceptions", async () => {
    const onError = jest.fn();
    mockedFetch.mockRejectedValue(new Error("network failure"));

    render(<VcSvgTemplate vc={vc} templateUrl="offline.svg" onError={onError} />);

    await waitFor(() => expect(onError).toHaveBeenCalledWith(expect.any(Error)));
  });

  test("reports rendering exceptions", async () => {
    const onError = jest.fn();
    mockedFetch.mockResolvedValue("<svg>{{name}}</svg>");
    mockedMustache.mockImplementationOnce(() => {
      throw new Error("invalid template");
    });

    render(<VcSvgTemplate vc={vc} templateUrl="invalid.svg" onError={onError} />);

    await waitFor(() => expect(onError).toHaveBeenCalledWith(expect.any(Error)));
  });

  test("preserves standard Mustache section closing tags", async () => {
    const actualMustache = jest.requireActual("mustache") as typeof Mustache;
    mockedMustache.mockImplementation((template: string, view: any) =>
      actualMustache.render(template, view)
    );
    mockedFetch.mockResolvedValue(`
      <svg xmlns="http://www.w3.org/2000/svg">
        {{#credentialSubject}}
          <text id="full-name">{{fullName}}</text>
        {{/credentialSubject}}
      </svg>
    `);

    const sectionVc = { credentialSubject: { fullName: "Alice Smith" } };
    const { container } = render(
      <VcSvgTemplate vc={sectionVc} templateUrl="sections.svg" />
    );

    await waitFor(() => {
      expect(container.querySelector("#full-name")).toBeInTheDocument();
    });
    expect(container.querySelector("#full-name")?.textContent).toBe("Alice Smith");
  });

  test("converts JSON Pointer paths while preserving Mustache sections", async () => {
    const actualMustache = jest.requireActual("mustache") as typeof Mustache;
    mockedMustache.mockImplementation((template: string, view: any) =>
      actualMustache.render(template, view)
    );
    mockedFetch.mockResolvedValue(`
      <svg xmlns="http://www.w3.org/2000/svg">
        <text id="policy">{{/credentialSubject/policyNumber}}</text>
        {{#credentialSubject}}
          <text id="full-name">{{fullName}}</text>
        {{/credentialSubject}}
      </svg>
    `);

    const sectionVc = {
      credentialSubject: { fullName: "Alice Smith", policyNumber: "POL-12345" },
    };
    const { container } = render(
      <VcSvgTemplate vc={sectionVc} templateUrl="pointer.svg" />
    );

    await waitFor(() => {
      expect(container.querySelector("#policy")).toBeInTheDocument();
    });
    expect(container.querySelector("#policy")?.textContent).toBe("POL-12345");
    expect(container.querySelector("#full-name")?.textContent).toBe("Alice Smith");
  });

  test("renders a single-segment field pointer without treating it as a section close", async () => {
    const actualMustache = jest.requireActual("mustache") as typeof Mustache;
    mockedMustache.mockImplementation((template: string, view: any) =>
      actualMustache.render(template, view)
    );
    mockedFetch.mockResolvedValue(`
      <svg xmlns="http://www.w3.org/2000/svg">
        <text id="credential-id">{{/id}}</text>
      </svg>
    `);

    const sectionVc = { id: "urn:uuid:credential-1" };
    const { container } = render(
      <VcSvgTemplate vc={sectionVc} templateUrl="single-pointer.svg" />
    );

    await waitFor(() => {
      expect(container.querySelector("#credential-id")).toBeInTheDocument();
    });
    expect(container.querySelector("#credential-id")?.textContent).toBe(
      "urn:uuid:credential-1"
    );
  });
});
