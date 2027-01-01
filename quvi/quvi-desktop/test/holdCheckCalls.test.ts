import { mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { HOLD_CHECK_CAP } from "../src/core/pcHoldCheck";

vi.mock("electron", () => ({ app: { getVersion: () => "0.5.1" } }));
const { holdCheckCalls } = await import("../src/main/relay/holdCheckCalls");

/**
 * boundary — an app says it can do the check of the system's hold only on Windows and with the helper's two programs in it, so
 * that no other app of the same person takes the call and refuses it.
 *
 * Rule: PCF-C7
 */
describe("which app is asked for the check", () => {
  const platform = Object.getOwnPropertyDescriptor(process, "platform")!;
  const on = (value: string): void => void Object.defineProperty(process, "platform", { value });
  let dir: string;
  beforeEach(() => {
    dir = mkdtempSync(join(tmpdir(), "hold-helper-"));
  });
  afterEach(() => {
    Object.defineProperty(process, "platform", platform);
    rmSync(dir, { recursive: true, force: true });
  });

  it("is a Windows app with both programs, and no other", () => {
    on("win32");
    expect(holdCheckCalls(dir).caps).toEqual([]);
    writeFileSync(join(dir, "quring-hold.exe"), "");
    expect(holdCheckCalls(dir).caps).toEqual([]);
    writeFileSync(join(dir, "quring-hold-try.exe"), "");
    expect(readdirSync(dir)).toHaveLength(2);
    expect(holdCheckCalls(dir).caps).toEqual([HOLD_CHECK_CAP]);
    for (const other of ["darwin", "linux"]) {
      on(other);
      expect(holdCheckCalls(dir).caps).toEqual([]);
    }
  });
});
