import i18next from "i18next";
import "../../utils/i18n";
import { getUploadErrorAlert } from "../../utils/config";

describe("getUploadErrorAlert", () => {
  test.each(["fr", "en"])("uses current language at call time: %s", async (language) => {
    const previous = i18next.language;
    try {
      await i18next.changeLanguage(language);
      expect(getUploadErrorAlert(Object.assign(new Error("SDK detail"), { name: "QR_NOT_FOUND" })))
        .toEqual({ message: i18next.t("AlertMessages:qrNotDetected").trim(), severity: "error" });
    } finally {
      await i18next.changeLanguage(previous);
    }
  });
  test("preserves unknown SDK details", () => {
    expect(getUploadErrorAlert(new Error("  Useful details  ")).message).toBe("Useful details");
  });
  test("uses translated default for empty errors", () => {
    expect(getUploadErrorAlert(new Error("")).message).toBe(i18next.t("AlertMessages:unexpectedError"));
  });
});
