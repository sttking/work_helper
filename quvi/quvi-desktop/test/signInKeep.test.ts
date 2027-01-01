import { EventEmitter } from "node:events";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import type { Session } from "electron";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

// incident — 2026-12-30: every start of the app after a quit opened the browser to sign in again, though the server still held the
// sign-in. What the app keeps must bring back the last sign-in only: not one the person or the server ended, not another person's.

const os_ = vi.hoisted(() => ({ dir: "", encrypts: true, opens: true, server: "https://console.test" }));
vi.mock("electron", () => ({
  app: { getPath: () => os_.dir },
  safeStorage: {
    isEncryptionAvailable: () => os_.encrypts,
    encryptString: (s: string) => Buffer.from(Buffer.from(s).toString("base64")),
    decryptString: (b: Buffer) => {
      if (!os_.opens) throw new Error("the keychain refused");
      return Buffer.from(b.toString(), "base64").toString();
    },
  },
}));
vi.mock("../src/main/config", () => ({
  get SERVER_ORIGIN() {
    return os_.server;
  },
}));
import { followSignIn, keptSignIn } from "../src/main/signInKeep";

let jar: EventEmitter;
let ended: number;
const cookie = (value: string, over: object = {}) => ({ name: "quvi_login", value, domain: "console.test", path: "/api", ...over });
const set = (value: string, over?: object) => jar.emit("changed", {}, cookie(value, over), "explicit", false);
const removed = (value: string, cause: string) => jar.emit("changed", {}, cookie(value), cause, true);

beforeEach(() => {
  Object.assign(os_, { dir: fs.mkdtempSync(path.join(os.tmpdir(), "sign-in-keep-")), encrypts: true, opens: true, server: "https://console.test" });
  jar = new EventEmitter();
  ended = 0;
  followSignIn({ cookies: jar } as unknown as Session, () => void ended++);
});
afterEach(() => fs.rmSync(os_.dir, { recursive: true, force: true }));

it("gives the next start the sign-in the app had, never in plain text on disk", () => {
  expect(keptSignIn()).toBeNull();
  set("qls.first");
  expect(keptSignIn()).toBe("qls.first");
  for (const f of fs.readdirSync(os_.dir)) expect(fs.readFileSync(path.join(os_.dir, f), "utf8")).not.toContain("qls.first");
});

it("keeps the newer of two sign-ins", () => {
  set("qls.first");
  removed("qls.first", "overwrite");
  set("qls.second");
  expect(keptSignIn()).toBe("qls.second");
  expect(ended).toBe(0);
});

it.each(["expired-overwrite", "expired", "explicit"])("leaves nothing on disk once the sign-in ended, and says that it did (%s)", (cause) => {
  set("qls.first");
  removed("qls.first", cause);
  expect(fs.readdirSync(os_.dir)).toEqual([]);
  expect(ended).toBe(1);
});

it("does not bring back the person before when the new sign-in cannot be kept", () => {
  set("qls.first");
  os_.encrypts = false;
  set("qls.second");
  expect(fs.readdirSync(os_.dir)).toEqual([]);
});

it("gives no sign-in of another server, and none the keychain does not open", () => {
  set("qls.first");
  os_.server = "https://other.test";
  expect(keptSignIn()).toBeNull();
  os_.server = "https://console.test";
  os_.opens = false;
  expect(keptSignIn()).toBeNull();
});

it("takes no other cookie for the sign-in", () => {
  set("x", { name: "quring_first_paint" });
  set("x", { domain: "elsewhere.test" });
  expect(keptSignIn()).toBeNull();
});
