import { AppStorage } from "../../utils/storage";

describe("storage helpers", () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  test("stores and reads selected language", () => {
    AppStorage.setItem(AppStorage.SELECTED_LANGUAGE, "fr");
    expect(AppStorage.getItem(AppStorage.SELECTED_LANGUAGE)).toBe("fr");
  });

  test("adds essential claims without duplicates", () => {
    const claim = { type: "Type1", name: "Credential" };
    AppStorage.setItem(AppStorage.ESSENTIAL_CLAIM, claim);
    AppStorage.setItem(AppStorage.ESSENTIAL_CLAIM, claim);
    expect(AppStorage.getItem(AppStorage.ESSENTIAL_CLAIM)).toEqual([claim]);
  });

  test("ignores unsupported keys and missing values", () => {
    AppStorage.setItem("other", "value");
    expect(AppStorage.getItem("other")).toBeNull();
    expect(AppStorage.getItem(AppStorage.SELECTED_LANGUAGE)).toBeNull();
  });
});
