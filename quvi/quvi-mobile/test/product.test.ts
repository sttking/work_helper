import { describe, expect, it } from "vitest";
import { productOf, readName } from "../src/core/product.ts";
import { wordsFor } from "../src/core/strings.ts";

// invariant — the shell's own words say the connected server's name, then the build's, and never have one written in.
// Rule: QRG-I7
describe("the product's name in the shell's words", () => {
  it("is the server's, then the build's, then the first one", () => {
    expect(productOf("Acme AI", "Built")).toBe("Acme AI");
    expect(productOf(null, "Built")).toBe("Built");
    expect(productOf(undefined, "")).toBe("QUVI");
    for (const bad of [3, " ", "a\nb", "<b>", "x".repeat(41)]) expect(readName(bad)).toBeNull();
  });

  it("stands in both languages, as it is written", () => {
    expect(wordsFor("ko", "Acme $& AI").addressTitle).toBe("Acme $& AI 서버 주소");
    expect(wordsFor("en", "Acme AI").addressTitle).toBe("Acme AI server address");
    for (const locale of ["ko", "en"]) expect(Object.values(wordsFor(locale, "Acme")).join()).not.toMatch(/quring|quvi|\{product/i);
  });
});
