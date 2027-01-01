import { EventEmitter } from "node:events";
import type { BrowserWindow, MenuItemConstructorOptions, Session } from "electron";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

// Purpose: incident — 2026-12-31: a person pressed Ctrl+W to close a tab of the Canvas and the app's window went.
// The claims: Ctrl+W never closes the main window, whatever its page answers; any other window goes with it unless its page took the
// key; and no second row of the menu holds that key.
// Rule: SHL-C34

const pc = vi.hoisted(() => ({ menu: [] as unknown[], ipc: null as unknown as EventEmitter, asks: false }));
vi.mock("electron", async () => {
  const { EventEmitter: Emitter } = await import("node:events");
  pc.ipc = new Emitter();
  return {
    app: { setAboutPanelOptions: () => {} },
    BrowserWindow: { getFocusedWindow: () => null },
    ipcMain: pc.ipc,
    Menu: { buildFromTemplate: (t: unknown[]) => t, setApplicationMenu: (t: unknown[]) => void (pc.menu = t) },
  };
});
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example" }));
vi.mock("../src/main/frame", () => ({ pageOf: (w: { page: unknown }) => w.page }));
vi.mock("../src/main/localWindow", () => ({ askHasKeyboard: () => pc.asks }));
const { closeTab } = await import("../src/main/closeTab");
const { installAppMenu } = await import("../src/main/appMenu");
const { WebChannel } = await import("../src/shared/web");

const console_ = {} as Session;
type Answer = "took" | "left" | "none";

function windowOn(url: string, answer: Answer, session: Session = console_) {
  const page = {
    session,
    getURL: () => url,
    send: vi.fn((_channel: string, n: number) => {
      if (answer !== "none") pc.ipc.emit(WebChannel.closeTabAnswer, { sender: page, senderFrame: { parent: null } }, n, answer === "took");
    }),
  };
  const close = vi.fn();
  return { win: { page, close, isDestroyed: () => false } as unknown as BrowserWindow, close, send: page.send };
}
const CHAT = "https://quring.example/session/c1";
const main = windowOn(CHAT, "took");

beforeEach(() => {
  vi.useFakeTimers();
  pc.asks = false;
});
afterEach(() => void vi.useRealTimers());

async function press(w: ReturnType<typeof windowOn>, mainWindow = main) {
  const done = closeTab(w.win, mainWindow.win, console_);
  await vi.advanceTimersByTimeAsync(5000);
  await done;
  return w.close.mock.calls.length > 0;
}

it("★ never closes the main window: not when its page took the key, left it, is an older one, does not answer or did not load", async () => {
  for (const w of [windowOn(CHAT, "took"), windowOn(CHAT, "left"), windowOn(CHAT, "none"), windowOn("chrome-error://chromewebdata/", "none")])
    expect(await press(w, w)).toBe(false);
});

it("closes another window only when its page has no use for the key", async () => {
  expect(await press(windowOn(CHAT, "took"))).toBe(false);
  expect(await press(windowOn(CHAT, "none"))).toBe(false);
  expect(await press(windowOn(CHAT, "left"))).toBe(true);
});

it("closes one of the app's own windows without asking its page", async () => {
  const own = windowOn("file:///app/login.html", "took", {} as Session);
  expect(await press(own)).toBe(true);
  expect(own.send).not.toHaveBeenCalled();
});

it("does nothing under an ask that has the keyboard", async () => {
  pc.asks = true;
  const w = windowOn(CHAT, "took");
  expect(await press(w, w)).toBe(false);
  expect(w.send).not.toHaveBeenCalled();
});

it("hears no answer from another page, nor from a frame in the page", async () => {
  const w = windowOn(CHAT, "none");
  const done = closeTab(w.win, main.win, console_);
  const n = w.send.mock.calls[0]![1];
  pc.ipc.emit(WebChannel.closeTabAnswer, { sender: {}, senderFrame: { parent: null } }, n, false);
  pc.ipc.emit(WebChannel.closeTabAnswer, { sender: (w.win as unknown as { page: unknown }).page, senderFrame: { parent: {} } }, n, false);
  await vi.advanceTimersByTimeAsync(5000);
  await done;
  expect(w.close).not.toHaveBeenCalled();
});

it.each(["win32", "darwin"] as const)("★ is the key of one row on %s, and closing the window has its own", (platform) => {
  const was = process.platform;
  Object.defineProperty(process, "platform", { value: platform });
  try {
    const none = () => {};
    const closes = vi.fn();
    installAppMenu({ newWindow: none, downloads: none, find: none, findNext: none, findPrevious: none, closeTab: closes });
    const menus = pc.menu as MenuItemConstructorOptions[];
    const rows = menus.flatMap((m) => (Array.isArray(m.submenu) ? m.submenu : []));
    // A `close` row without a key of its own gets Ctrl+W from Electron, and so does the one in its own window menu off macOS.
    const holds = rows.filter((r) => (r.accelerator ?? (r.role === "close" ? "CmdOrCtrl+W" : "")) === "CmdOrCtrl+W");
    expect(holds).toHaveLength(1);
    (holds[0]!.click as () => void)();
    expect(closes).toHaveBeenCalledOnce();
    expect(rows.filter((r) => r.role === "close").map((r) => r.accelerator)).toEqual(["CmdOrCtrl+Shift+W"]);
    expect(Array.isArray(menus.find((m) => m.role === "windowMenu")!.submenu)).toBe(platform !== "darwin");
  } finally {
    Object.defineProperty(process, "platform", { value: was });
  }
});
