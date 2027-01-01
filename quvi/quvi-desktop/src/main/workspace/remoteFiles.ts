// A work space tab's files, on either side of where its SSH session runs: SFTP on the connection this PC holds (a short
// certificate — an internal box, a `key` customer domain), or quring's session on the account it keeps (a `password`
// domain, `sftp_*` over the relay link) where this PC only carries the operations and the bytes of the file being moved.
// A transfer goes on from an offset (a resumed one) and reports its progress; it stops when its signal says so.
import fs from "node:fs";
import type { FileEntryWithStats, SFTPWrapper, Stats } from "ssh2";
import { SFTP_CHUNK, type SftpEntry, type SftpRequest, type SftpResultMsg } from "@contracts/ssh";
import { resolveRemote, sortEntries } from "../../core/files";
import type { WsEntry } from "../../shared/workspace";
import { say } from "../../core/i18n";

export interface RemoteStat {
  kind: SftpEntry["kind"];
  size: number;
  mode?: number;
}

export interface Progress {
  (done: number): void;
}

export class Stopped extends Error {
  constructor() {
    super(say("transfer.stopped"));
  }
}

export interface RemoteFiles {
  /** The directory shown first. */
  readonly home: string;
  /** `p` as an absolute path (relative ones under `home`). */
  at(p: string): string;
  list(path: string): Promise<{ path: string; entries: WsEntry[] }>;
  /** null when nothing is there. */
  stat(path: string): Promise<RemoteStat | null>;
  mkdir(path: string): Promise<void>;
  rename(from: string, to: string): Promise<void>;
  remove(path: string, dir: boolean): Promise<void>;
  chmod(path: string, mode: number): Promise<void>;
  /** This PC's `local` to `remote`, from `offset` (0 creates or replaces it). */
  put(local: string, remote: string, offset: number, progress: Progress, signal: AbortSignal): Promise<void>;
  /** `remote` to this PC's `local`, from `offset` (0 creates or replaces it). */
  get(remote: string, local: string, offset: number, progress: Progress, signal: AbortSignal): Promise<void>;
  close(): void;
}

function call<T>(fn: (cb: (err: Error | null | undefined, v?: T) => void) => void, what: string): Promise<T> {
  return new Promise<T>((ok, fail) => fn((err, v) => (err ? fail(new Error(`${what}: ${err.message}`)) : ok(v as T))));
}

function kindOf(a: Pick<Stats, "isDirectory" | "isFile" | "isSymbolicLink">): SftpEntry["kind"] {
  return a.isDirectory() ? "dir" : a.isFile() ? "file" : a.isSymbolicLink() ? "link" : "other";
}

function entryOf(e: FileEntryWithStats): WsEntry {
  const a = e.attrs;
  return { name: e.filename, kind: kindOf(a), size: Number(a.size) || 0, mtime: Number(a.mtime) || 0, mode: Number(a.mode) & 0o7777 };
}

/** How many SFTP writes or reads are in flight at once, and each one's size — a long line is filled, as `fastPut` does. */
const PARALLEL = 32;
const PIECE = 64 * 1024;

/**
 * `size - from` bytes in pieces at increasing positions, `PARALLEL` at a time; `done` is the contiguous count reported.
 * The first piece that fails ends it at once, with others still on the line: `one` asks `over()` after waiting and leaves the
 * local file alone then — its number is closed and may be another file's by now.
 */
async function pieces(
  from: number,
  size: number,
  signal: AbortSignal,
  progress: Progress,
  one: (pos: number, len: number, buf: Buffer, over: () => boolean) => Promise<void>,
): Promise<void> {
  let next = from;
  const finished = new Map<number, number>();
  let done = from;
  let ended = false;
  const over = () => ended;
  const worker = async () => {
    const buf = Buffer.alloc(PIECE);
    while (!ended && next < size) {
      if (signal.aborted) throw new Stopped();
      const pos = next;
      const len = Math.min(PIECE, size - pos);
      next += len;
      await one(pos, len, buf, over);
      if (ended) return;
      finished.set(pos, len);
      // Report only what is written without a gap: a resume from `done` loses nothing.
      while (finished.has(done)) {
        const l = finished.get(done)!;
        finished.delete(done);
        done += l;
      }
      progress(done);
    }
  };
  try {
    await Promise.all(Array.from({ length: PARALLEL }, worker));
  } finally {
    ended = true;
  }
}

/**
 * SFTP on a connection this PC holds. `start`: the directory to show first, or the login's home. Closing it closes the
 * SFTP channel only — the connection belongs to the tab.
 */
export async function directFiles(s: SFTPWrapper, start: string | null): Promise<RemoteFiles> {
  const dir = start && start.trim() !== "" ? (start.startsWith("/") ? start : start.replace(/^~\/?/, "") || ".") : ".";
  const home = await call<string>((cb) => s.realpath(dir, cb), dir).catch(() => call<string>((cb) => s.realpath(".", cb), "."));
  const at = (p: string) => resolveRemote(home, p);
  const statOf = async (p: string): Promise<RemoteStat | null> => {
    try {
      const a = await call<Stats>((cb) => s.stat(p, cb), p);
      return { kind: kindOf(a), size: Number(a.size) || 0, mode: Number(a.mode) & 0o7777 };
    } catch (e) {
      if (/no such file|does not exist/i.test(e instanceof Error ? e.message : "")) return null;
      throw e;
    }
  };
  return {
    home,
    at,
    async list(path) {
      const p = at(path);
      const l = await call<FileEntryWithStats[]>((cb) => s.readdir(p, cb), p);
      return { path: p, entries: sortEntries(l.map(entryOf)) as WsEntry[] };
    },
    stat: (path) => statOf(at(path)),
    mkdir: (path) => call<void>((cb) => s.mkdir(at(path), cb), at(path)),
    rename: (from, to) => call<void>((cb) => s.rename(at(from), at(to), cb), at(from)),
    remove: (path, dir) => call<void>((cb) => (dir ? s.rmdir(at(path), cb) : s.unlink(at(path), cb)), at(path)),
    chmod: (path, mode) => call<void>((cb) => s.chmod(at(path), mode & 0o7777, cb), at(path)),
    async put(local, remote, offset, progress, signal) {
      const r = at(remote);
      const fd = fs.openSync(local, "r");
      let handle: Buffer | null = null;
      try {
        const size = fs.fstatSync(fd).size;
        handle = await call<Buffer>((cb) => s.open(r, offset > 0 ? "r+" : "w", cb), r);
        const h = handle;
        progress(offset);
        await pieces(offset, size, signal, progress, async (pos, len, buf) => {
          const n = fs.readSync(fd, buf, 0, len, pos);
          if (n !== len) throw new Error(say("transfer.changedUp"));
          await call<void>((cb) => s.write(h, buf, 0, len, pos, cb), r);
        });
      } finally {
        fs.closeSync(fd);
        if (handle) await call<void>((cb) => s.close(handle!, cb), r).catch(() => undefined);
      }
    },
    async get(remote, local, offset, progress, signal) {
      const r = at(remote);
      const handle = await call<Buffer>((cb) => s.open(r, "r", cb), r);
      const fd = fs.openSync(local, offset > 0 ? "r+" : "w");
      try {
        const size = Number((await call<Stats>((cb) => s.fstat(handle, cb), r)).size) || 0;
        progress(offset);
        await pieces(offset, size, signal, progress, async (pos, len, buf, over) => {
          const n = await new Promise<number>((ok, fail) =>
            s.read(handle, buf, 0, len, pos, (err, bytes) => (err ? fail(new Error(`${r}: ${err.message}`)) : ok(bytes))),
          );
          if (over()) return;
          if (n !== len) throw new Error(say("transfer.changedDown"));
          fs.writeSync(fd, buf, 0, n, pos);
        });
        fs.ftruncateSync(fd, size);
      } finally {
        fs.closeSync(fd);
        await call<void>((cb) => s.close(handle, cb), r).catch(() => undefined);
      }
    },
    close: () => s.end(),
  };
}

/** An SFTP session quring runs for this person on a `password` domain (main/relay/domainLink.ts `openSftp`). */
export interface RemoteSftp {
  readonly home: string;
  op(req: SftpRequest): Promise<SftpResultMsg>;
  close(): void;
}

/** quring's session: each operation one `sftp_op`, a file moved in chunks of at most `SFTP_CHUNK`, one at a time. */
export function relayFiles(r: RemoteSftp): RemoteFiles {
  const run = async (req: SftpRequest): Promise<SftpResultMsg> => {
    const m = await r.op(req);
    if (!m.ok) throw new Error(m.error || say("transfer.failed"));
    return m;
  };
  const at = (p: string) => resolveRemote(r.home, p);
  return {
    home: r.home,
    at,
    async list(path) {
      const p = at(path);
      return { path: p, entries: sortEntries((await run({ op: "list", path: p })).entries ?? []) as WsEntry[] };
    },
    async stat(path) {
      const m = await run({ op: "stat", path: at(path) });
      if (m.missing || !m.entry) return null;
      return { kind: m.entry.kind, size: m.entry.size, ...(m.entry.mode !== undefined ? { mode: m.entry.mode } : {}) };
    },
    mkdir: async (path) => void (await run({ op: "mkdir", path: at(path) })),
    rename: async (from, to) => void (await run({ op: "rename", from: at(from), to: at(to) })),
    remove: async (path, dir) => void (await run({ op: "remove", path: at(path), dir })),
    chmod: async (path, mode) => void (await run({ op: "chmod", path: at(path), mode: mode & 0o7777 })),
    async put(local, remote, offset, progress, signal) {
      const fd = fs.openSync(local, "r");
      try {
        const size = fs.fstatSync(fd).size;
        const begin = await run({ op: "upload_begin", path: at(remote), size, ...(offset > 0 ? { offset } : {}) });
        const handle = begin.handle;
        if (typeof handle !== "number") throw new Error(say("transfer.noUpload"));
        try {
          const buf = Buffer.alloc(SFTP_CHUNK);
          progress(offset);
          for (let pos = offset; pos < size; ) {
            if (signal.aborted) throw new Stopped();
            const n = fs.readSync(fd, buf, 0, Math.min(SFTP_CHUNK, size - pos), pos);
            if (n === 0) throw new Error(say("transfer.shrank"));
            await run({ op: "upload_chunk", handle, data: buf.subarray(0, n).toString("base64") });
            pos += n;
            progress(pos);
          }
          await run({ op: "upload_end", handle });
        } catch (e) {
          await r.op({ op: "transfer_abort", handle }).catch(() => undefined);
          throw e;
        }
      } finally {
        fs.closeSync(fd);
      }
    },
    async get(remote, local, offset, progress, signal) {
      const begin = await run({ op: "download_begin", path: at(remote), ...(offset > 0 ? { offset } : {}) });
      const handle = begin.handle;
      if (typeof handle !== "number") throw new Error(say("transfer.noDownload"));
      const fd = fs.openSync(local, offset > 0 ? "r+" : "w");
      try {
        let pos = offset;
        progress(pos);
        for (;;) {
          if (signal.aborted) throw new Stopped();
          const c = await run({ op: "download_chunk", handle });
          if (c.eof) break;
          const data = Buffer.from(c.data ?? "", "base64");
          fs.writeSync(fd, data, 0, data.length, pos);
          pos += data.length;
          progress(pos);
        }
        fs.ftruncateSync(fd, pos);
      } catch (e) {
        await r.op({ op: "transfer_abort", handle }).catch(() => undefined);
        throw e;
      } finally {
        fs.closeSync(fd);
      }
    },
    close: () => r.close(),
  };
}
