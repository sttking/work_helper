import { ApiError, keepVoiceTalk } from '../session/api';
import { linesWithout } from './pcNames';
import type { Line } from './said';

// What is said to the voice, and what it answers, is kept in the person's conversation as what they type there is. One stretch of talk is
// one row there, written anew as it grows, so that a talk does not push the conversation away.

const SAVE_MS = 1_500;
const RETRY_MS = 10_000;
/** After so long a silence the next words are another stretch of talk. */
const APART_MS = 10 * 60_000;
/** A row is sent whole each time it grows; one longer than this goes on in the next. */
const MAX_CHARS = 8_000;

interface Stretch { id: string; lines: Line[]; /** The conversation it stands in, once it is known. */ at?: string }

export interface KeptOptions {
  /** The conversation the words go to now. */
  conversation: () => Promise<string>;
  /** That conversation takes no words any more: it was deleted. */
  gone: (sessionId: string) => void;
  /** Each time a row was kept. */
  onKept?: (sessionId: string, talkId: string) => void;
}

export class Kept {
  private stretch: Stretch | null = null;
  private unsaved = new Set<Stretch>();
  /** What only the voice said since it was turned on: a greeting nobody answered is no talk. */
  private unanswered = new Set<Stretch>();
  private isSpokenTo = false;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private saving: Promise<void> | null = null;

  constructor(private readonly options: KeptOptions) {}

  /** Everything put here is kept. */
  get isWhole(): boolean {
    return this.unsaved.size === 0 && this.saving === null;
  }

  /** The voice was turned on. What it says is kept once the person has said something. */
  begin(): void {
    this.isSpokenTo = false;
    this.unanswered.clear();
  }

  /** Called again with the same line when it has grown. */
  put(line: Line): void {
    let now = this.stretch;
    if (!now || !now.lines.includes(line)) {
      const last = now?.lines.at(-1);
      if (!now || !last || line.at - last.at > APART_MS || now.lines.reduce((sum, l) => sum + l.text.length, 0) > MAX_CHARS) {
        now = this.stretch = { id: crypto.randomUUID(), lines: [] };
      }
      now.lines.push(line);
    }
    if (line.by !== 'you') this.isSpokenTo = true;
    if (!this.isSpokenTo) {
      this.unanswered.add(now);
      return;
    }
    this.unanswered.forEach((s) => this.unsaved.add(s));
    this.unanswered.clear();
    this.unsaved.add(now);
    this.timer ??= setTimeout(() => void this.save(), SAVE_MS);
  }

  /** What is not kept yet is, now. @param leaving the page goes: the request outlives it */
  async save(leaving = false): Promise<void> {
    clearTimeout(this.timer);
    this.timer = undefined;
    if (this.saving && !leaving) await this.saving;
    if (this.unsaved.size === 0) return;
    const run = this.send([...this.unsaved], leaving);
    this.saving = run;
    await run;
    if (this.saving === run) this.saving = null;
  }

  private async send(stretches: Stretch[], leaving: boolean): Promise<void> {
    for (const stretch of stretches) {
      this.unsaved.delete(stretch);
      try {
        // Not awaited where it is known: a page that goes gets no further turn.
        stretch.at ??= await this.options.conversation();
        const lines = stretch.lines.map(({ by, text, at, names }) => ({ by: by === 'you' ? 'voice' as const : by, text, at, names }));
        const plain = lines.map(({ names: _, ...line }) => line);
        await keepVoiceTalk(stretch.at, stretch.id, plain, leaving, lines.some((line) => line.names) ? linesWithout(lines) : undefined);
        this.options.onKept?.(stretch.at, stretch.id);
      } catch (e) {
        if (e instanceof ApiError && e.status === 404 && stretch.at) {
          this.options.gone(stretch.at);
          // The person deleted what stood there; only what is said from here on goes elsewhere.
          if (this.stretch === stretch) this.stretch = null;
          continue;
        }
        if (e instanceof ApiError && e.status === 400) continue;
        this.unsaved.add(stretch);
        this.timer ??= setTimeout(() => void this.save(), RETRY_MS);
      }
    }
  }
}
