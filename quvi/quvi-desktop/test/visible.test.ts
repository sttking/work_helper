import { describe, expect, it } from "vitest";
import { formatBytes } from "../src/core/format";
import { hasHidden, visible } from "../src/core/visible";

describe("visible", () => {
  it("leaves ordinary text, newlines and tabs alone", () => {
    const s = "cd /opt/quvi && ./load.sh\n\techo 완료";
    expect(visible(s)).toBe(s);
    expect(hasHidden(s)).toBe(false);
  });
  it("shows carriage returns, escapes, bidi overrides and zero-width marks", () => {
    expect(visible("ls\rrm -rf /")).toBe("ls\\x0drm -rf /");
    expect(visible("\u001b[2Kx")).toBe("\\x1b[2Kx");
    expect(visible("a‮b")).toBe("a\\u{202e}b");
    expect(visible("a​b")).toBe("a\\u{200b}b");
    expect(hasHidden("a‮b")).toBe(true);
    expect(hasHidden("plain")).toBe(false);
  });
});

describe("formatBytes", () => {
  it("formats sizes for a person", () => {
    expect(formatBytes(37)).toBe("37 B");
    expect(formatBytes(1536)).toBe("1.5 KB");
    expect(formatBytes(1.4 * 1024 ** 3)).toBe("1.4 GB");
    expect(formatBytes(-1)).toBe("?");
  });
});
