// The download panel's rules that need no Electron (main/downloads.ts draws them; SHL-C22): which rows are
// still under way, which the panel shows, what the folded pill says, how fast a download goes and how long it has left,
// when a notification is still shown, and matching a download to the click the console said came before it.
import type { DownloadRow, DownloadState } from "../shared/downloads";
import { formatBytes } from "./format";
import { say } from "./i18n";

/** A download that ended well leaves the panel by itself after this long — what Chrome's download bubble takes. */
export const LEAVE_AFTER_MS = 5000;
/** The fade a leaving row is drawn with (static/downloads.css `leave`). */
export const FADE_MS = 200;
/** Ended downloads the list remembers: nobody has to clear it, and the app runs for days. */
export const KEPT_ENDED = 50;

export function isLive(s: DownloadState): boolean {
  return s === "preparing" || s === "running" || s === "paused";
}

/** [끝난 항목 지우기]: the rows still under way stay. */
export function withoutFinished<T extends { state: DownloadState }>(rows: T[]): T[] {
  return rows.filter((r) => isLive(r.state));
}

/** A row leaves the panel by itself once it ended and there is nothing to do about it — a failure waits to be seen. */
export function leavesByItself(s: DownloadState): boolean {
  return s === "done" || s === "cancelled";
}

/**
 * Whether the time to leave runs. Not while the pointer is on the panel or the person opened the list, and not while the
 * window is behind another: it would be gone before they are back.
 */
export function leavingRuns(at: { hovered: boolean; listing: boolean; focused: boolean }): boolean {
  return !at.hovered && !at.listing && at.focused;
}

/** The ended rows past {@link KEPT_ENDED}, of rows newest first. A failure the person has not dismissed is not one. */
export function forgotten<T extends { state: DownloadState }>(rows: T[]): T[] {
  return rows.filter((r) => leavesByItself(r.state)).slice(KEPT_ENDED);
}

/**
 * A finished or failed download is told in a system notification only when the person is not looking at the window —
 * hidden, minimised or behind another — since the panel says it already (decided 2026-11-08).
 */
export function notifyWanted(win: { visible: boolean; minimized: boolean; focused: boolean }): boolean {
  return !win.visible || win.minimized || !win.focused;
}

export interface PillSummary {
  /** `live`: something is under way; `failed`: nothing is, and something failed; `done`: everything ended well or was cancelled. */
  kind: "live" | "failed" | "done";
  /** The bytes of the running downloads together, 0–1; null when one of them has no known size, or is still preparing. */
  fraction: number | null;
  live: number;
  failed: number;
}

export function pillSummary(rows: DownloadRow[]): PillSummary {
  const live = rows.filter((r) => isLive(r.state));
  const failed = rows.filter((r) => r.state === "failed").length;
  if (live.length === 0) return { kind: failed ? "failed" : "done", fraction: null, live: 0, failed };
  let got = 0;
  let total = 0;
  let known = true;
  for (const r of live) {
    if (r.state === "preparing" || r.total <= 0) known = false;
    got += r.received;
    total += r.total;
  }
  return { kind: "live", fraction: known && total > 0 ? Math.min(got / total, 1) : null, live: live.length, failed };
}

/** Seconds left at the current speed; null when the size or the speed is not known. */
export function secondsLeft(r: Pick<DownloadRow, "received" | "total" | "rate">): number | null {
  if (r.total <= 0 || r.rate <= 0) return null;
  return Math.max(0, (r.total - r.received) / r.rate);
}

export function formatSeconds(s: number): string {
  const t = Math.max(1, Math.round(s));
  if (t < 60) return say("time.seconds", { seconds: t });
  if (t < 3600) return say("time.minutes", { minutes: Math.floor(t / 60), seconds: t % 60 });
  return say("time.hours", { hours: Math.floor(t / 3600), minutes: Math.floor((t % 3600) / 60) });
}

/** A row's status line, as the panel shows it under the name. */
export function statusLine(r: DownloadRow): string {
  const of = r.total > 0 ? `${formatBytes(r.received)} / ${formatBytes(r.total)}` : formatBytes(r.received);
  switch (r.state) {
    case "preparing":
      return say("download.preparing");
    case "running": {
      if (r.rate <= 0) return of;
      const left = secondsLeft(r);
      return `${of} · ${formatBytes(r.rate)}/s` + (left === null ? "" : say("download.left", { left: formatSeconds(left) }));
    }
    case "paused":
      return `${r.reason || say("download.paused")} · ${of}`;
    case "done":
      return r.missing ? say("download.gone") : say("download.done", { total: formatBytes(r.total || r.received) });
    case "failed":
      return r.reason || say("download.failed");
    case "cancelled":
      return say("download.canceled");
  }
}

/**
 * A download's speed: bytes a second over the last few seconds, so a single slow or fast moment does not swing the time
 * left. A pause starts the measure over.
 */
export class RateMeter {
  private samples: { at: number; bytes: number }[] = [];

  constructor(private readonly windowMs = 3000) {}

  add(at: number, bytes: number): void {
    this.samples.push({ at, bytes });
    while (this.samples.length > 2 && at - this.samples[0]!.at > this.windowMs) this.samples.shift();
  }

  reset(): void {
    this.samples = [];
  }

  rate(): number {
    if (this.samples.length < 2) return 0;
    const a = this.samples[0]!;
    const b = this.samples[this.samples.length - 1]!;
    const dt = b.at - a.at;
    return dt > 0 && b.bytes > a.bytes ? ((b.bytes - a.bytes) * 1000) / dt : 0;
  }
}

/** The name the console gave for a download it is about to start: one line, at most 255 characters, or none. */
export function expectedName(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const name = raw.replace(/[\u0000-\u001f\u007f]/g, " ").trim().substring(0, 255);
  return name === "" ? null : name;
}

/** The address the console said it asked for: http(s) or blob, on the server's origin only. */
export function expectedUrl(raw: unknown, serverOrigin: string): string | null {
  if (typeof raw !== "string" || raw.length > 4096) return null;
  let u: URL;
  try {
    u = new URL(raw);
  } catch {
    return null;
  }
  if (u.protocol === "blob:") return u.origin === serverOrigin ? u.href : null;
  if (u.protocol !== "http:" && u.protocol !== "https:") return null;
  return u.origin === serverOrigin ? u.href : null;
}

/** A download asked for again starts from the address — never a page's in-memory file, which is gone by then. */
export function retryable(url: string): boolean {
  return /^https?:\/\//i.test(url);
}
