import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { KeyElsewhere, KeyElsewhereOnMac, KeyHere, type KeyInput, parseVoiceKey } from "../src/core/voiceKey";
import { parseVoiceShown, viewOf, viewOfSpoken, voicePlace, voiceResized, voiceSize } from "../src/core/voiceShown";

// The claims: the app learns of the one key the person chose and of no other; a tap and a hold are told apart in the app's own window
// and in another one, where the system never says that the key was let go.
// Rule: SHL-C24

beforeEach(() => void vi.useFakeTimers());
afterEach(() => void vi.useRealTimers());

describe("the key as it is written", () => {
  it("is what Electron registers and the window compares with", () => {
    expect(parseVoiceKey("Ctrl+Shift+Space")).toEqual({ accelerator: "Control+Shift+Space", ctrl: true, alt: false, shift: true, meta: false, code: "Space" });
    expect(parseVoiceKey("Alt+Q")).toMatchObject({ accelerator: "Alt+Q", code: "KeyQ" });
    expect(parseVoiceKey("Ctrl+1")).toMatchObject({ code: "Digit1" });
    expect(parseVoiceKey("F9")).toMatchObject({ accelerator: "F9" });
    expect(parseVoiceKey("Ctrl+F6")).toMatchObject({ accelerator: "Control+F6" });
  });

  it("never takes a plain letter, a space or a made-up name from every program", () => {
    for (const bad of ["", "F6", "Space", "A", "Shift+A", "Shift+Space", "Ctrl", "Ctrl+", "Ctrl+Ctrl+A", "Hyper+A", "Ctrl+Escape", "ctrl+a"]) expect(parseVoiceKey(bad), bad).toBeNull();
  });
});

describe("in the app's own window", () => {
  const stroke = (type: string, code: string, o: Partial<KeyInput> = {}): KeyInput => ({ type, code, isAutoRepeat: false, control: true, alt: false, shift: true, meta: false, ...o });
  const at = () => {
    const told: string[] = [];
    return { told, key: new KeyHere(parseVoiceKey("Ctrl+Shift+Space")!, (p) => told.push(p)) };
  };

  it("a short press is a tap and a longer one a hold", () => {
    const { told, key } = at();
    key.feed(stroke("keyDown", "Space"));
    vi.advanceTimersByTime(200);
    key.feed(stroke("keyUp", "Space"));
    vi.advanceTimersByTime(1_000);
    expect(told).toEqual(["down", "up"]);
    key.feed(stroke("keyDown", "Space"));
    vi.advanceTimersByTime(400);
    key.feed(stroke("keyDown", "Space", { isAutoRepeat: true }));
    key.feed(stroke("keyUp", "Space"));
    expect(told.slice(2)).toEqual(["down", "held", "up"]);
  });

  it("letting go of Ctrl first, or leaving the window, ends it once", () => {
    const { told, key } = at();
    key.feed(stroke("keyDown", "Space"));
    key.feed(stroke("keyUp", "ControlLeft", { control: false }));
    key.feed(stroke("keyUp", "Space", { control: false }));
    expect(told).toEqual(["down", "up"]);
    key.feed(stroke("keyDown", "Space"));
    key.letGo();
    key.letGo();
    expect(told).toEqual(["down", "up", "down", "up"]);
  });

  it("any other key is not told of", () => {
    const { told, key } = at();
    for (const i of [stroke("keyDown", "KeyA"), stroke("keyDown", "Space", { shift: false }), stroke("keyDown", "Space", { alt: true }), stroke("keyUp", "Space")]) key.feed(i);
    expect(told).toEqual([]);
  });
});

describe("in another window", () => {
  const at = () => {
    const told: [string, number][] = [];
    const from = Date.now();
    return { told, key: new KeyElsewhere((p) => told.push([p, Date.now() - from])) };
  };

  // The person's own setting of the keyboard: the first repeat after 250 to 1000 ms, then every 33 to 400 ms.
  it.each([[250, 33], [500, 33], [1_000, 400]])("repeats after %i ms, every %i ms: held until they stop", (first, every) => {
    const { told, key } = at();
    key.pressed();
    vi.advanceTimersByTime(first);
    for (let i = 0; i < 10; i++) {
      key.pressed();
      vi.advanceTimersByTime(every);
    }
    vi.advanceTimersByTime(1_000);
    expect(told.map(([p]) => p)).toEqual(["down", "held", "up"]);
    // The last press came one `every` before; the end is known within half a second of it.
    expect(told[2]![1] - (first + 9 * every)).toBeLessThanOrEqual(500);
  });

  it("no repeat: a tap", () => {
    const { told, key } = at();
    key.pressed();
    vi.advanceTimersByTime(2_000);
    expect(told.map(([p]) => p)).toEqual(["down", "up"]);
  });
});

describe("in another window on macOS, which tells of the press once", () => {
  const at = () => {
    const told: string[] = [];
    const watches: { saw: (isDown: boolean) => void; isStopped: boolean }[] = [];
    const key = new KeyElsewhereOnMac((p) => told.push(p), (saw) => {
      const watch = { saw, isStopped: false };
      watches.push(watch);
      return () => void (watch.isStopped = true);
    });
    return { told, watches, key };
  };

  it("modifiers down for long are a hold, which ends as they are let go", () => {
    const { told, watches, key } = at();
    key.pressed();
    vi.advanceTimersByTime(150);
    watches[0]!.saw(true);
    vi.advanceTimersByTime(199);
    expect(told).toEqual(["down"]);
    vi.advanceTimersByTime(1);
    expect(told).toEqual(["down", "held"]);
    vi.advanceTimersByTime(60_000);
    watches[0]!.saw(false);
    expect(told).toEqual(["down", "held", "up"]);
    expect(watches[0]!.isStopped).toBe(true);
  });

  it("let go soon, or before the watch began however late that was, is a tap", () => {
    const { told, watches, key } = at();
    key.pressed();
    watches[0]!.saw(true);
    vi.advanceTimersByTime(200);
    watches[0]!.saw(false);
    key.pressed();
    vi.advanceTimersByTime(900);
    watches[1]!.saw(false);
    vi.advanceTimersByTime(5_000);
    expect(told).toEqual(["down", "up", "down", "up"]);
  });

  it("a watch that says nothing leaves a tap", () => {
    const { told, watches, key } = at();
    key.pressed();
    vi.advanceTimersByTime(5_000);
    expect(told).toEqual(["down", "up"]);
    expect(watches[0]!.isStopped).toBe(true);
  });

  it("pressed again with the modifiers still down ends the press before, and coming back to the app ends a hold once", () => {
    const { told, watches, key } = at();
    key.pressed();
    watches[0]!.saw(true);
    key.pressed();
    expect(told).toEqual(["down", "up", "down"]);
    watches[1]!.saw(true);
    vi.advanceTimersByTime(400);
    key.letGo();
    key.letGo();
    expect(told.slice(2)).toEqual(["down", "held", "up"]);
    expect(watches.map((w) => w.isStopped)).toEqual([true, true]);
  });
});

describe("the small window", () => {
  it("draws words only, the newest when they are many, and nothing of an unknown state", () => {
    expect(parseVoiceShown({ state: "speaking", words: "말하는 중", person: 7, model: "가".repeat(500) + "끝" })).toEqual({ state: "speaking", words: "말하는 중", person: "", model: "가".repeat(399) + "끝" });
    for (const bad of [null, "speaking", { state: "off" }, {}]) expect(parseVoiceShown(bad)).toBeNull();
  });

  it("draws the shape the console names, and by its state alone what it names wrongly or not at all", () => {
    const said = { state: "thinking", words: "연결하는 중", person: "", model: "" };
    expect(parseVoiceShown({ ...said, shape: "opening" })).toEqual({ ...said, shape: "opening" });
    for (const shape of [undefined, "muted", 7]) expect(parseVoiceShown({ ...said, shape })).toEqual(said);
  });

  it("draws the person's work, no more of it than has a line, and nothing of what is not a word", () => {
    const row = (id: unknown) => ({ id, title: `작업 ${String(id)}`, doing: "읽는 중", since: 1 });
    const view = { words: "듣는 중", logo: "마이크 끄기", mic: { label: "마이크 끄기", isClosed: false }, end: "보이스 끝내기", open: "창 열기", waits: { text: "배포", note: "승인 대기 1건", few: "승인 1" }, running: [row(7), row("a"), row("b"), { ...row("c"), since: "x" }, row("d")], runningFew: "작업 4", more: "외 1건", ended: { id: 7, title: "끝" } };
    const drawn = parseVoiceShown({ state: "listening", words: "듣는 중", view })?.view;
    expect(drawn).toMatchObject({ words: "듣는 중", person: "", alert: "", open: "창 열기", waits: view.waits, more: "외 1건", ended: null });
    expect(drawn?.running).toEqual([row("a"), row("b"), { id: "c", title: "작업 c", doing: "읽는 중" }]);
  });

  it("without work, from a console that tells of none and while words go into another window, it is as low as the voice alone", () => {
    const old = parseVoiceShown({ state: "listening", words: "듣는 중", person: "안녕", model: "" })!;
    expect(viewOf(old)).toMatchObject({ words: "듣는 중", person: "안녕", mic: null, running: [], waits: null });
    const spoken = viewOfSpoken({ state: "closed", words: "창에 넣지 못했습니다", text: "안녕", copy: true });
    expect(spoken).toMatchObject({ model: "안녕", copy: { isDone: false }, end: null });
    for (const view of [viewOf(old), spoken]) expect(voiceSize(view)).toEqual({ width: 380, height: 104 });
  });

  it("stands in the bottom right of the screen the person works on, and grows upwards from where they put it", () => {
    const area = { x: 1920, y: 0, width: 1600, height: 900 };
    expect(voicePlace(area, { width: 380, height: 104 })).toEqual({ x: 3116, y: 772, width: 380, height: 104 });
    expect(voiceResized({ x: 2000, y: 700, width: 380, height: 104 }, area, { width: 380, height: 250 })).toEqual({ x: 2000, y: 554, width: 380, height: 250 });
    expect(voiceResized({ x: 2000, y: 20, width: 380, height: 104 }, area, { width: 380, height: 250 }).y).toBe(0);
  });
});
