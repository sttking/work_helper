import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";

/**
 * Purpose: the approval window often comes up while the person is typing in the conversation, so a key carried over must
 * not decide it — the focus starts in the reason field, Enter there does nothing, and Tab from it reaches [거절] then
 * [승인] (renderer/approval.ts). The page's order is what Tab follows, so it is read here.
 */
const root = path.resolve(__dirname, "..");
const html = fs.readFileSync(path.join(root, "static/approval.html"), "utf8");
const script = fs.readFileSync(path.join(root, "src/renderer/approval.ts"), "utf8");

describe("the approval window's keys", () => {
  it("Tab from the reason reaches [거절], then [승인], before any other control", () => {
    const after = html.slice(html.indexOf('<input id="reason"'));
    const order = [...after.matchAll(/<(?:button|input)[^>]*id="([^"]+)"/g)].map((m) => m[1]);
    expect(order.slice(0, 3)).toEqual(["reason", "reject", "accept"]);
  });

  it("the focus starts in the reason field, never on a button, and Enter there is swallowed", () => {
    expect(script).toContain("reasonField.focus()");
    expect(script).not.toMatch(/\b(reject|accept)\.focus\(\)/);
    expect(script).toMatch(/e\.key === "Enter"\) e\.preventDefault\(\)/);
  });
});
