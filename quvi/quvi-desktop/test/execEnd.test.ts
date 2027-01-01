import { describe, expect, it } from "vitest";
import { endError, NO_EXIT_STATUS } from "../src/core/execEnd";

// Purpose (ADR 34ffam): a command whose channel closes with no exit status of its own is said in words, not left as an
// empty failure. (The run that ends stdin is the extension's and its test is there.)

describe("endError", () => {
  it("says nothing for an exit code, the signal for a signal, and words for neither", () => {
    expect(endError(0, null)).toBeNull();
    expect(endError(3, null)).toBeNull();
    expect(endError(null, "TERM")).toBe("signal TERM");
    expect(endError(null, null)).toBe(NO_EXIT_STATUS());
  });
});
