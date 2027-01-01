// boundary — a read the server asks for shows this PC's own reasons too: an approval counts for the people the window named.
//
// Rule: PCF-I12
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { type About, NO_POLICY } from "../src/core/pcFileArgs";
import type { PcFiles, Ready } from "../src/main/pcFiles/pcFiles";
import { PcFilesUse } from "../src/main/pcFiles/pcFilesUse";
import { PcGrants } from "../src/main/pcFiles/pcGrants";
import { PcLists } from "../src/main/pcFiles/pcLists";
import { PcRecord } from "../src/main/pcFiles/pcRecord";
import type { PendingCall } from "../src/main/relay/callKinds";
import { pcFileCalls } from "../src/main/relay/pcFileCalls";

const windows: { verdict?: { reasons: { part: string }[] } }[] = [];
vi.mock("../src/main/localWindow", () => ({
  openLocal: (_page: string, input: object) => {
    windows.push(input);
    return { result: Promise.resolve({ approve: true }), close: () => {} };
  },
}));
vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example" }));
const { Relay } = await import("../src/main/relay/relay");

let dir: string;
beforeEach(() => {
  windows.length = 0;
  dir = mkdtempSync(join(tmpdir(), "pc-asked-"));
});
afterEach(() => rmSync(dir, { recursive: true, force: true }));

it.each([true, false])("names who sees it, listed auto by the server: %s", async (auto) => {
  const lists = new PcLists(join(dir, "pc-files.json"));
  const use = new PcFilesUse({
    files: { place: async () => null, heldBy: async () => "system", stop: () => {} },
    lists,
    grants: new PcGrants({ file: join(dir, "g.json"), who: () => "me", ended: () => {} }),
    hearEnded: async () => {},
    record: new PcRecord(join(dir, "record.jsonl")),
    open: () => {
      throw new Error("not asked here");
    },
    choose: async () => [],
    known: () => [],
    tell: () => {},
  });
  const file: Ready = { name: "a.txt", path: "D:\\a.txt", size: 0, modified: 0, sha256: "", held: "system", grant: null as never, looksSecret: false, words: async () => ({ state: "changed" }), part: async () => Buffer.alloc(0), close: () => {} };
  const handler = pcFileCalls({
    files: { ready: async () => file, stop: () => {} } as unknown as PcFiles,
    able: true,
    ask: async () => [],
    grants: () => [],
    withdraw: () => 0,
    marked: () => false,
    look: async () => ["read"],
    viewers: (c, about) => use.viewers(c, about),
    approved: (c, about) => use.approved(c, about),
  });
  const about: About = { server: "s", model: "m", viewers: ["a", "b"] };
  const c: PendingCall = {
    id: "1",
    domain: "",
    tool: "pc_file_read",
    auto,
    args: { path: "D:\\a.txt", about, policy: NO_POLICY },
    conversation: { id: "c", title: "대화" },
    createdAt: "",
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
  };
  const api = { getJson: async () => [c], postJson: async () => ({ ok: true }) } as never;
  await new Relay({ api, device: "pc", handlers: [handler] }).poll();
  await vi.waitFor(() => expect(use.viewers(c, about)).toEqual([]));
  expect(windows).toHaveLength(1);
  expect(windows[0]!.verdict?.reasons.map((r) => r.part)).toEqual(["2명"]);
});
