// Every window of the app: a title bar the app draws in the console's theme (static/titlebar.html), and the page under it. The
// window's own page is the title bar; what the window is for — the console, or one of the app's own pages — is a view that
// starts below it. So the bar is there before the page has loaded, when the server does not answer, and over a console from
// before it, and no page can draw on it or take the window's buttons away: the server gives its colours and nothing else.
//
// The buttons are the system's own, drawn over the bar's end (Windows, Linux) or its start (macOS), so Windows' snap layouts and
// macOS' full screen stay as in any window.
import path from "node:path";
import {
  app,
  BrowserWindow,
  type BrowserWindowConstructorOptions,
  ipcMain,
  type IpcMainEvent,
  Menu,
  nativeTheme,
  session,
  systemPreferences,
  type WebContents,
  WebContentsView,
} from "electron";
import type { WorkspaceStyle } from "@contracts/native";
import { AltTap, hex, inkOn, parseGround, TITLE_BAR, underTitleBar } from "../core/frame";
import { goesToPanel } from "../core/panel";
import { productName } from "../core/product";
import type { UpdateButton } from "../core/updateButton";
import { TitleBarChannel, type TitleBarState } from "../shared/titlebar";
import { LOCAL_PARTITION } from "./config";
import { keepLanguage, pageWords } from "./language";

/** A window waiting for its page is shown after this long all the same, so that a server that hangs leaves one to close. */
const SHOW_AT_LATEST_MS = 4000;
/** A page that does not answer whether it may be closed is closed after this long. */
const ANSWER_MS = 3000;

const mac = process.platform === "darwin";

export interface Framed {
  win: BrowserWindow;
  /** What the window is for: the page under the title bar. */
  page: WebContents;
  /** `cb` once the page has something to show, or has taken too long. */
  onceDrawn(cb: () => void): void;
}

export interface FrameOptions extends BrowserWindowConstructorOptions {
  /** The name on the title bar; the product's when absent. */
  name?: string;
  /** The page to put in it, when Electron made it already (window.open). */
  contents?: WebContents;
  /** Asked before the window closes: true hides it instead, the caller having done so. */
  stays?(): boolean;
  /** The window closes without asking its page. */
  leaving?(): boolean;
}

interface Kept extends Framed {
  name: string | null;
  style: WorkspaceStyle | null;
  asking: boolean;
  /** The person went to the title bar's button by key: the keyboard stays there. */
  onBar: boolean;
}

const frames = new Map<BrowserWindow, Kept>();
/** The page of each window that had the keyboard last, for when the window comes back to the front. */
const lastFocused = new WeakMap<BrowserWindow, WebContents>();

/** The version received, the same on every title bar, and what a press on it does. */
let update: UpdateButton | null = null;
let pressUpdate: () => void = () => undefined;

let quitting = false;
let installed = false;
function install(): void {
  if (installed) return;
  installed = true;
  app.on("before-quit", () => (quitting = true));
  const from = (e: IpcMainEvent): Kept | undefined => {
    const f = e.senderFrame;
    if (!f || f.parent !== null || !f.url.startsWith("file:")) return undefined;
    return [...frames.values()].find((k) => !k.win.isDestroyed() && k.win.webContents === e.sender);
  };
  ipcMain.on(TitleBarChannel.ground, (e, raw: unknown) => {
    const k = from(e);
    const ground = parseGround(raw);
    if (!k || !ground) return;
    k.win.setBackgroundColor(hex(ground));
    if (!mac) k.win.setTitleBarOverlay({ color: hex(ground), symbolColor: hex(inkOn(ground)), height: TITLE_BAR });
  });
  ipcMain.on(TitleBarChannel.update, (e) => {
    const k = from(e);
    if (!k || update === null) return;
    leaveBar(k);
    pressUpdate();
  });
  ipcMain.on(TitleBarChannel.leave, (e) => {
    const k = from(e);
    if (k) leaveBar(k);
  });
  ipcMain.on(TitleBarChannel.twice, (e) => {
    const win = from(e)?.win;
    if (!win || !mac) return;
    // What the person set for a title bar in 시스템 설정; macOS does not apply it to a bar of the app's own.
    const does = systemPreferences.getUserDefault("AppleActionOnDoubleClick", "string");
    if (does === "None") return;
    if (does === "Minimize") win.minimize();
    else if (win.isMaximized()) win.unmaximize();
    else win.maximize();
  });
}

function tell(k: Kept): void {
  if (k.win.isDestroyed()) return;
  const state: TitleBarState = { name: k.name ?? productName(), asking: k.asking, active: k.win.isFocused(), style: k.style, update };
  k.win.webContents.send(TitleBarChannel.state, state);
}

/** Every window's title bar offers `b`, those opened later too; null: nothing. */
export function offerUpdate(b: UpdateButton | null): void {
  update = b;
  for (const k of frames.values()) {
    if (b === null && k.onBar) leaveBar(k);
    tell(k);
  }
}

/** What a press on [업데이트] does; set once at start. */
export function onUpdatePressed(cb: () => void): void {
  pressUpdate = cb;
}

function leaveBar(k: Kept): void {
  k.onBar = false;
  if (!k.win.isDestroyed() && k.win.webContents.isFocused()) focusLast(k.win);
}

/** The space the title bar takes from the top of `win`'s content now. */
export function titleBarOf(win: BrowserWindow): number {
  return frames.has(win) && !win.isFullScreen() ? TITLE_BAR : 0;
}

/** The page a window is for. */
export function pageOf(win: BrowserWindow): WebContents {
  return frames.get(win)?.page ?? win.webContents;
}

/** The console's theme, told by the page `from` in one of the windows. */
export function paintFrame(from: WebContents, style: WorkspaceStyle): void {
  for (const k of frames.values()) {
    if (k.page !== from) continue;
    k.style = style;
    tell(k);
  }
}

/** Says on `win`'s title bar whether an ask of the app waits in it. */
export function markAsking(win: BrowserWindow, asking: boolean): void {
  const k = frames.get(win);
  if (!k || k.asking === asking) return;
  k.asking = asking;
  tell(k);
}

/** The keyboard back to the page of `win` that had it last. */
export function focusLast(win: BrowserWindow): void {
  const last = lastFocused.get(win);
  (last && !last.isDestroyed() ? last : pageOf(win)).focus();
}

/** The app's own windows and menus follow the console's light or dark, not the system's. */
export function followScheme(scheme: "light" | "dark"): void {
  nativeTheme.themeSource = scheme;
}

/** The product's name changed. */
export function renameFrames(): void {
  for (const k of frames.values()) if (k.name === null) tell(k);
}

export function framed(opts: FrameOptions): Framed {
  install();
  const { name, contents, stays, leaving, webPreferences, ...rest } = opts;
  const dark = nativeTheme.shouldUseDarkColors;
  // The page's own ground until the title bar has said its own (quring-web's tokens.css).
  const ground: [number, number, number] = dark ? [30, 30, 30] : [255, 255, 255];
  const win = new BrowserWindow({
    ...rest,
    titleBarStyle: "hidden",
    ...(mac ? { trafficLightPosition: { x: 13, y: 11 } } : { titleBarOverlay: { color: hex(ground), symbolColor: hex(inkOn(ground)), height: TITLE_BAR } }),
    backgroundColor: hex(ground),
    webPreferences: {
      session: session.fromPartition(LOCAL_PARTITION),
      preload: path.join(__dirname, "preload", "titlebar.js"),
      contextIsolation: true,
      sandbox: true,
      nodeIntegration: false,
      webSecurity: true,
      webviewTag: false,
      spellcheck: false,
    },
  });
  const bar = win.webContents;
  const view = new WebContentsView(contents ? { webContents: contents } : { webPreferences });
  const page = view.webContents;
  win.contentView.addChildView(view);
  const kept: Kept = {
    win,
    page,
    name: name ?? null,
    style: null,
    asking: false,
    onBar: false,
    onceDrawn(cb) {
      let done = false;
      const once = () => {
        if (done) return;
        done = true;
        clearTimeout(timer);
        if (!win.isDestroyed()) cb();
      };
      const timer = setTimeout(once, SHOW_AT_LATEST_MS);
      page.once("dom-ready", once);
      page.once("did-fail-load", once);
      page.once("destroyed", once);
    },
  };
  frames.set(win, kept);

  bar.on("will-navigate", (e) => e.preventDefault());
  bar.setWindowOpenHandler(() => ({ action: "deny" }));
  bar.on("did-finish-load", () => tell(kept));
  keepLanguage(bar);
  void bar.loadFile(path.join(__dirname, "static", "titlebar.html"), { query: pageWords() }).catch(() => undefined);

  const place = () => {
    if (win.isDestroyed()) return;
    const [width, height] = win.getContentSize() as [number, number];
    view.setBounds(underTitleBar({ width, height }, win.isFullScreen()));
  };
  place();
  win.contentView.on("bounds-changed", place);
  win.on("enter-full-screen", place);
  win.on("leave-full-screen", place);

  // The system's title of the window (the taskbar, Alt+Tab) stays the page's.
  win.on("page-title-updated", (e) => e.preventDefault());
  page.on("page-title-updated", (_e, title) => !win.isDestroyed() && win.setTitle(title));

  // ---- the keyboard: on the title bar only while the person went to its button by key (F6) ----
  const giveFocus = () =>
    setImmediate(() => {
      if (win.isDestroyed() || kept.onBar || !bar.isFocused()) return;
      const last = lastFocused.get(win);
      if (last && !last.isDestroyed()) last.focus();
      else if (!page.isDestroyed()) page.focus();
    });
  bar.on("focus", giveFocus);
  bar.on("blur", () => (kept.onBar = false));
  win.on("focus", () => {
    giveFocus();
    tell(kept);
  });
  win.on("blur", () => tell(kept));
  rememberFocus(win, page);

  // A window with no system frame has no menu bar: Alt shows the same menu under the title bar.
  if (!mac) {
    const alt = new AltTap();
    page.on("blur", () => alt.reset());
    page.on("before-input-event", (_e, input) => {
      if (alt.feed(input)) Menu.getApplicationMenu()?.popup({ window: win, x: 0, y: titleBarOf(win) });
    });
  }

  // ---- closing: the page is asked first, as it is when it is the window's own (`beforeunload`) ----
  let asking: NodeJS.Timeout | null = null;
  const answered = () => {
    if (asking) clearTimeout(asking);
    asking = null;
  };
  win.on("close", (e) => {
    if (stays?.()) return e.preventDefault();
    if (leaving?.() || page.isDestroyed()) return;
    e.preventDefault();
    if (asking) return;
    asking = setTimeout(() => {
      asking = null;
      if (!win.isDestroyed()) win.destroy();
      if (quitting) app.quit();
    }, ANSWER_MS);
    page.close({ waitForBeforeUnload: true });
  });
  // It holds something not sent or saved: the window stays.
  page.on("will-prevent-unload", (e) => setImmediate(() => !e.defaultPrevented && answered()));
  page.once("destroyed", () => {
    const wasAsked = asking !== null;
    answered();
    if (!win.isDestroyed()) win.destroy();
    // The quit that asked the windows to close was held back for the answer.
    if (wasAsked && quitting) app.quit();
  });
  win.once("closed", () => {
    answered();
    frames.delete(win);
    // A view's page outlives its window unless it is closed.
    if (!page.isDestroyed()) page.close();
  });
  return kept;
}

/** Another view of the app's in `win`: the keyboard comes back to it when it had it last. */
export function rememberFocus(win: BrowserWindow, contents: WebContents): void {
  contents.on("focus", () => lastFocused.set(win, contents));
  contents.on("before-input-event", (e, input) => {
    const k = frames.get(win);
    // An ask that waits in the window is where F6 goes first (localWindow.ts).
    if (!k || update === null || k.asking || win.isFullScreen() || !goesToPanel(input)) return;
    e.preventDefault();
    k.onBar = true;
    win.webContents.focus();
    win.webContents.send(TitleBarChannel.toUpdate);
  });
}
