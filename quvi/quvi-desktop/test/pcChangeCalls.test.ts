// boundary — a change reaches the person's file whole or not at all, is asked where it cannot be taken back, waits for the
// person's program, and never lands on what the person did meanwhile.
//
// Rule: PCF-I6, PCF-I9, PCF-I10, PCF-I11, PCF-I19, PCF-C1, PCF-C3, PCF-C5, BND-C1
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Grant } from "../src/core/pcGrants";
import * as pcSave from "../src/core/pcSave";
import { KeptVersions } from "../src/main/pcFiles/keptVersions";
import { PcBin } from "../src/main/pcFiles/pcBin";
import { ForReading, type PcFiles, type Saved } from "../src/main/pcFiles/pcFiles";
import type { RecordLine } from "../src/main/pcFiles/pcRecord";
import { type PendingCall, Refused, RefusedByPerson, type RunContext } from "../src/main/relay/callKinds";
import { pcChangeCalls, READING_ONLY, RUNS } from "../src/main/relay/pcChangeCalls";

const sha = (b: string | Uint8Array): string => createHash("sha256").update(b).digest("hex");
const DIR = "D:\\영업";
const AT = `${DIR}\\견적.xlsx`;
const grant: Grant = { id: "g-1", place: { path: DIR }, kind: "folder", subfolders: true, scope: "conversation", changes: true, conversation: "c", at: 0, until: null };

let dir: string;
beforeEach(() => void (dir = mkdtempSync(join(tmpdir(), "pc-change-"))));
afterEach(() => (vi.restoreAllMocks(), rmSync(dir, { recursive: true, force: true })));

/** A PC of files in memory, judged as open for changes under DIR once `reading` is false. */
function setup(o: { noBin?: boolean; reading?: boolean; no?: boolean; held?: number; fileOnly?: boolean; takenBack?: number; before?: (tries: number) => void } = {}) {
  const pc: Record<string, string> = { [AT]: "old" };
  let reading = o.reading ?? false;
  let tries = 0;
  const waits: string[] = [];
  const record: Omit<RecordLine, "at">[] = [];
  const opened: string[] = [];
  let serves = Buffer.alloc(0);
  let lost = 0;
  const read = async (from: Parameters<PcFiles["create"]>[1]): Promise<string> => {
    let all = Buffer.alloc(0);
    while (all.length < from.size) all = Buffer.concat([all, await from.part(all.length)]);
    return all.toString();
  };
  const files = {
    forChanges: async (path: string) => {
      if (o.fileOnly && path === DIR) throw new Refused("그 자리는 열려 있지 않아요.");
      if (path !== DIR && pc[path] === undefined) throw new Refused("그 자리에 없거나 막아 둔 곳이에요.");
      if (reading) throw new ForReading({ ...grant, changes: false });
      return { path, folder: path === DIR, grant };
    },
    save: async (path: string, readAs: string, from: never, _g: unknown, _p: unknown, keep: (at: string, b: Buffer) => Promise<string>): Promise<Saved> => {
      tries++;
      o.before?.(tries);
      const was = pc[path]!;
      if (sha(was) !== readAs) return { did: "changed", now: sha(was) };
      const kept = await keep(path, Buffer.from(was));
      if ((o.held ?? 0) >= tries) return { did: "held" };
      const text = await read(from);
      pc[path] = text;
      return { did: "saved", path, size: text.length, sha256: sha(text), was: readAs, grant, kept };
    },
    create: async (path: string, from: never) => {
      if (o.fileOnly) throw new Refused("그 자리는 열려 있지 않아요.");
      if (pc[path] !== undefined) return { did: "stands" as const };
      const text = (pc[path] = await read(from));
      return { did: "made" as const, path, size: text.length, sha256: sha(text), grant };
    },
    move: async (path: string, to: string) => {
      if ((o.held ?? 0) > 0) return { did: "held" as const };
      if (pc[to] !== undefined) return { did: "stands" as const };
      pc[to] = pc[path]!;
      delete pc[path];
      return { did: "moved" as const, from: path, path: to, grant };
    },
    delete: async (path: string) => {
      if (o.noBin) return { did: "no-bin" as const };
      pc[`bin:${path}`] = pc[path]!;
      delete pc[path];
      return { did: "binned" as const, path, at: `bin:${path}`, file: "v:1", grant };
    },
    takeBack: async (was: { at: string }, to: string) => {
      if (pc[was.at] === undefined) return { did: "gone" as const };
      if (pc[to] !== undefined) return { did: "stands" as const };
      pc[to] = pc[was.at]!;
      delete pc[was.at];
      return { did: "back" as const, path: to, grant };
    },
    ready: async (path: string) => ({ looksSecret: pc[path]!.includes("PRIVATE KEY"), name: path.slice(path.lastIndexOf("\\") + 1), path, size: pc[path]!.length, part: async (at: number) => Buffer.from(pc[path]!).subarray(at), close: () => {} }),
    stop: () => {},
  };
  const kept = new KeptVersions(join(dir, "kept"));
  const ask = vi.fn(async () => {
    if (o.no) throw new RefusedByPerson("no");
    reading = false;
  });
  const k = pcChangeCalls({
    files: files as never,
    kept,
    bin: new PcBin(join(dir, "bin.json")),
    able: true,
    grants: () => [grant],
    ask,
    path: (_c, sent) => sent,
    fetch: async (path) => {
      const at = Number(new URL(path, "https://x").searchParams.get("offset"));
      if (lost-- > 0) throw new Error("network");
      if (tries > (o.takenBack ?? Infinity)) return new Response("{}", { status: 404 });
      return new Response(new Uint8Array(serves.subarray(at, at + 4)));
    },
    openFile: async (path) => (opened.push(path), ""),
    waits: (name) => waits.push(name),
    hear: async () => {},
    record: (line) => record.push(line),
    retryMs: () => 1,
  });
  const call = (tool: string, args: Record<string, unknown>, turn = "t1", conversation = "c"): PendingCall => ({
    id: String(Math.random()),
    domain: "",
    tool,
    args: { about: { server: "s", model: "m", viewers: [] }, policy: { blocked: [], heldOnly: false, maxBytes: null }, turn, why: "합계를 고치려고", ...args },
    conversation: { id: conversation, title: "대화" },
    createdAt: "",
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
  });
  const ctx = (asked = false): RunContext => ({ asked, option: false, api: {} as never, slotValues: () => [], onCancel: () => {}, cancelled: false });
  const run = async (c: PendingCall): Promise<Record<string, unknown>> => {
    const p = await k.prepare(c);
    return JSON.parse(((await k.run(c, p, ctx((p.asks ?? []).length > 0))) as { stdout: string }).stdout) as Record<string, unknown>;
  };
  const put = (text: string, tool = "pc_file_save", o: Record<string, unknown> = {}, turn = "t1") => {
    serves = Buffer.from(text);
    return call(tool, { path: AT, readAs: sha("old"), size: serves.length, sha256: sha(text), ...o }, turn);
  };
  return { k, pc, call, ctx, run, put, ask, waits, record, opened, kept, lose: (n: number) => void (lost = n) };
}

// Rule: QAP-C36
it("says which rows of its window name a file of the PC", async () => {
  const s = setup();
  for (const [c, rows] of [
    [s.put("new"), ["파일"]],
    [s.call("pc_file_move", { path: AT, to: `${DIR}\\새 견적.xlsx` }), ["파일", "옮길 자리"]],
    [s.call("pc_file_delete", { path: AT }), ["파일"]],
  ] as const) {
    const { approval } = await s.k.prepare(c);
    expect(approval!.rows.filter(([label, value]) => value.includes("\\") && !approval!.pcNames?.includes(label))).toEqual([]);
    expect(approval!.rows.map(([label]) => label).filter((label) => approval!.pcNames?.includes(label))).toEqual(rows);
  }
});

// Rule: PCF-I20
it("keeps what marked a file for the person alone, and no other reason", async () => {
  const s = setup();
  const key = "-----BEGIN PRIVATE KEY-----";
  s.pc[`${DIR}\\급여.xlsx`] = key;
  const untold = async (c: PendingCall) => (await s.k.prepare(c)).asks!.map((r) => r.untold === true);
  expect(await untold(s.put(key, "pc_file_create", { path: `${DIR}\\비밀번호.bat` }))).toEqual([true, true, false]);
  expect(await untold(s.call("pc_file_move", { path: `${DIR}\\급여.xlsx`, to: `${DIR}\\a.bat` }))).toEqual([true, true, false]);
  expect(await untold(s.call("pc_file_delete", { path: `${DIR}\\급여.xlsx` }))).toEqual([true, true]);
});

it("names the place a change runs by, once though both ends of a move stand in it", async () => {
  const s = setup();
  for (const c of [s.put("new"), s.call("pc_file_move", { path: AT, to: `${DIR}\\새 견적.xlsx` }), s.call("pc_file_delete", { path: AT })]) {
    expect((await s.k.prepare(c)).ranBy?.()).toEqual(["g-1"]);
  }
});

describe("a save", () => {
  it("puts the server's content in the file, and an undo gives back what stood", async () => {
    const s = setup();
    s.lose(2);
    const saved = await s.run(s.put("new content"));
    expect(saved).toMatchObject({ did: "saved", path: AT, was: sha("old"), sha256: sha("new content"), grant: "g-1" });
    expect(s.pc[AT]).toBe("new content");
    const undo = { version: saved["version"], readAs: saved["sha256"] };
    await expect(s.k.prepare(s.call("pc_file_undo", undo, "t2", "another"))).rejects.toThrow(/보관한 판이 없어요/);
    expect(await s.run(s.call("pc_file_undo", undo, "t2"))).toMatchObject({ did: "saved", sha256: sha("old") });
    expect(s.pc[AT]).toBe("old");
    expect(await s.kept.of(AT)).toHaveLength(2);
    expect(s.record.map((r) => [r.act, r.was, r.note])).toEqual([["save", sha("old"), undefined], ["save", sha("new content"), "되돌림"]]);
  });

  it("changes nothing when the content did not come whole", async () => {
    const s = setup();
    await expect(s.k.prepare(s.put("new", "pc_file_save", { sha256: sha("other") }))).rejects.toThrow(/온전하지/);
    expect(s.pc).toEqual({ [AT]: "old" });
  });

  it("waits for the person's program, telling them once, and keeps one version", async () => {
    const s = setup({ held: 3 });
    expect(await s.run(s.put("new"))).toMatchObject({ did: "saved" });
    expect(s.waits).toEqual(["견적.xlsx"]);
    expect(await s.kept.of(AT)).toHaveLength(1);
  });

  it("stops waiting when the turn was stopped, and changes nothing later", async () => {
    const s = setup({ held: 1e9, takenBack: 2 });
    await expect(s.run(s.put("new"))).rejects.toThrow(/멈췄어요/);
    expect(s.pc).toEqual({ [AT]: "old" });
  });

  it("goes beside the file when the program does not let go, under a name nobody has", async () => {
    const s = setup({ held: 1e9 });
    s.pc[`${DIR}\\견적 (수정본).xlsx`] = "theirs";
    vi.spyOn(pcSave, "saveStep").mockReturnValue({ do: "beside" });
    expect(await s.run(s.put("new"))).toMatchObject({ did: "beside", why: "held", path: `${DIR}\\견적 (수정본 2).xlsx` });
    expect(s.pc).toEqual({ [AT]: "old", [`${DIR}\\견적 (수정본).xlsx`]: "theirs", [`${DIR}\\견적 (수정본 2).xlsx`]: "new" });
  });

  it("says so when only the one file is open and nothing may stand beside it", async () => {
    const s = setup({ fileOnly: true });
    expect(await s.run(s.put("new", "pc_file_save", { samePart: true }))).toEqual({ did: "not-saved", why: "same-part" });
    expect(s.pc).toEqual({ [AT]: "old" });
  });

  it("leaves what the person wrote, also while it waited", async () => {
    const s = setup({ held: 2, before: (n) => n === 2 && void (s.pc[AT] = "typed") });
    expect(await s.run(s.put("new"))).toEqual({ did: "changed" });
    expect(s.pc).toEqual({ [AT]: "typed" });
  });

  it("puts an undo beside what the person wrote since", async () => {
    const s = setup();
    const saved = await s.run(s.put("new"));
    s.pc[AT] = "typed";
    expect(await s.run(s.call("pc_file_undo", { version: saved["version"], readAs: saved["sha256"] }, "t2"))).toMatchObject({ did: "beside", path: `${DIR}\\견적 (되돌린 파일).xlsx` });
    expect([s.pc[AT], s.pc[`${DIR}\\견적 (되돌린 파일).xlsx`]]).toEqual(["typed", "old"]);
  });

  it("makes the file again when an undo finds it gone", async () => {
    const s = setup();
    const saved = await s.run(s.put("new"));
    delete s.pc[AT];
    expect(await s.run(s.call("pc_file_undo", { version: saved["version"], readAs: saved["sha256"] }, "t2"))).toMatchObject({ did: "created", path: AT });
    expect(s.pc[AT]).toBe("old");
  });
});

describe("what is asked", () => {
  it("is the place's grant for changes, once, and after a no not again in that turn", async () => {
    const yes = setup({ reading: true });
    expect(await yes.run(yes.put("new"))).toMatchObject({ did: "saved" });
    expect(yes.ask).toHaveBeenCalledTimes(1);
    const no = setup({ reading: true, no: true });
    await expect(no.k.prepare(no.put("new"))).rejects.toBeInstanceOf(RefusedByPerson);
    await expect(no.k.prepare(no.put("new"))).rejects.toBeInstanceOf(ForReading);
    expect(no.ask).toHaveBeenCalledTimes(1);
    await expect(no.k.prepare(no.put("new", "pc_file_save", {}, "t2"))).rejects.toBeInstanceOf(RefusedByPerson);
    expect(no.pc[AT]).toBe("old");
  });

  it.each([
    ["by its name", `${DIR}\\정리.bat`, "echo"],
    ["by its content", `${DIR}\\정리.txt`, "MZ..."],
  ])("is a file that runs, %s", async (_how, path, text) => {
    const s = setup();
    expect((await s.k.prepare(s.put(text, "pc_file_create", { path }))).asks).toHaveLength(1);
    expect((await s.k.prepare(s.put("plain", "pc_file_create", { path: `${DIR}\\메모.txt` }))).asks).toEqual([]);
  });

  it.each([
    ["the name of a file of secrets", `${DIR}\\비밀번호.xlsx`, "x", {}],
    ["the name of a sensitive paper", `${DIR}\\6월 급여.xlsx`, "x", {}],
    ["a word the deployment adds", `${DIR}\\두루미.xlsx`, "x", { look: { words: ["두루미"] } }],
    ["a key in the content", `${DIR}\\메모.txt`, "-----BEGIN PRIVATE KEY-----", {}],
    ["a key in two-byte letters", `${DIR}\\메모.txt`, [..."-----BEGIN PRIVATE KEY-----"].join("\0"), {}],
  ])("is a save or a new file that looks sensitive: %s", async (_what, path, text, more) => {
    const s = setup();
    const policy = { blocked: [], heldOnly: false, maxBytes: null, ...more };
    expect((await s.k.prepare(s.put(text, "pc_file_create", { path, policy }))).asks).toHaveLength(1);
    s.pc[path] = "old";
    expect((await s.k.prepare(s.put(text, "pc_file_save", { path, policy }))).asks).toHaveLength(1);
  });

  it("is once for all files past the limit that are planned together, whichever the answer", async () => {
    for (const yes of [true, false]) {
      const s = setup();
      const policy = { blocked: [], heldOnly: false, maxBytes: null, change: { askAbove: 1 } };
      const plan = async (n: string) => {
        const path = `${DIR}\\${n}.txt`;
        s.pc[path] ??= "old";
        const c = s.put("x", "pc_file_save", { path, readAs: sha(s.pc[path]!), policy });
        return { c, p: await s.k.prepare(c) };
      };
      await plan("a");
      const [b, c] = [await plan("b"), await plan("c")];
      expect([b.p.asks!.length, c.p.asks!.length]).toEqual([1, 1]);
      expect(b.p.asksNow!()).toHaveLength(1);
      if (yes) {
        await s.k.run(b.c, b.p, s.ctx(true));
        expect(c.p.asksNow!()).toEqual([]);
        expect((await plan("d")).p.asks).toEqual([]);
      } else {
        expect(() => c.p.asksNow!()).toThrow(Refused);
        const d = await plan("d");
        expect(() => d.p.asksNow!()).toThrow(Refused);
        // What it was changing already goes on.
        expect((await plan("a")).p.asksNow!()).toEqual([]);
      }
    }
  });

  it("is the first file past the limit, once, and a file the turn made does not count", async () => {
    const s = setup();
    const change = { policy: { blocked: [], heldOnly: false, maxBytes: null, change: { askAbove: 1 } } };
    const asks = async (path: string): Promise<number> => {
      const c = s.put("x", "pc_file_save", { path, readAs: sha(s.pc[path]!), ...change });
      const p = await s.k.prepare(c);
      await s.k.run(c, p, s.ctx(p.asks!.length > 0));
      return p.asks!.length;
    };
    for (const n of ["b", "c"]) s.pc[`${DIR}\\${n}.txt`] = n;
    await s.run(s.put("mine", "pc_file_create", { path: `${DIR}\\새.txt`, ...change }));
    expect([await asks(`${DIR}\\새.txt`), await asks(AT), await asks(AT), await asks(`${DIR}\\b.txt`), await asks(`${DIR}\\c.txt`)]).toEqual([0, 0, 0, 1, 0]);
  });
});

describe("a move", () => {
  const TO = `${DIR}\\견적 최종.xlsx`;
  const moving = (s: ReturnType<typeof setup>, path: string, to: string, more: Record<string, unknown> = {}, turn = "t1") => s.call("pc_file_move", { path, to, ...more }, turn);

  it("puts the file under its new name unasked, records both, and goes back", async () => {
    const s = setup();
    const c = moving(s, AT, TO);
    expect((await s.k.prepare(c)).asks).toEqual([]);
    expect(await s.run(moving(s, AT, TO))).toEqual({ did: "moved", from: AT, path: TO, grant: "g-1" });
    expect(await s.run(moving(s, TO, AT, { undo: true }, "t2"))).toMatchObject({ did: "moved", path: AT });
    expect(s.pc).toEqual({ [AT]: "old" });
    expect(s.record).toEqual([{ act: "move", path: TO, from: AT }, { act: "move", path: AT, from: TO, note: "되돌림" }]);
  });

  it("is never onto another file, and an undo that finds one goes beside it", async () => {
    const s = setup();
    s.pc[TO] = "theirs";
    expect(await s.run(moving(s, AT, TO))).toEqual({ did: "stands" });
    expect(await s.run(moving(s, AT, TO, { undo: true }))).toMatchObject({ did: "moved", why: "stands", path: `${DIR}\\견적 최종 (되돌린 파일).xlsx` });
    expect(s.pc).toEqual({ [TO]: "theirs", [`${DIR}\\견적 최종 (되돌린 파일).xlsx`]: "old" });
  });

  it("tells that a program holds the file, and moves nothing", async () => {
    const s = setup({ held: 1 });
    expect(await s.run(moving(s, AT, TO))).toEqual({ did: "held" });
    expect([s.pc, s.record]).toEqual([{ [AT]: "old" }, []]);
  });

  it.each([
    ["gets a name that runs", "a.txt", "a.bat", "x", 1],
    ["ran before too", "a.bat", "b.bat", "x", 0],
    ["has the name of a sensitive paper", "6월 급여.xlsx", "a.xlsx", "x", 1],
    ["gets the name of a file of secrets", "a.txt", "비밀번호.txt", "x", 1],
    ["holds a key", "a.txt", "b.txt", "-----BEGIN PRIVATE KEY-----", 1],
  ])("is asked, or not, for a file that %s", async (_what, from, to, text, asks) => {
    const s = setup();
    s.pc[`${DIR}\\${from}`] = text;
    expect((await s.k.prepare(moving(s, `${DIR}\\${from}`, `${DIR}\\${to}`))).asks).toHaveLength(asks);
  });

  it("is counted apart from saves, a file moved again once, and one the turn made not at all", async () => {
    const s = setup();
    const change = { policy: { blocked: [], heldOnly: false, maxBytes: null, change: { askAbove: 1 } } };
    const asks = async (from: string, to: string): Promise<number> => {
      s.pc[`${DIR}\\${from}`] ??= "x";
      const c = moving(s, `${DIR}\\${from}`, `${DIR}\\${to}`, change);
      const p = await s.k.prepare(c);
      await s.k.run(c, p, s.ctx(p.asks!.length > 0));
      return p.asks!.length;
    };
    await s.run(s.put("x", "pc_file_save", change));
    await s.run(s.put("mine", "pc_file_create", { path: `${DIR}\\새.txt`, ...change }));
    expect([await asks("새.txt", "새2.txt"), await asks("새2.txt", "새3.txt"), await asks("a", "b"), await asks("b", "c"), await asks("d", "e"), await asks("f", "g")]).toEqual([0, 0, 0, 0, 1, 0]);
  });

  it("asks for changes where the place is open for reading, and moves nothing after a no", async () => {
    const s = setup({ reading: true, no: true });
    await expect(s.k.prepare(moving(s, AT, TO))).rejects.toBeInstanceOf(RefusedByPerson);
    expect(s.pc).toEqual({ [AT]: "old" });
  });
});

describe("a delete", () => {
  const del = (s: ReturnType<typeof setup>, path: string, more: Record<string, unknown> = {}) => s.call("pc_file_delete", { path, ...more });
  const back = (s: ReturnType<typeof setup>, deleted: unknown, conversation = "c") => s.call("pc_file_undelete", { deleted }, "t2", conversation);

  it("goes to the recycle bin unasked and comes back, for the conversation that did it alone", async () => {
    const s = setup();
    expect((await s.k.prepare(del(s, AT))).asks).toEqual([]);
    const d = await s.run(del(s, AT));
    expect(d).toMatchObject({ did: "deleted", path: AT, grant: "g-1" });
    expect(s.pc[AT]).toBeUndefined();
    await expect(s.k.prepare(back(s, d["deleted"], "another"))).rejects.toThrow("이 대화가 휴지통에");
    expect(await s.run(back(s, d["deleted"]))).toMatchObject({ did: "restored", path: AT });
    expect(s.pc).toEqual({ [AT]: "old" });
    await expect(s.k.prepare(back(s, d["deleted"]))).rejects.toThrow("이 대화가 휴지통에");
    expect(s.record).toEqual([{ act: "delete", path: AT }, { act: "restore", path: AT }]);
  });

  it("comes back beside a file that stands there since, and says when the recycle bin was emptied", async () => {
    const s = setup();
    const d = await s.run(del(s, AT));
    s.pc[AT] = "theirs";
    expect(await s.run(back(s, d["deleted"]))).toMatchObject({ did: "restored", why: "stands", path: `${DIR}\\견적 (되돌린 파일).xlsx` });
    expect(s.pc).toEqual({ [AT]: "theirs", [`${DIR}\\견적 (되돌린 파일).xlsx`]: "old" });
    const again = await s.run(del(s, AT));
    delete s.pc[`bin:${AT}`];
    expect(await s.run(back(s, again["deleted"]))).toEqual({ did: "gone" });
  });

  it("never deletes for good where there is no recycle bin", async () => {
    const s = setup({ noBin: true });
    expect(await s.run(del(s, AT))).toEqual({ did: "no-bin" });
    expect([s.pc, s.record]).toEqual([{ [AT]: "old" }, []]);
  });

  it("is asked for what looks sensitive, and past the limit once", async () => {
    const s = setup();
    const change = { policy: { blocked: [], heldOnly: false, maxBytes: null, change: { askAbove: 1 } } };
    const asks = async (name: string, text = "x"): Promise<number> => {
      s.pc[`${DIR}\\${name}`] = text;
      const c = del(s, `${DIR}\\${name}`, change);
      const p = await s.k.prepare(c);
      await s.k.run(c, p, s.ctx(p.asks!.length > 0));
      return p.asks!.length;
    };
    expect([await asks("6월 급여.xlsx"), await asks("b"), await asks("c"), await asks("d", "-----BEGIN PRIVATE KEY-----")]).toEqual([1, 1, 0, 1]);
  });
});

it("makes a new file only where none stands", async () => {
  const s = setup();
  expect(await s.run(s.put("new", "pc_file_create"))).toEqual({ did: "stands" });
  expect(await s.run(s.put("new", "pc_file_create", { path: `${DIR}\\새.txt` }))).toMatchObject({ did: "created", path: `${DIR}\\새.txt` });
  expect(s.pc).toEqual({ [AT]: "old", [`${DIR}\\새.txt`]: "new" });
});

it("changes nothing where the deployment lets files only be read", async () => {
  const s = setup();
  const policy = { blocked: [], heldOnly: false, maxBytes: null, change: { readingOnly: true } };
  for (const tool of ["pc_file_save", "pc_file_create"]) await expect(s.k.prepare(s.put("new", tool, { policy }))).rejects.toThrow(READING_ONLY());
  await expect(s.k.prepare(s.call("pc_file_move", { path: AT, to: `${DIR}\\b.xlsx`, policy }))).rejects.toThrow(READING_ONLY());
  for (const [tool, args] of [["pc_file_delete", { path: AT }], ["pc_file_undelete", { deleted: "d" }]] as const) await expect(s.k.prepare(s.call(tool, { ...args, policy }))).rejects.toThrow(READING_ONLY());
  await expect(s.k.prepare(s.call("pc_file_undo", { version: "v", readAs: sha("x"), policy }))).rejects.toThrow(READING_ONLY());
});

it("opens a file in this PC's program, but none that runs", async () => {
  const s = setup();
  s.pc[`${DIR}\\a.txt`] = "MZ...";
  expect(await s.run(s.call("pc_file_open", { path: AT }))).toEqual({ did: "opened" });
  for (const path of [`${DIR}\\a.txt`]) await expect(s.k.prepare(s.call("pc_file_open", { path }))).rejects.toThrow(RUNS());
  expect(s.opened).toEqual([AT]);
});
