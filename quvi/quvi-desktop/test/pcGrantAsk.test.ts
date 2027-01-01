// boundary — what this PC offers stands in the app's window only, the conversation learns no more than what was granted, and only
// what the window showed can be granted.
//
// Rule: PCF-I18, PCF-I19, PCF-I20, PCF-I21, BND-A3
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { askArgs, NO_POLICY } from "../src/core/pcFileArgs";
import { grantFor } from "../src/core/pcGrants";
import { type Hit, offers, offerWords } from "../src/core/pcOffer";
import { NONE_GRANTED, NOT_FOR_CHANGES, PcGrantAsk } from "../src/main/pcFiles/pcGrantAsk";
import { PcGrants } from "../src/main/pcFiles/pcGrants";
import type { Seen } from "../src/main/pcFiles/pcFiles";
import { type PendingCall, RefusedByPerson } from "../src/main/relay/callKinds";
import type { PcGrantInput, PcGrantState } from "../src/shared/local";

const HOME = "C:\\Users\\kim";
const hit = (path: string, folder = false): Hit => ({ path, folder, modified: 0 });
const from = { recent: [], before: [], named: [], wide: [HOME, `${HOME}\\Desktop`], want: null, now: 1e13 };

describe("what is offered", () => {
  it.each([
    ["7월 견적서를 찾아", ["7월", "견적서", "찾아"]],
    ["최근 문서 파일", []],
    ["D:\\영업\\견적.xlsx", ["영업", "견적"]],
  ])("the words of %s", (look, words) => {
    expect(offerWords(look)).toEqual(words);
  });

  it("is the folder more of the words lead to, and not each one inside it", () => {
    const hits = [hit("D:\\견적", true), hit("D:\\견적\\견적 1.xlsx"), hit("D:\\견적\\옛 견적", true), hit("D:\\영업\\7월 견적\\a 견적.xlsx"), hit("D:\\기타\\견적.txt")];
    expect(offers({ ...from, words: ["7월", "견적"], hits }).map((o) => o.path)).toEqual(["D:\\영업\\7월 견적", "D:\\견적", "D:\\기타"]);
  });

  it("is the file itself where its folder is the whole desktop, or a file is wanted", () => {
    const hits = [hit(`${HOME}\\Desktop\\견적.xlsx`)];
    expect(offers({ ...from, words: ["견적"], hits })).toEqual([{ path: `${HOME}\\Desktop\\견적.xlsx`, kind: "file", why: "name" }]);
    expect(offers({ ...from, words: ["견적"], want: "file", hits: [hit("D:\\a\\견적.xlsx"), hit("D:\\견적", true)] }).map((o) => o.path)).toEqual(["D:\\a\\견적.xlsx"]);
  });
});

describe("the window that asks", () => {
  let dir: string;
  beforeEach(() => void (dir = mkdtempSync(join(tmpdir(), "pc-ask-"))));
  afterEach(() => rmSync(dir, { recursive: true, force: true }));

  const call = (conversation = "c", ms = 60_000): PendingCall => ({
    id: "1", domain: "", tool: "pc_place_ask", args: {}, conversation: { id: conversation, title: "대화" }, createdAt: "", expiresAt: new Date(Date.now() + ms).toISOString(),
  });
  const args = (o: Record<string, unknown> = {}) =>
    askArgs({ look: "견적", why: "합계를 내려고", said: "견적 정리해 줘", changes: false, about: { server: "https://quring.example", model: "m", viewers: [] }, policy: NO_POLICY, ...o });

  type Request = (name: string) => Promise<PcGrantState>;
  function setup(o: { hits?: Hit[]; blocked?: string[]; choose?: string[]; withdrawn?: () => string[]; answer: (i: PcGrantInput, request: Request) => unknown }) {
    const grants = new PcGrants({ file: join(dir, "g.json"), who: () => "me", ended: () => {} });
    const shown: PcGrantInput[] = [];
    const granted = vi.fn();
    const hits = o.hits ?? [hit("D:\\견적", true), hit("D:\\인사\\견적", true)];
    const seen = async (path: string): Promise<Seen> =>
      o.blocked?.includes(path) ? { why: "closed" } : path === "C:\\" ? { why: "wide" } : { why: null, path, folder: !path.includes("."), ids: ["own", "parent"] };
    const ask = new PcGrantAsk({
      files: {
        seen,
        hits: async () => ({ hits, now: { desktop: `${HOME}\\Desktop`, documents: null, downloads: null, pc: { home: HOME, homes: "C:\\Users", appData: "", system: [], ownNames: [] } } as never }),
      },
      grants,
      open: (input, opts) => {
        shown.push(input);
        let close!: () => void;
        const closed = new Promise<null>((end) => (close = () => end(null)));
        const answer = Promise.resolve(o.answer(input, opts.onRequest as Request));
        return { result: Promise.race([answer, closed]), isOpen: () => true, close, focus: () => {}, onClosed: () => {} };
      },
      choose: async () => o.choose ?? [],
      recent: async () => [],
      hearEnded: async () => grants.withdrawn(o.withdrawn?.() ?? []),
      granted,
    });
    return { ask, grants, shown, granted };
  }
  const first = (i: PcGrantInput) => ({ places: [i.offers[0]!.path], subfolders: true, scope: "conversation" });

  it("grants what was ticked, with the folder's own identity", async () => {
    const s = setup({ answer: first });
    expect(await s.ask.ask(call(), args())).toMatchObject([{ place: { path: "D:\\견적", id: "own" }, kind: "folder", scope: "conversation", conversation: "c", changes: false }]);
    expect(s.granted).toHaveBeenCalledTimes(1);
    expect(s.shown[0]).toMatchObject({ said: "견적 정리해 줘", why: "합계를 내려고", server: "https://quring.example", model: "m" });
  });

  it("reads by the new grant when a standing one was withdrawn in a conversation and the place is opened for this one", async () => {
    const over: string[] = [];
    let scope = "standing";
    const s = setup({ hits: [hit("D:\\견적", true)], withdrawn: () => over, answer: (i) => ({ ...first(i), scope }) });
    const [standing] = await s.ask.ask(call(), args());
    over.push(standing!.id);
    scope = "conversation";
    const [anew] = await s.ask.ask(call(), args());
    expect(s.shown.at(-1)!.offers.map((o) => o.path)).toEqual(["D:\\견적"]);
    const file = { finalPath: "D:\\견적\\a.xlsx", folder: false, ids: ["f", "own"] } as unknown as Parameters<typeof grantFor>[0];
    expect(grantFor(file, s.grants.of("c", NO_POLICY.grant))?.id).toBe(anew!.id);
  });

  it("asks for changes in the very place that is open for reading, once for all that wait, as long as it was open", async () => {
    let ask = first;
    const s = setup({ hits: [hit("D:\\견적", true)], answer: (i) => ask(i) });
    const [reading] = await s.ask.ask(call(), args());
    ask = () => null as never;
    const changes = args({ changes: true });
    await expect(s.ask.forChanges(call(), changes, reading!)).rejects.toThrow(NOT_FOR_CHANGES());
    ask = first;
    const [[one], [two]] = await Promise.all([s.ask.forChanges(call(), changes, reading!), s.ask.forChanges(call(), changes, reading!)]);
    expect(s.shown).toHaveLength(3);
    expect(s.shown[2]).toMatchObject({ changes: true, scope: "conversation", offers: [{ path: "D:\\견적", why: "reading" }] });
    expect([one!.changes, two!.id]).toEqual([true, one!.id]);
    expect(s.grants.of("c", NO_POLICY.grant)).toHaveLength(1);
  });

  it("says the same words whether something was offered or not", async () => {
    const no = async (hits: Hit[]) => setup({ hits, answer: () => null }).ask.ask(call(), args()).catch((e: unknown) => e);
    const [some, none] = [await no([hit("D:\\견적", true)]), await no([])];
    expect(some).toBeInstanceOf(RefusedByPerson);
    expect([(some as Error).message, (none as Error).message]).toEqual([NONE_GRANTED(), NONE_GRANTED()]);
  });

  it("does not show a blocked place, and gives none for a path it did not show", async () => {
    const s = setup({ blocked: ["D:\\인사\\견적"], answer: () => ({ places: ["D:\\인사\\견적", "C:\\"], subfolders: true, scope: "standing" }) });
    await expect(s.ask.ask(call(), args())).rejects.toThrow(NONE_GRANTED());
    expect(s.shown[0]!.offers.map((o) => o.path)).toEqual(["D:\\견적"]);
    expect(s.grants.all()).toEqual([]);
  });

  it("takes a place from the system's dialog, but not a whole drive or a blocked one", async () => {
    const s = setup({
      hits: [],
      blocked: ["D:\\막음"],
      choose: ["C:\\", "D:\\일\\a.xlsx"],
      answer: async (_i, request) => {
        const st = await request("folder");
        expect(st).toMatchObject({ added: ["D:\\일\\a.xlsx"], problem: expect.stringContaining("전체") as string });
        return { places: st.added, subfolders: true, scope: "standing" };
      },
    });
    // One file is known by its folder's identity: a program that saves puts a new file in its place.
    expect(await s.ask.ask(call(), args())).toMatchObject([{ place: { id: "parent" }, kind: "file", subfolders: false, scope: "standing", conversation: null }]);
  });

  it("does not offer again what the person left out, until they name it or another conversation asks", async () => {
    const s = setup({ answer: () => null });
    const offered = async (c: string, said: string | null) => {
      await s.ask.ask(call(c), args({ said })).catch(() => undefined);
      return s.shown.at(-1)!.offers.map((o) => o.path);
    };
    expect(await offered("c", null)).toHaveLength(2);
    expect(await offered("c", "다시 해 줘")).toEqual([]);
    expect(await offered("c", "견적 폴더 봐")).toHaveLength(2);
    expect(await offered("d", null)).toHaveLength(2);
  });

  it("offers the desktop again once the person calls it by the name they know, whatever its folder is called", async () => {
    const s = setup({ hits: [], answer: () => null });
    const offered = async (said: string) => {
      await s.ask.ask(call(), args({ look: "바탕화면", said })).catch(() => undefined);
      return s.shown.at(-1)!.offers.map((o) => o.path);
    };
    expect(await offered("정리해 줘")).toEqual([`${HOME}\\Desktop`]);
    expect(await offered("다운로드 봐 줘")).toEqual([]);
    expect(await offered("바탕화면 봐 줘")).toEqual([`${HOME}\\Desktop`]);
  });

  it("does not offer what is open already, and closes when the call runs out", async () => {
    const s = setup({ answer: first });
    await s.ask.ask(call(), args());
    await s.ask.ask(call(), args());
    expect(s.shown[1]!.offers.map((o) => o.path)).toEqual(["D:\\인사\\견적"]);
    const late = setup({ answer: () => new Promise(() => {}) });
    await expect(late.ask.ask(call("e", 30), args())).rejects.toThrow(NONE_GRANTED());
  });
});
