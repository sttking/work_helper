// The app's own judgement of a relayed call (decided 2026-11-08 after control-plane's review, control-plane#173): this PC
// re-judges every call itself before it runs one without asking, so a compromised app server cannot make the person's PC
// run a command unasked. The server's `auto: true` only ever lets the app skip the question when the app agrees:
//  - the call is judged by the rule set of the kind an extension registered for it (`CallJudge`, a pure function; the
//    shell holds no rule set of its own) — the server's patterns only add asks, and the server applies them itself (it then
//    sends the call as asked);
//  - an approval the server says it remembered (`autoBecause: "remembered"`) is NOT trusted: only one the person made with
//    "다시 묻지 않기" on this PC counts — the exact conversation, server, start directory and command, kept in this
//    PC's own store;
//  - a call no registered kind claims is asked, with its own reason.
// Anything else is asked in the approval window, with the app's own reasons (and the server's reasons it did not find
// itself — a server's always-ask patterns). A command that names secret slots (ADR v7sq2k) is always asked, its slots'
// reason first, and never offers "다시 묻지 않기"; so is one that runs sudo (ADR k2sp8w). What is decided here is pure.
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import { secretReason, SUDO_REASON, usesSecrets, usesSudo } from "./secrets";
import { inLanguage, isSaid, LANGUAGES, say } from "./i18n";

/**
 * Whose server a call runs on, as the extension that claims it names it (`ship` and `fleet` in the company's own). The
 * shell only keeps it apart in a remembered approval's key and hands it back to the extension's judge.
 */
export type CallKind = string;

/** The kind an unmarked call reads as — a pending call that names none. */
export const DEFAULT_CALL_KIND: CallKind = "ship";

/**
 * A call kind's own rules, as an extension gives them (main/relay/callKinds.ts `CallHandler`): pure, no Electron. `judge`
 * is the rule set alone — no always-ask patterns — and `remembered` says whether the person approved this exact command here.
 */
export interface CallJudge {
  judge(tool: string, rawArgs: unknown, remembered: (command: string) => boolean, kind: CallKind): CommandJudgement;
  /** The command a call would run, when the person may ask not to be asked again for it — one exact command line; else null. */
  rememberable(tool: string, rawArgs: unknown): string | null;
}

/**
 * One approval the person gave on this PC with "다시 묻지 않기": this exact command, in this conversation, on this server, from
 * this start directory.
 */
export interface RememberedApproval {
  /** The pin store's key: {@link rememberedKey}. */
  domain: string;
  conversation: string;
  title: string | null;
  kind: CallKind;
  host: string;
  /** The start directory the call named; `""` for a call with none. */
  dir: string;
  command: string;
  approvedAt: string;
}

export const REMEMBERED_KEY_PREFIX = "cmd:";

/** The start directory a call names (`args.dir`), as it came; `""` when it names none. */
export function startDirOf(rawArgs: unknown): string {
  const dir = ((rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>)["dir"];
  return typeof dir === "string" ? dir : "";
}

/**
 * The key of a remembered approval: the conversation, the kind, the server, the start directory and the exact command, each
 * URI-encoded (RD-I6). An approval an older app kept has no directory in its key, so it matches no call and is asked again.
 */
export function rememberedKey(conversation: string, kind: CallKind, host: string, dir: string, command: string): string {
  return `${REMEMBERED_KEY_PREFIX}${encodeURIComponent(conversation)}:${kind}:${encodeURIComponent(host)}:${encodeURIComponent(dir)}:${encodeURIComponent(command)}`;
}

const NOT_RELAYED = (tool: string): VerdictReason => ({
  part: tool,
  why: say("judge.notReadTool", { tool }),
  source: "base",
});

/**
 * The app's judgement of one call, by the rule set alone (no always-ask patterns). `remembered`: whether the person
 * approved this exact command here with "다시 묻지 않기". A call of no registered kind (`judge` null) is asked.
 */
export function ownJudgement(
  judge: CallJudge | null,
  tool: string,
  rawArgs: unknown,
  remembered: (command: string) => boolean,
  kind: CallKind = DEFAULT_CALL_KIND,
): CommandJudgement {
  if (!judge) return { verdict: "ask", reasons: [NOT_RELAYED(tool)] };
  // An extension's rule set that fails never lets a call run unasked.
  try {
    return judge.judge(tool, rawArgs, remembered, kind);
  } catch {
    return { verdict: "ask", reasons: [NOT_RELAYED(tool)] };
  }
}

/** A pending call as the decision reads it. */
export interface CallView {
  tool: string;
  args: unknown;
  /** quring listed it to run without asking. */
  auto?: boolean;
  /** Whose server it runs on, as its kind names it; absent reads as {@link DEFAULT_CALL_KIND}. */
  kind?: CallKind;
  /** quring's judgement, as it came (checked by the caller: core/verdict.ts `parseJudgement`). */
  judgement?: CommandJudgement | null;
}

/** The app's word that a call runs without asking — only {@link decideRun} makes one. */
export interface Unasked {
  readonly unasked: true;
  readonly because: NonNullable<CommandJudgement["autoBecause"]>;
}

/** The call is asked in the approval window: the reasons it lists, and whether "다시 묻지 않기" is offered. */
export interface Asked {
  readonly unasked: false;
  readonly reasons: VerdictReason[];
  readonly offerRemember: boolean;
  /** quring listed it to run without asking and the app does not agree — the window says so. */
  readonly overruled: boolean;
}

export type RunDecision = Unasked | Asked;

/**
 * Whether a relayed call runs without asking: only when quring listed it so AND the app's own judgement lets it
 * ({@link ownJudgement}). Otherwise it is asked, with the app's reasons first and then any of quring's the app did not
 * give itself (a server's always-ask patterns — the server's base reasons are the app's own, by the same rules).
 */
export function decideRun(c: CallView, judge: CallJudge | null, remembered: (command: string) => boolean): RunDecision {
  const judged = () => ownJudgement(judge, c.tool, c.args, remembered, c.kind ?? DEFAULT_CALL_KIND);
  const own = judged();
  const serverAuto = c.auto === true;
  // A command with secret slots: asked whatever either judgement says, and never remembered (ADR v7sq2k).
  const secrets = usesSecrets(c.args) ? secretNamesShown(c.args) : null;
  // A command running sudo, likewise: a privilege raise is asked every time and never remembered (ADR k2sp8w).
  const sudo = usesSudo(c.args);
  if (serverAuto && own.verdict === "auto" && secrets === null && !sudo) return { unasked: true, because: own.autoBecause ?? "read-only" };
  const mine = (of: CommandJudgement) => [...(sudo ? [SUDO_REASON] : []), ...(secrets === null ? [] : [secretReason(secrets)]), ...of.reasons];
  const reasons = mine(own);
  // The server may say the same reason in another language than the app speaks.
  const seen = new Set(LANGUAGES.flatMap((l) => inLanguage(l, () => mine(judged()).map((r) => JSON.stringify([r.part, r.why])))));
  for (const said of c.judgement?.reasons ?? []) {
    const r = said.source === "always-ask" && said.part !== "" && isSaid("rule.alwaysAsk", said.why, { pattern: said.part }) ? { ...said, why: say("rule.alwaysAsk", { pattern: said.part }) } : said;
    const id = JSON.stringify([r.part, r.why]);
    if (seen.has(id)) continue;
    seen.add(id);
    reasons.push(r);
  }
  return {
    unasked: false,
    reasons,
    offerRemember: secrets === null && !sudo && judge?.rememberable(c.tool, c.args) != null,
    overruled: serverAuto,
  };
}

/** The slot names as the reason lists them — the strings of the list as they came (the run refuses a malformed one). */
function secretNamesShown(rawArgs: unknown): string[] {
  const v = ((rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>)["secrets"];
  return [...new Set((Array.isArray(v) ? v : [v]).map((n) => String(n)))];
}

/** The row the approval window adds when quring listed the call to run without asking and the app does not agree. */
export const overruledRow = (): [string, string] => [say("judge.app"), say("judge.serverSaidRun")];
