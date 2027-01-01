// Commands on this PC (docs/spec/pc_use.md, PCU-I5): the calls' arguments, which of them are asked about, and what an answer tells.
import { type About, aboutOf, bad, maybe, type PolicyArgs, policyOf, text } from "./pcFileArgs";

export const SHELL_RUN_TOOL = "pc_shell_run";
export const SHELL_LOOK_TOOL = "pc_shell_look";
export const SHELL_STOP_TOOL = "pc_shell_stop";
export const SHELL_FETCH_TOOL = "pc_shell_fetch";

export type ShellName = "powershell" | "bash";
/** An app that says one of these runs commands in that shell. The server tells the agent which to write. */
export const SHELL_CAPS: Record<ShellName, string> = { powershell: "pc-powershell", bash: "pc-bash" };

/** Which commands a grant asks about: those that delete, install or change settings, none, or every one. */
export const ASK_WAYS = ["risky", "never", "always"] as const;
export type AskWay = (typeof ASK_WAYS)[number];

/** `held`: the person may not choose to be asked less than `ask`. */
export interface AskRules {
  ask: AskWay;
  held: boolean;
  /** Commands are kept out of the places the person blocked (PCU-I12). */
  blocked: boolean;
}

const HOW_MUCH: Record<AskWay, number> = { never: 0, risky: 1, always: 2 };
export const waysOf = (r: Pick<AskRules, "ask" | "held">): AskWay[] => ASK_WAYS.filter((w) => !r.held || HOW_MUCH[w] >= HOW_MUCH[r.ask]);
/** What holds now of what the person chose: a deployment that came to hold its own is asked by that. */
export const wayNow = (chosen: AskWay, r: AskRules): AskWay => (waysOf(r).includes(chosen) ? chosen : r.ask);

export interface RunArgs {
  script: string;
  shell: ShellName;
  /** Null: the person's home folder. */
  dir: string | null;
  why: string;
  said: string | null;
  waitMs: number;
  about: About;
  policy: PolicyArgs;
  asks: AskRules;
}

const oneOf = <T extends string>(all: readonly T[], v: unknown, what: string): T => all.find((x) => x === v) ?? bad(what);

export function askRulesOf(raw: unknown): AskRules {
  const r = (raw ?? {}) as Record<string, unknown>;
  return {
    ask: oneOf(ASK_WAYS, r["ask"], "asks.ask"),
    held: typeof r["held"] === "boolean" ? r["held"] : bad("asks.held"),
    // A server before this one does not say.
    blocked: r["blocked"] === undefined ? true : typeof r["blocked"] === "boolean" ? r["blocked"] : bad("asks.blocked"),
  };
}

const waitOf = (v: unknown): number => (typeof v === "number" && Number.isFinite(v) && v >= 0 ? v * 1000 : bad("waitSeconds"));

export function runArgs(a: Record<string, unknown>): RunArgs {
  return {
    script: text(a["script"], "script"),
    shell: oneOf(["powershell", "bash"], a["shell"], "shell"),
    dir: maybe(a["dir"], "dir"),
    why: text(a["why"], "why"),
    said: maybe(a["said"], "said"),
    waitMs: waitOf(a["waitSeconds"]),
    about: aboutOf(a["about"]),
    policy: policyOf(a["policy"]),
    asks: askRulesOf(a["asks"]),
  };
}

/** `job`: the id of the call that started it. */
export const lookArgs = (a: Record<string, unknown>): { job: string; waitMs: number } => ({ job: text(a["job"], "job"), waitMs: waitOf(a["waitSeconds"]) });
export const stopArgs = (a: Record<string, unknown>): { job: string } => ({ job: text(a["job"], "job") });

export interface FetchArgs {
  /** A file of this PC, or the whole output of a command. */
  what: { path: string } | { job: string };
  why: string;
  said: string | null;
  about: About;
  policy: PolicyArgs;
  asks: AskRules;
}

export function fetchArgs(a: Record<string, unknown>): FetchArgs {
  const path = maybe(a["path"], "path");
  return {
    what: path !== null ? { path } : { job: text(a["job"], "path") },
    why: text(a["why"], "why"),
    said: maybe(a["said"], "said"),
    about: aboutOf(a["about"]),
    policy: policyOf(a["policy"]),
    asks: askRulesOf(a["asks"]),
  };
}

/** The server cuts a result's text at 16 KB, and an answer cut in its middle could not be read. */
const ANSWER_BYTES = 15_000;
const ERR_SHARE = 4_000;

const sized = (s: string): number => Buffer.byteLength(JSON.stringify(s));

/** The head and the tail of `s`, whose JSON is at most `most` bytes. */
export function headAndTail(s: string, most: number): { text: string; cut: boolean } {
  if (sized(s) <= most) return { text: s, cut: false };
  let keep = Math.min(s.length, most);
  for (;;) {
    const half = keep >> 1;
    const said = `${s.slice(0, half)}\n…\n${s.slice(s.length - half)}`;
    if (sized(said) <= most || half === 0) return { text: said, cut: true };
    keep = Math.floor(keep * 0.8);
  }
}

/** The two outputs as an answer holds them. What one leaves of the room the other takes. */
export function outputs(out: string, err: string): { stdout: string; stderr: string; cut: boolean } {
  const e = headAndTail(err, Math.max(ERR_SHARE, ANSWER_BYTES - sized(out) - 1_000));
  const o = headAndTail(out, ANSWER_BYTES - sized(e.text) - 1_000);
  return { stdout: o.text, stderr: e.text, cut: o.cut || e.cut };
}
