// boundary — what is read reaches the server whole or as a failure, what the person left out is told by number only, a locked
// or encrypted file is told as that, and only an app that knows grants is given the calls.
//
// Rule: PCF-I6, PCF-I9, PCF-I17, PCF-C2, PCF-C3, BND-C1
import { createHash } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import type { Grant } from "../src/core/pcGrants";
import { type PcFiles, PROTECTED, type Ready } from "../src/main/pcFiles/pcFiles";
import { type PendingCall, Refused, RefusedByPerson, type RunContext } from "../src/main/relay/callKinds";
import { LEFT, type Looked, pcFileCalls, type PcFileCallsDeps } from "../src/main/relay/pcFileCalls";

const about = { server: "https://quring.example", model: "m", viewers: [] };
const policy = { blocked: [], heldOnly: false, maxBytes: null };
const call = (tool: string, args: Record<string, unknown>): PendingCall => ({
  id: "7",
  domain: "",
  tool,
  args: { about, policy, ...args },
  conversation: { id: "c", title: "대화" },
  createdAt: new Date().toISOString(),
  expiresAt: new Date(Date.now() + 60_000).toISOString(),
});

const grant: Grant = { id: "g-1", place: { path: "C:\\일" }, kind: "folder", subfolders: true, scope: "conversation", changes: false, conversation: "c", at: 0, until: null };
const CONTENT = Buffer.from("0123456789");
const ready = (o: Partial<Ready> = {}): Ready => ({
  name: "a.txt",
  path: "C:\\a.txt",
  size: CONTENT.length,
  modified: 0,
  sha256: createHash("sha256").update(CONTENT).digest("hex"),
  held: "system",
  grant,
  looksSecret: false,
  words: async () => ({ state: "text", text: "", labels: [], partial: false }),
  part: async (at) => CONTENT.subarray(at, at + 4),
  close: vi.fn(),
  ...o,
});

/** A server that keeps what it is sent, and can lose an answer. */
function server(lose: number[] = []) {
  let got = Buffer.alloc(0);
  let n = 0;
  const fetch = vi.fn(async (path: string, init: RequestInit) => {
    const at = Number(new URL(path, "https://x").searchParams.get("offset"));
    const body = Buffer.from(init.body as Uint8Array);
    const next = at === got.length;
    if (next) got = Buffer.concat([got, body]);
    if (lose.includes(++n)) throw new Error("network");
    return new Response(JSON.stringify({ next: got.length }), { status: next ? 200 : 409 });
  });
  return { fetch, got: () => got };
}
const ctx = (fetch: unknown): RunContext => ({ asked: false, option: false, api: { fetch } as never, slotValues: () => [], onCancel: () => {}, cancelled: false });

const setup = (r: Ready, files: Partial<PcFiles> = {}, o: Partial<PcFileCallsDeps> = {}) =>
  pcFileCalls({
    files: { ready: async () => r, stop: () => {}, ...files } as PcFiles,
    able: true,
    ask: async () => [grant],
    grants: () => [grant],
    withdraw: () => 1,
    viewers: () => [],
    marked: (name) => name.includes("급여"),
    look: async (_c, all) => all.map(() => "read"),
    retryMs: 1,
    ...o,
  });

async function readOut(r: Ready, s: ReturnType<typeof server>) {
  const k = setup(r);
  const c = call("pc_file_read", { path: "C:\\a.txt" });
  const p = await k.prepare(c);
  return k.run(c, p, ctx(s.fetch));
}

describe("a read", () => {
  // Rule: QAP-C36
  it("says which row of its window names a file of the PC", async () => {
    const { approval } = await setup(ready()).prepare(call("pc_file_read", { path: "C:\\a.txt" }));
    expect(approval!.rows.filter(([, value]) => value.includes("a.txt")).map(([label]) => label)).toEqual(approval!.pcNames);
  });

  it("goes on from where the server has got to when an answer is lost", async () => {
    const s = server([2]);
    const r = ready();
    const out = await readOut(r, s);
    expect(s.got()).toEqual(CONTENT);
    expect(JSON.parse((out as { stdout: string }).stdout)).toMatchObject({ name: "a.txt", size: 10, sha256: r.sha256, held: "system", grant: "g-1" });
    expect(r.close).toHaveBeenCalled();
  });

  it("fails when the file is not what was looked through, and lets go of it", async () => {
    const r = ready({ part: async (at) => Buffer.from("012345678X").subarray(at, at + 4) });
    await expect(readOut(r, server())).rejects.toThrow(/바뀌었어요/);
    expect(r.close).toHaveBeenCalled();
  });

  it("gives up in words when the server takes no more", async () => {
    const no = (status: number) => ({ fetch: vi.fn(async () => new Response("{}", { status })), got: () => CONTENT });
    await expect(readOut(ready(), no(413))).rejects.toThrow(/큰 파일/);
    await expect(readOut(ready(), no(503))).rejects.toThrow(/연결이 끊겨/);
  });

  it.each<[Looked, RegExp]>([
    ["left", new RegExp(LEFT())],
    ["locked", /암호/],
  ])("sends nothing of a file that is %s, and lets go of it", async (is, words) => {
    const r = ready();
    const k = setup(r, {}, { look: async () => [is] });
    const refused = k.prepare(call("pc_file_read", { path: "C:\\a.txt" }));
    await expect(refused).rejects.toThrow(words);
    // The person's own refusal, which the audit tells from the app's (PCF-C6).
    expect(await refused.catch((e: unknown) => e instanceof RefusedByPerson)).toBe(is === "left");
    expect(r.close).toHaveBeenCalled();
  });

  it("is refused whole when the deployment's policy cannot be read", async () => {
    const c = call("pc_file_read", { path: "C:\\a.txt", policy: { blocked: "D:\\인사", heldOnly: false } });
    await expect(setup(ready()).prepare(c)).rejects.toThrow(/policy.blocked/);
  });
});

describe("a check of several files", () => {
  it("tells which may be read and which are locked or encrypted, and only how many were left or could not be opened", async () => {
    const closed: string[] = [];
    const open = async (path: string) => {
      if (path === "C:\\없음") throw new Refused("x");
      if (path === "C:\\보호") throw new Refused(PROTECTED());
      return ready({ path, name: path, close: () => void closed.push(path) });
    };
    const k = setup(ready(), { ready: open }, { look: async (_c, all) => all.map((r): Looked => (r.path === "C:\\급여" ? "left" : r.path === "C:\\잠김" ? "locked" : "read")) });
    const c = call("pc_file_check", { paths: ["C:\\a", "C:\\급여", "C:\\없음", "C:\\보호", "C:\\잠김"] });
    const out = (await k.run(c, await k.prepare(c), ctx(null))) as { stdout: string };
    expect(JSON.parse(out.stdout)).toEqual({ readable: ["C:\\a"], left: 1, failed: 3, locked: ["C:\\보호", "C:\\잠김"] });
    expect(closed).toHaveLength(3);
  });
});

describe("a find", () => {
  it("tells a file its name marks by a reference, until the person lets it be read", async () => {
    const files = [{ path: "C:\\일\\급여.xlsx", size: 3, modified: 0, onlineOnly: false, grant: "g-1" }];
    const opened: string[] = [];
    const k = setup(ready(), {
      find: async () => ({ files, more: false, notLookedAt: [], held: "system" }),
      ready: async (path: string) => (opened.push(path), ready({ path, name: "급여.xlsx" })),
    } as never);
    const find = async () => {
      const c = call("pc_file_find", { name: null });
      return ((await k.run(c, await k.prepare(c), ctx(null))) as { stdout: string }).stdout;
    };
    const first = await find();
    expect(first).not.toContain("급여");
    const { files: told, withheld, places } = JSON.parse(first) as { files: unknown[]; withheld: { ref: string }[]; places: unknown[] };
    expect(told).toEqual([]);
    expect(places).toEqual([{ id: "g-1", path: "C:\\일", kind: "folder", subfolders: true, scope: "conversation", changes: false }]);
    const elsewhere = { ...call("pc_file_read", { path: withheld[0]!.ref }), conversation: { id: "d", title: null } };
    await expect(k.prepare(elsewhere)).rejects.toThrow(/다시 찾아/);
    await k.prepare(call("pc_file_read", { path: withheld[0]!.ref }));
    expect(opened).toEqual(["C:\\일\\급여.xlsx"]);
    expect(await find()).toContain("급여.xlsx");
  });

  it("keeps its answer whole and short", async () => {
    const files = Array.from({ length: 200 }, (_x, i) => ({ path: `C:\\${"가".repeat(80)}${i}`, size: 1, modified: 0, onlineOnly: false }));
    const k = setup(ready(), { find: async () => ({ files, more: false, notLookedAt: [], held: "system" }) } as never);
    const c = call("pc_file_find", { name: "가" });
    const out = (await k.run(c, await k.prepare(c), ctx(null))) as { stdout: string };
    expect(Buffer.byteLength(out.stdout)).toBeLessThanOrEqual(16_000);
    expect(JSON.parse(out.stdout)).toMatchObject({ more: true, complete: false, blockedSkipped: true });
  });
});

it("names the places a call runs by, each once, and nothing for one that needs none", async () => {
  const by = async (tool: string, args: Record<string, unknown>, grants = [grant]) =>
    (await setup(ready(), {}, { grants: () => grants }).prepare(call(tool, args))).ranBy?.();
  expect(await by("pc_file_read", { path: "C:\\a.txt" })).toEqual(["g-1"]);
  expect(await by("pc_file_check", { paths: ["C:\\a.txt", "C:\\b.txt"] })).toEqual(["g-1"]);
  expect(await by("pc_file_find", { name: null })).toEqual(["g-1"]);
  expect(await by("pc_file_find", { name: null }, [])).toEqual([]);
  expect(await by("pc_grant_withdraw", { id: "g-1" })).toBeUndefined();
});

it("is listed only to an app that can", () => {
  expect(setup(ready()).caps).toEqual(["pc-grants"]);
  expect(setup(ready(), {}, { able: false }).caps).toEqual([]);
});
