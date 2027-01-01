import { EventEmitter } from "node:events";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MainWindow } from "../src/main/window";

// The claims: the voice's key is always listened for in exactly one place, the page while it has the keyboard and the system otherwise,
// so also in the main window's other views; it lasts until the page that named it is gone; a press in the small window opens no
// conversation it has no line for; and a hold of its logo is ended exactly once, also when the window goes under it.
// Rule: SHL-C24

const pc = vi.hoisted(() => ({ keys: new Map<string, () => void>(), press: (_e: unknown, _what: unknown) => {}, overAll: null as unknown, small: null as null | { bounds: { x: number; y: number; width: number; height: number }; webContents: EventEmitter } }));
vi.mock("electron", () => ({
  BrowserWindow: class {
    bounds = { x: 0, y: 0, width: 0, height: 0 };
    visible = false;
    webContents = Object.assign(new EventEmitter(), { setWindowOpenHandler: () => {}, send: () => {} });
    constructor() {
      pc.small = this;
    }
    on() {}
    isDestroyed = () => false;
    isVisible = () => this.visible;
    showInactive = () => void (this.visible = true);
    hide = () => void (this.visible = false);
    setAlwaysOnTop() {}
    setVisibleOnAllWorkspaces = (_on: boolean, how: unknown) => void (pc.overAll = how);
    getBounds = () => this.bounds;
    setBounds = (b: typeof this.bounds) => void (this.bounds = b);
    loadFile = async () => void this.webContents.emit("did-finish-load");
  },
  globalShortcut: { register: (key: string, cb: () => void) => !!pc.keys.set(key, cb), unregister: (key: string) => pc.keys.delete(key) },
  ipcMain: { on: (_channel: string, cb: typeof pc.press) => void (pc.press = cb) },
  screen: { getCursorScreenPoint: () => ({ x: 0, y: 0 }), getDisplayNearestPoint: () => ({ workArea: AREA }), getDisplayMatching: () => ({ workArea: AREA }) },
  session: { fromPartition: () => ({}) },
}));
const watched = vi.hoisted(() => ({ keys: [] as string[], saw: (_isDown: boolean) => {} }));
vi.mock("../src/main/macModifiers", () => ({
  watchModifiers: (key: { accelerator: string }, saw: typeof watched.saw) => {
    watched.keys.push(key.accelerator);
    watched.saw = saw;
    return () => {};
  },
}));
vi.mock("../src/main/config", () => ({ LOCAL_PARTITION: "quring-local" }));
const { Voice } = await import("../src/main/voice");

const KEY = "Control+Shift+Space";
const AREA = { x: 0, y: 0, width: 1600, height: 900 };

function main(platform: NodeJS.Platform = "win32") {
  const at = { window: true, page: true };
  const told: unknown[] = [];
  const win = Object.assign(new EventEmitter(), { isDestroyed: () => false, isFocused: () => at.window, isMinimized: () => false, isVisible: () => true });
  const page = Object.assign(new EventEmitter(), {
    isDestroyed: () => false,
    isFocused: () => at.page,
    setBackgroundThrottling: () => {},
    executeJavaScript: async () => 0,
    send: (_channel: string, event: unknown) => void told.push(event),
  });
  const show = vi.fn();
  const voice = new Voice({ win, webContents: page, show } as unknown as MainWindow, platform);
  voice.setKey("Ctrl+Shift+Space");
  return { at, told, win, page, voice, show };
}

beforeEach(() => pc.keys.clear());

describe("where the key is listened for", () => {
  it("the page while it has the keyboard, the system in the window's other views and in other windows", async () => {
    const { at, told, win, page } = main();
    expect(pc.keys.has(KEY)).toBe(false);

    at.page = false;
    page.emit("blur");
    expect(pc.keys.has(KEY)).toBe(true);
    pc.keys.get(KEY)!();
    await vi.waitFor(() => expect(told).toContainEqual({ what: "down" }));

    at.page = true;
    page.emit("focus");
    expect(pc.keys.has(KEY)).toBe(false);
    expect(told.at(-1)).toEqual({ what: "up" });

    at.window = false;
    win.emit("blur");
    expect(pc.keys.has(KEY)).toBe(true);
  });
});

describe("the key held in another window", () => {
  const away = (platform: NodeJS.Platform, key: string) => {
    const m = main(platform);
    m.voice.setKey(key);
    m.at.window = false;
    m.win.emit("blur");
    watched.keys.length = 0;
    return m;
  };

  it.each([["Ctrl+Shift+X", "Control+Shift+X"], ["Meta+E", "Super+E"]])("on macOS %s ends as its modifiers are let go", async (key, accelerator) => {
    const { told } = away("darwin", key);
    pc.keys.get(accelerator)!();
    expect(watched.keys).toEqual([accelerator]);
    watched.saw(true);
    await vi.waitFor(() => expect(told).toEqual([{ what: "down" }, { what: "held" }]));
    watched.saw(false);
    expect(told.at(-1)).toEqual({ what: "up" });
  });

  it.each([["darwin", "F9", "F9"], ["win32", "Ctrl+Shift+X", "Control+Shift+X"]] as const)("on %s nothing is watched for %s", (platform, key, accelerator) => {
    away(platform, key);
    pc.keys.get(accelerator)!();
    expect(watched.keys).toEqual([]);
  });
});

describe("how long the key lasts", () => {
  const away = () => {
    const m = main();
    m.at.window = false;
    m.win.emit("blur");
    return m;
  };

  it("a navigation that leaves the page as it is does not end it", () => {
    const { page } = away();
    page.emit("did-start-navigation", { isMainFrame: true, isSameDocument: false });
    page.emit("did-fail-load", {}, -3, "ERR_ABORTED", "https://quring.example/file", true);
    page.emit("did-fail-load", {}, -105, "ERR_NAME_NOT_RESOLVED", "https://app.example/", false);
    expect(pc.keys.has(KEY)).toBe(true);
  });

  it.each([
    ["another page", ["did-navigate"]],
    ["an error page", ["did-fail-load", {}, -105, "ERR_NAME_NOT_RESOLVED", "https://quring.example/", true]],
    ["a page that crashed", ["render-process-gone"]],
  ] as [string, [string, ...unknown[]]][])("%s ends it", (_what, [event, ...args]) => {
    const { page } = away();
    page.emit(event, ...args);
    expect(pc.keys.has(KEY)).toBe(false);
  });
});

describe("the small window", () => {
  const row = (id: string) => ({ id, title: id, doing: "" });
  const away = () => {
    const m = main();
    m.at.window = false;
    m.voice.show({ state: "listening", view: { words: "듣는 중", running: [row("w1")] } });
    const press = (what: unknown) => pc.press({ sender: pc.small!.webContents, senderFrame: { parent: null, url: "file:///voice.html" } }, what);
    m.told.length = 0;
    return { ...m, press };
  };
  const held = async () => {
    const m = away();
    m.press("down");
    await vi.waitFor(() => expect(m.told).toEqual([{ what: "down" }]));
    m.press("held");
    expect(m.told.splice(0)).toEqual([{ what: "down" }, { what: "held" }]);
    return m;
  };

  // 2026-12-30: once the small window had shown, the app was gone from the Mac's Dock as if it had quit.
  it("on a Mac it stands over full-screen programs and leaves the app in the Dock", () => {
    const { at, voice } = main("darwin");
    at.window = false;
    voice.show({ state: "listening", view: { words: "듣는 중", running: [] } });
    expect(pc.overAll).toEqual({ visibleOnFullScreen: true, skipTransformProcessType: true });
  });

  it("its logo let go after a hold ends the hold, and a tap is a tap", async () => {
    const { press, told } = await held();
    press("up");
    expect(told).toEqual([{ what: "up" }]);
    press("mic");
    await vi.waitFor(() => expect(told).toEqual([{ what: "up" }, { what: "mic" }]));
  });

  // An end the page knows no hold for would be a tap to it, and turn the microphone the other way.
  it.each([
    ["the person comes back to the main window", ({ at, win }) => { at.window = true; win.emit("focus"); }],
    ["the voice ends", ({ voice }) => voice.show(null)],
    ["words are spoken into another program", ({ voice }) => voice.dictation({ state: "hearing", words: "", text: "", copy: false })],
    ["the window's page crashes", () => pc.small!.webContents.emit("render-process-gone")],
  ] as [string, (m: ReturnType<typeof away>) => void][])("a hold ends once when %s", async (_when, goes) => {
    const m = await held();
    goes(m);
    expect(m.told).toEqual([{ what: "up" }]);
    m.voice.dictation(null);
    m.press("up");
    expect(m.told).toEqual([{ what: "up" }]);
  });

  it("a hold is not told to a page that never heard of it, nor begun in a window that is gone", async () => {
    const { page, told, press } = await held();
    page.emit("did-navigate");
    press("up");
    press("held");
    press("up");
    expect(told).toEqual([]);
  });

  it("one that is pressed brings the main window forward and names its conversation; any other name does nothing", () => {
    const { press, told, show } = away();
    for (const what of [{ work: "w2" }, { work: 1 }, "w1", null]) press(what);
    expect(show).not.toHaveBeenCalled();
    press({ work: "w1" });
    expect(show).toHaveBeenCalledOnce();
    expect(told).toEqual([{ what: "work", work: "w1" }]);
  });

  it("more of them make it higher, with its lower edge where it was", () => {
    const { voice } = away();
    const { y, height } = pc.small!.bounds;
    voice.show({ state: "listening", view: { words: "듣는 중", running: [row("w1"), row("w2")] } });
    expect(pc.small!.bounds.height).toBe(height + 44);
    expect(pc.small!.bounds.y).toBe(y - 44);
  });
});
