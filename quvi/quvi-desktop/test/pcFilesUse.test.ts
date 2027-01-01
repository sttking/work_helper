// boundary — a place leaves the list of closed ones only by a press in the app's window, a grant ends by one, and neither the
// agent nor the server learns what is on the list.
//
// Rule: PCF-I2, PCF-I12, PCF-I17, PCF-I19, PCF-C6, PCU-I14
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { type About, NO_POLICY } from "../src/core/pcFileArgs";
import { inGranted } from "../src/core/pcGrants";
import { worthClosing } from "../src/core/pcSuggest";
import { PcFilesUse } from "../src/main/pcFiles/pcFilesUse";
import { PcGrants } from "../src/main/pcFiles/pcGrants";
import { PcLists } from "../src/main/pcFiles/pcLists";
import { PcRecord } from "../src/main/pcFiles/pcRecord";
import type { LocalWindowOptions } from "../src/main/localWindow";
import { Refused, type PendingCall, type RunContext } from "../src/main/relay/callKinds";
import { NOT_BLOCKED, pcBlockCalls } from "../src/main/relay/pcBlockCalls";
import type { PcFilesState } from "../src/shared/local";

let dir: string;
beforeEach(() => void (dir = mkdtempSync(join(tmpdir(), "pc-files-"))));
afterEach(() => rmSync(dir, { recursive: true, force: true }));

const policy = NO_POLICY;
const about = (viewers: string[] = []): About => ({ server: "https://quring.example", model: "m", viewers });
const call = (tool: string, args: Record<string, unknown> = {}): PendingCall => ({
  id: "1",
  domain: "",
  tool,
  args,
  conversation: { id: "c", title: "대화" },
  createdAt: "",
  expiresAt: new Date(Date.now() + 60_000).toISOString(),
});

function setup(o: { place?: (p: string) => Promise<{ path: string; id?: string } | null>; choose?: string[]; hearEnded?: (g: PcGrants) => Promise<void>; cameras?: string[] } = {}) {
  const lists = new PcLists(join(dir, "pc-files.json"));
  const record = new PcRecord(join(dir, "record.jsonl"));
  const ended = vi.fn();
  const grants = new PcGrants({ file: join(dir, "pc-grants.json"), who: () => "me", ended });
  const opened: { request: NonNullable<LocalWindowOptions["onRequest"]> }[] = [];
  const stop = vi.fn();
  const tell = vi.fn();
  const commands = { blocked: vi.fn(), unblocked: vi.fn(async () => undefined) };
  const allow = vi.fn();
  const use = new PcFilesUse({
    files: { place: o.place ?? (async (path) => ({ path, id: "v:7" })), heldBy: async () => "system", stop },
    lists,
    grants,
    record,
    open: (opts) => {
      opened.push({ request: opts.onRequest! });
      return { result: Promise.resolve(null), isOpen: () => true, close: () => {}, focus: () => {}, onClosed: () => {} };
    },
    choose: async () => o.choose ?? [],
    known: () => [],
    tell,
    hearEnded: async () => o.hearEnded?.(grants),
    commands,
    others: { list: () => [], withdraw: () => false, allowable: () => ["camera", "shell"], names: async (t) => (t === "camera" ? (o.cameras ?? []) : null), allow },
  });
  const press = async (name: string, payload: unknown = null): Promise<PcFilesState> => (await opened.at(-1)!.request(name, payload)) as PcFilesState;
  return { use, grants, ended, lists, record, opened, press, stop, tell, commands, allow };
}

describe("the grants in the window", () => {
  it("are listed with what they open, and end by one press", async () => {
    const s = setup();
    const p = { place: { path: "D:\\일" }, kind: "folder", subfolders: true, changes: false, conversation: "c", title: "견적 정리" } as const;
    const g = s.grants.add({ ...p, scope: "conversation" }, policy.grant);
    s.use.show();
    expect((await s.press("state")).grants).toEqual([{ id: g.id, path: "D:\\일", brief: "읽기만 · 「견적 정리」 대화에서만", note: expect.stringMatching(/하위 폴더까지 · 읽기만 · 대화 「견적 정리」 동안/) as string }]);
    expect((await s.press("withdraw", g.id)).grants).toEqual([]);
    expect(s.ended).toHaveBeenCalledWith(expect.objectContaining({ id: g.id }), "person");
  });
});

describe("what is allowed beforehand in the window", () => {
  it("is asked about first, and granted as the person chose by the second press", async () => {
    const s = setup();
    s.use.show();
    expect((await s.press("asking", "shell")).asking).toEqual({ thing: "shell", names: [] });
    expect(s.allow).not.toHaveBeenCalled();
    expect((await s.press("allow", { thing: "shell", name: null, ask: "always" })).asking).toBeNull();
    expect(s.allow).toHaveBeenCalledExactlyOnceWith({ thing: "shell", name: null, ask: "always" });
  });

  it("is nothing the window did not just offer", async () => {
    const s = setup({ cameras: ["C920"] });
    s.use.show();
    const camera = { thing: "camera", name: "C920" };
    await s.press("allow", camera);
    expect((await s.press("asking", "screen")).asking).toBeNull();
    await s.press("allow", { thing: "screen", name: null });
    await s.press("asking", "camera");
    await s.press("allow", { thing: "camera", name: "another" });
    await s.press("asking", "camera");
    await s.press("state");
    await s.press("allow", camera);
    expect(s.allow).not.toHaveBeenCalled();
    await s.press("asking", "camera");
    await s.press("allow", camera);
    expect(s.allow).toHaveBeenCalledExactlyOnceWith({ thing: "camera", name: "C920" });
  });

  it("says so when there is no camera", async () => {
    const s = setup();
    s.use.show();
    expect(await s.press("asking", "camera")).toMatchObject({ asking: null, problem: "이 PC에서 카메라를 찾지 못했어요." });
  });
});

describe("the grants in the window as the server knows them", () => {
  const standing = { place: { path: "D:\\일" }, kind: "folder", subfolders: true, changes: false, conversation: "c", title: "견적", scope: "standing" } as const;

  it("leave out from the first drawing one withdrawn in a conversation", async () => {
    let answer = (): void => {};
    const s = setup({ hearEnded: (g) => new Promise<void>((go) => (answer = () => (g.withdrawn(g.all().map((x) => x.id)), go()))) });
    s.grants.add(standing, policy.grant);
    s.use.show();
    const drawn = s.press("state");
    answer();
    expect((await drawn).grants).toEqual([]);
  });

  it.each([
    ["does not answer", () => new Promise<void>(() => {})],
    ["is not reached", () => Promise.reject(new Error("offline"))],
  ])("are drawn all the same when the server %s", async (_, hearEnded) => {
    vi.useFakeTimers();
    try {
      const s = setup({ hearEnded });
      s.grants.add(standing, policy.grant);
      s.use.show();
      const drawn = s.press("state");
      await vi.advanceTimersByTimeAsync(2_000);
      expect((await drawn).grants).toHaveLength(1);
    } finally {
      vi.useRealTimers();
    }
  });
});

describe("a conversation others see", () => {
  it("is asked before the first read and again when someone joins", () => {
    const { use } = setup();
    const c = call("pc_file_read");
    expect(use.viewers(c, about(["a"]))).toHaveLength(1);
    use.approved(c, about(["a"]));
    expect(use.viewers(c, about(["a"]))).toEqual([]);
    expect(use.viewers(c, about(["a", "b"]))).toHaveLength(1);
    expect(use.viewers({ ...c, conversation: { id: "d", title: null } }, about(["a"]))).toHaveLength(1);
  });
});

describe("the list of closed places", () => {
  it("is on this PC after a restart", async () => {
    const s = setup({ choose: ["D:\\인사"] });
    s.use.show();
    expect((await s.press("choose")).blocked).toEqual(["D:\\인사"]);
    expect(new PcLists(join(dir, "pc-files.json")).blocked()).toEqual([{ path: "D:\\인사", id: "v:7" }]);
    expect(s.stop).toHaveBeenCalled();
    expect(s.tell).toHaveBeenCalledWith("block", 1);
    const after = await s.press("unblock", "D:\\인사");
    expect(after.blocked).toEqual([]);
    expect(after.record.map((r) => r.what)).toEqual(["막은 폴더를 풂", "폴더를 막음"]);
  });

  it("closes a picked folder by its path when the helper does not start", async () => {
    const s = setup({ choose: ["D:\\인사"], place: async () => Promise.reject(new Refused("x")) });
    s.use.show();
    expect((await s.press("choose")).blocked).toEqual(["D:\\인사"]);
    expect(await s.use.block("D:\\급여", policy)).toBe(true);
  });

  it("closes only what the window itself offered", async () => {
    const s = setup();
    s.use.show();
    expect((await s.press("block", "D:\\어디")).blocked).toEqual([]);
  });

  it("that cannot be read closes everything: it is never taken as empty", async () => {
    writeFileSync(join(dir, "pc-files.json"), "{");
    const lists = new PcLists(join(dir, "pc-files.json"));
    expect(() => lists.blocked()).toThrow(Refused);
    expect(() => lists.block({ path: "D:\\a" })).toThrow(Refused);
    expect(readFileSync(join(dir, "pc-files.json"), "utf8")).toBe("{");
  });
});

describe("the calls on the list", () => {
  const run = async (s: ReturnType<typeof setup>, c: PendingCall) => {
    const k = pcBlockCalls({ able: true, block: (p, x) => s.use.block(p, x), granted: (x, p, y) => inGranted(p, s.grants.of(String(x.conversation.id), y.grant)), show: () => s.use.show() });
    return k.run(c, await k.prepare(c), {} as RunContext);
  };

  const open = (s: ReturnType<typeof setup>, conversation: string) =>
    s.grants.add({ place: { path: "D:\\" }, kind: "folder", subfolders: true, changes: false, conversation, title: "", scope: "conversation" }, policy.grant);

  it("block at once in a granted place, and tell one sentence for what is not there and what is closed already", async () => {
    const s = setup({ place: async (p) => (p === "D:\\없음" ? null : { path: p }) });
    open(s, "c");
    expect(await run(s, call("pc_file_block", { path: "D:\\인사", policy }))).toMatchObject({ ok: true, stdout: '{"blocked":true}' });
    expect(await run(s, call("pc_file_block", { path: "D:\\인사", policy }))).toEqual({ ok: false, error: NOT_BLOCKED() });
    expect(await run(s, call("pc_file_block", { path: "D:\\없음", policy }))).toEqual({ ok: false, error: NOT_BLOCKED() });
  });

  it("answer alike outside every place granted to the conversation, and the window tells which it was", async () => {
    const s = setup({ place: async (p) => (p === "D:\\없음" ? null : { path: p }) });
    open(s, "another");
    const there = await run(s, call("pc_file_block", { path: "D:\\인사", policy }));
    expect(there).toMatchObject({ ok: true });
    expect(await run(s, call("pc_file_block", { path: "D:\\인사", policy }))).toEqual(there);
    expect(await run(s, call("pc_file_block", { path: "D:\\없음", policy }))).toEqual(there);
    s.use.show();
    const { blocked, record } = await s.press("state");
    expect(blocked).toEqual(["D:\\인사"]);
    expect(record.map((r) => [r.path, r.what])).toEqual([
      ["D:\\없음", "막지 않음: 없거나 이미 막혀 있음"],
      ["D:\\인사", "막지 않음: 없거나 이미 막혀 있음"],
      ["D:\\인사", "폴더를 막음"],
    ]);
  });

  // Rule: QAP-C36
  it("say which row of the window names the place", async () => {
    const k = pcBlockCalls({ able: true, block: async () => true, granted: () => true, show: () => {} });
    const { approval } = await k.prepare(call("pc_file_block", { path: "D:\\인사", policy }));
    expect(approval!.rows.filter(([, value]) => value.includes("인사")).map(([label]) => label)).toEqual(approval!.pcNames);
  });

  it("only bring the window up for the list, and say nothing of it", async () => {
    const s = setup();
    s.lists.block({ path: "D:\\인사" });
    expect(await run(s, call("pc_file_lists"))).toEqual({ ok: true, exitCode: 0, stdout: '{"shown":true}' });
    expect(s.opened).toHaveLength(1);
  });
});

it.each([
  ["인사", true],
  ["2025 급여대장", true],
  ["Personal", true],
  ["프로젝트", false],
  ["thread", false],
])("the name %s is worth closing: %s", (name, is) => {
  expect(worthClosing(name)).toBe(is);
});
