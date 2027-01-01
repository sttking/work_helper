// A download goes straight to the downloads folder, as in Chrome — no save dialog. A name already there, or one a download
// still under way holds, becomes `name (1).ext` (core/downloadName). While any run, the taskbar icon (the Dock's on macOS)
// shows how far they are, and the app draws its own download panel over the bottom-right of the main window
// (static/downloads.html): each download's progress, speed and time left with 일시정지 and 취소,
// then 열기 and 폴더에서 보기, or 다시 시도. It opens when one starts — at the click, when the console says it is about
// to ask for one or begins to read a file itself. A finished one leaves it by itself a few seconds later and a failed one
// stays; the menu's 다운로드 lists them all again. A finished or failed one is told in a notification only when the person
// is not looking at the window (core/downloads).
//
// The console page gets nothing of this back: not a name, a path or a byte count. The panel is a page of the app's own.
import fs from "node:fs";
import path from "node:path";
import {
  app,
  type DownloadItem,
  ipcMain,
  type IpcMainEvent,
  Notification,
  type Session,
  session as electronSession,
  shell,
  type WebContents,
  WebContentsView,
} from "electron";
import type { WorkspaceStyle } from "@contracts/native";
import { freeName, safeFileName } from "../core/downloadName";
import {
  expectedName,
  expectedUrl,
  FADE_MS,
  forgotten,
  isLive,
  LEAVE_AFTER_MS,
  leavesByItself,
  leavingRuns,
  notifyWanted,
  RateMeter,
  retryable,
  withoutFinished,
} from "../core/downloads";
import { formatBytes } from "../core/format";
import { parseStyle } from "../core/viewRect";
import { type DownloadRow, DownloadsChannel, type DownloadsState, type PanelAction, type RowAction } from "../shared/downloads";
import { LOCAL_PARTITION, SERVER_ORIGIN } from "./config";
import { titleBarOf } from "./frame";
import { addUnderOverlays } from "./localWindow";
import type { MainWindow } from "./window";
import { appIcon } from "./branding";
import { say } from "../core/i18n";
import { keepLanguage, pageWords } from "./language";

interface Entry {
  row: DownloadRow;
  /** The address asked for — matched to the download when the server answers, and asked again by 다시 시도. */
  url: string;
  ses: Session;
  /** The page that reads the file itself and its key for it, until the page is gone; null for any other download. */
  readBy: { page: WebContents; key: string } | null;
  item: DownloadItem | null;
  file: string | null;
  meter: RateMeter;
  /** 취소 was pressed while the server was still preparing: the download it turns into is refused when it comes. */
  refuse: boolean;
  /** It left the panel; only the list the person opens still shows it. */
  left: boolean;
  /** Until it starts to leave, then until its fade is over. */
  leaveTimer: NodeJS.Timeout | null;
}

/** Room around the panel's card for its shadow, in the panel page — the card sits this far in from the view's edges. */
const SHADOW = 16;
/** The card's distance from the window's right and bottom edges. */
const EDGE = 16;
const MAX_W = 420;
const MAX_H = 520;

export class Downloads {
  private readonly entries: Entry[] = [];
  private seq = 0;
  /** Paths given to downloads under way — not on disk yet, but not free. */
  private readonly held = new Set<string>();
  /** Pages whose end is watched, for the files they read themselves. */
  private readonly watched = new WeakSet<WebContents>();
  /** Addresses of files cancelled while a page still read them, whose row was cleared before the page was done. */
  private readonly refused = new Set<string>();
  // Shown notifications are kept referenced: a collected one loses its click handler (Windows).
  private readonly shown = new Set<Notification>();
  private view: WebContentsView | null = null;
  private open = false;
  private hovered = false;
  /** The person opened the list from the menu: every download of this run, until they leave it. */
  private listing = false;
  private size = { width: 0, height: 0 };
  private painted: WorkspaceStyle | null = null;
  private pushQueued = false;

  constructor(private readonly window: MainWindow) {
    this.install();
    this.window.win.on("resize", () => this.place());
    this.window.win.on("focus", () => this.settled());
    this.window.win.on("blur", () => this.settled());
  }

  /** Downloads under way, paused ones and those the server still prepares included. */
  underWay(): number {
    return this.entries.filter((x) => isLive(x.row.state)).length;
  }

  /** Downloads in `ses` save without asking. */
  watch(ses: Session): void {
    ses.on("will-download", (e, item) => this.start(e, item, ses));
  }

  /**
   * The console's own session: a download the console said it asked for that the server answered with something other
   * than a file (an error page, a dropped connection) stops preparing and says so.
   */
  watchRequests(ses: Session): void {
    const filter = { urls: [`${SERVER_ORIGIN}/*`] };
    ses.webRequest.onBeforeRedirect(filter, (d) => {
      for (const en of this.entries) if (en.row.state === "preparing" && !en.item && en.url === d.url) en.url = d.redirectURL;
    });
    const ended = (url: string, reason: string) => {
      // A download's request may end before Electron hands the download over; give it a turn first.
      setImmediate(() => {
        const en = this.entries.find((x) => x.row.state === "preparing" && !x.item && x.url === url);
        if (!en) return;
        en.row.state = "failed";
        en.row.reason = reason;
        this.settled();
      });
    };
    ses.webRequest.onCompleted(filter, (d) => ended(d.url, say("download.noFile", { statusCode: d.statusCode })));
    ses.webRequest.onErrorOccurred(filter, (d) => ended(d.url, say("download.cut")));
  }

  /** The console is about to ask for `rawUrl` (a download link was clicked): show it preparing until the server answers. */
  expect(rawUrl: unknown, rawName: unknown): void {
    const url = expectedUrl(rawUrl, SERVER_ORIGIN);
    if (!url) return;
    if (this.entries.some((x) => x.row.state === "preparing" && !x.item && x.url === url)) return;
    const name = expectedName(rawName) ?? safeFileName(lastSegment(url));
    this.add({ name, url, ses: this.window.webContents.session, state: "preparing" });
    this.unfold();
  }

  /** `page` began to read a file it will save: a download from now on, though Electron hears of it only once it has all arrived. */
  coming(page: WebContents, key: unknown, rawName: unknown): void {
    if (typeof key !== "string") return;
    if (!this.watched.has(page)) {
      this.watched.add(page);
      const gone = () => this.pageGone(page);
      page.on("did-navigate", gone);
      page.on("render-process-gone", gone);
      page.once("destroyed", gone);
    }
    // No address yet: nothing the server answers is taken for this row.
    const en = this.add({ name: expectedName(rawName) ?? "download", url: "", ses: page.session, state: "preparing" });
    en.readBy = { page, key };
    this.unfold();
  }

  /** `page` has read the file and saves it from `rawUrl`, or could not read it. */
  came(page: WebContents, key: unknown, rawUrl: unknown): void {
    const en = this.entries.find((x) => x.readBy?.page === page && x.readBy.key === key);
    const url = expectedUrl(rawUrl, SERVER_ORIGIN);
    if (!url) {
      if (en) this.unread(en);
      return;
    }
    // The download may have reached the app before this word of it, and has a row of its own then.
    const begun = this.entries.find((x) => x !== en && x.url === url);
    if (!en || en.refuse) {
      if (begun) begun.item?.cancel();
      else if (en) en.url = url;
      else this.refused.add(url);
      return;
    }
    if (!begun) {
      en.url = url;
      return;
    }
    this.forget(en);
    this.settled();
  }

  /** What a page was reading ends with it: left as under way, it would hold a new version back for good. */
  private pageGone(page: WebContents): void {
    for (const en of [...this.entries]) {
      if (en.readBy?.page !== page) continue;
      en.readBy = null;
      this.unread(en);
    }
  }

  private unread(en: Entry): void {
    if (en.row.state !== "preparing" || en.item) return;
    en.row.state = "failed";
    this.settled();
  }

  /** The menu's 다운로드: the downloads of this run, those that left the panel included. */
  list(): void {
    this.window.show();
    for (const en of this.entries) if (en.row.state === "done" && en.file) en.row.missing = !fs.existsSync(en.file);
    this.listing = true;
    this.unfold();
    this.settled();
    this.ensureView().webContents.focus();
  }

  /** The console's theme, as 서버's work space is given it. */
  style(raw: unknown): void {
    const st = parseStyle(raw);
    if (!st) return;
    this.painted = st;
    this.view?.webContents.send(DownloadsChannel.style, st);
  }

  private add(o: { name: string; url: string; ses: Session; state: DownloadRow["state"] }): Entry {
    const en: Entry = {
      row: { id: ++this.seq, name: o.name, state: o.state, received: 0, total: 0, rate: 0, missing: false, retryable: retryable(o.url), reason: "", leaving: false },
      url: o.url,
      ses: o.ses,
      readBy: null,
      item: null,
      file: null,
      meter: new RateMeter(),
      refuse: false,
      left: false,
      leaveTimer: null,
    };
    this.entries.unshift(en);
    return en;
  }

  private start(e: Electron.Event, item: DownloadItem, ses: Session): void {
    const url = item.getURLChain()[0] ?? item.getURL();
    const final = item.getURL();
    if (this.refused.delete(url)) {
      e.preventDefault();
      return;
    }
    // The row the console's click made, or one 다시 시도 or a failed request left for this address (newest first).
    let en = this.entries.find(
      (x) => !x.item && (x.row.state === "preparing" || x.row.state === "failed" || x.refuse) && (x.url === url || x.url === final),
    );
    if (en?.refuse) {
      e.preventDefault();
      en.refuse = false;
      return;
    }
    const dir = app.getPath("downloads");
    const name = freeName(safeFileName(item.getFilename()), (c) => {
      const p = path.join(dir, c);
      return this.held.has(p) || fs.existsSync(p);
    });
    const file = path.join(dir, name);
    item.setSavePath(file);
    this.held.add(file);
    en ??= this.add({ name, url, ses, state: "running" });
    Object.assign(en.row, { name, state: "running", received: 0, total: item.getTotalBytes(), rate: 0, missing: false, reason: "" });
    en.item = item;
    en.file = file;
    en.url = url;
    en.ses = ses;
    en.meter.reset();
    this.stay(en);
    this.unfold();
    item.on("updated", (_e, state) => {
      en.row.received = item.getReceivedBytes();
      en.row.total = item.getTotalBytes();
      if (state === "interrupted" || item.isPaused()) {
        // A connection cut on the way waits for 재개: nothing asks the server again by itself.
        en.row.state = "paused";
        en.row.reason = item.isPaused() ? "" : say("download.cut");
        en.meter.reset();
        en.row.rate = 0;
      } else {
        en.row.state = "running";
        en.meter.add(Date.now(), en.row.received);
        en.row.rate = en.meter.rate();
      }
      this.changed();
    });
    item.once("done", (_e, state) => {
      this.held.delete(file);
      en.row.received = item.getReceivedBytes();
      en.row.rate = 0;
      en.item = null;
      if (state === "completed") {
        en.row.state = "done";
        en.row.total = en.row.received;
        if (process.platform === "darwin") app.dock?.downloadFinished(file);
        this.notify(say("download.complete"), say("download.completeBody", { name, received: formatBytes(en.row.received) }), file);
      } else if (state === "cancelled") {
        en.row.state = "cancelled";
      } else {
        en.row.state = "failed";
        en.row.reason = say("download.cutOrUnsaved");
        this.notify(say("download.couldNot"), say("download.couldNotBody", { name }), null);
      }
      this.settled();
    });
    this.changed();
  }

  // ---- the panel's buttons ----

  private act(id: number, action: RowAction): void {
    const en = this.entries.find((x) => x.row.id === id);
    if (!en) return;
    const item = en.item;
    switch (action) {
      case "pause":
        if (!item || item.isPaused()) return;
        item.pause();
        en.row.state = "paused";
        en.row.rate = 0;
        en.meter.reset();
        break;
      case "resume":
        if (!item?.canResume()) return;
        item.resume();
        en.row.state = "running";
        en.row.reason = "";
        break;
      case "cancel":
        if (item) item.cancel();
        else if (en.row.state === "preparing") {
          // The request is the page's and cannot be stopped from here; the download it turns into is refused (start()).
          en.row.state = "cancelled";
          en.refuse = true;
        }
        break;
      case "retry":
        if (!en.row.retryable || isLive(en.row.state)) return;
        Object.assign(en.row, { state: "preparing", received: 0, total: 0, rate: 0, reason: "", missing: false });
        en.file = null;
        en.refuse = false;
        this.stay(en);
        en.ses.downloadURL(en.url);
        break;
      case "open":
      case "show":
        if (en.row.state !== "done" || !en.file) return;
        if (!fs.existsSync(en.file)) en.row.missing = true;
        else if (action === "open") void shell.openPath(en.file);
        else shell.showItemInFolder(en.file);
        break;
      case "remove":
        if (isLive(en.row.state)) return;
        this.forget(en);
        if (this.shownRows().length === 0 && !this.listing) this.fold();
        break;
    }
    this.settled();
  }

  private panel(action: PanelAction): void {
    if (action === "open") this.unfold();
    else if (action === "fold") this.fold();
    else if (action === "folder") void shell.openPath(app.getPath("downloads"));
    else if (action === "clear") {
      const keep = withoutFinished(this.entries.map((x) => x.row));
      for (const en of this.entries.filter((x) => !keep.includes(x.row))) this.forget(en);
      if (this.entries.length === 0) this.fold();
      this.changed();
    }
  }

  private unfold(): void {
    this.open = true;
    this.changed();
  }

  private fold(): void {
    if (!this.open) return;
    this.open = false;
    this.listing = false;
    // The card is gone from under the pointer, and a page that is hidden or shrunk away is not told that it left.
    this.hovered = false;
    this.settled();
    this.giveBackFocus();
  }

  private giveBackFocus(): void {
    if (this.view?.webContents.isFocused()) this.window.webContents.focus();
  }

  private forget(en: Entry): void {
    this.stay(en);
    this.entries.splice(this.entries.indexOf(en), 1);
  }

  /** Back in the panel, with no time running. */
  private stay(en: Entry): void {
    if (en.leaveTimer) clearTimeout(en.leaveTimer);
    en.leaveTimer = null;
    en.row.leaving = false;
    en.left = false;
  }

  /** The rows drawn now. */
  private shownRows(): Entry[] {
    return this.listing ? this.entries : this.entries.filter((x) => !x.left);
  }

  /** After anything that ends a download, or that starts or stops the time a finished one has left in the panel. */
  private settled(): void {
    for (const row of forgotten(this.entries.map((x) => x.row))) this.forget(this.entries.find((x) => x.row === row)!);
    const runs = leavingRuns({ hovered: this.hovered, listing: this.listing, focused: this.window.win.isFocused() });
    for (const en of this.entries) {
      if (en.left) continue;
      if (!runs || !leavesByItself(en.row.state)) this.stay(en);
      else en.leaveTimer ??= setTimeout(() => this.leave(en), LEAVE_AFTER_MS);
    }
    this.changed();
  }

  private leave(en: Entry): void {
    en.row.leaving = true;
    en.leaveTimer = setTimeout(() => {
      this.stay(en);
      en.left = true;
      if (this.shownRows().length === 0) {
        this.open = false;
        this.hovered = false;
        this.giveBackFocus();
      }
      this.changed();
    }, FADE_MS);
    this.changed();
  }

  // ---- drawing ----

  /** Many `updated` events a second come together into one redraw. */
  private changed(): void {
    if (this.pushQueued) return;
    this.pushQueued = true;
    setImmediate(() => {
      this.pushQueued = false;
      this.progress();
      this.push();
    });
  }

  private push(): void {
    const rows = this.shownRows();
    const empty = rows.length === 0 && !this.listing;
    if (empty && !this.view) return;
    const v = this.ensureView();
    const state: DownloadsState = { rows: rows.map((x) => ({ ...x.row })), open: this.open, listing: this.listing };
    v.webContents.send(DownloadsChannel.state, state);
    v.setVisible(!empty && this.size.width > 0);
    // Kept above 서버's work space, which adds its view later — but below the app's own overlays
    // (the picker, an approval drawn inside the main window), which stay its last children.
    if (!empty) addUnderOverlays(this.window.win, v);
    this.place();
  }

  /** The panel at the window's bottom-right corner, as large as its page asked. */
  private place(): void {
    const v = this.view;
    if (!v || this.size.width === 0) return;
    const [cw, ch] = this.window.win.getContentSize() as [number, number];
    const width = Math.min(this.size.width, MAX_W, cw);
    const height = Math.min(this.size.height, MAX_H, ch - titleBarOf(this.window.win));
    const inset = EDGE - SHADOW;
    v.setBounds({ x: Math.max(0, cw - width - inset), y: Math.max(0, ch - height - inset), width, height });
  }

  private ensureView(): WebContentsView {
    if (this.view) return this.view;
    const v = new WebContentsView({
      webPreferences: {
        session: electronSession.fromPartition(LOCAL_PARTITION),
        preload: path.join(__dirname, "preload", "downloads.js"),
        contextIsolation: true,
        sandbox: true,
        nodeIntegration: false,
        webSecurity: true,
        webviewTag: false,
        spellcheck: false,
      },
    });
    v.setBackgroundColor("#00000000");
    v.setVisible(false);
    v.webContents.on("will-navigate", (e) => e.preventDefault());
    v.webContents.on("will-redirect", (e) => e.preventDefault());
    v.webContents.setWindowOpenHandler(() => ({ action: "deny" }));
    // A press outside the list closes it, as a menu; another window coming forward does not.
    v.webContents.on("blur", () => setImmediate(() => this.listing && this.window.win.isFocused() && !v.webContents.isFocused() && this.fold()));
    v.webContents.on("did-finish-load", () => {
      if (this.painted) v.webContents.send(DownloadsChannel.style, this.painted);
      this.push();
    });
    addUnderOverlays(this.window.win, v);
    keepLanguage(v.webContents);
    void v.webContents.loadFile(path.join(__dirname, "static", "downloads.html"), { query: pageWords() });
    this.view = v;
    return v;
  }

  /** Only the panel's own page, in its top frame, speaks for it. */
  private ours(e: IpcMainEvent): boolean {
    const f = e.senderFrame;
    return !!this.view && e.sender === this.view.webContents && !!f && f.parent === null && f.url.startsWith("file:");
  }

  private install(): void {
    const on = (ch: string, fn: (...args: unknown[]) => void) =>
      ipcMain.on(ch, (e, ...args: unknown[]) => {
        if (this.ours(e)) fn(...args);
      });
    const ROW = new Set<RowAction>(["pause", "resume", "cancel", "retry", "open", "show", "remove"]);
    const PANEL = new Set<PanelAction>(["open", "fold", "clear", "folder"]);
    on(DownloadsChannel.act, (id, action) => {
      if (typeof id === "number" && ROW.has(action as RowAction)) this.act(id, action as RowAction);
    });
    on(DownloadsChannel.panel, (action) => {
      if (PANEL.has(action as PanelAction)) this.panel(action as PanelAction);
    });
    on(DownloadsChannel.size, (w, h) => {
      const n = (v: unknown, max: number) => (typeof v === "number" && Number.isFinite(v) ? Math.max(0, Math.min(Math.ceil(v), max)) : 0);
      this.size = { width: n(w, MAX_W), height: n(h, MAX_H) };
      if (this.view) this.view.setVisible((this.listing || this.shownRows().length > 0) && this.size.width > 0);
      this.place();
    });
    on(DownloadsChannel.hover, (over) => {
      this.hovered = over === true;
      this.settled();
    });
  }

  /** The taskbar's bar: the bytes of every running download together, unknown sizes as a moving bar, none as no bar. */
  private progress(): void {
    const win = this.window.win;
    if (win.isDestroyed()) return;
    const live = this.entries.filter((x) => isLive(x.row.state));
    if (live.length === 0) return win.setProgressBar(-1);
    let got = 0;
    let total = 0;
    for (const { row } of live) {
      if (row.state === "preparing" || row.total <= 0) return win.setProgressBar(2, { mode: "indeterminate" });
      got += row.received;
      total += row.total;
    }
    win.setProgressBar(Math.min(got / total, 1), live.every((x) => x.row.state === "paused") ? { mode: "paused" } : undefined);
  }

  private notify(title: string, body: string, file: string | null): void {
    const w = this.window.win;
    if (!notifyWanted({ visible: w.isVisible(), minimized: w.isMinimized(), focused: w.isFocused() })) return;
    if (!Notification.isSupported()) return;
    const note = new Notification({ title, body, icon: appIcon() });
    if (file) note.on("click", () => shell.showItemInFolder(file));
    note.on("close", () => this.shown.delete(note));
    this.shown.add(note);
    note.show();
  }
}

/** The last part of an address's path, decoded where it can be — the name of a download the console did not name. */
function lastSegment(url: string): string {
  const seg = new URL(url).pathname.split("/").pop() ?? "";
  try {
    return decodeURIComponent(seg);
  } catch {
    return seg;
  }
}
