import i18next from "i18next";
import "../../utils/i18n";
import { getUploadErrorAlert } from "../../utils/config";

describe("getUploadErrorAlert", () => {
  const previousLanguage = i18next.language;
  beforeEach(async () => { await i18next.changeLanguage("fr"); });
  afterEach(async () => { await i18next.changeLanguage(previousLanguage); });

  test.each([
    ["QR_NOT_FOUND", "No QRCode found", "Aucun code QR trouvé."],
    ["QR_DECODE_FAILED", "QR size too small/low quality, please retry with a clear QR",
      "Impossible de détecter le code QR. Il est peut-être trop petit ou de mauvaise qualité. Veuillez réessayer avec un code QR clair"],
    ["MULTIPLE_QR_FOUND", "Multiple QR codes found",
      "Plusieurs codes QR ont été détectés. Veuillez réessayer avec une image contenant un seul code QR."],
    ["Error", "File size not supported. The file size should be between 10 KB and 5 MB.",
      "Taille de fichier non prise en charge. La taille du fichier doit être comprise entre 10 KB et 5 MB."],
    ["Error", "Unsupported file format. Allowed file formats are: png, jpeg, jpg, pdf.",
      "Format de fichier non pris en charge. Formats autorisés : png, jpeg, jpg, pdf."],
  ])("translates %s in French", (name, message, expected) => {
    expect(getUploadErrorAlert(Object.assign(new Error(message), { name })))
      .toEqual({ message: expected, severity: "error" });
  });

  test("uses the language selected at call time", async () => {
    const error = Object.assign(new Error("SDK details"), { name: "QR_NOT_FOUND" });
    expect(getUploadErrorAlert(error).message).toBe("Aucun code QR trouvé.");
    await i18next.changeLanguage("en");
    expect(getUploadErrorAlert(error).message).toBe("No QR code found");
  });

  test.each([new Error("Useful SDK details"), { errorMessage: "Useful SDK details" }])(
    "preserves an unmapped message: %p", (error) => {
      expect(getUploadErrorAlert(error)).toEqual({ message: "Useful SDK details", severity: "error" });
    });

  test.each(["fr", "ar", "hi", "kn", "ta"])("keeps complete validation details in %s", async (language) => {
    await i18next.changeLanguage(language);
    const size = getUploadErrorAlert(new Error("File size not supported. The file size should be between 10 KB and 5 MB.")).message;
    const type = getUploadErrorAlert(new Error("Unsupported file format. Allowed file formats are: png, jpeg, jpg, pdf.")).message;
    expect(size).not.toBe("File size not supported. The file size should be between 10 KB and 5 MB.");
    expect(type).not.toBe("Unsupported file format. Allowed file formats are: png, jpeg, jpg, pdf.");
    expect(size).toContain("10 KB");
    expect(size).toContain("5 MB");
    for (const format of ["png", "jpeg", "jpg", "pdf"]) expect(type).toContain(format);
  });

  test("does not match Object prototype names", () => {
    expect(getUploadErrorAlert(new Error("constructor")).message).toBe("constructor");
  });

  test.each([new Error(""), { errorMessage: "" }])("uses the default for empty errors: %p", (error) => {
    expect(getUploadErrorAlert(error).message).toBe(
      "Une erreur inattendue s'est produite. Veuillez réessayer plus tard ou contacter l'assistance si le problème persiste.");
  });
});
