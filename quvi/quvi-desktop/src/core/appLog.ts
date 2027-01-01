// The app's own log, on this PC: one line per event, kept across quits and crashes, and sent to quring so the person's
// conversation can read why a call did not arrive or the app went away. A secret is masked before it is written, so
// neither the file nor what is sent holds it. Lines belong to the account signed in while they were written: what was
// written under one account is never sent under another (`claim`).
import fs from "node:fs";
import path from "node:path";

export type LogLevel = "INFO" | "WARN" | "ERROR";

/** The server keeps a line up to this many characters, its cause first; a longer one is cut here. */
export const LINE_MAX = 4000;
/** How much of the file one upload carries; the rest follows in the next. */
export const BATCH_BYTES = 256 * 1024;

const MASK = "***";
const SECRETS: readonly [RegExp, string][] = [
  [/\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]{8,}/gi, `$1 ${MASK}`],
  [/\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]*|\bsk-[A-Za-z0-9_-]{16,}|\bgh[pousr]_[A-Za-z0-9]{20,}|\bAKIA[0-9A-Z]{16}\b/gi, MASK],
  // The one-time codes and signatures an address carries (the sign-in handoff's, an issuer's answer).
  [/([?&#](?:code|state|token|key|sig|signature)=)[^&#\s"']+/gi, `$1${MASK}`],
  [/\b([A-Za-z0-9_.-]*(?:password|passwd|pwd|secret|api[-_]?key|access[-_]?key|private[-_]?key|token|authorization|cookie|quvi_login)["']?\s*[:=]\s*["']?)([^\s,;&"'}\]]+)/gi, `$1${MASK}`],
  [/(:\/\/[^/\s:@]+:)[^@\s/]+@/g, `$1${MASK}@`],
  [/-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)/g, MASK],
];

/** STATUS_DLL_INIT_FAILED_LOGOFF — a process that could not start because Windows is signing out or shutting down. */
const WINDOWS_ENDING = 0xc000026b;

/** What a process that ended says of itself. One that Windows ended with the session is no fault of the app. */
export function goneLine(what: string, d: { reason: string; exitCode: number }): { level: LogLevel; windowsEnding: boolean; text: string } {
  const windowsEnding = d.exitCode >>> 0 === WINDOWS_ENDING;
  return {
    level: windowsEnding ? "INFO" : "ERROR",
    windowsEnding,
    text: `[app] ${what} process is gone: ${windowsEnding ? "Windows is signing out or shutting down" : d.reason}, exit ${d.exitCode}`,
  };
}

export function maskSecrets(text: string): string {
  return SECRETS.reduce((t, [pattern, to]) => t.replace(pattern, to), text);
}

/** The values as one message: an error by its stack, an object as JSON, on one line. */
export function messageOf(args: readonly unknown[]): string {
  return args
    .map((a) => {
      if (typeof a === "string") return a;
      if (a instanceof Error) return a.stack ?? `${a.name}: ${a.message}`;
      try {
        return JSON.stringify(a) ?? String(a);
      } catch {
        return String(a);
      }
    })
    .join(" ")
    .replace(/\s*[\r\n]+\s*/g, " | ");
}

export interface Batch {
  /** The account the lines belong to. */
  user: string;
  lines: string[];
  /** Where the file is read from next, once the server has taken these. */
  end: number;
}

interface State {
  /** The account that last signed in here; null when none has since the log began, or since its owner was lost. */
  owner: string | null;
  /** How far of the file has been sent, or passed over. */
  sent: number;
}

export class AppLog {
  private readonly file: string;
  private readonly stateFile: string;
  private readonly device: string;
  private state: State;
  private last = "";
  private repeats = 0;
  private claimed: string | null = null;

  constructor(
    dir: string,
    device: string,
    private readonly now: () => Date = () => new Date(),
  ) {
    fs.mkdirSync(dir, { recursive: true });
    this.file = path.join(dir, "app.log");
    this.stateFile = path.join(dir, "app-log.state.json");
    this.device = device.replace(/[^\p{L}\p{N} ._:()-]/gu, " ").slice(0, 64);
    const kept = readState(this.stateFile);
    // A log cut short by a power loss is not read again from its start: earlier accounts' lines are there.
    if (kept) this.state = { owner: kept.owner, sent: Math.min(kept.sent, this.size()) };
    else {
      // Whose the lines here are is not known: they are passed over. Kept at once, so that the next start can tell a log
      // nobody has signed in to from one whose owner was lost.
      this.state = { owner: null, sent: this.size() };
      this.save();
    }
  }

  /** Appends one event. The same message again is counted, not written. Never throws: logging must not end the app. */
  write(level: LogLevel, ...args: unknown[]): void {
    const message = maskSecrets(messageOf(args));
    const key = `${level} ${message}`;
    if (key === this.last) {
      this.repeats++;
      return;
    }
    this.flushRepeats();
    this.last = key;
    this.append(level, message);
  }

  /** `user` is signed in: what is here and not sent is theirs, unless another account was here before. */
  claim(user: string): void {
    if (this.state.owner !== user) {
      if (this.state.owner !== null) this.state.sent = this.size();
      // Should the save below fail, no owner is left on the disk rather than the one before, who would be sent these lines.
      this.forget();
    }
    this.state.owner = user;
    this.claimed = user;
    this.save();
  }

  /** Nobody is signed in: nothing is sent until the next `claim`. */
  release(): void {
    this.claimed = null;
  }

  /** The next lines to send, or null when there are none or nobody is signed in. */
  nextBatch(max = BATCH_BYTES): Batch | null {
    if (this.claimed === null) return null;
    this.flushRepeats();
    const size = this.size();
    // Someone removed or replaced the file: it is read from its start.
    if (this.state.sent > size) this.state.sent = 0;
    if (this.state.sent >= size) return null;
    const buffer = Buffer.alloc(Math.min(max, size - this.state.sent));
    const fd = fs.openSync(this.file, "r");
    try {
      fs.readSync(fd, buffer, 0, buffer.length, this.state.sent);
    } finally {
      fs.closeSync(fd);
    }
    const whole = buffer.lastIndexOf(0x0a) + 1;
    // No line ends within `max` (a line is shorter than a real batch): it goes as it is, so the upload never stops on it.
    const length = whole > 0 ? whole : buffer.length;
    const lines = buffer.subarray(0, length).toString("utf8").split("\n").filter((l) => l !== "");
    return { user: this.claimed, lines, end: this.state.sent + length };
  }

  /** The server took `batch`. */
  taken(batch: Batch): void {
    if (this.state.owner !== batch.user) return;
    this.state.sent = batch.end;
    this.save();
  }

  private flushRepeats(): void {
    if (this.repeats === 0) return;
    const n = this.repeats;
    this.repeats = 0;
    this.append("INFO", `the line above came ${n} more time(s)`);
  }

  private append(level: LogLevel, message: string): void {
    const line = `${this.now().toISOString()} ${level} [${this.device}] ${message}`.slice(0, LINE_MAX);
    try {
      fs.appendFileSync(this.file, line + "\n", { mode: 0o600 });
    } catch {
      // A full disk or a removed folder: the event is lost, the app goes on.
    }
  }

  private size(): number {
    try {
      return fs.statSync(this.file).size;
    } catch {
      return 0;
    }
  }

  private save(): void {
    try {
      const tmp = this.stateFile + ".tmp";
      // Flushed before the rename: a power loss could otherwise leave the new name on an empty file.
      fs.writeFileSync(tmp, JSON.stringify(this.state), { mode: 0o600, flush: true });
      fs.renameSync(tmp, this.stateFile);
    } catch {
      // Only the place is lost: lines are sent again, and the server keeps one copy of a batch.
    }
  }

  private forget(): void {
    try {
      fs.rmSync(this.stateFile, { force: true });
    } catch {
      // The save that follows replaces it.
    }
  }
}

/** Null when the file is missing or cannot be trusted. */
function readState(file: string): State | null {
  try {
    const { owner, sent } = JSON.parse(fs.readFileSync(file, "utf8")) as Partial<State>;
    return (typeof owner === "string" || owner === null) && typeof sent === "number" && sent >= 0 ? { owner, sent } : null;
  } catch {
    return null;
  }
}
