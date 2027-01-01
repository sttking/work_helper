// What the work space page draws and decides by itself — no Node, no Electron: it is bundled into the page and tested here.
import type { WsHost } from "./workspace";
import { say } from "../core/i18n";

/** `drwxr-xr-x` from the permission bits (the kind for the first letter). */
export function modeString(mode: number, kind: "dir" | "file" | "link" | "other"): string {
  const first = kind === "dir" ? "d" : kind === "link" ? "l" : kind === "file" ? "-" : "?";
  const bits = "rwxrwxrwx";
  const c = [first];
  for (let i = 0; i < 9; i++) c.push(mode & (1 << (8 - i)) ? bits[i]! : "-");
  if (mode & 0o4000) c[3] = mode & 0o100 ? "s" : "S";
  if (mode & 0o2000) c[6] = mode & 0o010 ? "s" : "S";
  if (mode & 0o1000) c[9] = mode & 0o001 ? "t" : "T";
  return c.join("");
}

/** An octal permission as the person types it (`755`, `0644`, `2775`) — null when it is not one. */
export function parseOctalMode(v: string): number | null {
  const t = v.trim();
  if (!/^[0-7]{3,4}$/.test(t)) return null;
  return parseInt(t, 8);
}

export function octal(mode: number): string {
  return (mode & 0o7777).toString(8).padStart(3, "0");
}

/** `1.6 GB`, `48 KB`, `512 B`. */
export function formatSize(n: number): string {
  if (!Number.isFinite(n) || n < 0) return "";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let v = n;
  let u = 0;
  while (v >= 1024 && u < units.length - 1) {
    v /= 1024;
    u++;
  }
  return u === 0 ? `${v} B` : `${v < 10 ? v.toFixed(1) : Math.round(v)} ${units[u]}`;
}

/** A file's time as `11-07 15:43` this year, `2025-10-30` before. Seconds since the epoch. */
export function formatTime(sec: number, now = new Date()): string {
  if (!sec) return "";
  const d = new Date(sec * 1000);
  const p = (n: number) => String(n).padStart(2, "0");
  if (d.getFullYear() === now.getFullYear()) return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

/** The parent of an absolute POSIX path (`/` stays `/`). */
export function parentDir(p: string): string {
  const t = p.replace(/\/+$/, "");
  const i = t.lastIndexOf("/");
  return i <= 0 ? "/" : t.slice(0, i);
}

/** `dir` and one name, POSIX. */
export function joinPath(dir: string, name: string): string {
  return dir.endsWith("/") ? dir + name : `${dir}/${name}`;
}

/** A path as one shell word in single quotes — what [터미널에서 이 폴더로] types after `cd `. */
export function shellQuote(p: string): string {
  return `'${p.replace(/'/g, `'\\''`)}'`;
}

/** Does the host match what the person typed in the filter (name or address, any order of words)? */
export function hostMatches(h: Pick<WsHost, "host" | "where">, filter: string): boolean {
  const words = filter.toLowerCase().split(/\s+/).filter(Boolean);
  const hay = `${h.host} ${h.where}`.toLowerCase();
  return words.every((w) => hay.includes(w));
}

/** What the host list says besides its rows — `total` hosts, `matched` of them past the filter. None open is said only of a reach file that was read. */
export function hostListNotes(reachUnread: boolean, total: number, matched: number): string[] {
  const unread = reachUnread ? [say("workspace.reachUnreadable")] : [];
  if (total === 0) return reachUnread ? unread : [say("workspace.noServers")];
  return matched === 0 ? [...unread, say("workspace.noMatch")] : unread;
}

/** The status bar's tier words: a Tier-1 host is opened after the step-up on every connection. */
export function tierLabel(tier: number | null): string {
  return tier === null ? "" : tier === 1 ? say("workspace.stepUpMark") : `Tier-${tier}`;
}
