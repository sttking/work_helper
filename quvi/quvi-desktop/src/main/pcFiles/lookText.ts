// The words of a file for the look before it is read (PCF-I6), got by a helper started for that alone: a file made to break a
// reader takes only this one down, and the reads under way go on. Nothing here is told as read that was not.
import type { LookedText } from "../../core/pcLook";
import type { FileHelper } from "./fileHelper";

/** Longer than the helper's own limit (hold/src/bin/files/look.rs), for a reader that never comes back to it. */
const LOOK_MS = 30_000;
const IDLE_MS = 120_000;

/** `changed`: not the file the caller opened any more. */
export type Looked = LookedText | { state: "changed" };

const UNREADABLE: LookedText = { state: "unreadable", text: "", labels: [], partial: true };

export class LookTexts {
  private helper: Promise<FileHelper> | null = null;
  private last: Promise<unknown> = Promise.resolve();
  private idle: NodeJS.Timeout | undefined;

  /** `start`: a helper held as the one that reads (PCF-I7). {@link stop} when what it is held out of changes. */
  constructor(
    private readonly start: () => Promise<FileHelper>,
    private readonly ms: number = LOOK_MS,
  ) {}

  /**
   * One at a time. `path` is the real place of a file the caller has opened and judged, `sha256` what it found there. Never
   * throws: what cannot be told is `unreadable`. `until`: from then on no more is looked at, and the rest is `unreadable`.
   */
  of(path: string, sha256: string, until = Infinity): Promise<Looked> {
    const mine = this.last.then(() => (Date.now() < until ? this.one(path, sha256, Math.min(this.ms, until - Date.now())) : UNREADABLE));
    this.last = mine;
    return mine;
  }

  stop(): void {
    clearTimeout(this.idle);
    const h = this.helper;
    this.helper = null;
    void h?.then((x) => x.stop()).catch(() => undefined);
  }

  private async one(path: string, sha256: string, ms: number): Promise<Looked> {
    clearTimeout(this.idle);
    let late: NodeJS.Timeout | undefined;
    const limit = new Promise<never>((_, no) => {
      late = setTimeout(() => no(new Error("the look took too long")), ms);
    });
    try {
      const started = (this.helper ??= this.start());
      const read = async (): Promise<Looked> => {
        const helper = await started;
        const f = await helper.open(path, true);
        try {
          if (!helper.look) return UNREADABLE;
          const { sha256: seen, state, text, labels, partial } = await helper.look(f.h);
          return seen === sha256 ? { state, text, labels, partial } : { state: "changed" };
        } finally {
          helper.close(f.h);
        }
      };
      const work = read();
      // It may fail after the time is up, when nobody waits for it.
      work.catch(() => undefined);
      const looked = await Promise.race([work, limit]);
      this.idle = setTimeout(() => this.stop(), IDLE_MS);
      this.idle.unref();
      return looked;
    } catch {
      this.stop();
      return UNREADABLE;
    } finally {
      clearTimeout(late);
    }
  }
}
