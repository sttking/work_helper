// The work space's transfer queue: files going up to a tab's server or down to this PC, two at a time, each with its
// progress. A failed or stopped one stays in the list and goes on from where it stopped when the person resumes it (what is
// already at the destination without a gap, when it is not longer than the source). Folders are walked here: a folder
// dropped or picked is created on the other side and its files queued one by one.
import fs from "node:fs";
import path from "node:path";
import { errorText as message } from "../../core/format";
import { resumeAt } from "../../core/workspace";
import type { WsTransfer } from "../../shared/workspace";
import { type RemoteFiles, Stopped } from "./remoteFiles";
import { say } from "../../core/i18n";

/** How many transfers run at once, over all tabs. */
const RUNNING = 2;
/** How often the page hears progress, at most. */
const PROGRESS_MS = 250;
/** Finished rows kept in the list (the newest). */
const KEEP_DONE = 50;

interface Item extends WsTransfer {
  local: string;
  files: () => Promise<RemoteFiles>;
  ctrl: AbortController | null;
  /** Where this item starts: 0 replaces the destination, otherwise what is already there. */
  resume: boolean;
  /** Its tab closed: it cannot go on from this list. */
  gone: boolean;
}

export class Transfers {
  private readonly items = new Map<number, Item>();
  private seq = 0;
  private timer: NodeJS.Timeout | null = null;

  constructor(
    private readonly emit: (list: WsTransfer[]) => void,
    /** A transfer into `dir` on connection `conn` finished: the page lists it again. */
    private readonly changed: (conn: number, dir: string) => void,
  ) {}

  list(): WsTransfer[] {
    return [...this.items.values()].map(({ local: _l, files: _f, ctrl: _c, resume: _r, gone: _g, ...t }) => t);
  }

  /** Files moving or waiting their turn. */
  underWay(): number {
    return [...this.items.values()].filter((i) => i.state === "running" || i.state === "queued").length;
  }

  /** Queues one file. */
  add(t: { conn: number; host: string; dir: "up" | "down"; remote: string; local: string; size: number; files: () => Promise<RemoteFiles> }): void {
    const id = ++this.seq;
    const name = t.dir === "up" ? path.basename(t.local) : path.posix.basename(t.remote);
    this.items.set(id, { id, ...t, name, done: 0, state: "queued", resumable: false, ctrl: null, resume: false, gone: false });
    this.pump();
  }

  stop(id: number): void {
    const it = this.items.get(id);
    if (!it) return;
    if (it.state === "queued") {
      it.state = "stopped";
      it.resumable = true;
    }
    it.ctrl?.abort();
    this.publish();
  }

  resume(id: number): void {
    const it = this.items.get(id);
    if (!it || it.gone || (it.state !== "failed" && it.state !== "stopped")) return;
    it.state = "queued";
    it.resume = true;
    delete it.error;
    this.pump();
  }

  forget(id: number): void {
    const it = this.items.get(id);
    if (!it || it.state === "running") return;
    this.items.delete(id);
    this.publish();
  }

  /** A tab's connection closed: its waiting transfers stop (they can go on once it is open again — not from this list). */
  dropSession(conn: number): void {
    for (const it of this.items.values()) {
      if (it.conn !== conn) continue;
      it.gone = true;
      it.resumable = false;
      if (it.state === "running") it.ctrl?.abort();
      if (it.state === "queued" || it.state === "running") {
        it.state = "stopped";
        it.error = say("workspace.tabClosed");
      }
    }
    this.publish();
  }

  private pump(): void {
    const running = [...this.items.values()].filter((i) => i.state === "running").length;
    let free = RUNNING - running;
    for (const it of this.items.values()) {
      if (free <= 0) break;
      if (it.state !== "queued") continue;
      free--;
      void this.run(it);
    }
    this.trim();
    this.publish();
  }

  private async run(it: Item): Promise<void> {
    it.state = "running";
    it.ctrl = new AbortController();
    const signal = it.ctrl.signal;
    const progress = (n: number) => {
      it.done = n;
      this.soon();
    };
    try {
      const files = await it.files();
      let offset = 0;
      if (it.resume) {
        if (it.dir === "up") offset = resumeAt(fs.statSync(it.local).size, (await files.stat(it.remote))?.size ?? null);
        else offset = resumeAt(it.size, fs.existsSync(it.local) ? fs.statSync(it.local).size : null);
        // Pieces move side by side, so what is there may end past one that never arrived: `done` counts only up to the first gap.
        offset = Math.min(offset, it.done);
      }
      if (it.dir === "up") await files.put(it.local, it.remote, offset, progress, signal);
      else await files.get(it.remote, it.local, offset, progress, signal);
      it.state = "done";
      it.done = it.size;
      this.changed(it.conn, it.dir === "up" ? path.posix.dirname(it.remote) : path.dirname(it.local));
    } catch (e) {
      it.state = e instanceof Stopped || signal.aborted ? "stopped" : "failed";
      if (it.state === "failed") it.error = message(e);
      if (it.gone) it.error = say("workspace.tabClosed");
      it.resumable = !it.gone;
    } finally {
      it.ctrl = null;
      this.pump();
    }
  }

  private trim(): void {
    const done = [...this.items.values()].filter((i) => i.state === "done");
    for (const it of done.slice(0, Math.max(0, done.length - KEEP_DONE))) this.items.delete(it.id);
  }

  private soon(): void {
    if (this.timer) return;
    this.timer = setTimeout(() => {
      this.timer = null;
      this.publish();
    }, PROGRESS_MS);
  }

  private publish(): void {
    this.emit(this.list());
  }
}

/** Every file under a local path, with the remote directories to create first (a dropped or picked folder). */
export function walkLocal(local: string, remoteDir: string): { dirs: string[]; files: { local: string; remote: string; size: number }[] } {
  const dirs: string[] = [];
  const files: { local: string; remote: string; size: number }[] = [];
  const visit = (p: string, remote: string) => {
    const st = fs.lstatSync(p);
    if (st.isSymbolicLink()) return; // a link is not followed: it could lead anywhere on this PC
    if (st.isDirectory()) {
      dirs.push(remote);
      for (const name of fs.readdirSync(p).sort()) visit(path.join(p, name), path.posix.join(remote, name));
    } else if (st.isFile()) {
      files.push({ local: p, remote, size: st.size });
    }
  };
  visit(local, path.posix.join(remoteDir, path.basename(local)));
  return { dirs, files };
}

/** Every file under a remote folder, with the local folders to create first. */
export async function walkRemote(
  files: RemoteFiles,
  remote: string,
  localDir: string,
): Promise<{ dirs: string[]; items: { remote: string; local: string; size: number }[] }> {
  const dirs: string[] = [];
  const items: { remote: string; local: string; size: number }[] = [];
  const visit = async (r: string, l: string) => {
    dirs.push(l);
    const { entries } = await files.list(r);
    for (const e of entries) {
      const rp = path.posix.join(r, e.name);
      const lp = path.join(l, safeLocalName(e.name));
      if (e.kind === "dir") await visit(rp, lp);
      else if (e.kind === "file") items.push({ remote: rp, local: lp, size: e.size });
    }
  };
  await visit(remote, path.join(localDir, safeLocalName(path.posix.basename(remote))));
  return { dirs, items };
}

/** A remote name as a file name on this PC: characters Windows refuses become `_`, and no name walks out of its folder. */
export function safeLocalName(name: string): string {
  const s = name.replace(/[<>:"/\\|?*\u0000-\u001f]/g, "_").replace(/[. ]+$/, "_");
  return s === "" || s === "." || s === ".." ? "_" : s;
}
