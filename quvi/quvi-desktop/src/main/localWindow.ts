// The app's own pages: bundled HTML from dist/static, on a session with no server cookies, behind their own preload.
// They never navigate and never open windows; what they show comes from the main process as data and is put on the page
// as text (renderer/*.ts never use innerHTML).
//
// A page opens either as a window of its own or inside the main window (core/windowParent.ts): there it is a view of the
// app's own laid over everything under the title bar as the last child — above the console page and the work space,
// which take no click while it is up — drawing the dimmed backdrop and the dialog card itself. Overlays stack, newest on
// top; the keyboard stays on the top one; Esc closes it as closing its window would (no answer).
//
// A `panel` (core/panel.ts) is neither: a view no larger than its card, under the overlays, that never takes the keyboard by
// itself. Panels share one place, one shown at a time. With no main window on screen the same card is a small window that
// comes up above the others without being made active.
import path from "node:path";
import { BrowserWindow, ipcMain, type IpcMainEvent, type IpcMainInvokeEvent, Notification, type Rectangle, screen, session, type View, type WebContents, WebContentsView } from "electron";
import { type LocalPage, LocalChannel, type PanelShown } from "../shared/local";
import type { NativeAskRead, NativeAskWindow, NativeMarked, NativeWritten } from "@contracts/native";
import { Asks } from "../core/asks";
import { type PageAsk, shownOf } from "../core/askWindow";
import { TITLE_BAR } from "../core/frame";
import { cornerBounds, goesToPanel, Line, panelBounds, PANEL_WIDTH, parseHeight, pressesByShortcut, Settled } from "../core/panel";
import { closesOverlay, insideQuery, localMode, type Over, overlayBounds, panelQuery, underOverlaysIndex } from "../core/windowParent";
import { LOCAL_PARTITION } from "./config";
import { productName } from "../core/product";
import { appIcon } from "./branding";
import { focusLast, framed, markAsking, pageOf, rememberFocus, titleBarOf } from "./frame";
import { say } from "../core/i18n";
import { pageWords } from "./language";

/** Where a page is drawn: its window, or its view over the main window. */
interface Surface {
  readonly webContents: WebContents;
  /** Gone without an answer (idempotent). */
  close(): void;
  /** Brought forward with the keyboard on it. */
  focus(): void;
  /** A panel's: its content is this high. */
  height?(px: number): void;
  /** A panel's: it waits on something elsewhere now (core/panel.ts `Line`), and the keyboard goes back to the console. */
  aside?(): void;
}

interface Open {
  page: LocalPage;
  /** Its number in `asks`; none for the sign-in page. */
  ask: number | undefined;
  input: unknown;
  surface: Surface;
  onSubmit(value: unknown): void;
  onAction?(name: string): void;
  onRequest?(name: string, payload: unknown): Promise<unknown>;
}

const open = new Map<number, Open>();
/** Every page that asks passes here, so what the console is told of them is kept here (`quringNative.asks`). */
export const asks = new Asks();
const staticDir = () => path.join(__dirname, "static");

function lookup(e: IpcMainEvent | IpcMainInvokeEvent): Open | undefined {
  const o = open.get(e.sender.id);
  if (!o) return undefined;
  // Only the bundled page itself, in the top frame, speaks for the window — or for the view, alike.
  const frame = e.senderFrame;
  if (!frame || frame.parent !== null || !frame.url.startsWith("file:")) return undefined;
  return o;
}

/** How many of these pages wait for the person — the sign-in page is not one: it asks nothing that a restart would lose. */
export function pagesWaiting(): number {
  return [...open.values()].filter((o) => o.page !== "login").length;
}

const SECRETS: readonly LocalPage[] = ["secret", "seal", "stepup", "login", "prompt"];

/** A page into which the person types a secret is up. */
export function secretAsked(): boolean {
  return [...open.values()].some((o) => SECRETS.includes(o.page));
}

let installed = false;
function install(): void {
  if (installed) return;
  installed = true;
  ipcMain.handle(LocalChannel.input, (e) => lookup(e)?.input ?? null);
  ipcMain.on(LocalChannel.submit, (e, value: unknown) => {
    const o = lookup(e);
    if (!o) return;
    open.delete(e.sender.id);
    o.onSubmit(value);
    o.surface.close();
  });
  ipcMain.on(LocalChannel.action, (e, name: unknown) => {
    const o = lookup(e);
    if (o && typeof name === "string") o.onAction?.(name);
  });
  ipcMain.on(LocalChannel.height, (e, raw: unknown) => {
    const px = parseHeight(raw);
    if (px !== null) lookup(e)?.surface.height?.(px);
  });
  ipcMain.on(LocalChannel.eyeTold, (e, n: unknown, told: unknown) => {
    const waits = lookup(e) && eyes.get(n as number);
    if (waits && waits.of === e.sender.id) waits.told(told);
  });
  ipcMain.handle(LocalChannel.request, async (e, name: unknown, payload: unknown) => {
    const o = lookup(e);
    if (!o?.onRequest || typeof name !== "string") return null;
    return o.onRequest(name, payload);
  });
}

/** A page that does not answer within this shows nothing to tell of. */
const EYE_MS = 700;
const eyes = new Map<number, { of: number; told(v: unknown): void }>();
let eyeSeq = 0;

function askPage(wc: WebContents, ask: PageAsk): Promise<unknown> {
  if (wc.isDestroyed()) return Promise.resolve(null);
  const n = ++eyeSeq;
  return new Promise((resolve) => {
    const done = (v: unknown) => {
      clearTimeout(timer);
      eyes.delete(n);
      resolve(v);
    };
    const timer = setTimeout(() => done(null), EYE_MS);
    eyes.set(n, { of: wc.id, told: done });
    wc.send(LocalChannel.eye, n, ask);
  });
}

/** The person sees it: the top dialog, else the front panel of each place, and every window of its own. */
function isShown(o: Open): boolean {
  const wc = o.surface.webContents;
  if (overlays.some((v) => v.webContents === wc)) return overlays.at(-1)?.webContents === wc;
  for (const line of [inMain, inWindows]) {
    if (line.all.some((p) => p.webContents === wc)) return line.front?.webContents === wc && (line === inWindows || overlays.length === 0);
  }
  return true;
}

/** What the windows that ask show now, the one the person sees first; with `id` that one alone, the names of the PC on it too. */
export async function readAsks(id?: unknown): Promise<NativeAskWindow[]> {
  const names = typeof id === "number";
  const read = await Promise.all([...open.values()].filter((o) => !names || o.ask === id).map(async (o): Promise<NativeAskWindow | null> => {
    const what = o.ask === undefined ? undefined : asks.of(o.ask);
    const page = what && shownOf(await askPage(o.surface.webContents, { what: "read", names }));
    return page ? { id: o.ask!, ...what, shown: isShown(o), ...page } : null;
  }));
  return read.filter((w) => w !== null).sort((a, b) => Number(b.shown) - Number(a.shown));
}

/** The same for the agent that looks at the screen: no name of the PC, and nothing that lets one be guessed. */
export async function readAsksForAgent(): Promise<NativeAskRead[]> {
  const read = await Promise.all([...open.values()].map(async (o): Promise<NativeAskRead | null> => {
    const what = o.ask === undefined ? undefined : asks.of(o.ask);
    const page = what && shownOf(await askPage(o.surface.webContents, { what: "read", names: "never" }));
    if (!page) return null;
    const { lines, buttons, choices, fields } = page;
    return { ...what, shown: isShown(o), lines, buttons, ...(choices ? { choices } : {}), ...(fields ? { fields } : {}) };
  }));
  return read.filter((w) => w !== null).sort((a, b) => Number(b.shown) - Number(a.shown));
}

async function inAsk<T extends string>(id: unknown, ask: PageAsk, answers: readonly T[]): Promise<T | "behind" | "gone"> {
  const o = [...open.values()].find((one) => one.ask !== undefined && one.ask === id);
  if (!o) return "gone";
  if (!isShown(o)) return "behind";
  const told = await askPage(o.surface.webContents, ask);
  return answers.find((a) => a === told) ?? "gone";
}

export const markInAsk = (id: unknown, button: unknown): Promise<NativeMarked> =>
  inAsk(id, { what: "mark", button: typeof button === "string" ? button : "" }, ["marked", "disabled", "none"]);

export const writeInAsk = (id: unknown, text: unknown): Promise<NativeWritten> =>
  inAsk(id, { what: "write", text: typeof text === "string" ? text : "" }, ["written", "too-long", "none"]);

/** The main window, for the pages drawn inside it (`over`); set once at start. */
let mainWindow: BrowserWindow | null = null;

/** The pages drawn inside the main window, oldest first — the last is on top and has the keyboard. */
const overlays: { webContents: WebContents; close(): void }[] = [];

function focusTop(): void {
  const top = overlays.at(-1);
  if (top && !top.webContents.isDestroyed()) top.webContents.focus();
}

export function useMainWindow(win: BrowserWindow): void {
  mainWindow = win;
  // Back to the window: the keyboard goes to the top overlay, not to what is under it.
  win.on("focus", () => setImmediate(() => overlays.length > 0 && focusTop()));
  toPanelByKey(pageOf(win));
  win.once("closed", () => {
    for (const o of [...overlays].reverse()) o.close();
    for (const p of [...inMain.all]) p.close();
    if (mainWindow === win) mainWindow = null;
  });
}

/** A view already added, above the others again and still below the overlays. */
export function raiseUnderOverlays(win: BrowserWindow, view: View): void {
  const mine = win === mainWindow ? overlays.length + inMain.all.length : 0;
  // One that is there already is taken out first: counted among the others, it would go in above the lowest overlay.
  const others = win.contentView.children.filter((v) => v !== view).length;
  win.contentView.addChildView(view, underOverlaysIndex(others, mine));
}

/** An ask of the app's own holds the keyboard in `win`: a dialog that is up, or a panel the person went to. */
export function askHasKeyboard(win: BrowserWindow): boolean {
  return win === mainWindow && (overlays.length > 0 || inMain.front?.webContents.isFocused() === true);
}

/** Adds another child view to the main window below the overlays, so they stay its last children. */
export function addUnderOverlays(win: BrowserWindow, view: View): void {
  raiseUnderOverlays(win, view);
  if (view instanceof WebContentsView) {
    rememberFocus(win, view.webContents);
    if (win === mainWindow) toPanelByKey(view.webContents);
  }
}

interface Common {
  title: string;
  /** Inside the main window, Esc closes it as closing its window would — unless false: a page that waits on something
   *  else and has no answer to give up (the login wait), which a stray Esc must not take off the screen. */
  escapable?: boolean;
  onAction?(name: string): void;
  onRequest?(name: string, payload: unknown): Promise<unknown>;
}

interface DialogOptions extends Common {
  /** The window's size — inside the main window, the dialog card's largest size. */
  width: number;
  height: number;
  parent?: BrowserWindow;
  /** Draw it inside the main window — always, or only while that is on screen (core/windowParent.ts). */
  over?: Exclude<Over, "panel">;
}

/** As wide as every panel and as high as its content. */
interface PanelOptions extends Common {
  over: "panel";
}

export type LocalWindowOptions = DialogOptions | PanelOptions;

export interface LocalWindowHandle<T> {
  /** The page's answer, or null when it was closed without one. */
  result: Promise<T | null>;
  isOpen(): boolean;
  /** Closes it without an answer. */
  close(): void;
  /** Brings it forward. */
  focus(): void;
  /** A panel's: it waits on something elsewhere now, so the asks that can be answered here come before it. */
  aside?(): void;
  /** `cb` once it is gone, answered or not. */
  onClosed(cb: () => void): void;
}

function preferences(): Electron.WebPreferences {
  return {
    session: session.fromPartition(LOCAL_PARTITION),
    preload: path.join(__dirname, "preload", "local.js"),
    contextIsolation: true,
    sandbox: true,
    nodeIntegration: false,
    webSecurity: true,
    webviewTag: false,
    spellcheck: false,
  };
}

function lockContents(wc: WebContents): void {
  wc.on("will-navigate", (e) => e.preventDefault());
  wc.on("will-redirect", (e) => e.preventDefault());
  wc.setWindowOpenHandler(() => ({ action: "deny" }));
}

function asWindow(opts: DialogOptions, gone: () => void): Surface {
  const { win, page, onceDrawn } = framed({
    name: opts.title,
    title: opts.title,
    width: opts.width,
    height: opts.height,
    ...(opts.parent ? { parent: opts.parent } : {}),
    show: false,
    icon: appIcon(),
    webPreferences: preferences(),
  });
  lockContents(page);
  onceDrawn(() => {
    win.show();
    win.focus();
  });
  win.on("closed", gone);
  return {
    webContents: page,
    close: () => !win.isDestroyed() && win.destroy(),
    focus: () => {
      if (win.isDestroyed()) return;
      win.show();
      win.focus();
    },
  };
}

/** The corners of the card (quring-web's tokens.css `--radius-card`), which the view is cut to. */
const PANEL_RADIUS = 12;

/** Window events after which the content area may have another size. */
const RESIZED = ["resize", "maximize", "unmaximize", "enter-full-screen", "leave-full-screen", "restore"] as const;

function insideMain(main: BrowserWindow, opts: DialogOptions, gone: () => void): Surface {
  const view = new WebContentsView({ webPreferences: preferences() });
  // The page paints the backdrop; the view itself is clear.
  view.setBackgroundColor("#00000000");
  const wc = view.webContents;
  lockContents(wc);
  const place = () => !main.isDestroyed() && view.setBounds(overlayBounds(main.getContentBounds(), titleBarOf(main)));
  place();
  // Shown once the page has loaded — it knows from its address that it is inside, before it is first painted.
  view.setVisible(false);
  // The last child: above the console page and every other view (which are added below the overlays).
  main.contentView.addChildView(view);
  for (const ev of RESIZED) main.on(ev as "resize", place);

  let removed = false;
  const remove = () => {
    if (removed) return;
    removed = true;
    const i = overlays.indexOf(entry);
    if (i >= 0) overlays.splice(i, 1);
    if (!main.isDestroyed()) {
      for (const ev of RESIZED) main.off(ev as "resize", place);
      main.contentView.removeChildView(view);
      if (overlays.length > 0) focusTop();
      else pageOf(main).focus();
    }
    gone();
  };
  const close = () => {
    remove();
    if (!wc.isDestroyed()) wc.close();
  };
  const entry = { webContents: wc, close };
  overlays.push(entry);

  wc.once("destroyed", remove);
  // A page that cannot be shown would leave a clear view over the window: it closes, unanswered.
  wc.on("render-process-gone", close);
  wc.on("did-fail-load", (_e, code, _desc, _url, isMainFrame) => isMainFrame && code !== -3 /* ERR_ABORTED */ && close());
  wc.on("before-input-event", (e, input) => {
    if (opts.escapable === false || !closesOverlay(input)) return;
    e.preventDefault();
    close();
  });
  // The keyboard stays on the top overlay while the window has it — a view under it taking focus gives it back.
  wc.on("blur", () => setImmediate(() => !main.isDestroyed() && main.isFocused() && focusTop()));
  const bringForward = () => {
    if (main.isDestroyed()) return;
    if (main.isMinimized()) main.restore();
    if (!main.isVisible()) main.show();
    main.focus();
    focusTop();
  };
  wc.once("did-finish-load", () => {
    view.setVisible(true);
    bringForward();
  });
  return { webContents: wc, close, focus: bringForward };
}

/** One panel in its line: shown when it is in front, else waiting out of sight. */
interface Panel {
  readonly webContents: WebContents;
  close(): void;
  focus(): void;
  /** In front, with `behind` more waiting. */
  show(behind: number): void;
  hide(): void;
  /** The keyboard goes on it, as the person asked. */
  take(): void;
}

// Two places, since a main window put away hides what is in it: an ask that comes then must not wait behind one there.
const inMain = new Line<Panel>();
const inWindows = new Line<Panel>();
/** Calls that wait for an ask of their own and have no panel yet: the relay opens one at a time. */
let callsBehind = 0;

export function countCallsBehind(calls: number): void {
  callsBehind = calls;
  draw(inMain);
  draw(inWindows);
}

function draw(line: Line<Panel>): void {
  const { front, all } = line;
  for (const p of all) if (p !== front) p.hide();
  front?.show(all.length - 1 + callsBehind);
  if (line === inMain && mainWindow && !mainWindow.isDestroyed()) markAsking(mainWindow, front !== null);
}

/** F6 on a page beside the panel goes to the panel. */
function toPanelByKey(wc: WebContents): void {
  wc.on("before-input-event", (e, input) => {
    if (!goesToPanel(input) || overlays.length > 0 || !inMain.front) return;
    e.preventDefault();
    inMain.front.take();
  });
}

/** The panel's keys, which work only while the keyboard is on it: Esc closes it, F6 goes `back`. */
function panelKeys(wc: WebContents, opts: PanelOptions, close: () => void, back: () => void): void {
  wc.on("before-input-event", (e, input) => {
    const esc = opts.escapable !== false && closesOverlay(input);
    const f6 = goesToPanel(input);
    if (!esc && !f6 && !pressesByShortcut(input)) return;
    e.preventDefault();
    if (esc) close();
    else if (f6) back();
  });
}

/** Tells the page it is shown. */
function teller(wc: WebContents): (shown: boolean, behind: number) => void {
  let was: number | null = null;
  return (shown, behind) => {
    if (shown && was !== behind && !wc.isDestroyed()) wc.send(LocalChannel.shown, { fresh: was === null, behind } satisfies PanelShown);
    was = shown ? behind : null;
  };
}

/** An ask in a window that is not in front: the taskbar and a notification say so, and neither takes the keyboard. */
function sayWaiting(main: BrowserWindow, title: string): () => void {
  if (main.isFocused()) return () => {};
  main.flashFrame(true);
  if (!Notification.isSupported()) return () => {};
  const note = new Notification({ title: productName(), body: say("window.waiting", { title }), icon: appIcon() });
  note.on("click", () => {
    if (main.isDestroyed()) return;
    if (main.isMinimized()) main.restore();
    main.show();
    main.focus();
  });
  note.show();
  return () => note.close();
}

function panelInMain(main: BrowserWindow, opts: PanelOptions, gone: () => void): Surface {
  // Electron gives a page the keyboard as it loads, unless told not to.
  const view = new WebContentsView({ webPreferences: { ...preferences(), focusOnNavigation: false } });
  view.setBorderRadius(PANEL_RADIUS);
  const wc = view.webContents;
  lockContents(wc);
  const tell = teller(wc);
  let height: number | null = null;
  const place = () => {
    if (main.isDestroyed()) return;
    // Until the page has said its height it is laid out, unseen, as high as it could be.
    view.setBounds(panelBounds(main.getContentBounds(), titleBarOf(main), height ?? Number.MAX_SAFE_INTEGER));
  };
  view.setVisible(false);
  main.contentView.addChildView(view, underOverlaysIndex(main.contentView.children.length, overlays.length));
  place();
  for (const ev of RESIZED) main.on(ev as "resize", place);
  const quiet = sayWaiting(main, opts.title);

  // A press too early to count (core/panel.ts `Settled`) must not take the keyboard along either.
  const settled = new Settled();
  let asked = false;
  wc.on("focus", () => {
    if (!asked && !settled.counts(performance.now())) setImmediate(() => !main.isDestroyed() && overlays.length === 0 && focusLast(main));
  });

  let removed = false;
  const remove = () => {
    if (removed) return;
    removed = true;
    quiet();
    inMain.remove(panel);
    if (!main.isDestroyed()) {
      const had = !wc.isDestroyed() && wc.isFocused();
      for (const ev of RESIZED) main.off(ev as "resize", place);
      main.contentView.removeChildView(view);
      if (had && overlays.length === 0) focusLast(main);
    }
    draw(inMain);
    gone();
  };
  const close = () => {
    remove();
    if (!wc.isDestroyed()) wc.close();
  };
  const panel: Panel = {
    webContents: wc,
    close,
    focus: () => {
      if (main.isDestroyed()) return;
      if (main.isMinimized()) main.restore();
      main.show();
      if (inMain.front === panel) panel.take();
    },
    take: () => {
      asked = true;
      wc.focus();
      asked = false;
    },
    show: (behind) => {
      if (height === null) return;
      if (!view.getVisible()) settled.shown(performance.now());
      view.setVisible(true);
      tell(true, behind);
    },
    hide: () => {
      if (wc.isFocused()) focusLast(main);
      view.setVisible(false);
      tell(false, 0);
    },
  };
  inMain.add(panel);
  draw(inMain);

  wc.once("destroyed", remove);
  wc.on("render-process-gone", close);
  wc.on("did-fail-load", (_e, code, _desc, _url, isMainFrame) => isMainFrame && code !== -3 /* ERR_ABORTED */ && close());
  panelKeys(wc, opts, close, () => focusLast(main));
  return {
    webContents: wc,
    close,
    focus: panel.focus,
    height: (px) => {
      height = px;
      place();
      draw(inMain);
    },
    aside: () => {
      if (wc.isFocused()) focusLast(main);
      inMain.aside(panel);
      draw(inMain);
    },
  };
}

function panelInWindow(opts: PanelOptions, gone: () => void): Surface {
  const area = screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea;
  const { win, page } = framed({
    name: opts.title,
    title: opts.title,
    ...cornerBounds(area, area.height),
    minWidth: PANEL_WIDTH,
    show: false,
    // Not made active, it would open under the window the person works in, and nothing would show it.
    alwaysOnTop: true,
    icon: appIcon(),
    webPreferences: { ...preferences(), focusOnNavigation: false },
  });
  lockContents(page);
  const tell = teller(page);
  let given: Rectangle | null = null;
  const panel: Panel = {
    webContents: page,
    close: () => !win.isDestroyed() && win.destroy(),
    focus: () => {
      if (win.isDestroyed() || inWindows.front !== panel) return;
      win.show();
      win.focus();
    },
    show: (behind) => {
      if (given === null || win.isDestroyed()) return;
      if (!win.isVisible()) {
        win.showInactive();
        win.flashFrame(true);
      }
      tell(true, behind);
    },
    take: () => page.focus(),
    hide: () => {
      if (win.isDestroyed()) return;
      win.hide();
      tell(false, 0);
    },
  };
  win.on("focus", () => win.flashFrame(false));
  win.on("closed", () => {
    inWindows.remove(panel);
    draw(inWindows);
    gone();
  });
  panelKeys(page, opts, panel.close, () => undefined);
  inWindows.add(panel);
  draw(inWindows);
  return {
    webContents: page,
    close: panel.close,
    focus: panel.focus,
    height: (px) => {
      if (win.isDestroyed()) return;
      const is = win.getBounds();
      // Not once the person has moved or sized it.
      if (given && (is.x !== given.x || is.y !== given.y || is.width !== given.width || is.height !== given.height)) return;
      win.setBounds(cornerBounds(area, px + TITLE_BAR));
      given = win.getBounds();
      draw(inWindows);
    },
    aside: () => {
      // The browser it sent the person to is what they look at now.
      if (!win.isDestroyed()) win.setAlwaysOnTop(false);
      inWindows.aside(panel);
      draw(inWindows);
    },
  };
}

export function openLocal<T>(page: LocalPage, input: unknown, opts: LocalWindowOptions): LocalWindowHandle<T> {
  install();
  const main = mainWindow;
  const inside = localMode(opts.over, main) === "inside" && main !== null;
  if (inside && opts.over === "main") {
    if (main.isMinimized()) main.restore();
    if (!main.isVisible()) main.show();
  }

  let settle: (v: T | null) => void = () => {};
  const result = new Promise<T | null>((resolve) => {
    settle = resolve;
  });
  const ask = asks.opened(page, opts.title, input);
  let isGone = false;
  const closed: (() => void)[] = [];
  let id = -1;
  const gone = () => {
    if (isGone) return;
    isGone = true;
    open.delete(id);
    console.log(`[window] ${page} closed (${id})`);
    asks.closed(ask);
    settle(null);
    for (const cb of closed.splice(0)) cb();
  };

  let surface: Surface;
  let query: Record<string, string> = {};
  if (opts.over === "panel") {
    surface = inside ? panelInMain(main, opts, gone) : panelInWindow(opts, gone);
    query = panelQuery(!inside);
  } else if (inside) {
    surface = insideMain(main, opts, gone);
    query = insideQuery(opts);
  } else {
    surface = asWindow(opts, gone);
  }
  id = surface.webContents.id;
  console.log(`[window] ${page} opened (${id}), ${inside ? "inside the main window" : "a window of its own"}`);
  open.set(id, { page, ask, input, surface, onSubmit: (v) => {
    asks.answered(ask, v);
    settle(v as T);
  }, onAction: opts.onAction, onRequest: opts.onRequest });
  const file = path.join(staticDir(), `${page}.html`);
  void surface.webContents.loadFile(file, { query: { ...pageWords(), ...query } }).catch(() => undefined);

  return {
    result,
    isOpen: () => !isGone,
    close: () => surface.close(),
    focus: () => !isGone && surface.focus(),
    aside: () => !isGone && surface.aside?.(),
    onClosed: (cb) => (isGone ? cb() : void closed.push(cb)),
  };
}

/** The local session allows nothing: no permission prompts, no requests off the bundled files. */
export function lockLocalSession(): void {
  const ses = session.fromPartition(LOCAL_PARTITION);
  ses.setPermissionRequestHandler((_wc, _perm, cb) => cb(false));
  ses.setPermissionCheckHandler(() => false);
  ses.webRequest.onBeforeRequest((details, cb) => {
    // The file icons are bundled SVG drawn as data URLs (contracts/src/fileIcons.ts), and the app's icon in the tray's menu a PNG —
    // images only, never a fetch out.
    const ok = details.url.startsWith("file:") || details.url.startsWith("devtools:") || /^data:image\/(svg\+xml|png)[;,]/.test(details.url);
    cb({ cancel: !ok });
  });
}
