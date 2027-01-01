// The tray's menu drawn by the app in the console's theme (Windows, where Electron's own takes neither colours nor shape). It is made
// from the same Electron menu, row for row, and choosing a row is that row's click. When its page is not there or does not answer at
// once, Electron's menu is shown instead: [지금 모두 중지] and 종료 never wait for a page.
import path from "node:path";
import { BrowserWindow, ipcMain, type IpcMainEvent, type Menu, type MenuItem, type Rectangle, screen, session, type Tray } from "electron";
import type { WorkspaceStyle } from "@contracts/native";
import { productName } from "../core/product";
import { CARD_WIDTH, inside, placeMenu, rowsOf, SHADOW } from "../core/trayMenu";
import { TrayMenuChannel, type TrayMenuShown } from "../shared/trayMenu";
import { appIcon } from "./branding";
import { LOCAL_PARTITION } from "./config";
import { keepLanguage, pageWords } from "./language";

/** A page that has not laid the menu out after this long is not waited for. */
const DRAWN_WITHIN_MS = 400;
/** The taskbar may take the keyboard back as the button that opened the menu is let go. */
const SETTLES_MS = 250;
const ICON = 20;

export class TrayMenu {
  private win: BrowserWindow | null = null;
  private ready = false;
  private theme: WorkspaceStyle | null = null;
  private seq = 0;
  private items = new Map<number, MenuItem>();
  /** The menu asked for and not laid out yet. */
  private waiting: { seq: number; timer: NodeJS.Timeout; show: () => void } | null = null;
  private shownAt = 0;
  private regained = false;

  constructor(private readonly tray: Pick<Tray, "popUpContextMenu" | "focus">) {
    ipcMain.on(TrayMenuChannel.drawn, (e, seq: unknown) => {
      if (!this.from(e) || this.waiting?.seq !== seq) return;
      const { timer, show } = this.waiting!;
      clearTimeout(timer);
      this.waiting = null;
      show();
    });
    ipcMain.on(TrayMenuChannel.choose, (e, id: unknown) => {
      if (!this.from(e) || typeof id !== "number") return;
      const item = this.items.get(id);
      if (!item?.enabled || item.submenu) return;
      this.hide();
      this.items = new Map();
      item.click();
    });
    ipcMain.on(TrayMenuChannel.leave, (e, byKey: unknown) => {
      if (!this.from(e)) return;
      this.hide();
      if (byKey === true) this.tray.focus();
    });
    // Made ahead, so that the first press does not wait for it.
    this.ensure();
  }

  style(theme: WorkspaceStyle): void {
    this.theme = theme;
    if (this.ready) this.win?.webContents.send(TrayMenuChannel.style, theme);
  }

  /** Shows `menu` for a press on the tray's icon, which is at `icon`. */
  open(menu: Menu, icon: Rectangle): void {
    this.hide();
    const win = this.ensure();
    if (!this.ready) return this.tray.popUpContextMenu(menu);
    const cursor = screen.getCursorScreenPoint();
    // With the keyboard the pointer is anywhere: the menu stands at the icon.
    const byKey = icon.width > 0 && !inside(cursor, icon);
    const at = byKey ? { x: icon.x + Math.round(icon.width / 2), y: icon.y + Math.round(icon.height / 2) } : cursor;
    const { bounds, up } = placeMenu(at, screen.getDisplayNearestPoint(at).workArea);
    const { rows, byId } = rowsOf(menu.items);
    this.items = byId;
    const seq = ++this.seq;
    const timer = setTimeout(() => {
      this.waiting = null;
      console.warn("[tray] the menu's page did not answer: Electron's is shown");
      this.discard();
      this.tray.popUpContextMenu(menu);
      this.ensure();
    }, DRAWN_WITHIN_MS);
    const show = () => {
      win.setBounds(bounds);
      // Coming from a screen of another scale it takes the size of the one it left; asked again, it is on the new one.
      if (win.getBounds().width !== bounds.width || win.getBounds().height !== bounds.height) win.setBounds(bounds);
      this.shownAt = Date.now();
      this.regained = false;
      win.show();
      win.focus();
      win.webContents.focus();
    };
    this.waiting = { seq, timer, show };
    const state: TrayMenuShown = { seq, name: productName(), icon: appIcon().resize({ width: ICON * 2, height: ICON * 2 }).toDataURL(), rows, up, byKey };
    win.webContents.send(TrayMenuChannel.show, state);
  }

  private hide(): void {
    if (this.waiting) clearTimeout(this.waiting.timer);
    this.waiting = null;
    this.shownAt = 0;
    if (!this.win || this.win.isDestroyed() || !this.win.isVisible()) return;
    this.win.hide();
    // Emptied, so that the next one does not flash what this one had.
    if (this.ready) this.win.webContents.send(TrayMenuChannel.show, null);
  }

  private discard(): void {
    const { win } = this;
    this.win = null;
    this.ready = false;
    if (win && !win.isDestroyed()) win.destroy();
  }

  private from(e: IpcMainEvent): boolean {
    const f = e.senderFrame;
    return !!this.win && !this.win.isDestroyed() && e.sender === this.win.webContents && !!f && f.parent === null && f.url.startsWith("file:");
  }

  private ensure(): BrowserWindow {
    if (this.win && !this.win.isDestroyed()) return this.win;
    this.ready = false;
    const win = new BrowserWindow({
      width: CARD_WIDTH + 2 * SHADOW,
      height: 400,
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
      webPreferences: {
        session: session.fromPartition(LOCAL_PARTITION),
        preload: path.join(__dirname, "preload", "trayMenu.js"),
        contextIsolation: true,
        sandbox: true,
        nodeIntegration: false,
        webSecurity: true,
        webviewTag: false,
        spellcheck: false,
        // Out of sight it still has to lay the next menu out at once.
        backgroundThrottling: false,
      },
    });
    this.win = win;
    win.removeMenu();
    win.setAlwaysOnTop(true, "pop-up-menu");
    win.on("blur", () => {
      if (!this.regained && Date.now() - this.shownAt < SETTLES_MS) {
        this.regained = true;
        return win.focus();
      }
      this.hide();
    });
    const wc = win.webContents;
    wc.on("will-navigate", (e) => e.preventDefault());
    wc.setWindowOpenHandler(() => ({ action: "deny" }));
    wc.on("did-finish-load", () => {
      if (this.win !== win) return;
      this.ready = true;
      if (this.theme) wc.send(TrayMenuChannel.style, this.theme);
    });
    // Made anew at the next press, which Electron's menu answers.
    wc.on("render-process-gone", () => this.win === win && this.discard());
    win.on("closed", () => {
      if (this.win === win) this.discard();
    });
    keepLanguage(win.webContents);
    void win.loadFile(path.join(__dirname, "static", "tray-menu.html"), { query: pageWords() }).catch(() => undefined);
    return win;
  }
}
