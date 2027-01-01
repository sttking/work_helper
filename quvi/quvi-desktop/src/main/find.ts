// Find in the page of a console window (Ctrl+F, ⌘F): Electron has the search of Chromium and no bar for it. The bar is a page of
// the app's own in a view over the window's upper right, so what is typed in it is not itself found, and the console neither draws it
// nor learns what is looked for. The keys are the menu's (appMenu.ts), which come after the page's own: an editor with a find
// of its own keeps them, and a conversation draws its folded part first.
import path from "node:path";
import { type BrowserWindow, ipcMain, type IpcMainEvent, session, type Session, type WebContents, WebContentsView } from "electron";
import type { WorkspaceStyle } from "@contracts/native";
import { findBarBounds, type FindKey, Tally } from "../core/find";
import { FindChannel } from "../shared/find";
import { WebChannel } from "../shared/web";
import { LOCAL_PARTITION } from "./config";
import { pageOf, titleBarOf } from "./frame";
import { addUnderOverlays, askHasKeyboard, raiseUnderOverlays } from "./localWindow";
import { keepLanguage, pageWords } from "./language";

/** A page that does not say it has drawn everything — one that hangs, an error page — is searched as it is after this long. */
const DRAWN_MS = 300;
const LONGEST = 1000;

export class Find {
  private readonly bars = new Map<BrowserWindow, Bar>();
  private readonly styles = new WeakMap<WebContents, WorkspaceStyle>();
  /** What was looked for last, in any window: the next bar starts from it. */
  private last = "";

  constructor(private readonly ses: Session) {
    const from = (e: IpcMainEvent): Bar | undefined => {
      const f = e.senderFrame;
      if (!f || f.parent !== null || !f.url.startsWith("file:")) return undefined;
      return [...this.bars.values()].find((b) => b.webContents === e.sender);
    };
    ipcMain.on(FindChannel.text, (e, raw: unknown) => {
      const bar = from(e);
      if (!bar || typeof raw !== "string") return;
      const text = raw.slice(0, LONGEST);
      if (text !== "") this.last = text;
      bar.look(text);
    });
    ipcMain.on(FindChannel.key, (e, key: unknown) => {
      const bar = from(e);
      if (key === "close") bar?.close();
      else if (key === "next" || key === "previous") bar?.step(key);
    });
  }

  /** 찾기: the bar with the keyboard on it, its text selected. */
  open(win: BrowserWindow | null): void {
    this.barOf(win)?.open(this.last);
  }

  /** 다음 찾기 · 이전 찾기, also from the page; with no bar up it opens on what was looked for last. */
  step(win: BrowserWindow | null, way: Exclude<FindKey, "close">): void {
    const bar = this.barOf(win);
    if (bar?.isOpen) bar.step(way);
    else bar?.open(this.last, way);
  }

  /** The console's theme, told by the page `from` in one of the windows. */
  style(from: WebContents, style: WorkspaceStyle): void {
    this.styles.set(from, style);
    for (const b of this.bars.values()) if (b.page === from) b.paint(style);
  }

  /** Null for one of the app's own windows, and while an ask of the app has the keyboard: what is typed there answers it. */
  private barOf(win: BrowserWindow | null): Bar | null {
    if (!win || win.isDestroyed() || pageOf(win).session !== this.ses || askHasKeyboard(win)) return null;
    let bar = this.bars.get(win);
    if (!bar) {
      bar = new Bar(win, () => this.styles.get(pageOf(win)));
      this.bars.set(win, bar);
      win.once("closed", () => this.bars.delete(win));
    }
    return bar;
  }
}

let asks = 0;

class Bar {
  readonly page: WebContents;
  readonly webContents: WebContents;
  private readonly view: WebContentsView;
  private readonly tally = new Tally();
  private readonly loaded: Promise<void>;
  private up = false;
  private text = "";
  /** Counts the texts looked for, so that a search whose text changed while the page was drawing is dropped. A step never is. */
  private turn = 0;

  constructor(private readonly win: BrowserWindow, style: () => WorkspaceStyle | undefined) {
    this.page = pageOf(win);
    this.view = new WebContentsView({
      webPreferences: {
        session: session.fromPartition(LOCAL_PARTITION),
        preload: path.join(__dirname, "preload", "find.js"),
        contextIsolation: true,
        sandbox: true,
        nodeIntegration: false,
        webSecurity: true,
        webviewTag: false,
        spellcheck: false,
      },
    });
    const wc = (this.webContents = this.view.webContents);
    this.view.setBackgroundColor("#00000000");
    this.view.setVisible(false);
    wc.on("will-navigate", (e) => e.preventDefault());
    wc.setWindowOpenHandler(() => ({ action: "deny" }));
    addUnderOverlays(win, this.view);
    keepLanguage(wc);
    this.loaded = wc.loadFile(path.join(__dirname, "static", "find.html"), { query: pageWords() }).then(() => {
      const s = style();
      if (s) this.paint(s);
    }, () => undefined);

    const place = () => {
      if (win.isDestroyed()) return;
      const [width, height] = win.getContentSize() as [number, number];
      this.view.setBounds(findBarBounds({ width, height }, titleBarOf(win)));
    };
    place();
    win.contentView.on("bounds-changed", place);
    win.on("enter-full-screen", place);
    win.on("leave-full-screen", place);

    this.page.on("found-in-page", (_e, r) => {
      const found = this.tally.answered(r);
      if (found && this.up) wc.send(FindChannel.found, found);
    });
    // Another document: what was found is gone with the one before.
    this.page.on("did-navigate", () => this.close());
    this.page.on("render-process-gone", () => this.close());
    // A view's page outlives its window unless it is closed.
    win.once("closed", () => !wc.isDestroyed() && wc.close());
  }

  get isOpen(): boolean {
    return this.up;
  }

  open(last: string, way: Exclude<FindKey, "close"> = "next"): void {
    const again = this.up;
    this.up = true;
    // Above a view added since (서버's work space, the download panel).
    raiseUnderOverlays(this.win, this.view);
    this.view.setVisible(true);
    // At once, not when the page has loaded: what is typed meanwhile must not go into the console's message.
    this.webContents.focus();
    void this.loaded.then(() => {
      if (!this.up || this.webContents.isDestroyed()) return;
      this.webContents.send(FindChannel.open, again ? this.text : last);
      if (!again) this.look(last, way);
    });
  }

  look(text: string, way: Exclude<FindKey, "close"> = "next"): void {
    if (!this.up) return;
    this.text = text;
    this.turn++;
    this.tally.clear();
    if (text === "") {
      this.page.stopFindInPage("clearSelection");
      this.webContents.send(FindChannel.found, null);
      return;
    }
    void this.search({ forward: way === "next", findNext: true });
  }

  step(way: Exclude<FindKey, "close">): void {
    if (!this.up || this.text === "") return;
    // Before the first answer there is nothing to step from: the search under way ends on its first match.
    if (this.tally.now() === null) return;
    void this.search({ forward: way === "next", findNext: false });
  }

  close(): void {
    if (!this.up) return;
    this.up = false;
    this.turn++;
    const matched = (this.tally.now()?.matches ?? 0) > 0;
    this.tally.clear();
    const had = !this.webContents.isDestroyed() && this.webContents.isFocused();
    this.view.setVisible(false);
    if (this.page.isDestroyed()) return;
    // The match stays selected, to be copied or gone on from.
    this.page.stopFindInPage("keepSelection");
    if (had) this.page.focus();
    this.page.send(WebChannel.findEnd, matched || !had);
  }

  paint(style: WorkspaceStyle): void {
    if (!this.webContents.isDestroyed()) this.webContents.send(FindChannel.style, style);
  }

  /** `findNext` is Electron's name for a search begun anew; false goes on from the match before. */
  private async search(options: { forward: boolean; findNext: boolean }): Promise<void> {
    const turn = this.turn;
    await this.drawn();
    if (turn !== this.turn || this.page.isDestroyed()) return;
    this.tally.asked(this.page.findInPage(this.text, options));
  }

  /** The console has drawn what it keeps folded: the search sees only what is drawn. */
  private drawn(): Promise<void> {
    const n = ++asks;
    // The same caret as the preload takes from the console, in a canvas's or an app's frame, where no preload is.
    const frame = this.page.focusedFrame;
    const caret = frame && frame !== this.page.mainFrame ? frame.executeJavaScript("document.activeElement?.blur(); getSelection()?.removeAllRanges()").catch(() => undefined) : Promise.resolve();
    return new Promise((done) => {
      const end = () => {
        clearTimeout(timer);
        ipcMain.off(WebChannel.findDrawn, heard);
        done();
      };
      const heard = (e: IpcMainEvent, m: unknown) => {
        if (e.sender === this.page && m === n) void caret.then(end);
      };
      const timer = setTimeout(end, DRAWN_MS);
      ipcMain.on(WebChannel.findDrawn, heard);
      this.page.send(WebChannel.findDraw, n);
    });
  }
}
