// 서버's work space (ADR k5ws2e): the app's own page (static/workspace.html), drawn in the main window over the console's
// 서버 screen — a host list, a tab per open server, its terminals (one per pane) and its files on one connection, port
// forwards and a transfer queue. The console page only says where the space is on the screen and which host to bring forward; it never
// reaches the space's page, its sessions or a byte of them (they are a separate WebContents on the app's local session).
// Dialogs — a host key's first sight, a Tier-1 step-up, a delete — are the app's own.
import fs from "node:fs";
import path from "node:path";
import { app, clipboard, dialog, ipcMain, type IpcMainEvent, type IpcMainInvokeEvent, session, WebContentsView } from "electron";
import type { WorkspaceStyle } from "@contracts/native";
import { errorText as message } from "../../core/format";
import { parseForward } from "../../core/forward";
import { parseRect, parseStyle, scaleRect } from "../../core/viewRect";
import { claimShell, remoteChild } from "../../core/workspace";
import {
  type WsEvent,
  type WsFilesAnswer,
  type WsFilesRequest,
  type WsForwardAnswer,
  type WsHostsAnswer,
  type WsOpenAnswer,
  WorkspaceChannel,
} from "../../shared/workspace";
import { LOCAL_PARTITION } from "../config";
import { titleBarOf } from "../frame";
import { addUnderOverlays } from "../localWindow";
import type { MainWindow } from "../window";
import type { RemoteFiles } from "./remoteFiles";
import { type HostSession, Sessions, type ShellHandle } from "./sessions";
import { Transfers, walkLocal, walkRemote } from "./transfers";
import { say } from "../../core/i18n";
import { keepLanguage, pageWords } from "../language";

/** A tab's connection: every pane of the tab is a shell on it, and its files and forwards are the tab's. */
interface Conn {
  id: number;
  host: string;
  /** The session as it opens — one step-up for every pane waiting on it; null until a pane asks, and again once gone. */
  opening: Promise<HostSession> | null;
  session: HostSession | null;
  /** How the opening is going, for a pane that joins while it waits (a Tier-1 step-up). */
  stage: "connecting" | "step-up";
  terms: Set<Term>;
}

/** One pane's terminal: a shell on its tab's connection. */
interface Term {
  sid: number;
  conn: Conn;
  shell: ShellHandle | null;
  connecting: boolean;
  size: { cols: number; rows: number };
  /** The order its shell opened in, and its terminal on the server once a directory probe has matched it. */
  opened: number;
  tty: string | null;
}

/** A host name as the console page may pass it — nothing else reaches this side. */
const HOST = /^[A-Za-z0-9][A-Za-z0-9._-]{0,254}$/;

export function isHostName(v: unknown): v is string {
  return typeof v === "string" && HOST.test(v);
}

const str = (v: unknown): string => (typeof v === "string" ? v : "");
const int = (v: unknown): number | null => (typeof v === "number" && Number.isSafeInteger(v) ? v : null);

export class Workspace {
  private view: WebContentsView | null = null;
  private shown = false;
  private readonly terms = new Map<number, Term>();
  private readonly conns = new Map<number, Conn>();
  private seq = 0;
  private shellSeq = 0;
  private pendingFocus: string | null = null;
  private loaded = false;
  private readonly transfers: Transfers;
  /** The console's theme, as last told — the page is painted with it whenever it loads. */
  private painted: WorkspaceStyle | null = null;

  constructor(
    private readonly main: MainWindow,
    private readonly sessions: Sessions,
  ) {
    this.transfers = new Transfers(
      (list) => this.send({ type: "transfers", list }),
      (conn, dir) => {
        for (const t of this.conns.get(conn)?.terms ?? []) this.send({ type: "changed", sid: t.sid, dir });
      },
    );
    this.install();
  }

  /** Terminals open or being opened, and files moving. */
  open(): { terminals: number; transfers: number } {
    return { terminals: [...this.terms.values()].filter((t) => t.shell || t.connecting).length, transfers: this.transfers.underWay() };
  }

  /** The console's 서버 screen shows the space at `raw` (CSS pixels of the page). */
  show(raw: unknown): void {
    const r = parseRect(raw);
    if (!r) return this.hide();
    const v = this.ensureView();
    v.setBounds(scaleRect(r, this.main.webContents.getZoomFactor(), titleBarOf(this.main.win)));
    if (!this.shown) {
      this.shown = true;
      v.setVisible(true);
    }
  }

  /** The console's theme (설정): a scheme and colour tokens, checked here. */
  style(raw: unknown): void {
    const st = parseStyle(raw);
    if (!st) return;
    this.painted = st;
    this.send({ type: "style", style: st });
  }

  hide(): void {
    if (!this.shown || !this.view) return;
    this.shown = false;
    this.view.setVisible(false);
    this.main.webContents.focus();
  }

  /** Open (or bring forward) `host`'s tab — a tray menu, an approval window's [터미널], or the console asked. */
  focusHost(host: string): void {
    this.ensureView();
    if (!this.loaded) this.pendingFocus = host;
    else this.send({ type: "focus", host });
  }

  private ensureView(): WebContentsView {
    if (this.view) return this.view;
    const v = new WebContentsView({
      webPreferences: {
        session: session.fromPartition(LOCAL_PARTITION),
        preload: path.join(__dirname, "preload", "workspace.js"),
        contextIsolation: true,
        sandbox: true,
        nodeIntegration: false,
        webSecurity: true,
        webviewTag: false,
        spellcheck: false,
      },
    });
    v.setVisible(false);
    v.webContents.on("will-navigate", (e) => e.preventDefault());
    v.webContents.on("will-redirect", (e) => e.preventDefault());
    v.webContents.setWindowOpenHandler(() => ({ action: "deny" }));
    v.webContents.on("did-finish-load", () => {
      // A reload (Ctrl+R in the space) starts the page empty: its old tabs' sessions go with them.
      if (this.loaded) for (const sid of [...this.terms.keys()]) this.closeTerm(sid);
      this.loaded = true;
      if (this.pendingFocus) this.send({ type: "focus", host: this.pendingFocus });
      this.pendingFocus = null;
      if (this.painted) this.send({ type: "style", style: this.painted });
      this.send({ type: "transfers", list: this.transfers.list() });
    });
    // Under any of the app's pages drawn over the window (localWindow.ts), which stay on top.
    addUnderOverlays(this.main.win, v);
    // A console navigation to another page takes the space down until 서버 shows it again.
    this.main.webContents.on("did-start-navigation", (e) => {
      if (e.isMainFrame && !e.isSameDocument) this.hide();
    });
    keepLanguage(v.webContents);
    void v.webContents.loadFile(path.join(__dirname, "static", "workspace.html"), { query: pageWords() });
    this.view = v;
    return v;
  }

  private send(e: WsEvent): void {
    const wc = this.view?.webContents;
    if (wc && !wc.isDestroyed()) wc.send(WorkspaceChannel.event, e);
  }

  /** Only the space's own page, in its top frame, speaks for it. */
  private ours(e: IpcMainEvent | IpcMainInvokeEvent): boolean {
    const v = this.view;
    const f = e.senderFrame;
    return !!v && e.sender === v.webContents && !!f && f.parent === null && f.url.startsWith("file:");
  }

  private install(): void {
    ipcMain.handle(WorkspaceChannel.hosts, async (e): Promise<WsHostsAnswer | null> => {
      if (!this.ours(e)) return null;
      try {
        return { ok: true, ...(await this.sessions.hosts()) };
      } catch (err) {
        return { ok: false, error: message(err) };
      }
    });
    ipcMain.handle(WorkspaceChannel.open, async (e, host: unknown, cols: unknown, rows: unknown): Promise<WsOpenAnswer | null> => {
      if (!this.ours(e) || typeof host !== "string") return null;
      const conn: Conn = { id: ++this.seq, host, opening: null, session: null, stage: "connecting", terms: new Set() };
      this.conns.set(conn.id, conn);
      return { ok: true, sid: this.addTerm(conn, cols, rows).sid };
    });
    ipcMain.handle(WorkspaceChannel.split, async (e, sid: unknown, cols: unknown, rows: unknown): Promise<WsOpenAnswer | null> => {
      const from = this.ours(e) ? this.terms.get(int(sid) ?? -1) : undefined;
      if (!from) return null;
      return { ok: true, sid: this.addTerm(from.conn, cols, rows).sid };
    });
    ipcMain.handle(WorkspaceChannel.reconnect, async (e, sid: unknown, cols: unknown, rows: unknown): Promise<WsOpenAnswer | null> => {
      const t = this.ours(e) ? this.terms.get(int(sid) ?? -1) : undefined;
      if (!t || t.connecting) return null;
      const sh = t.shell;
      t.shell = null;
      sh?.close();
      t.size = { cols: int(cols) ?? t.size.cols, rows: int(rows) ?? t.size.rows };
      void this.connect(t);
      return { ok: true, sid: t.sid };
    });
    ipcMain.on(WorkspaceChannel.close, (e, sid: unknown) => {
      if (this.ours(e)) this.closeTerm(int(sid) ?? -1);
    });
    ipcMain.on(WorkspaceChannel.input, (e, sid: unknown, data: unknown) => {
      if (this.ours(e) && typeof data === "string") this.terms.get(int(sid) ?? -1)?.shell?.write(data);
    });
    ipcMain.on(WorkspaceChannel.resize, (e, sid: unknown, cols: unknown, rows: unknown) => {
      const t = this.ours(e) ? this.terms.get(int(sid) ?? -1) : undefined;
      const c = int(cols);
      const r = int(rows);
      if (!t || c === null || r === null || c <= 0 || r <= 0) return;
      t.size = { cols: c, rows: r };
      t.shell?.resize(c, r);
    });
    ipcMain.handle(WorkspaceChannel.files, async (e, sid: unknown, req: unknown): Promise<WsFilesAnswer | null> => {
      const t = this.ours(e) ? this.terms.get(int(sid) ?? -1) : undefined;
      if (!t) return null;
      try {
        return await this.files(t.conn, (req ?? {}) as WsFilesRequest);
      } catch (err) {
        return { ok: false, error: message(err) };
      }
    });
    ipcMain.handle(WorkspaceChannel.cwd, async (e, sid: unknown): Promise<string | null> => {
      const t = this.ours(e) ? this.terms.get(int(sid) ?? -1) : undefined;
      return t ? this.cwd(t) : null;
    });
    ipcMain.handle(WorkspaceChannel.forward, async (e, sid: unknown, req: unknown): Promise<WsForwardAnswer | null> => {
      const t = this.ours(e) ? this.terms.get(int(sid) ?? -1) : undefined;
      if (!t) return null;
      const fw = t.conn.session?.forwards;
      if (!fw) return { ok: false, error: say("workspace.noForward") };
      try {
        const r = (req ?? {}) as Record<string, unknown>;
        if (typeof r["add"] === "string") await fw.add(parseForward(r["add"]));
        else if (int(r["remove"]) !== null) fw.remove(int(r["remove"])!);
        return { ok: true, forwards: fw.list() };
      } catch (err) {
        return { ok: false, error: message(err) };
      }
    });
    ipcMain.handle(WorkspaceChannel.clipboardRead, (e) => (this.ours(e) ? clipboard.readText() : ""));
    ipcMain.on(WorkspaceChannel.clipboardWrite, (e, text: unknown) => {
      if (this.ours(e) && typeof text === "string") clipboard.writeText(text);
    });
    ipcMain.on(WorkspaceChannel.transfer, (e, id: unknown, action: unknown) => {
      const n = int(id);
      if (!this.ours(e) || n === null) return;
      if (action === "stop") this.transfers.stop(n);
      else if (action === "resume") this.transfers.resume(n);
      else if (action === "forget") this.transfers.forget(n);
    });
  }

  private addTerm(conn: Conn, cols: unknown, rows: unknown): Term {
    const t: Term = { sid: ++this.seq, conn, shell: null, connecting: false, size: { cols: int(cols) ?? 80, rows: int(rows) ?? 24 }, opened: 0, tty: null };
    this.terms.set(t.sid, t);
    conn.terms.add(t);
    void this.connect(t);
    return t;
  }

  /** The tab's session — opened once for every pane waiting on it, and again after it went away. */
  private sessionOf(c: Conn): Promise<HostSession> {
    if (c.opening) return c.opening;
    c.stage = "connecting";
    const p = this.sessions
      .open(c.host, (st) => {
        c.stage = st;
        for (const t of c.terms) if (t.connecting) this.send({ type: "state", sid: t.sid, state: st });
      })
      .then((s) => {
        if (c.opening !== p) {
          s.close();
          throw new Error(say("workspace.tabClosed"));
        }
        c.session = s;
        return s;
      });
    p.catch(() => {
      if (c.opening === p) c.opening = null;
    });
    c.opening = p;
    return p;
  }

  /** A new shell for the pane on its tab's connection. */
  private async connect(t: Term): Promise<void> {
    t.connecting = true;
    t.tty = null;
    this.send({ type: "state", sid: t.sid, state: t.conn.opening && !t.conn.session ? t.conn.stage : "connecting" });
    try {
      const s = await this.sessionOf(t.conn);
      if (!this.terms.has(t.sid)) return;
      const sh = await s.shell(t.size.cols, t.size.rows);
      if (!this.terms.has(t.sid)) return sh.close();
      t.shell = sh;
      t.opened = ++this.shellSeq;
      sh.onData((data) => this.send({ type: "data", sid: t.sid, data }));
      sh.onExit((m) => {
        if (t.shell !== sh) return;
        t.shell = null;
        t.tty = null;
        this.release(t.conn);
        this.send({ type: "state", sid: t.sid, state: "closed", message: m });
      });
      const session = { sid: t.sid, host: t.conn.host, route: s.route, tier: s.tier, forwarding: s.forwarding, follow: s.follow };
      this.send({ type: "state", sid: t.sid, state: "ready", session });
    } catch (err) {
      if (this.terms.has(t.sid)) this.send({ type: "state", sid: t.sid, state: "closed", message: message(err) });
    } finally {
      t.connecting = false;
      this.release(t.conn);
    }
  }

  /** Once no pane has a shell on it or waits for one, the connection goes — with its files, forwards and transfers. */
  private release(c: Conn): void {
    if ([...c.terms].some((t) => t.shell || t.connecting)) return;
    if (c.opening || c.session) this.transfers.dropSession(c.id);
    c.session?.close();
    c.session = null;
    c.opening = null;
    if (c.terms.size === 0) this.conns.delete(c.id);
  }

  private closeTerm(sid: number): void {
    const t = this.terms.get(sid);
    if (!t) return;
    this.terms.delete(sid);
    t.conn.terms.delete(t);
    const sh = t.shell;
    t.shell = null;
    sh?.close();
    this.release(t.conn);
  }

  /** The pane's directory: its shell is found among the connection's the first time it is asked. */
  private async cwd(t: Term): Promise<string | null> {
    const s = t.conn.session;
    if (!s?.follow || !t.shell) return null;
    const seen = await s.shells();
    if (!seen) return null;
    if (t.tty && !seen.some((x) => x.tty === t.tty)) t.tty = null;
    if (!t.tty) {
      const others = [...t.conn.terms].filter((o) => o !== t);
      const taken = new Set(others.map((o) => o.tty).filter((x): x is string => x !== null));
      const waiting = [...t.conn.terms].filter((o) => o.shell && !o.tty).sort((a, b) => a.opened - b.opened);
      t.tty = claimShell(seen, taken, waiting.indexOf(t));
    }
    return seen.find((x) => x.tty === t.tty)?.cwd ?? null;
  }

  private async files(c: Conn, req: WsFilesRequest): Promise<WsFilesAnswer> {
    const s = c.session;
    if (!s) throw new Error(say("workspace.notConnected"));
    const f = await s.files();
    const filesOf = () => s.files();
    switch (req.op) {
      case "list": {
        const p = str(req.path) || f.home;
        const r = await f.list(p);
        return { ok: true, home: f.home, path: r.path, entries: r.entries };
      }
      case "mkdir":
        await f.mkdir(str(req.path));
        return { ok: true };
      case "rename":
        await f.rename(str(req.from), str(req.to));
        return { ok: true };
      case "chmod": {
        const mode = int(req.mode);
        if (mode === null || mode < 0 || mode > 0o7777) throw new Error(say("workspace.badMode"));
        await f.chmod(str(req.path), mode);
        return { ok: true };
      }
      case "remove": {
        const target = f.at(str(req.path));
        const dir = req.dir === true;
        const r = await dialog.showMessageBox(this.main.win, {
          type: "warning",
          title: say("workspace.delete"),
          message: say("workspace.askDelete", { name: path.posix.basename(target), folder: dir ? say("workspace.folderMark") : "" }),
          detail: say("workspace.deleteDetail", { host: c.host, target, note: dir ? say("workspace.emptyOnly") : "" }),
          buttons: [say("workspace.delete"), say("common.cancel")],
          defaultId: 1,
          cancelId: 1,
        });
        if (r.response !== 0) return { ok: true, cancelled: true };
        await f.remove(target, dir);
        return { ok: true };
      }
      case "upload-pick": {
        const picked = await dialog.showOpenDialog(this.main.win, {
          title: say("workspace.uploadTo", { host: c.host }),
          properties: req.folder ? ["openDirectory", "multiSelections"] : ["openFile", "multiSelections"],
        });
        if (picked.canceled || picked.filePaths.length === 0) return { ok: true, cancelled: true };
        return this.upload(c, f, filesOf, str(req.dir), picked.filePaths);
      }
      case "upload-paths": {
        const paths = Array.isArray(req.paths) ? req.paths.filter((p): p is string => typeof p === "string" && path.isAbsolute(p)) : [];
        if (paths.length === 0) return { ok: true, cancelled: true };
        return this.upload(c, f, filesOf, str(req.dir), paths);
      }
      case "download": {
        const items = Array.isArray(req.items) ? req.items.filter((i) => i && typeof i.path === "string") : [];
        if (items.length === 0) return { ok: true, cancelled: true };
        const picked = await dialog.showOpenDialog(this.main.win, {
          title: say("workspace.downloadTo", { host: c.host }),
          defaultPath: app.getPath("downloads"),
          properties: ["openDirectory", "createDirectory"],
        });
        if (picked.canceled || !picked.filePaths[0]) return { ok: true, cancelled: true };
        return this.download(c, f, filesOf, picked.filePaths[0], items);
      }
      default:
        throw new Error(say("workspace.unknown"));
    }
  }

  /** Queues PC paths up into `dir`: a clash at the top asks once — replace them or skip them. */
  private async upload(c: Conn, f: RemoteFiles, filesOf: () => Promise<RemoteFiles>, dirIn: string, paths: string[]): Promise<WsFilesAnswer> {
    const dir = f.at(dirIn || f.home);
    const present = new Set((await f.list(dir)).entries.map((e) => e.name));
    const clash = paths.map((p) => path.basename(p)).filter((n) => present.has(n));
    let skip = new Set<string>();
    if (clash.length > 0) {
      const r = await dialog.showMessageBox(this.main.win, {
        type: "warning",
        title: say("workspace.upload"),
        message: say("workspace.existsThere", { host: c.host }),
        detail: clash.slice(0, 20).join("\n") + (clash.length > 20 ? say("workspace.more", { n: clash.length - 20 }) : ""),
        buttons: [say("workspace.overwrite"), say("workspace.skip"), say("common.cancel")],
        defaultId: 2,
        cancelId: 2,
      });
      if (r.response === 2) return { ok: true, cancelled: true };
      if (r.response === 1) skip = new Set(clash);
    }
    let queued = 0;
    for (const p of paths) {
      if (skip.has(path.basename(p))) continue;
      remoteChild(dir, path.basename(p));
      const w = walkLocal(p, dir);
      for (const d of w.dirs) await f.mkdir(d).catch(() => undefined); // already there is fine
      for (const file of w.files) {
        this.transfers.add({ conn: c.id, host: c.host, dir: "up", remote: file.remote, local: file.local, size: file.size, files: filesOf });
        queued++;
      }
    }
    return { ok: true, queued };
  }

  /** Queues remote entries down into the PC folder `local`: a clash asks once — replace them or skip them. */
  private async download(c: Conn, f: RemoteFiles, filesOf: () => Promise<RemoteFiles>, local: string, items: { path: string; dir: boolean }[]): Promise<WsFilesAnswer> {
    const plan: { remote: string; local: string; size: number }[] = [];
    const dirs: string[] = [];
    for (const it of items) {
      const remote = f.at(it.path);
      if (it.dir) {
        const w = await walkRemote(f, remote, local);
        dirs.push(...w.dirs);
        plan.push(...w.items);
      } else {
        const st = await f.stat(remote);
        if (!st || st.kind !== "file") continue;
        plan.push({ remote, local: path.join(local, path.posix.basename(remote)), size: st.size });
      }
    }
    const clash = plan.filter((p) => fs.existsSync(p.local));
    let skip = new Set<string>();
    if (clash.length > 0) {
      const r = await dialog.showMessageBox(this.main.win, {
        type: "warning",
        title: say("workspace.download"),
        message: say("workspace.existsHere"),
        detail: clash.slice(0, 20).map((c) => c.local).join("\n") + (clash.length > 20 ? say("workspace.more", { n: clash.length - 20 }) : ""),
        buttons: [say("workspace.overwrite"), say("workspace.skip"), say("common.cancel")],
        defaultId: 2,
        cancelId: 2,
      });
      if (r.response === 2) return { ok: true, cancelled: true };
      if (r.response === 1) skip = new Set(clash.map((c) => c.local));
    }
    for (const d of dirs) fs.mkdirSync(d, { recursive: true });
    let queued = 0;
    for (const p of plan) {
      if (skip.has(p.local)) continue;
      this.transfers.add({ conn: c.id, host: c.host, dir: "down", remote: p.remote, local: p.local, size: p.size, files: filesOf });
      queued++;
    }
    return { ok: true, queued };
  }
}
