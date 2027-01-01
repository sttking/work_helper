import { EventEmitter } from "node:events";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { MainWindow } from "../src/main/window";
import type { Spoken } from "../src/core/voiceShown";
import type { Voice } from "../src/main/voice";

// invariant — what a person says goes only into the window they began in; whatever does not go in stays to be copied, and what they
// threw away goes nowhere.
// Rule: SHL-C27

const pc = vi.hoisted(() => ({ keys: new Map<string, () => void>(), refused: false, own: null as unknown, copied: [] as string[] }));
vi.mock("electron", () => ({
  BrowserWindow: { getFocusedWindow: () => pc.own },
  clipboard: { writeText: (t: string) => pc.copied.push(t) },
  globalShortcut: { register: (k: string, cb: () => void) => !pc.refused && !!pc.keys.set(k, cb), unregister: (k: string) => pc.keys.delete(k) },
}));
const { Dictate } = await import("../src/main/dictate");

const KEY = "Control+Alt+D";

function app(answers: { where?: object; type?: object } = {}) {
  const told: { what: string }[] = [];
  const calls: [string[], string | undefined][] = [];
  const seen: { shown: Spoken | null; press: (w: "end" | "copy") => void } = { shown: null, press: () => {} };
  const page = Object.assign(new EventEmitter(), { isDestroyed: () => false, executeJavaScript: async () => 0, send: (_c: string, e: { what: string }) => void told.push(e) });
  const voice = { dictation: (s: Spoken | null) => void (seen.shown = s), onDictation: (cb: typeof seen.press) => void (seen.press = cb), level: () => {} };
  const helper = async (args: string[], text?: string) => {
    calls.push([args, text]);
    return JSON.stringify(args[0] === "where" ? (answers.where ?? { window: "7-42", process: 42, above: false }) : (answers.type ?? { typed: true }));
  };
  const dictate = new Dictate({ webContents: page } as unknown as MainWindow, voice as unknown as Voice, helper);
  dictate.setKey("Ctrl+Alt+D");
  const whats = () => told.map((t) => t.what);
  const settle = () => vi.advanceTimersByTimeAsync(0);
  const tap = async () => {
    pc.keys.get(KEY)!();
    await vi.advanceTimersByTimeAsync(1_200);
  };
  return { dictate, told, whats, calls, seen, page, settle, tap };
}

beforeEach(() => {
  vi.useFakeTimers();
  pc.keys.clear();
  Object.assign(pc, { refused: false, own: null, copied: [] });
});
afterEach(() => void vi.useRealTimers());

describe("the key", () => {
  it("a tap begins and the next ends it; Esc is taken only meanwhile", async () => {
    const a = app();
    expect(pc.keys.has("Escape")).toBe(false);
    await a.tap();
    expect(a.whats()).toEqual(["taken", "start"]);
    expect(pc.keys.has("Escape")).toBe(true);
    await a.tap();
    expect(a.whats()).toEqual(["taken", "start", "finish"]);
    await a.dictate.text({ text: "안녕하세요" });
    expect(a.calls).toEqual([[["where"], undefined], [["type", "7-42"], "안녕하세요"]]);
    expect(pc.keys.has("Escape")).toBe(false);
    await vi.advanceTimersByTimeAsync(2_000);
    expect(a.seen.shown).toBeNull();
    expect(a.dictate.holds()).toBe(false);
  });

  it("held down, it ends as the key is let go", async () => {
    const a = app();
    for (let ms = 0; ms < 2_000; ms += 40) {
      pc.keys.get(KEY)!();
      await vi.advanceTimersByTimeAsync(ms === 0 ? 500 : 40);
    }
    expect(a.whats()).toEqual(["taken", "start"]);
    await vi.advanceTimersByTimeAsync(600);
    expect(a.whats()).toEqual(["taken", "start", "finish"]);
  });

  it("ended before the page was told to begin, it waits for no answer", () => {
    const a = app();
    pc.keys.get(KEY)!();
    a.dictate["finish"]();
    expect(a.dictate.holds()).toBe(false);
    expect(a.seen.shown).toBeNull();
  });

  it("says that another program has it, and does nothing in the app's own window", async () => {
    pc.refused = true;
    expect(app().told).toEqual([{ what: "taken", taken: true }]);
    pc.refused = false;
    const a = app();
    pc.own = {};
    await a.tap();
    expect(a.whats()).toEqual(["taken", "here"]);
    expect(a.calls).toEqual([]);
  });

  it("with a system dialog of the app's own in front, nothing is listened to or put in", async () => {
    const a = app({ where: { window: `7-${process.pid}`, process: process.pid, above: false } });
    await a.tap();
    expect(a.whats().slice(-2)).toEqual(["cancel", "here"]);
    expect(a.seen.shown).toBeNull();
    await a.dictate.text({ text: "지우기" });
    expect(a.calls).toEqual([[["where"], undefined]]);
  });

  it("goes with the page that named it, and so does what was being said", async () => {
    const a = app();
    await a.tap();
    a.page.emit("did-navigate");
    expect(pc.keys.size).toBe(0);
    await a.dictate.text({ text: "늦은 글" });
    expect(a.calls).toHaveLength(1);
  });
});

describe("the text", () => {
  it.each([
    ["moved", { typed: false, why: "moved", some: false }, "말을 시작한 창이 아니어서 넣지 않았습니다"],
    ["put in partly", { typed: false, why: "moved", some: true }, "일부만 들어갔습니다. 전체 글은 여기에 있습니다"],
    ["no answer", {}, "일부만 들어갔습니다. 전체 글은 여기에 있습니다"],
  ])("%s: stays to be copied, and holds the app from a restart until it is copied", async (_n, type, words) => {
    const a = app({ type });
    await a.tap();
    await a.tap();
    await a.dictate.text({ text: "git log 를 보여 줘" });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(a.seen.shown).toMatchObject({ words, text: "git log 를 보여 줘", copy: true });
    expect(a.dictate.holds()).toBe(true);
    a.seen.press("copy");
    expect(pc.copied).toEqual(["git log 를 보여 줘"]);
    expect(a.dictate.holds()).toBe(false);
    expect(a.seen.shown).toMatchObject({ text: "git log 를 보여 줘", copy: true });
    a.seen.press("end");
    expect(a.seen.shown).toBeNull();
    expect(a.dictate.holds()).toBe(false);
  });

  it("closed without copying, it holds the app no longer; the next one left holds it again", async () => {
    const a = app({ type: { typed: false, why: "moved", some: false } });
    const leave = async () => {
      await a.tap();
      await a.tap();
      await a.dictate.text({ text: "남은 글" });
    };
    await leave();
    a.seen.press("end");
    expect(a.dictate.holds()).toBe(false);
    await leave();
    a.seen.press("copy");
    await leave();
    expect(a.dictate.holds()).toBe(true);
  });

  it("with a part missing is not put in", async () => {
    const a = app();
    await a.tap();
    await a.tap();
    await a.dictate.text({ text: "지우지 마", why: "받아쓰지 못했습니다." });
    expect(a.calls).toHaveLength(1);
    expect(a.seen.shown).toMatchObject({ words: "받아쓰지 못했습니다.", text: "지우지 마", copy: true });
  });

  it("thrown away with Esc goes nowhere, however late it comes", async () => {
    const a = app();
    await a.tap();
    await a.tap();
    pc.keys.get("Escape")!();
    expect(a.whats().at(-1)).toBe("cancel");
    await a.dictate.text({ text: "버린 말" });
    expect(a.calls).toHaveLength(1);
    expect(a.seen.shown).toBeNull();
  });

  it("a window that runs as administrator is told of at once, and nothing is listened to", async () => {
    const a = app({ where: { window: "7-42", process: 42, above: true } });
    await a.tap();
    expect(a.whats().at(-1)).toBe("cancel");
    expect(a.seen.shown?.words).toBe("관리자 권한으로 연 창에는 넣을 수 없습니다");
  });
});
