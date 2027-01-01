// invariant — a delivery whose upload is cut is not reported failed for good while the tray still offers its package, so
// the stages of the send that follows reach the creating server.
//
// Rule: RD-I34
import { createHash } from "node:crypto";
import { EventEmitter } from "node:events";
import { existsSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { SHIP_FINAL_STAGES, type ShipReport } from "@contracts/ship";

const PACKAGE = Buffer.from("the package");
const PIN = {
  domain: "acme",
  quring: { host: "user1@10.0.0.5", dir: "/release", jumpHost: null },
  hops: [],
  target: { host: "10.0.0.5", port: 22, username: "user1", auth: { kind: "cert" } },
  options: { connectTimeoutSec: null, legacyAlgorithms: false },
  pinnedAt: "2026-12-31T00:00:00Z",
};

let dir = "";
let cut = false;
let sent = Buffer.alloc(0);
const sftp = {
  stat: (_p: string, cb: (e: Error | null, s: { size: number }) => void) => cb(null, { size: sent.length }),
  realpath: (p: string, cb: (e: null, at: string) => void) => cb(null, p),
  open: (_p: string, _f: string, cb: (e: null, h: Buffer) => void) => cb(null, Buffer.alloc(1)),
  close: (_h: Buffer, cb: () => void) => cb(),
  write: (_h: Buffer, b: Buffer, _o: number, _l: number, _at: number, cb: (e: Error | null) => void) => {
    if (cut) return cb(new Error("cut"));
    sent = Buffer.from(b);
    cb(null);
  },
  end: () => undefined,
};
vi.mock("electron", () => ({ app: { getPath: () => dir } }));
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example", LOCAL_PARTITION: "local" }));
vi.mock("../src/main/localWindow", () => ({ openLocal: () => undefined }));
// The first button of every window: [보내기].
vi.mock("../src/main/message", () => ({ showMessage: async () => 0 }));
vi.mock("../src/main/relay/pinning", () => ({ ensurePinned: async () => PIN }));
vi.mock("../src/main/relay/ssh", () => ({
  connect: async () => ({ client: new EventEmitter(), close: () => undefined, onClose: () => undefined }),
  openSftp: async () => sftp,
  exec: async () => ({ exitCode: 0, stdout: Buffer.from(createHash("sha256").update(sent).digest("hex")) }),
}));
const { ShipRunner } = await import("../src/main/relay/ship");

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), "ship-stages-"));
  cut = true;
  sent = Buffer.alloc(0);
});
afterEach(() => rmSync(dir, { recursive: true, force: true }));

function setup() {
  const stages: string[] = [];
  const runner = new ShipRunner({
    api: {
      fetch: async () => new Response(PACKAGE),
      // As quring takes them: none after a final one.
      postJson: async (path: string, body: ShipReport) => {
        if (path.endsWith("/report") && !SHIP_FINAL_STAGES.some((s) => stages.includes(s))) stages.push(body.stage);
      },
    },
    kept: { has: () => false, get: async (_k: unknown, _s: unknown, make: () => Promise<unknown>) => ({ conn: await make() }), dropped: () => undefined },
    window: { win: { isDestroyed: () => true } },
    device: "laptop",
    running: null,
    onChange: () => undefined,
  } as never);
  const results: { ok: boolean; error?: string }[] = [];
  const io = { decide: async () => true, sendResult: async (r: { ok: boolean }) => void results.push(r) };
  const call = {
    id: "c1",
    domain: "acme",
    target: PIN.quring,
    conversation: { id: "s1", title: "t" },
    args: { name: "release.tar", size: PACKAGE.length, sha256: createHash("sha256").update(PACKAGE).digest("hex") },
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
  };
  /** The conversation's delivery, until its result is posted and its run is over. */
  const send = async () => {
    await runner.agentSend(call, io as never);
    await vi.waitFor(() => expect(results).toHaveLength(1));
    await runner.flush();
  };
  return { runner, stages, results, send };
}

it("a cut upload fails the call and leaves the package downloaded; the tray's send then ends done", async () => {
  const { runner, stages, results, send } = setup();
  await send();
  expect(results).toEqual([{ ok: false, error: "cut" }]);
  expect(runner.downloaded().map((d) => d.id)).toEqual(["c1"]);
  expect(stages).toEqual(["DOWNLOADING", "DOWNLOADED", "UPLOADING", "DOWNLOADED"]);

  cut = false;
  await runner.sendDownloaded("c1");
  await runner.flush();
  expect(stages.slice(4)).toEqual(["UPLOADING", "VERIFYING", "DONE"]);
  expect(sent).toEqual(PACKAGE);
  expect(runner.downloaded()).toEqual([]);
});

it("an upload whose kept package is no longer the one named ends failed: nothing is left to send", async () => {
  const { runner, stages, send } = setup();
  await send();
  const file = join(dir, "ship", "c1", "release.tar");
  writeFileSync(file, "another file");
  await runner.sendDownloaded("c1");
  await runner.flush();
  expect(stages.at(-1)).toBe("FAILED");
  expect(existsSync(file)).toBe(false);
  expect(runner.downloaded()).toEqual([]);
});
