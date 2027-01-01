// The seam between the shell's relay and the call kinds. The shell reads the waiting calls, keeps the line of approvals,
// draws the approval window, decides, posts the result, keeps the secret slots, lists what runs and what ran unasked, and
// stops it all on [지금 모두 중지]. What a call IS — which tool names, how it is planned, what the window shows, the rules
// that judge it, how it runs — is the kind's: a `CallHandler` (a `secret_request` and a `seal_request` are the relay's
// own, not a kind's). The shell registers its own kinds first: a conversation's remote server on a customer
// domain and on an internal box, `remote_exec`, `remote_pull` and `remote_push` (./remoteCalls.ts, ./fleetCalls.ts), and
// a package's delivery to a customer domain, `ship_send` (./shipCalls.ts) — built in main/remoteDirs.ts — and the check of
// this PC's hold on programs that touch files, `pc_hold_check` (./holdCheckCalls.ts), its files (./pcFileCalls.ts, ./pcChangeCalls.ts) and the list of what is
// closed there (./pcBlockCalls.ts), both built in main/pcFiles/pcFilesParts.ts, and its screen, mouse and keyboard
// (./pcControlCalls.ts), built in main/pcUse/pcUseParts.ts with the camera's (./pcCameraCalls.ts). An extension
// registers its kinds after them (`ShellExtension.callHandlers`); a call no kind claims is refused in words.
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import type { CallJudge } from "../../core/ownJudgement";
import type { SecretValue } from "../../core/secrets";
import type { ApprovalInput } from "../../shared/local";
import type { QuringApi } from "../api";

/** A refusal the person (and, for a relayed call, the conversation) is told in plain words. */
export class Refused extends Error {}

/** A {@link Refused} that is the person's own: a window the plan opened was put to them and got no yes (PCF-I8). */
export class RefusedByPerson extends Refused {}

/** A {@link Refused} of a run that left something going on the PC: its words are sent also when [지금 모두 중지] stopped the call. */
export class GoesOn extends Refused {}

/** `GET /relay/pending`. What is kind-specific (`target`, `auth`) is left as it came for the handler to read. */
export interface PendingCall {
  /** The server's id of the call — a string on the wire (a bigint column). */
  id: string;
  /** Whose server it runs on, as the handler that claims it names it. Absent from an older server. */
  kind?: string;
  /** The server or box the call names; `""` for a call with none (a secret request). */
  domain: string;
  tool: string;
  args: Record<string, unknown>;
  /** The server's target for the domain now — the handler compares it with this device's pin, never connects to it directly. */
  target?: unknown;
  conversation: { id: string | number; title: string | null };
  createdAt: string;
  expiresAt: string;
  /** How the domain authenticates, as the handler's kind says. */
  auth?: string;
  /** The server's rules (or a remembered approval) let it run without asking; the app runs it so only when its own judgement agrees. */
  auto?: boolean;
  /** The server's reasons — the approval window lists those the app did not find itself. Absent from an older server. */
  judgement?: CommandJudgement;
  /** The server that waits for the call, as its link's `ready` names it (a `run_call` goes there). Absent from an older server. */
  instance?: string;
  /** The server's offer of "do not ask again" — not read: the app offers it by its own judge. */
  offerRemember?: boolean;
  /** `false`: the deployment keeps no "다시 묻지 않기", so none is offered (BND-C4). */
  remember?: boolean;
}

/** `POST /relay/:id/result`. */
export interface RelayResult {
  ok: boolean;
  exitCode?: number;
  stdout?: string;
  stderr?: string;
  error?: string;
  /** A `remote_pull`'s file. */
  contentBase64?: string;
}

/** What a handler planned for a call: the approval window's content, and the line the lists show. */
export interface Prepared {
  /** What the approval window shows — exactly what will run (core/visible.ts made it visible). */
  approval: ApprovalInput;
  /** The call in one line — the running list, the recent list and the notification. */
  label: string;
  /**
   * The run leaves the line of approvals once the call is decided: the next approval does not wait for it to finish.
   * Absent: the line waits for the run (one call at a time).
   */
  detached?: boolean;
  /** Its kind shows the person itself that it runs: neither a notification nor the list of recent ones says so. */
  shown?: boolean;
  /**
   * What `prepare` found that is asked before the call may run, though both judgements let it: a call to be run unasked
   * goes to the approval window with these, and one that is asked anyway shows them with its other reasons. Empty or
   * absent: none.
   */
  asks?: readonly VerdictReason[];
  /**
   * `asks` again, read when the call's turn in the line of approvals comes: an answer given to a call before it may have
   * settled some. With none left it runs unasked. Throws {@link Refused} when that answer was a no. Absent: `asks` stands.
   */
  asksNow?(): readonly VerdictReason[] | Promise<readonly VerdictReason[]>;
  /** Ids of the grants the call runs by when it is not asked, for the audit (BND-C1). Absent: its kind needs none. */
  ranBy?(): readonly string[];
}

/** What `run` hands the shell. */
export type RunOutcome =
  /** The result to post to the server. */
  | RelayResult
  /** The server runs the call over this PC's relay link and posts the result itself; the shell posts none. */
  | { handed: true };

export interface RunContext {
  /** Whether the person approved it in the window (true), or the app let it run unasked (false). */
  readonly asked: boolean;
  /** Whether the person approved with the plan's own choice ticked (`ApprovalInput.option`). */
  readonly option: boolean;
  readonly api: QuringApi;
  /**
   * The values of the call's own conversation's secret slots `names` (core/secrets.ts) — for the one command that names them,
   * to write on its stdin. Throws {@link Refused}, in words for the agent, when a slot is empty here or the app keeps none.
   * Another conversation's slots are never reachable from a call.
   */
  slotValues(names: readonly string[]): SecretValue[];
  /** How to stop it: called by [지금 모두 중지]. A handler that can stop its run registers the way here. */
  onCancel(stop: () => void): void;
  /** Whether [지금 모두 중지] stopped it (read after `run` ends). */
  readonly cancelled: boolean;
}

/** What a handler may do on a call it takes over whole (`own`). */
export interface CallIo {
  /**
   * The decision, as `POST /relay/:id/decision`; false when another device decided first or the call expired. `asked` false: the
   * app refused by itself, before the person was asked.
   */
  decide(approve: boolean, reason?: string, asked?: boolean): Promise<boolean>;
  sendResult(r: RelayResult): Promise<void>;
}

/** A call kind: the rules that judge a call, how it is planned and shown, and how it runs. */
export interface CallHandler extends CallJudge {
  /** Capabilities added to the header of `GET /relay/pending` (core/relayCaps.ts) — the server lists a call only to an app that has its capability. */
  readonly caps?: readonly string[];
  /** Whether this handler takes the call. The first registered handler that claims it takes it. */
  claims(c: PendingCall): boolean;
  /** What `run` returned as `stdout` is sent also when [지금 모두 중지] stopped it: the handler's own report of how far it came. */
  readonly reportsStopped?: boolean;
  /**
   * What `run` returned is sent as it is also when [지금 모두 중지] stopped it: the answer itself says that the person stopped it
   * and how far it came. A run that failed is still told as stopped.
   */
  readonly tellsStop?: boolean;
  /** Plans the call and what the window shows. Throws {@link Refused} (words for the conversation's agent) when it cannot run. */
  prepare(c: PendingCall): Promise<Prepared>;
  /** Runs a decided call. */
  run(c: PendingCall, p: Prepared, ctx: RunContext): Promise<RunOutcome>;
  /**
   * A call that has its own confirmation instead of the approval window and is never run unasked (a package send): when
   * `owns` says so, the handler decides and posts the result itself through `io` and `prepare` and `run` are not used.
   */
  owns?(c: PendingCall): boolean;
  own?(c: PendingCall, io: CallIo): Promise<void>;
  /** A button in the approval window other than accept and reject (`ApprovalInput.terminal`'s `terminal`). */
  action?(name: string, c: PendingCall): void;
}
