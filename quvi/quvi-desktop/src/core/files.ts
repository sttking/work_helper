// What the files pane's two backends share (main/workspace/remoteFiles.ts): where a path the pane names points, and a
// directory listing as the pane draws it. Paths are POSIX; a relative one is under the directory shown first.
import { posix } from "node:path";
import type { SftpEntry } from "@contracts/ssh";
import { say } from "./i18n";

// Control characters (C0 but tab, DEL, C1) — never part of a path the window sends (as remotePath.ts and the server).
const CONTROL = /[\u0000-\u0008\u000a-\u001f\u007f-\u009f]/;

/** `p` as an absolute remote path: an absolute one normalized, a relative one under `base`. Throws on an empty or control one. */
export function resolveRemote(base: string, p: string): string {
  if (typeof p !== "string" || p.trim() === "" || CONTROL.test(p)) throw new Error(say("files.badPath", { path: JSON.stringify(p) }));
  const b = base.startsWith("/") ? base : "/" + base;
  return posix.normalize(p.startsWith("/") ? p : posix.join(b, p));
}

/** ssh2's attributes of one entry — what `entryOf` reads. */
export interface EntryStats {
  filename: string;
  attrs: { size: number; mtime: number; isDirectory(): boolean; isFile(): boolean; isSymbolicLink(): boolean };
}

export function entryOf(e: EntryStats): SftpEntry {
  const a = e.attrs;
  const kind: SftpEntry["kind"] = a.isDirectory() ? "dir" : a.isFile() ? "file" : a.isSymbolicLink() ? "link" : "other";
  return { name: e.filename, kind, size: Number(a.size) || 0, mtime: Number(a.mtime) || 0 };
}

/** Directories first, then by name; `.` and `..` left out. */
export function sortEntries(list: SftpEntry[]): SftpEntry[] {
  return list
    .filter((e) => e.name !== "." && e.name !== "..")
    .sort((a, b) => ((a.kind === "dir") !== (b.kind === "dir") ? (a.kind === "dir" ? -1 : 1) : a.name.localeCompare(b.name)));
}
