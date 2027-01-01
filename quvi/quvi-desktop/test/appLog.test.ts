import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { AppLog, goneLine, maskSecrets } from "../src/core/appLog";

let dir: string;
beforeEach(() => (dir = fs.mkdtempSync(path.join(os.tmpdir(), "applog-"))));
afterEach(() => fs.rmSync(dir, { recursive: true, force: true }));

const at = () => new Date("2026-01-01T00:00:00.000Z");
const open = () => new AppLog(dir, "PC-1", at);
const file = () => fs.readFileSync(path.join(dir, "app.log"), "utf8");

// Rule: SHL-C19
describe("the app's log", () => {
  it("never writes a secret value to the file", () => {
    open().write("WARN", "Authorization: Bearer abcdefgh12345678", "quring://login?code=s3cretcode&x=1", { password: "hunter2" }, "ssh://me:pw9@host");
    for (const secret of ["abcdefgh12345678", "s3cretcode", "hunter2", "pw9"]) expect(file()).not.toContain(secret);
    expect(maskSecrets("inputTokens=1234")).toBe("inputTokens=1234");
  });

  it("puts an error and its stack on one line", () => {
    open().write("ERROR", "crash:", new Error("boom"));
    expect(file().trimEnd().split("\n")).toHaveLength(1);
    expect(file()).toContain("Error: boom |");
  });

  it("does not call the end of the Windows session a crash", () => {
    for (const exitCode of [-1073741205, 0xc000026b]) expect(goneLine("a Utility", { reason: "crashed", exitCode })).toMatchObject({ level: "INFO", windowsEnding: true });
    expect(goneLine("a Utility", { reason: "crashed", exitCode: -1073741819 })).toMatchObject({ level: "ERROR", windowsEnding: false });
  });

  it("sends nothing until somebody is signed in, then what earlier runs left", () => {
    open().write("ERROR", "before the crash");
    const log = open();
    expect(log.nextBatch()).toBeNull();
    log.claim("alice");
    const batch = log.nextBatch()!;
    expect(batch.user).toBe("alice");
    expect(batch.lines).toEqual(["2026-01-01T00:00:00.000Z ERROR [PC-1] before the crash"]);
    log.taken(batch);
    expect(log.nextBatch()).toBeNull();
  });

  it("keeps the place when the server did not take the lines", () => {
    const log = open();
    log.claim("alice");
    log.write("INFO", "one");
    expect(log.nextBatch()!.lines).toHaveLength(1);
    expect(log.nextBatch()!.lines).toHaveLength(1);
  });

  it("never sends one account's lines under another", () => {
    const first = open();
    first.claim("alice");
    first.write("INFO", "alice's line");
    first.release();
    const log = open();
    log.claim("bob");
    expect(log.nextBatch()).toBeNull();
    log.write("INFO", "bob's line");
    expect(log.nextBatch()!.lines.join()).not.toContain("alice");
  });

  it.each([
    ["lost", null],
    ["empty", ""],
    ["cut short", '{"owner":"ali'],
    ["without its owner", '{"sent":0}'],
    ["without its place", '{"owner":"bob"}'],
  ])("passes over what is there when the file that says whose it is was %s", (_how, left) => {
    const first = open();
    first.claim("alice");
    first.write("INFO", "alice's line");
    const state = path.join(dir, "app-log.state.json");
    if (left === null) fs.rmSync(state);
    else fs.writeFileSync(state, left);
    const log = open();
    log.write("INFO", "after the start");
    log.claim("bob");
    const { lines } = log.nextBatch()!;
    expect(lines).toHaveLength(1);
    expect(lines[0]).toContain("after the start");
  });

  it("does not go back to an earlier account's lines when the log itself was cut short", () => {
    const first = open();
    first.claim("alice");
    first.write("INFO", "alice's line");
    first.claim("bob");
    first.write("INFO", "bob's line");
    first.taken(first.nextBatch()!);
    fs.truncateSync(path.join(dir, "app.log"), file().indexOf("\n") + 1);
    const log = open();
    log.claim("bob");
    expect(log.nextBatch()).toBeNull();
  });

  it("leaves no earlier owner on the disk when the new one cannot be written", () => {
    const first = open();
    first.claim("alice");
    fs.mkdirSync(path.join(dir, "app-log.state.json.tmp"));
    first.claim("bob");
    first.write("INFO", "bob's line");
    const log = open();
    log.claim("alice");
    expect(log.nextBatch()).toBeNull();
  });

  it("sends a long log in batches of whole lines", () => {
    const log = open();
    log.claim("alice");
    for (let i = 0; i < 20; i++) log.write("INFO", `line ${i}`);
    const got: string[] = [];
    for (let b = log.nextBatch(200); b; b = log.nextBatch(200)) {
      got.push(...b.lines);
      log.taken(b);
    }
    expect(got).toHaveLength(20);
    expect(got.every((l) => l.startsWith("2026-01-01"))).toBe(true);
  });

  it("counts a message that keeps coming instead of writing each", () => {
    const log = open();
    for (let i = 0; i < 5; i++) log.write("WARN", "[link] down");
    log.write("INFO", "up");
    expect(file().trimEnd().split("\n").map((l) => l.split(" [PC-1] ")[1])).toEqual(["[link] down", "the line above came 4 more time(s)", "up"]);
  });
});
