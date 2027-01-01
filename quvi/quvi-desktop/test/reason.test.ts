import { describe, expect, it } from "vitest";
import { clampReason, REASON_MAX } from "../src/core/reason";

describe("clampReason", () => {
  it("keeps a short reason, drops a blank one and cuts a long one to the limit", () => {
    expect(clampReason("  대상이 다릅니다 ")).toBe("대상이 다릅니다");
    expect(clampReason("   ")).toBeUndefined();
    expect(clampReason(undefined)).toBeUndefined();
    const long = clampReason("가".repeat(800))!;
    expect(long.length).toBe(REASON_MAX);
    expect(long.endsWith("…")).toBe(true);
  });
  it("never cuts inside a surrogate pair", () => {
    // the cut falls right after a whole emoji: it stays
    expect(clampReason("a".repeat(REASON_MAX - 3) + "😀".repeat(10))).toBe("a".repeat(REASON_MAX - 3) + "😀…");
    // the cut would fall between an emoji's two halves: the emoji goes
    const r = clampReason("a".repeat(REASON_MAX - 2) + "😀".repeat(10))!;
    expect(r).toBe("a".repeat(REASON_MAX - 2) + "…");
    expect(r.length).toBeLessThanOrEqual(REASON_MAX);
  });
});
