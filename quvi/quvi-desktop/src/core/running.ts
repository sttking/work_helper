// The calls this app is running on the person's behalf now — what the tray lists and [지금 모두 중지] stops. A call kind an
// extension registers is listed here while it runs (main/relay/callKinds.ts); the list does not know what the call does.
import { visible } from "./visible";
import { say } from "./i18n";

/** How long a running line may be in a menu or a notification — a display bound, the whole command is in the record. */
const LABEL_MAX = 120;

/** `실행 중: <where> — <what>`, on one line, hidden characters made visible, cut for display. */
export function runningLabel(where: string, what: string): string {
  const one = visible(what).replace(/\s*\n\s*/g, " ⏎ ");
  const text = one.length > LABEL_MAX ? one.slice(0, LABEL_MAX - 1) + "…" : one;
  return say("running.row", { where, text });
}

/** One call this app is running. */
export interface Running {
  id: string;
  /** Where it runs — the server or box the call names. */
  where: string;
  /** What it runs, in a line. */
  what: string;
  startedAt: number;
  /** Stops it. Safe to call more than once. */
  cancel(): void;
  cancelled: boolean;
}

export class RunningSet {
  private readonly items = new Map<string, Running>();

  constructor(private readonly onChange: () => void = () => {}) {}

  add(id: string, where: string, what: string, cancel: () => void, now = Date.now()): Running {
    const r: Running = {
      id,
      where,
      what,
      startedAt: now,
      cancelled: false,
      cancel: () => {
        if (r.cancelled) return;
        r.cancelled = true;
        cancel();
      },
    };
    this.items.set(id, r);
    this.onChange();
    return r;
  }

  remove(id: string): void {
    if (this.items.delete(id)) this.onChange();
  }

  list(): Running[] {
    return [...this.items.values()].sort((a, b) => a.startedAt - b.startedAt);
  }

  /** One nobody waits for any more; nothing where it does not run here. */
  cancel(id: string): void {
    this.items.get(id)?.cancel();
  }

  /** Cancels every running call; the number cancelled. */
  cancelAll(): number {
    const all = this.list();
    for (const r of all) r.cancel();
    return all.length;
  }
}

/** What the conversation is told of a call the person stopped with [지금 모두 중지]. */
export const STOPPED = (): string => say("running.stopped");
