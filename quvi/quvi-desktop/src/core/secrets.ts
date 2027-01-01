// A conversation's secret slots (비밀값 칸, ADR v7sq2k): a value the agent must use on a server but never see. The agent
// asks for a slot by name (`secret_request`, contracts/src/remote.ts); the person types the value into the app's own
// window; the app keeps it in memory on this PC for that one conversation — never on disk, never sent to quring — and
// hands it to one `remote_exec` that names the slot (`ssh --secret NAME`) on the command's stdin, never in its command
// line: a line per name reads it into a shell variable and exports it, before the `cd` the app always adds. Before the
// result goes to quring, every occurrence of a value in stdout and stderr is replaced with `***NAME***`. A value the
// command transformed (base64, hex, split) is not caught: the person's approval of the command is the last line.
// What is decided here is pure: names, values, the line and the stdin, the masking, and the slots themselves.
import { SECRET_NAME, type SecretRequestArgs, type SecretRequestResult, type VerdictReason } from "@contracts/remote";
import { runsSudo } from "./commandRules";
import { say } from "./i18n";

export const SECRET_TOOL = "secret_request";

/** A value's most characters — a bound on memory and on the window, not a policy. */
export const SECRET_VALUE_MAX = 8192;

export function validSecretName(name: unknown): name is string {
  return typeof name === "string" && SECRET_NAME.test(name);
}

/** Whether a call names secret slots at all — any `secrets` that is not an empty list counts (it then fails closed). */
export function usesSecrets(rawArgs: unknown): boolean {
  const args = (rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>;
  const v = args["secrets"];
  return v !== undefined && v !== null && !(Array.isArray(v) && v.length === 0);
}

/** The slots a `remote_exec` names, each once, in order; throws, in words, on anything that is not a list of names. */
export function secretNamesOf(rawArgs: unknown): string[] {
  const args = (rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>;
  const v = args["secrets"];
  if (v === undefined || v === null) return [];
  if (!Array.isArray(v)) throw new Error(say("secret.badList"));
  const out: string[] = [];
  for (const n of v) {
    if (!validSecretName(n)) throw new Error(say("secret.badSlot", { name: JSON.stringify(n) }));
    if (!out.includes(n)) out.push(n);
  }
  return out;
}

/**
 * The reason a command naming slots is asked whatever the rules say — the same words quring gives
 * (server/src/modules/remote-dirs/RemoteCallService.ts `secretReason`), so the window lists it once.
 */
export function secretReason(names: readonly string[]): VerdictReason {
  return { part: "", why: say("secret.alwaysAsks", { names: names.join(", ") }), source: "base" };
}

/** A command that runs sudo — a privilege raise, asked every time and never remembered (ADR k2sp8w). */
export function usesSudo(rawArgs: unknown): boolean {
  const args = (rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>;
  const c = args["command"];
  return typeof c === "string" && runsSudo(c);
}

/** The same words quring gives (server/src/modules/remote-dirs/RemoteCallService.ts `SUDO_REASON`), so the window lists it once. */
export const SUDO_REASON: VerdictReason = { part: "sudo", get why() { return say("secret.sudoAsks"); }, source: "base" };

/** What the approval window says under a command that uses slots. */
export const SECRET_CAUTION =
  (): string => say("secret.note");

/** Why a value cannot go into a slot, in the person's words — null when it can. Never says the value. */
export function secretValueRefusal(value: unknown): string | null {
  if (typeof value !== "string" || value === "") return say("secret.empty");
  if (/[\n\r\u0000]/.test(value)) return say("secret.lineBreak");
  if (value.length > SECRET_VALUE_MAX) return say("secret.tooLong", { max: SECRET_VALUE_MAX });
  return null;
}

/** Whether the value starts with the declared prefix — null when none was declared. */
export function startsWithOk(value: string, prefix: string | null): boolean | null {
  return prefix === null || prefix === "" ? null : value.startsWith(prefix);
}

/** What goes back to quring for a value put in: its length (in characters) and the prefix check — nothing of the value. */
export function secretResult(value: string, prefix: string | null): SecretRequestResult {
  return { ok: true, length: [...value].length, startsWithOk: startsWithOk(value, prefix) };
}

/** A secret request's arguments, checked; throws, in words, on anything malformed. */
export function parseSecretRequest(rawArgs: unknown): SecretRequestArgs {
  const args = (rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>;
  const name = args["name"];
  if (!validSecretName(name)) throw new Error(say("secret.badName", { name: JSON.stringify(name) }));
  const about = args["about"];
  if (typeof about !== "string" || about.trim() === "") throw new Error(say("secret.noPurpose"));
  const p = args["startsWith"];
  if (p !== undefined && p !== null && typeof p !== "string") throw new Error(say("secret.badPrefix"));
  return { name, about, startsWith: typeof p === "string" && p !== "" ? p : null };
}

/**
 * The lines before the command that read each slot from stdin and export it — names only, never a value. `IFS=` keeps a
 * value's leading and trailing spaces and `-r` its backslashes; a missing line ends the shell rather than running the
 * command without the value.
 */
export function secretPreamble(names: readonly string[]): string {
  return names.map((n) => {
    if (!validSecretName(n)) throw new Error(say("secret.badSlot", { name: JSON.stringify(n) }));
    return `IFS= read -r ${n} || exit 1; export ${n}\n`;
  }).join("");
}

export interface SecretValue {
  name: string;
  value: string;
}

/** The command's stdin: each value and a newline, in the preamble's order. */
export function secretStdin(values: readonly SecretValue[]): Buffer {
  return Buffer.from(values.map((v) => v.value + "\n").join(""), "utf8");
}

/** A filter over one output stream: what is safe to keep now, and the rest at its end. */
export interface ByteFilter {
  push(chunk: Buffer): Buffer;
  end(): Buffer;
}

/**
 * Replaces every occurrence of each value in one output stream with `***NAME***`, across chunk boundaries: the bytes a
 * value could still start in are held back until the next chunk or the end. Occurrences that overlap are masked as one
 * run, so no part of either shows.
 */
export class OutputMasker implements ByteFilter {
  private readonly needles: { bytes: Buffer; name: string }[];
  private readonly max: number;
  private pending: Buffer = Buffer.alloc(0);

  constructor(values: readonly SecretValue[]) {
    this.needles = values
      .filter((v) => v.value !== "")
      .map((v) => ({ bytes: Buffer.from(v.value, "utf8"), name: v.name }))
      .sort((a, b) => b.bytes.length - a.bytes.length);
    this.max = this.needles[0]?.bytes.length ?? 0;
  }

  push(chunk: Buffer): Buffer {
    if (this.max === 0) return chunk;
    this.pending = this.pending.length === 0 ? chunk : Buffer.concat([this.pending, chunk]);
    return this.run(false);
  }

  end(): Buffer {
    if (this.max === 0) return Buffer.alloc(0);
    return this.run(true);
  }

  private run(final: boolean): Buffer {
    const buf = this.pending;
    // Bytes from `settled` on may still be the start of a value whose rest has not arrived.
    const settled = final ? buf.length : Math.max(0, buf.length - (this.max - 1));
    const spans: { from: number; to: number; names: string[] }[] = [];
    const found: { from: number; to: number; name: string }[] = [];
    for (const n of this.needles) {
      for (let at = buf.indexOf(n.bytes); at !== -1; at = buf.indexOf(n.bytes, at + 1)) found.push({ from: at, to: at + n.bytes.length, name: n.name });
    }
    found.sort((a, b) => a.from - b.from || b.to - a.to);
    for (const f of found) {
      const last = spans[spans.length - 1];
      if (last && f.from < last.to) {
        last.to = Math.max(last.to, f.to);
        if (!last.names.includes(f.name)) last.names.push(f.name);
      } else spans.push({ from: f.from, to: f.to, names: [f.name] });
    }
    const out: Buffer[] = [];
    let p = 0;
    let stop = settled;
    for (const s of spans) {
      // A run that reaches past what is settled may still grow with the next chunk: it waits, and so does what follows.
      if (!final && s.to > settled) {
        stop = Math.min(stop, s.from);
        break;
      }
      if (s.from >= stop) break;
      out.push(buf.subarray(p, s.from), Buffer.from(s.names.map((n) => `***${n}***`).join(""), "utf8"));
      p = s.to;
    }
    stop = Math.max(stop, p);
    out.push(buf.subarray(p, stop));
    this.pending = buf.subarray(stop);
    return Buffer.concat(out);
  }
}

/** `text` with every value masked — the whole of a string at once. */
export function maskText(text: string, values: readonly SecretValue[]): string {
  const m = new OutputMasker(values);
  return Buffer.concat([m.push(Buffer.from(text, "utf8")), m.end()]).toString("utf8");
}

/**
 * The slots this app holds: per conversation, a value per name, in memory only. Nothing here is written anywhere or
 * logged; `clear` empties every one ([지금 모두 중지], the person signing out, the app quitting).
 */
export class SecretSlots {
  private readonly byConversation = new Map<string, Map<string, string>>();

  /** Puts (or replaces) a slot's value. The caller has checked it ({@link secretValueRefusal}). */
  put(conversation: string, name: string, value: string): void {
    if (conversation === "" || !validSecretName(name)) throw new Error(say("secret.badPlace"));
    let slots = this.byConversation.get(conversation);
    if (!slots) {
      slots = new Map();
      this.byConversation.set(conversation, slots);
    }
    slots.set(name, value);
  }

  has(conversation: string, name: string): boolean {
    return this.byConversation.get(conversation)?.has(name) === true;
  }

  /** The values of `names` in this conversation, in that order — or the names it holds none for. */
  take(conversation: string, names: readonly string[]): { values: SecretValue[] } | { missing: string[] } {
    const slots = this.byConversation.get(conversation);
    const missing = names.filter((n) => !slots?.has(n));
    if (missing.length > 0) return { missing };
    return { values: names.map((n) => ({ name: n, value: slots!.get(n)! })) };
  }

  /** How many slots hold a value, across every conversation. */
  get size(): number {
    let n = 0;
    for (const s of this.byConversation.values()) n += s.size;
    return n;
  }

  clear(): void {
    for (const s of this.byConversation.values()) s.clear();
    this.byConversation.clear();
  }
}

/** What the agent is told when a command names a slot this app does not hold for the conversation. */
export function missingSlotsText(missing: readonly string[]): string {
  return (
    say("secret.missing", { missing: missing.join(", "), names: missing[0] })
  );
}

/** What the agent is told when a command naming slots would run on quring (a `password` domain). */
export const secretOnServer = () =>
  say("secret.serverRuns");
