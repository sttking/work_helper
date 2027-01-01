// The bar that stands on the screen while an agent uses this PC: what it does, for which conversation, and the button that stops it.
// It takes no keyboard, is in no picture the agent gets, and stays a moment after each step so that it can be reached between two.
import path from "node:path";
import { BrowserWindow, ipcMain, screen, session } from "electron";
import { type Area, barPlace, type Wanted } from "../../core/pcControl";
import { HandsChannel, type HandsShown } from "../../shared/hands";
import { LOCAL_PARTITION } from "../config";
import { keepLanguage, pageWords } from "../language";

const SIZE = { width: 380, height: 84 };
const STAYS_MS = 8_000;
/** A bar that is not drawn by then does not hold the agent up. */
const DRAWN_MS = 3_000;

export class HandsBar {
  private win: BrowserWindow | null = null;
  private drawn: Promise<void> = Promise.resolve();
  private now: HandsShown | null = null;
  private theme: unknown = null;
  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor(private readonly stopped: () => void) {
    ipcMain.on(HandsChannel.stop, (e) => {
      const f = e.senderFrame;
      if (!this.win || e.sender !== this.win.webContents || !f || f.parent !== null || !f.url.startsWith("file:")) return;
      this.stopped();
      this.hide();
    });
  }

  async show(w: Wanted, area: Area | null, conversation: string): Promise<void> {
    clearTimeout(this.timer);
    this.now = { doing: w.steps.length > 0 ? "acts" : "looks", conversation };
    const win = this.ensure();
    await Promise.race([this.drawn, new Promise<void>((done) => setTimeout(done, DRAWN_MS))]);
    if (win.isDestroyed()) return;
    const points = area === null ? [] : onScreen(w, area).map((p) => screen.screenToDipPoint(p));
    const display = screen.getDisplayNearestPoint(points[0] ?? screen.getCursorScreenPoint());
    win.setBounds(barPlace(display.workArea, SIZE, points));
    win.webContents.send(HandsChannel.show, this.now);
    // Never `show`: that would take the keyboard from the window the agent types in.
    if (!win.isVisible()) win.showInactive();
  }

  rest(): void {
    if (this.now && this.win && !this.win.isDestroyed()) this.win.webContents.send(HandsChannel.show, { ...this.now, doing: "rests" } satisfies HandsShown);
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.hide(), STAYS_MS);
  }

  hide(): void {
    clearTimeout(this.timer);
    if (this.win && !this.win.isDestroyed()) this.win.hide();
  }

  /** The console's colours. */
  style(style: unknown): void {
    this.theme = style;
    if (this.win && !this.win.isDestroyed()) this.win.webContents.send(HandsChannel.style, style);
  }

  close(): void {
    clearTimeout(this.timer);
    if (this.win && !this.win.isDestroyed()) this.win.destroy();
  }

  private ensure(): BrowserWindow {
    if (this.win && !this.win.isDestroyed()) return this.win;
    const win = new BrowserWindow({
      ...SIZE,
      show: false,
      frame: false,
      transparent: true,
      hasShadow: false,
      resizable: false,
      minimizable: false,
      maximizable: false,
      fullscreenable: false,
      skipTaskbar: true,
      alwaysOnTop: true,
      focusable: false,
      webPreferences: {
        session: session.fromPartition(LOCAL_PARTITION),
        preload: path.join(__dirname, "preload", "hands.js"),
        contextIsolation: true,
        sandbox: true,
        nodeIntegration: false,
        webSecurity: true,
        webviewTag: false,
        spellcheck: false,
      },
    });
    this.win = win;
    win.setAlwaysOnTop(true, "screen-saver");
    win.setContentProtection(true);
    const wc = win.webContents;
    wc.on("will-navigate", (e) => e.preventDefault());
    wc.setWindowOpenHandler(() => ({ action: "deny" }));
    this.drawn = new Promise((resolve) => {
      wc.once("did-finish-load", () => {
        if (this.theme) wc.send(HandsChannel.style, this.theme);
        resolve();
      });
    });
    win.on("closed", () => {
      if (this.win === win) this.win = null;
    });
    keepLanguage(wc);
    void win.loadFile(path.join(__dirname, "static", "hands.html"), { query: pageWords() }).catch(() => undefined);
    return win;
  }
}

/** Where the steps go, in the screen's pixels as the picture was taken. */
function onScreen(w: Wanted, area: Area): { x: number; y: number }[] {
  const at = (x: number, y: number) => ({
    x: Math.round(area.rect[0]! + (x * area.rect[2]!) / area.size[0]),
    y: Math.round(area.rect[1]! + (y * area.rect[3]!) / area.size[1]),
  });
  return w.steps.flatMap((s) => (s.do === "drag" ? [at(s.x, s.y), at(s.to_x, s.to_y)] : "x" in s ? [at(s.x, s.y)] : []));
}
