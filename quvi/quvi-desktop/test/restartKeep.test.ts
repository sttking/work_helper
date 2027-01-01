import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

// invariant — the sign-in comes back however long the keychain's question waited: only the file's age at the start counts.

const os_ = vi.hoisted(() => ({ dir: "", decrypt: (b: Buffer) => b.toString() }));
vi.mock("electron", () => ({
  app: { getPath: () => os_.dir, getVersion: () => "0.4.1" },
  safeStorage: { isEncryptionAvailable: () => true, encryptString: (s: string) => Buffer.from(s), decryptString: (b: Buffer) => os_.decrypt(b) },
}));
import { keep, takeKept } from "../src/main/restartKeep";

const view = { state: "shown" as const, maximized: false, bounds: { x: 0, y: 0, width: 900, height: 640 }, url: "https://quring.example/", windows: [] };

beforeEach(() => {
  os_.dir = fs.mkdtempSync(path.join(os.tmpdir(), "restart-keep-"));
  vi.useFakeTimers({ now: 1_000_000_000_000 });
});
afterEach(() => {
  vi.useRealTimers();
  fs.rmSync(os_.dir, { recursive: true, force: true });
});

it("keeps the sign-in when the keychain was answered an hour after the start, and leaves no file", () => {
  expect(keep({ to: "0.4.1", at: Date.now(), asked: true, session: "s", view })).toBe(true);
  vi.setSystemTime(Date.now() + 40_000);
  os_.decrypt = (b) => {
    vi.setSystemTime(Date.now() + 3600_000);
    return b.toString();
  };
  expect(takeKept().kept?.session).toBe("s");
  expect(fs.readdirSync(os_.dir)).toEqual([]);
});

it("gives back what stood unsent in each window's page, and only text", () => {
  os_.decrypt = (b) => b.toString();
  const windows = [{ url: "https://quring.example/session/b", bounds: view.bounds, drafts: { b: "둘째 창" } }];
  keep({ to: "0.4.1", at: Date.now(), asked: true, session: null, view: { ...view, drafts: { "": "새 대화", a: "쓰던 글", x: 7 as never }, windows } });
  const back = takeKept().kept!.view;
  expect(back.drafts).toEqual({ "": "새 대화", a: "쓰던 글" });
  expect(back.windows[0]!.drafts).toEqual({ b: "둘째 창" });
});
