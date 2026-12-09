export {};

let misc: typeof import("../../utils/misc");

describe("misc utilities", () => {
    beforeEach(() => {
        jest.resetModules();

        (globalThis as any)._env_ = {
            INTERNET_CONNECTIVITY_CHECK_ENDPOINT: "https://example.com",
            INTERNET_CONNECTIVITY_CHECK_TIMEOUT: "1000",
            DISPLAY_TIMEOUT: "1000",
            OVP_QR_HEADER: "header",
        };

        jest.doMock("i18next", () => ({
            __esModule: true,
            default: {
                t: jest.fn((key: string) => {
                    const map: Record<string, string> = {
                        "VerificationStepsContent:VERIFY.InitiateVpRequest.label": "Initiate VP Request",
                        "VerificationStepsContent:VERIFY.RequestMissingCredential.label": "Request Missing",
                        "VerificationStepsContent:VERIFY.SelectCredential.label": "Select Credential",
                        "VerificationStepsContent:VERIFY.ShareVerifiableCredentials.label": "Share Verifiable Credentials from Wallet",
                        "VerificationStepsContent:VERIFY.DisplayResult.label": "Display Result",
                    };
                    return map[key] || key;
                }),
                use: jest.fn().mockReturnThis(),
                init: jest.fn(),
            },
        }));

        jest.doMock("../../utils/config", () => ({
            __esModule: true,
            InternetConnectivityCheckTimeout: 1000,
            InternetConnectivityCheckEndpoint: "https://example.com",
            getVerificationStepsContent: jest.fn(() => ({
                UPLOAD: [{label: "Upload Step 1", description: "Upload Desc 1"}],
                SCAN: [{label: "Scan Step 1", description: "Scan Desc 1"}],
                VERIFY: [{label: "Initiate VP Request", description: "desc 1"},
                    {label: "Select Credential", description: "desc 2"},
                    {label: "Request Missing", description: "desc 3"},
                    {label: "Share Verifiable Credentials from Wallet", description: "desc 4"},
                    {label: "Display Result", description: "desc 5"}], TO_BE_SELECTED: [],
            })),
        }));

        misc = require("../../utils/misc");
    });

    afterEach(() => {
        jest.clearAllMocks();
        jest.resetModules();
    });

    describe("convertToTitleCase", () => {
        test("converts camelCase to Title Case", () => {
            expect(misc.convertToTitleCase("camelCaseText")).toBe("Camel Case Text");
        });
        test("returns empty string for empty input", () => {
            expect(misc.convertToTitleCase("")).toBe("");
        });
    });

    describe("getDisplayValue", () => {
        test("joins array with commas", () => {
            expect(misc.getDisplayValue(["A", "B"])).toBe("A, B");
        });
        test("returns string representation for non-array", () => {
            expect(misc.getDisplayValue(123)).toBe("123");
        });
        test("returns undefined for null", () => {
            expect(misc.getDisplayValue(null)).toBeUndefined();
        });
    });

    describe("fetchVerificationSteps", () => {
        test("returns UPLOAD steps", () => {
            const steps = misc.fetchVerificationSteps("UPLOAD", false);
            expect(steps).toHaveLength(1);
            expect(steps[0].label).toBe("Upload Step 1");
            expect(steps[0].stepNumber).toBe(1);
            expect(steps[0].isActive).toBe(true);
        });

        test("returns SCAN steps", () => {
            const steps = misc.fetchVerificationSteps("SCAN", false);
            expect(steps).toHaveLength(1);
            expect(steps[0].label).toBe("Scan Step 1");
            expect(steps[0].stepNumber).toBe(1);
            expect(steps[0].isActive).toBe(true);
        });

        test("returns VERIFY steps for sameDevice partially shared", () => {
            const steps = misc.fetchVerificationSteps("VERIFY", true, "sameDevice", 2);

            expect(steps).toHaveLength(4);
            expect(steps.map((s: any) => s.label)).toEqual([
                "Initiate VP Request",
                "Request Missing",
                "Share Verifiable Credentials from Wallet",
                "Display Result",
            ]);
            expect(steps[0].isCompleted).toBe(true);
            expect(steps[1].isActive).toBe(true);
        });

        test("returns VERIFY steps for crossDevice not partially shared", () => {
            const steps = misc.fetchVerificationSteps("VERIFY", false, "crossDevice");
            expect(steps).toHaveLength(4);
            expect(steps.map((s: any) => s.label)).toEqual([
                "Initiate VP Request",
                "Select Credential",
                "Share Verifiable Credentials from Wallet",
                "Display Result",
            ]);
        });
    });

    describe("getRangeOfNumbers", () => {
        test("returns array of numbers", () => {
            expect(misc.getRangeOfNumbers(3)).toEqual([1, 2, 3]);
        });
    });

    describe("getFileExtension", () => {
        test("returns extension", () => {
            expect(misc.getFileExtension("test.pdf")).toBe("pdf");
        });
    });

    describe("checkInternetStatus", () => {
        const originalFetch = globalThis.fetch;
        const originalOnLine = Object.getOwnPropertyDescriptor(globalThis.navigator, "onLine");

        beforeEach(() => {
            globalThis.fetch = jest.fn();
        });

        afterEach(() => {
            globalThis.fetch = originalFetch;
            if (originalOnLine) {
                Object.defineProperty(globalThis.navigator, "onLine", originalOnLine);
            }
            jest.clearAllMocks();
        });

        test("returns false if navigator.onLine is false", async () => {
            Object.defineProperty(globalThis.navigator, "onLine", {value: false, configurable: true,});
            await expect(misc.checkInternetStatus()).resolves.toBe(false);
        });

        test("returns true if fetch succeeds", async () => {
            Object.defineProperty(globalThis.navigator, "onLine", {value: true, configurable: true,});
            (globalThis.fetch as jest.Mock).mockResolvedValueOnce({ ok: true });
            await expect(misc.checkInternetStatus()).resolves.toBe(true);
        });

        test("returns false if fetch fails", async () => {
            Object.defineProperty(globalThis.navigator, "onLine", {value: true, configurable: true,});
            (globalThis.fetch as jest.Mock).mockRejectedValueOnce(new Error("Fail"));
            await expect(misc.checkInternetStatus()).resolves.toBe(false);
        });
    });

    describe("convertToId", () => {
        test("converts string to kebab-case id", () => {
            expect(misc.convertToId("Some Content")).toBe("some-content");
        });
    });

    describe("saveData", () => {
        const originalCreateObjectURL = URL.createObjectURL;
        const originalRevokeObjectURL = URL.revokeObjectURL;

        const setupDownloadMocks = () => {
            const mockCreateObjectURL = jest.fn(() => "blob:url");
            const mockRevokeObjectURL = jest.fn();
            URL.createObjectURL = mockCreateObjectURL;
            URL.revokeObjectURL = mockRevokeObjectURL;

            const mockLink = {href: "", download: "", click: jest.fn(), remove: jest.fn()};
            jest.spyOn(document, "createElement").mockReturnValue(mockLink as any);
            jest.spyOn(document.body, "appendChild").mockImplementation(() => mockLink as any);
            jest.spyOn(document.body, "removeChild").mockImplementation(() => mockLink as any);

            return {mockLink, mockCreateObjectURL, mockRevokeObjectURL};
        };

        afterEach(() => {
            URL.createObjectURL = originalCreateObjectURL;
            URL.revokeObjectURL = originalRevokeObjectURL;
            jest.restoreAllMocks();
        });

        test("triggers download", async () => {
            const {mockLink, mockCreateObjectURL, mockRevokeObjectURL} = setupDownloadMocks();

            await misc.saveData({ type: ["VerifiableCredential", "MyType"], data: "test" });

            expect(mockLink.download).toBe("MyType.json");
            expect(mockLink.click).toHaveBeenCalled();
            expect(mockLink.remove).toHaveBeenCalled();
            expect(mockCreateObjectURL).toHaveBeenCalled();
            expect(mockRevokeObjectURL).toHaveBeenCalledWith("blob:url");
        });

        test.each([
            ["single-item type array", {type: ["InsuranceCredential"]}, "InsuranceCredential.json"],
            ["string type", {type: "InsuranceCredential"}, "InsuranceCredential.json"],
            ["SD-JWT credential", {regularClaims: {vct: "MockIdentityCredential"}}, "MockIdentityCredential.json"],
        ])("correctly names file for %s", async (_name, vc, expectedName) => {
            const {mockLink} = setupDownloadMocks();
            await misc.saveData(vc);
            expect(mockLink.download).toBe(expectedName);
        });

        test("uses default filename if type is missing", async () => {
            const {mockLink, mockCreateObjectURL, mockRevokeObjectURL} = setupDownloadMocks();

            await misc.saveData({ data: "test" });
            expect(mockLink.download).toBe("Inji_Verify_Credential_Data.json");
            expect(mockLink.click).toHaveBeenCalled();
            expect(mockLink.remove).toHaveBeenCalled();
            expect(mockCreateObjectURL).toHaveBeenCalled();
            expect(mockRevokeObjectURL).toHaveBeenCalledWith("blob:url");
        });
    });
});