// The calls that ran on this device without asking (ADR i0qt3s): a read-only command quring's rules let through, or a
// remembered approval — fleet calls and customer-server calls alike. The tray lists the
// most recent of them, each with [물어봤어야 해요], which tells quring the call should have been asked
// (`POST /relay/:id/flag`). Kept in memory only: the record of every call is quring's, this is what the person saw run.
import { visible } from "./visible";
import { say } from "./i18n";

/** How many the tray lists — a display bound so the menu stays short, not a policy; older ones are still in quring's record. */
export const RECENT_SHOWN = 10;

/**
 * `running`: on this PC now. `handed`: quring runs it over this PC (a domain whose account quring keeps) and has not said
 * how it ended. `done` / `failed` / `stopped` ([지금 모두 중지]): how it ended.
 */
export type RecentOutcome = "running" | "handed" | "done" | "failed" | "stopped";

/** `none`: not flagged. `sending`: the flag is on its way. `flagged`: quring took it. */
export type FlagState = "none" | "sending" | "flagged";

export interface RecentRun {
  id: string;
  server: string;
  /** The command, or the tool and its path. */
  command: string;
  at: number;
  outcome: RecentOutcome;
  exitCode?: number;
  flag: FlagState;
}

export class RecentRuns {
  /** Newest first. */
  private items: RecentRun[] = [];

  constructor(
    private readonly onChange: () => void = () => {},
    private readonly bound = RECENT_SHOWN,
  ) {}

  /** A call that has just been taken up without asking. The oldest beyond the bound drops off. */
  add(id: string, server: string, command: string, outcome: RecentOutcome = "running", now = Date.now()): void {
    const run: RecentRun = { id, server, command, at: now, outcome, flag: "none" };
    this.items = [run, ...this.items.filter((r) => r.id !== id)].slice(0, this.bound);
    this.onChange();
  }

  /** How it ended; a call no longer listed is ignored. */
  finish(id: string, outcome: Exclude<RecentOutcome, "running" | "handed">, exitCode?: number): void {
    const r = this.get(id);
    if (!r) return;
    r.outcome = outcome;
    if (exitCode !== undefined) r.exitCode = exitCode;
    else delete r.exitCode;
    this.onChange();
  }

  /** The server runs it over this PC's link and has not said how it ended: the row says so until `run_result` finishes it. */
  handed(id: string): void {
    const r = this.get(id);
    if (!r) return;
    r.outcome = "handed";
    this.onChange();
  }

  /** How it ended, from the result sent to quring: ran and exited (its code), stopped by [지금 모두 중지], or failed to run. */
  ended(id: string, r: { ok: boolean; exitCode?: number }, cancelled = false): void {
    if (cancelled) this.finish(id, "stopped");
    else if (typeof r.exitCode === "number") this.finish(id, "done", r.exitCode);
    else this.finish(id, r.ok ? "done" : "failed");
  }

  /** Marks the flag as on its way — false when it is not listed, or already sent or sending (a second press does nothing). */
  beginFlag(id: string): boolean {
    const r = this.get(id);
    if (!r || r.flag !== "none") return false;
    r.flag = "sending";
    this.onChange();
    return true;
  }

  /** The flag's answer: `ok` keeps it flagged, otherwise the row can be flagged again. */
  endFlag(id: string, ok: boolean): void {
    const r = this.get(id);
    if (!r || r.flag !== "sending") return;
    r.flag = ok ? "flagged" : "none";
    this.onChange();
  }

  get(id: string): RecentRun | undefined {
    return this.items.find((r) => r.id === id);
  }

  /** Newest first, at most the bound. */
  list(): RecentRun[] {
    return this.items.map((r) => ({ ...r }));
  }
}

const outcomeLabel = (): Record<RecentOutcome, string> => ({
  running: say("recent.running"),
  handed: say("recent.serverRuns"),
  done: say("recent.done"),
  failed: say("common.failed"),
  stopped: say("common.stopped"),
});

/** How long the command may be in a row — a display bound, the whole command is in quring's record. */
const LABEL_MAX = 80;

/** `<server> — <command> · <outcome>` on one line, hidden characters made visible, cut for display. */
export function recentLabel(r: RecentRun): string {
  const one = visible(r.command).replace(/\s*\n\s*/g, " ⏎ ");
  const cmd = one.length > LABEL_MAX ? one.slice(0, LABEL_MAX - 1) + "…" : one;
  const outcome = r.outcome === "done" && r.exitCode !== undefined ? say("recent.exit", { done: outcomeLabel().done, exitCode: r.exitCode }) : outcomeLabel()[r.outcome];
  return `${r.server} — ${cmd} · ${outcome}`;
}
