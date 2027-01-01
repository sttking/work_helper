import { createHash } from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { atStart, parseReceived, type Received } from "../src/core/receivedUpdate";

// Windows ends an app at a shutdown without letting it quit: the version it had received goes in as the app next starts, once,
// and only the very file that was received.

const at = vi.hoisted(() => ({ dir: "" }));
vi.mock("electron", () => ({ app: { isPackaged: true, getVersion: () => "0.5.0", getPath: () => at.dir } }));
const { installAtStart, readReceived, writeReceived } = await import("../src/main/receivedUpdate");

const NOW = 1_000_000_000_000;
const one: Received = { version: "0.5.1", file: "x.exe", size: 3, sha512: "s", since: NOW, tried: false, quitAt: null, told: false };

describe("what a start does with a version received", () => {
  it("installs one newer than itself", () => expect(atStart(one, "0.5.0", NOW, false)).toBe("install"));
  it("leaves one that went in, or an older one", () => {
    expect(atStart(one, "0.5.1", NOW, false)).toBe("none");
    expect(atStart(one, "0.6.0", NOW, false)).toBe("none");
  });
  it("★ does not try one twice", () => expect(atStart({ ...one, tried: true }, "0.5.0", NOW, false)).toBe("failed"));
  it("leaves the installer of a quit a moment ago alone, and a sign-in on its way", () => {
    expect(atStart({ ...one, quitAt: NOW - 60_000 }, "0.5.0", NOW, false)).toBe("none");
    expect(atStart({ ...one, quitAt: NOW - 600_000 }, "0.5.0", NOW, false)).toBe("install");
    expect(atStart(one, "0.5.0", NOW, true)).toBe("none");
  });
  it("reads nothing out of a broken file", () => {
    for (const raw of [null, "", "{", "null", JSON.stringify({ ...one, sha512: "" }), JSON.stringify({ ...one, size: 0 })]) expect(parseReceived(raw)).toBeNull();
  });
});

describe.skipIf(process.platform === "win32")("the installer at the start", () => {
  const platform = Object.getOwnPropertyDescriptor(process, "platform")!;
  let ran: string;
  beforeEach(() => {
    at.dir = fs.mkdtempSync(path.join(os.tmpdir(), "received-"));
    ran = path.join(at.dir, "ran");
    const file = path.join(at.dir, "setup.exe");
    const script = `#!/bin/sh\necho "$@" > ${ran}.part && mv ${ran}.part ${ran}\n`;
    fs.writeFileSync(file, script, { mode: 0o700 });
    writeReceived({ ...one, file, size: Buffer.byteLength(script), sha512: createHash("sha512").update(script).digest("base64") });
    Object.defineProperty(process, "platform", { value: "win32" });
    vi.spyOn(console, "log").mockImplementation(() => {});
    vi.spyOn(console, "warn").mockImplementation(() => {});
  });
  afterEach(() => {
    Object.defineProperty(process, "platform", platform);
    vi.restoreAllMocks();
    fs.rmSync(at.dir, { recursive: true, force: true });
  });

  it("★ runs once, and is not run again when the version did not go in", async () => {
    expect(await installAtStart(false)).toEqual({ installing: true, failed: null });
    await vi.waitFor(() => expect(fs.readFileSync(ran, "utf8")).toBe("--updated --force-run\n"));
    expect(await installAtStart(false)).toEqual({ installing: false, failed: "0.5.1" });
  });

  it("★ is not run when a byte of it changed or it is gone", async () => {
    const r = readReceived()!;
    fs.writeFileSync(r.file, fs.readFileSync(r.file, "utf8").replace("echo", "ECHO"));
    expect(await installAtStart(false)).toEqual({ installing: false, failed: null });
    fs.rmSync(r.file);
    expect(await installAtStart(false)).toEqual({ installing: false, failed: null });
    expect(fs.existsSync(ran)).toBe(false);
  });
});
