import { spawn, spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { once } from "node:events";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import {
  type AfterInstall,
  appBundleOf,
  INSTALL_SCRIPT,
  installArgs,
  installBlock,
  isExpectedBundle,
  onlyApp,
  parseLatestMac,
  saveVerified,
} from "../src/core/macUpdate";

const SHA = createHash("sha512").update("zip-bytes").digest("base64");

// As electron-builder 26 writes it for the universal mac build (dmg + zip).
const INDEX = `version: 1.2.0
files:
  - url: quring-1.2.0-mac-universal.zip
    sha512: ${SHA}
    size: 9
    blockMapSize: 1234
  - url: quring-1.2.0-mac-universal.dmg
    sha512: ${SHA}
    size: 200
path: quring-1.2.0-mac-universal.zip
sha512: ${SHA}
releaseDate: '2026-11-09T01:02:03.456Z'
`;

describe("latest-mac.yml", () => {
  it("gives the version and the zip with its sha512 and size", () => {
    expect(parseLatestMac(INDEX)).toEqual({ version: "1.2.0", zip: { url: "quring-1.2.0-mac-universal.zip", sha512: SHA, size: 9 } });
  });

  it("reads CRLF lines, quoted values and a list at the key's own indent", () => {
    const text = `version: '1.3.0'\r\nfiles:\r\n- url: "a.zip"\r\n  sha512: ${SHA}\r\n  size: 10\r\n`;
    expect(parseLatestMac(text)).toEqual({ version: "1.3.0", zip: { url: "a.zip", sha512: SHA, size: 10 } });
  });

  it("refuses anything else", () => {
    const bad = [
      "",
      INDEX.replace("version: 1.2.0", "version: latest"),
      INDEX.replace("version: 1.2.0\n", ""),
      INDEX.replace("quring-1.2.0-mac-universal.dmg", "quring-1.2.0-other.zip"), // two zips
      INDEX.replace("  - url: quring-1.2.0-mac-universal.zip", "  - url: quring-1.2.0-mac-universal.tar"), // no zip
      INDEX.replace("url: quring-1.2.0-mac-universal.zip", "url: ../evil.zip"),
      INDEX.replace("url: quring-1.2.0-mac-universal.zip", "url: https://elsewhere/x.zip"),
      INDEX.replace(`sha512: ${SHA}\n    size: 9`, `sha512: abc\n    size: 9`),
      INDEX.replace("size: 9\n", "size: 0\n"),
      INDEX.replace("size: 9\n", "size: 9.5\n"),
      INDEX.replace("size: 9\n", "size: 9\n    size: 10\n"), // a key twice
      INDEX.replace("    sha512:", "      sha512:"), // off the item's indent
      INDEX.replace("version: 1.2.0", "version: &v 1.2.0"),
      INDEX + "version: 1.3.0\n",
      INDEX + "  stray: line\n",
      "files: [a.zip]\n" + INDEX.replace(/^files:\n/m, ""),
    ];
    for (const text of bad) expect(parseLatestMac(text), text).toBeNull();
  });
});

describe("the download", () => {
  let dir: string;
  afterEach(() => fs.rmSync(dir, { recursive: true, force: true }));

  async function* chunks(...parts: string[]): AsyncIterable<Uint8Array> {
    for (const p of parts) yield Buffer.from(p);
  }

  it("is the file the index names only at its size and sha512", async () => {
    dir = fs.mkdtempSync(path.join(os.tmpdir(), "mac-update-"));
    const expect9 = { size: 9, sha512: SHA };
    expect(await saveVerified(chunks("zip-", "bytes"), path.join(dir, "a"), expect9)).toBe("ok");
    expect(fs.readFileSync(path.join(dir, "a"), "utf8")).toBe("zip-bytes");
    expect(await saveVerified(chunks("zip-bytes", "!"), path.join(dir, "b"), expect9)).toBe("size");
    expect(await saveVerified(chunks("zip-byte"), path.join(dir, "c"), expect9)).toBe("size");
    expect(await saveVerified(chunks("zip-BYTES"), path.join(dir, "d"), expect9)).toBe("sha512");
    // never over a file already there
    await expect(saveVerified(chunks("zip-bytes"), path.join(dir, "a"), expect9)).rejects.toThrow();
  });

  it("stops reading the moment it passes the size", async () => {
    dir = fs.mkdtempSync(path.join(os.tmpdir(), "mac-update-"));
    let read = 0;
    async function* endless(): AsyncIterable<Uint8Array> {
      for (;;) {
        read++;
        yield Buffer.alloc(4);
      }
    }
    expect(await saveVerified(endless(), path.join(dir, "a"), { size: 9, sha512: SHA })).toBe("size");
    expect(read).toBe(3);
  });
});

describe("the running bundle", () => {
  it("is the .app the executable runs from", () => {
    expect(appBundleOf("/Applications/quring.app/Contents/MacOS/quring")).toBe("/Applications/quring.app");
    expect(appBundleOf("/Users/kim/My Apps/quring.app/Contents/MacOS/quring")).toBe("/Users/kim/My Apps/quring.app");
    expect(appBundleOf("/usr/lib/electron/electron")).toBeNull();
    expect(appBundleOf("/Applications/quring/Contents/MacOS/quring")).toBeNull();
  });

  it("is replaced only where the person can write it and its folder, and never from a translocated path", () => {
    const all = () => true;
    expect(installBlock("/Applications/quring.app", all)).toBeNull();
    expect(installBlock("/private/var/folders/x/T/AppTranslocation/ABC/d/quring.app", all)).toBe("translocated");
    expect(installBlock("/Volumes/quring/quring.app", (p) => p !== "/Volumes/quring")).toBe("read-only");
    expect(installBlock("/Applications/quring.app", (p) => p !== "/Applications/quring.app")).toBe("read-only");
  });

  it("is replaced only by the one .app of the zip, this app at the index's version", () => {
    expect(onlyApp(["quring.app"])).toBe("quring.app");
    expect(onlyApp(["quring.app", "__MACOSX"])).toBe("quring.app");
    expect(onlyApp(["quring.app", "Other.app"])).toBeNull();
    expect(onlyApp([])).toBeNull();
    expect(isExpectedBundle({ id: "com.daquv.quring", version: "1.2.0" }, "1.2.0")).toBe(true);
    expect(isExpectedBundle({ id: "com.daquv.quring", version: "1.1.0" }, "1.2.0")).toBe(false);
    expect(isExpectedBundle({ id: "com.example.other", version: "1.2.0" }, "1.2.0")).toBe(false);
  });
});

// The install script for real, with /bin/sh: fake bundles as directories under paths with spaces, quotes and `$(…)`
// in them, and stand-ins for macOS's ditto, xattr and open on PATH that record their arguments.
describe("the install script", () => {
  let root: string;
  afterEach(() => fs.rmSync(root, { recursive: true, force: true }));

  function stage(dittoFails = false) {
    root = fs.mkdtempSync(path.join(os.tmpdir(), "mac-install-"));
    const bin = path.join(root, "bin");
    fs.mkdirSync(bin);
    const calls = path.join(root, "calls");
    const stub = (name: string, body: string) =>
      fs.writeFileSync(path.join(bin, name), `#!/bin/sh\nprintf '%s|' ${name} "$@" >>"${calls}"; echo >>"${calls}"\n${body}\n`, { mode: 0o755 });
    stub("ditto", dittoFails ? `mkdir -p "$2"; echo partial >"$2/partial"; exit 1` : `cp -R "$1" "$2"`);
    stub("xattr", "exit 0");
    stub("open", "exit 0");
    const apps = path.join(root, "My Apps", "it's $(touch pwned) `x`");
    fs.mkdirSync(apps, { recursive: true });
    const target = path.join(apps, "quring.app");
    fs.mkdirSync(path.join(target, "Contents"), { recursive: true });
    fs.writeFileSync(path.join(target, "Contents", "version"), "old");
    const work = path.join(root, "work dir");
    const fresh = path.join(work, "unpacked", "quring.app");
    fs.mkdirSync(path.join(fresh, "Contents"), { recursive: true });
    fs.writeFileSync(path.join(fresh, "Contents", "version"), "new");
    fs.writeFileSync(path.join(work, "update.zip"), "zip");
    const script = path.join(work, "install.sh");
    fs.writeFileSync(script, INSTALL_SCRIPT);
    return { bin, calls, target, work, fresh, script };
  }

  /** Runs the script for a process that is still alive and ends after a moment. */
  async function install(s: ReturnType<typeof stage>, o: { sameVolume: boolean; after: AfterInstall }) {
    const app = spawn("/bin/sh", ["-c", "sleep 0.7"]);
    const args = installArgs({ script: s.script, pid: app.pid!, bundle: s.target, fresh: s.fresh, work: s.work, ...o });
    const started = Date.now();
    // Asynchronously, so this process reaps the ended app as the system would (a zombie still answers `kill -0`).
    const child = spawn("/bin/sh", args, { env: { PATH: `${s.bin}:/usr/bin:/bin` }, cwd: root, stdio: "ignore" });
    const [status] = (await once(child, "exit")) as [number | null];
    return { status, waited: Date.now() - started };
  }

  const read = (p: string) => fs.readFileSync(p, "utf8");
  const calls = (s: { calls: string }) => (fs.existsSync(s.calls) ? read(s.calls).trim().split("\n") : []);

  it("waits for the app to quit, moves the new bundle into its place, clears the quarantine and restarts it", async () => {
    const s = stage();
    const r = await install(s, { sameVolume: true, after: "restart" });
    expect(r.status).toBe(0);
    expect(r.waited).toBeGreaterThanOrEqual(500);
    expect(read(path.join(s.target, "Contents", "version"))).toBe("new");
    expect(fs.existsSync(s.work)).toBe(false);
    expect(calls(s)).toEqual([`xattr|-dr|com.apple.quarantine|${s.target}|`, `open|-n|${s.target}|`]);
    expect(fs.existsSync(path.join(root, "pwned"))).toBe(false);
  });

  it("copies with ditto onto another volume, and opens nothing when not asked to", async () => {
    const s = stage();
    const r = await install(s, { sameVolume: false, after: "stay" });
    expect(r.status).toBe(0);
    expect(read(path.join(s.target, "Contents", "version"))).toBe("new");
    expect(fs.existsSync(s.work)).toBe(false);
    expect(calls(s)).toEqual([`ditto|${s.fresh}|${s.target}|`, `xattr|-dr|com.apple.quarantine|${s.target}|`]);
  });

  it("opens the new version behind what the person has up when the app restarted by itself", async () => {
    const s = stage();
    await install(s, { sameVolume: true, after: "background" });
    expect(calls(s)).toEqual([`xattr|-dr|com.apple.quarantine|${s.target}|`, `open|-n|-g|${s.target}|`]);
  });

  it("puts the old bundle back when the new one cannot be placed, keeping only the log", async () => {
    const s = stage(true);
    const r = await install(s, { sameVolume: false, after: "restart" });
    expect(r.status).toBe(1);
    expect(read(path.join(s.target, "Contents", "version"))).toBe("old");
    expect(fs.existsSync(path.join(s.target, "partial"))).toBe(false);
    expect(fs.existsSync(s.fresh)).toBe(false);
    expect(fs.existsSync(path.join(s.work, "update.zip"))).toBe(false);
    expect(read(path.join(s.work, "install.log"))).toContain("not installed: could not move the new app into place");
    expect(calls(s)).toEqual([`ditto|${s.fresh}|${s.target}|`, `open|-n|${s.target}|`]);
  });

  it("touches nothing for arguments that are not a pid and two bundles", async () => {
    const s = stage();
    for (const args of [
      [s.script, "12x", s.target, s.fresh, s.work, "same", "stay"],
      [s.script, "1", path.dirname(s.target), s.fresh, s.work, "same", "stay"],
      [s.script, "1", s.target, s.fresh, s.work, "move", "stay"],
      [s.script, "1", s.target, path.join(s.work, "missing.app"), s.work, "same", "stay"],
    ]) {
      const r = spawnSync("/bin/sh", args, { env: { PATH: `${s.bin}:/usr/bin:/bin` } });
      expect(r.status).toBe(2);
    }
    expect(read(path.join(s.target, "Contents", "version"))).toBe("old");
    expect(fs.existsSync(s.fresh)).toBe(true);
    expect(calls(s)).toEqual([]);
  });
});
