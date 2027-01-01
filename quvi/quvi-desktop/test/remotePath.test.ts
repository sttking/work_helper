import { describe, expect, it } from "vitest";
import { shellQuote } from "../src/core/remotePath";

describe("remote paths", () => {
  it("quotes one shell argument", () => {
    expect(shellQuote("/opt/a b/it's.tar")).toBe(`'/opt/a b/it'\\''s.tar'`);
  });
});
