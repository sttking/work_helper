// Agent tool calls relayed to this device (`relay_call` rows on the server). The judgement stays in the conversation; this
// device only runs what its person approved, in the app's own window, one call at a time:
// GET /relay/pending → approval → POST /relay/:id/decision (the first device to decide wins) → run →
// POST /relay/:id/result (the server caps what reaches the conversation at 16 KB, head and tail).
// The server's rules judge every command (ADR i0qt3s) and say so with the call (`auto`), and this PC judges it again itself
// (core/ownJudgement.ts, decided 2026-11-08 after control-plane#173): a call runs at once only when the server listed it
// `auto` AND the app's own copy of the rules — the call kind's, main/relay/callKinds.ts — lets it, or the person approved it
// on this PC with "다시 묻지 않기" (kept in `remembered.bin`; the server's own "remembered" is not trusted). Such a call
// runs outside the line of approvals, listed with the running ones while it runs ([지금 모두 중지] stops it) and among the
// recent ones afterwards, with [물어봤어야 해요]. Any other call — one the server listed `auto` included — is asked in the
// approval window, which lists the app's reasons (and the server's always-ask ones) and marks the parts of the command that
// triggered them. A call no registered kind claims is refused in words.
// A conversation's secret slots (ADR v7sq2k, core/secrets.ts): a `secret_request` opens the app's own window for the value
// instead of the approval window, in the same line, and the value is kept in memory for that conversation only; a command
// that names slots is always asked (core/ownJudgement.ts) and its kind runs it with the values on its stdin only.
// A write card's [값 넣기] (ADR cymb1p, core/seal.ts): a `seal_request` opens the sealing window in the same line; the
// value is encrypted here to recipients the app checked against its pinned key, and only the ciphertext is posted.
// The approval is a panel beside the console (core/panel.ts). The two windows a secret is typed into stay dialogs over it: with
// the console under them live, a value typed or pasted while the keyboard is there would go into the conversation.
// The app says what it can do on every read of the waiting calls (core/relayCaps.ts).
import type { RelayDecisionInput, RelayFlagInput, SealRequestResult, SecretRequestArgs, SecretRequestResult, VerdictReason } from "@contracts/remote";
import { errorText } from "../../core/format";
import { pendingHeaders } from "../../core/relayCaps";
import { clampReason } from "../../core/reason";
import type { RecentRuns } from "../../core/recent";
import { runningLabel, type RunningSet, STOPPED } from "../../core/running";
import { parseSealRequest, SEAL_TOOL, sealResult, sealValueRefusal } from "../../core/seal";
import { missingSlotsText, parseSecretRequest, SECRET_TOOL, type SecretSlots, secretResult, type SecretValue, secretValueRefusal } from "../../core/secrets";
import { parseJudgement, shownReasons } from "../../core/verdict";
import { visible } from "../../core/visible";
import {
  type Asked,
  type CallKind,
  DEFAULT_CALL_KIND,
  decideRun,
  overruledRow,
  type RememberedApproval,
  rememberedKey,
  type RunDecision,
  startDirOf,
  type Unasked,
} from "../../core/ownJudgement";
import type { ApprovalInput, ApprovalOutput, SealInput, SealOutput, SecretInput, SecretOutput } from "../../shared/local";
import { sendAgain } from "../../core/sendAgain";
import { ApiError, type QuringApi } from "../api";
import { openLocal } from "../localWindow";
import { showMessage } from "../message";
import type { PinStore } from "../pinStore";
import { type CallHandler, type CallIo, GoesOn, type PendingCall, type Prepared, Refused, RefusedByPerson, type RelayResult, type RunContext, type RunOutcome } from "./callKinds";
import { say } from "../../core/i18n";

export { Refused } from "./callKinds";
export type { PendingCall, RelayResult } from "./callKinds";

export interface RelayDeps {
  api: QuringApi;
  /** This device's name, sent with every decision. */
  device: string;
  /** The call kinds, in the order they claim a call. None: only secret and seal requests are served. */
  handlers?: readonly CallHandler[];
  /** Where a call is listed while it runs — which [지금 모두 중지] empties. */
  running?: RunningSet | null;
  /** A line the person sees when a call starts without asking (a notification). */
  notify?: (id: string, line: string) => void;
  /** Where a call run without asking is listed afterwards, for [물어봤어야 해요]. */
  recent?: RecentRuns | null;
  /** The approvals the person made on this PC with "다시 묻지 않기" — the only remembered approvals the app trusts. */
  remembered?: Pick<PinStore<RememberedApproval>, "get" | "put" | "available"> | null;
  /** The conversations' secret slots, in memory (core/secrets.ts) — none: a secret request and a command naming one are refused. */
  secrets?: SecretSlots | null;
  /** Told how many calls wait in the line for an ask of their own, each time that changes. */
  waiting?: (calls: number) => void;
}

export class Relay {
  private readonly seen = new Set<string>();
  private readonly hand = new Set<string>();
  /** Calls that ended here and whose result quring has not taken yet. */
  private readonly sending = new Set<string>();
  /** How many times [지금 모두 중지] was pressed: an approval still on its way when it was runs nothing. */
  private stops = 0;
  /** New calls stay with the server: the app is about to restart, and what comes back takes them. */
  private held = false;
  private chain: Promise<void> = Promise.resolve();
  /** Calls to be asked whose turn in the line has not come. */
  private behind = 0;
  private readonly handlers: readonly CallHandler[];
  private readonly running: RunningSet | null;
  private readonly recent: RecentRuns | null;
  private readonly remembered: NonNullable<RelayDeps["remembered"]> | null;
  private readonly secrets: SecretSlots | null;
  private readonly notify: (id: string, line: string) => void;

  constructor(private readonly d: RelayDeps) {
    this.handlers = d.handlers ?? [];
    this.running = d.running ?? null;
    this.recent = d.recent ?? null;
    this.remembered = d.remembered ?? null;
    this.secrets = d.secrets ?? null;
    this.notify = d.notify ?? (() => {});
  }

  /** The call kind that takes the call, if one is registered. */
  private handlerOf(c: PendingCall): CallHandler | null {
    return this.handlers.find((h) => h.claims(c)) ?? null;
  }

  /** The app's own decision on a call: run it without asking, or ask (core/ownJudgement.ts). */
  decision(c: PendingCall): RunDecision {
    const store = this.remembered;
    const conversation = String(c.conversation?.id ?? "");
    const kind = kindOfCall(c);
    const dir = startDirOf(c.args);
    const d = decideRun({ tool: c.tool, args: c.args, auto: c.auto === true, kind, judgement: parseJudgement(c.judgement) }, this.handlerOf(c), (command) =>
      store !== null && conversation !== "" && store.get(rememberedKey(conversation, kind, c.domain, dir, command)) !== null,
    );
    // The deployment keeps no "다시 묻지 않기" (BND-C4): a choice that would do nothing is not offered.
    return d.unasked || c.remember !== false ? d : { ...d, offerRemember: false };
  }

  /** Keeps the person's "다시 묻지 않기" for this exact command, conversation, server and start directory on this PC. */
  private keepRemembered(c: PendingCall): void {
    const store = this.remembered;
    const command = this.handlerOf(c)?.rememberable(c.tool, c.args) ?? null;
    const conversation = String(c.conversation?.id ?? "");
    if (!store || command === null || conversation === "") return;
    const kind = kindOfCall(c);
    const dir = startDirOf(c.args);
    try {
      if (!store.available()) throw new Error(say("relay.noVault"));
      store.put({
        domain: rememberedKey(conversation, kind, c.domain, dir, command),
        conversation,
        title: c.conversation?.title ?? null,
        kind,
        host: c.domain,
        dir,
        command,
        approvedAt: new Date().toISOString(),
      });
    } catch (e) {
      // Lost only that: the next identical call is asked again.
      console.warn("[relay] approval not remembered on this PC:", errorText(e));
    }
  }

  /** Calls taken up here and not finished: waiting in the line of approvals, being asked, running, or their result on its way. */
  inHand(): string[] {
    return [...new Set([...this.hand, ...this.sending])];
  }

  /** Whether the server still waits for the call: the turn that made it may have been stopped while it stood in a line. A server not reached says yes. */
  async waits(id: string): Promise<boolean> {
    try {
      const calls = await this.d.api.getJson<PendingCall[]>("/relay/pending", pendingHeaders(this.handlers.flatMap((h) => h.caps ?? [])));
      return !Array.isArray(calls) || calls.some((c) => String(c.id) === id);
    } catch {
      return true;
    }
  }

  /** `on`: new calls are left waiting with the server, those in hand go on. Off: what waited meanwhile is taken up. */
  hold(on: boolean): void {
    if (this.held === on) return;
    this.held = on;
    if (!on) void this.poll();
  }

  /** [지금 모두 중지]: an approval quring has not taken yet is given up, and its call is not run. */
  stopAll(): void {
    this.stops++;
  }

  /** `work` counted as `c`'s until it ends. */
  private holding(c: PendingCall, work: Promise<void>): Promise<void> {
    this.hand.add(c.id);
    return work.finally(() => this.hand.delete(c.id));
  }

  /** `ask` once its turn in the line of approvals comes, its call counted among those waiting until then. */
  private inLine(ask: () => Promise<void>): Promise<void> {
    const count = (by: number) => {
      this.behind += by;
      this.d.waiting?.(this.behind);
    };
    count(1);
    return this.chain.then(() => {
      count(-1);
      return ask();
    });
  }

  /** Reads the waiting calls; each new one joins the line of approvals. */
  async poll(): Promise<void> {
    if (this.held) return;
    let calls: PendingCall[];
    try {
      calls = (await this.d.api.getJson<PendingCall[]>("/relay/pending", pendingHeaders(this.handlers.flatMap((h) => h.caps ?? [])))) ?? [];
    } catch (e) {
      console.warn("[relay] pending:", errorText(e));
      return;
    }
    // Held while the server answered.
    if (this.held) return;
    for (const raw of calls) {
      const c: PendingCall = { ...raw, id: String(raw.id) };
      if (this.seen.has(c.id)) continue;
      this.seen.add(c.id);
      // What explains a call that expired: whether it reached this PC, and what became of it. Never its arguments.
      console.log(`[relay] call ${c.id} ${c.tool} received, expires ${c.expiresAt}`);
      if (c.tool === SECRET_TOOL) {
        // Its own window, in the line of approvals: one window at a time.
        this.chain = this.holding(c, this.chain.then(() => this.handleSecret(c)).catch((e) => console.warn("[relay] secret", c.id, errorText(e))));
        continue;
      }
      if (c.tool === SEAL_TOOL) {
        this.chain = this.holding(c, this.chain.then(() => this.handleSeal(c)).catch((e) => console.warn("[relay] seal", c.id, errorText(e))));
        continue;
      }
      const handler = this.handlerOf(c);
      if (!handler) {
        // No call kind takes it: said to the conversation in words, nothing asked, nothing run.
        void this.decide(c, false, say("relay.toolNotRun", { tool: c.tool }), true, false, false).catch(() => undefined);
        continue;
      }
      if (handler.owns?.(c) && handler.own) {
        const io = this.io(c);
        this.chain = this.holding(c, this.inLine(() => handler.own!(c, io)).catch((e) => console.warn("[relay]", c.id, errorText(e))));
        continue;
      }
      // The server's `auto` is not enough: the app judges the call itself (core/ownJudgement.ts).
      const d = this.decision(c);
      if (d.unasked) {
        // Not in the line of approvals: nothing is asked, and one call must not wait behind another's dialog.
        void this.holding(c, this.handleAuto(handler, c, d).catch((e) => console.warn("[relay] auto", c.id, errorText(e))));
        continue;
      }
      this.chain = this.holding(c, this.inLine(() => this.handleAsked(handler, c, d)).catch((e) => console.warn("[relay]", c.id, errorText(e))));
    }
  }

  private io(c: PendingCall): CallIo {
    return {
      decide: (approve, reason, asked) => this.decide(c, approve, reason, false, false, asked),
      sendResult: (r) => this.sendResult(c, r),
    };
  }

  /** A call the approval window asks: plan it, ask, decide, then run it — in the line, or detached when the plan says so. */
  private async handleAsked(handler: CallHandler, c: PendingCall, d: Asked, planned?: Prepared): Promise<void> {
    if (Date.parse(c.expiresAt) <= Date.now()) {
      console.log(`[relay] call ${c.id} expired before it was asked`);
      return;
    }
    let p: Prepared;
    try {
      p = planned ?? (await handler.prepare(c));
    } catch (e) {
      await this.refuse(c, e);
      return;
    }
    let asks: readonly VerdictReason[];
    try {
      asks = (await p.asksNow?.()) ?? p.asks ?? [];
    } catch (e) {
      await this.decide(c, false, errorText(e), true, false, e instanceof RefusedByPerson);
      return;
    }
    // Only what its plan found put it in the line, and an answer before it settled that.
    const unasked = planned !== undefined && asks.length === 0;
    let option = false;
    if (unasked) {
      if (!(await this.decide(c, true, undefined, true, false, unaskedBy(p)))) return;
    } else {
      // What the plan found is asked whoever decided to ask: a call quring asks must not hide this PC's own reasons.
      const answer = await this.ask(handler, c, p.approval, { ...d, reasons: withReasons(asks, d.reasons) });
      if (!(await this.decide(c, answer.approve, answer.reason, false, answer.remember, true)) || !answer.approve) return;
      option = answer.option === true;
    }
    const run = this.runDecided(handler, c, p, !unasked, option);
    if (p.detached) void run.catch((e) => console.warn("[relay]", c.id, errorText(e)));
    else await run;
  }

  /**
   * A call the server's rules and the app's own let run without asking (`d`: only the app's decision makes one): taken
   * up and run at once, listed while it runs and afterwards. One its plan found something to ask about joins the line of
   * approvals instead.
   */
  private async handleAuto(handler: CallHandler, c: PendingCall, d: Unasked): Promise<void> {
    if (Date.parse(c.expiresAt) <= Date.now()) return;
    let p: Prepared;
    try {
      p = await handler.prepare(c);
    } catch (e) {
      await this.decide(c, false, errorText(e), true, false, e instanceof RefusedByPerson);
      return;
    }
    if (p.asks !== undefined && p.asks.length > 0) {
      const asked: Asked = { unasked: false, reasons: [], offerRemember: false, overruled: true };
      const turn = this.inLine(() => this.handleAsked(handler, c, asked, p));
      this.chain = turn.catch(() => undefined);
      return turn;
    }
    if (!(await this.decide(c, true, undefined, true, false, d.because === "remembered" ? "remembered" : unaskedBy(p)))) return;
    await this.runDecided(handler, c, p, false);
  }

  /**
   * Runs a decided call, listed while it runs so [지금 모두 중지] stops it; one that ran without asking (`asked` false) is said
   * in a notification and listed among the recent ones afterwards.
   */
  private async runDecided(handler: CallHandler, c: PendingCall, p: Prepared, asked: boolean, option = false): Promise<void> {
    let stop: (() => void) | null = null;
    const entry = this.running?.add(c.id, c.domain, p.label, () => {
      try {
        stop?.();
      } catch {
        // Stopping is best effort: the run ends or the connection drops either way.
      }
    });
    const ctx: RunContext = {
      asked,
      option,
      api: this.d.api,
      slotValues: (names) => this.slotValues(c, names),
      onCancel: (fn) => {
        stop = fn;
        if (entry?.cancelled) fn();
      },
      get cancelled() {
        return entry?.cancelled === true;
      },
    };
    if (!asked && !p.shown) {
      this.recent?.add(c.id, c.domain, p.label);
      this.notify(c.id, runningLabel(c.domain, p.label));
    }
    let outcome: RunOutcome;
    let goesOn: string | null = null;
    try {
      outcome = await handler.run(c, p, ctx);
    } catch (e) {
      if (e instanceof GoesOn) goesOn = e.message;
      outcome = { ok: false, error: errorText(e) };
    } finally {
      this.running?.remove(c.id);
    }
    if ("handed" in outcome) {
      // The server runs it over the link and says how it ended (`run_result`), which the recent list takes from there.
      if (!asked) this.recent?.handed(c.id);
      return;
    }
    if (entry?.cancelled && !(handler.tellsStop && outcome.ok)) {
      const report = handler.reportsStopped ? outcome.stdout : undefined;
      outcome = { ok: false, error: goesOn ?? STOPPED(), ...(report === undefined ? {} : { stdout: report }) };
    }
    if (!asked) this.recent?.ended(c.id, outcome, entry?.cancelled === true);
    await this.sendResult(c, outcome);
  }

  /** The values of the call's conversation's slots `names` — throws, in words for the agent, when one is empty here. */
  private slotValues(c: PendingCall, names: readonly string[]): SecretValue[] {
    const t = this.secrets?.take(String(c.conversation?.id ?? ""), names) ?? { missing: [...names] };
    if ("missing" in t) throw new Refused(missingSlotsText(t.missing));
    return t.values;
  }

  /**
   * The approval window, with the app's reasons for asking (and the server's always-ask ones) and — for a command — "do not
   * ask again". `remember` comes back only with an approval the window offered it for; it is kept on this PC at once.
   */
  private async ask(handler: CallHandler, c: PendingCall, base: ApprovalInput, d: Asked): Promise<ApprovalOutput> {
    const reasons = shownReasons({ verdict: "ask", reasons: d.reasons });
    const input: ApprovalInput = {
      ...base,
      ...(d.overruled ? { rows: [...base.rows, overruledRow()] } : {}),
      ...(reasons.length > 0 ? { verdict: { reasons } } : {}),
      ...(d.offerRemember ? { offerRemember: true } : {}),
    };
    const h = openLocal<ApprovalOutput>("approval", input, {
      title: say("relay.approveTitle"),
      over: "panel",
      onAction: (name) => handler.action?.(name, c),
    });
    const expiry = setTimeout(() => h.close(), Math.max(0, Date.parse(c.expiresAt) - Date.now()));
    const out = await h.result;
    clearTimeout(expiry);
    if (!out) return { approve: false, reason: say("relay.closedUnanswered") };
    const approve = out.approve === true;
    const remember = approve && input.offerRemember === true && out.remember === true;
    if (remember) this.keepRemembered(c);
    return {
      approve,
      ...(typeof out.reason === "string" ? { reason: out.reason } : {}),
      ...(remember ? { remember: true } : {}),
      ...(approve && input.option !== undefined && out.option === true ? { option: true } : {}),
    };
  }

  /**
   * A secret request (ADR v7sq2k): the app's own window shows the conversation and the agent's words for the slot, and the
   * person types the value or refuses. The value is kept in memory for the call's conversation only after this device's
   * decision counted; the server is told its length and the prefix check, never the value.
   */
  private async handleSecret(c: PendingCall): Promise<void> {
    if (Date.parse(c.expiresAt) <= Date.now()) return;
    const slots = this.secrets;
    const conversation = String(c.conversation?.id ?? "");
    let req: SecretRequestArgs;
    try {
      if (!slots) throw new Refused(say("relay.noSlots"));
      if (conversation === "") throw new Refused(say("relay.noConversation"));
      req = parseSecretRequest(c.args);
    } catch (e) {
      await this.decide(c, false, errorText(e), false, false, false);
      return;
    }
    const input: SecretInput = {
      name: req.name,
      about: visible(req.about),
      startsWith: req.startsWith === null ? null : visible(req.startsWith),
      conversation: c.conversation?.title ?? "",
      replacing: slots.has(conversation, req.name),
      expiresAt: c.expiresAt,
    };
    const h = openLocal<SecretOutput>("secret", input, { title: say("secret.title", { name: req.name }), over: "main-if-shown", width: 560, height: 640 });
    const expiry = setTimeout(() => h.close(), Math.max(0, Date.parse(c.expiresAt) - Date.now()));
    const out = await h.result;
    clearTimeout(expiry);
    if (!out) {
      await this.decide(c, false, say("relay.secretClosed"));
      return;
    }
    if (!("value" in out)) {
      await this.decide(c, false, typeof out.reason === "string" ? out.reason : undefined);
      return;
    }
    const bad = secretValueRefusal(out.value);
    if (bad !== null) {
      await this.decide(c, false, say("relay.secretBad", { why: bad }), false, false, false);
      return;
    }
    if (!(await this.decide(c, true))) return; // another device decided first, or the wait is over: nothing is kept
    slots.put(conversation, req.name, out.value);
    await this.sendResult(c, secretResult(out.value, req.startsWith));
  }

  /**
   * A write card's [값 넣기] (ADR cymb1p): every recipient checked against the pinned key before the window opens — a
   * request this app cannot vouch for is refused, never asked — then the value, sealed here; only the ciphertext leaves.
   */
  private async handleSeal(c: PendingCall): Promise<void> {
    if (Date.parse(c.expiresAt) <= Date.now()) return;
    let req;
    try {
      req = parseSealRequest(c.args);
    } catch (e) {
      await this.decide(c, false, errorText(e), false, false, false);
      return;
    }
    const input: SealInput = {
      key: req.key,
      target: visible(req.target),
      nodes: req.recipients.map((r) => r.node),
      conversation: c.conversation?.title ?? "",
      expiresAt: c.expiresAt,
    };
    const h = openLocal<SealOutput>("seal", input, { title: say("seal.title", { key: req.key }), over: "main-if-shown", width: 480, height: 400 });
    const expiry = setTimeout(() => h.close(), Math.max(0, Date.parse(c.expiresAt) - Date.now()));
    const out = await h.result;
    clearTimeout(expiry);
    if (!out || !("value" in out)) {
      await this.decide(c, false, say("relay.noValue"));
      return;
    }
    const bad = sealValueRefusal(out.value);
    if (bad !== null) {
      await this.decide(c, false, say("relay.secretBad", { why: bad }), false, false, false);
      return;
    }
    let result;
    try {
      result = await sealResult(out.value, req.recipients);
    } catch (e) {
      await this.decide(c, false, say("relay.sealFailed", { error: errorText(e) }), false, false, false);
      return;
    }
    if (!(await this.decide(c, true))) return; // another device decided first, or the wait is over: nothing is sent
    await this.sendResult(c, result);
  }

  /**
   * True when this device's decision counts (no other device decided first, not expired). `quiet`: no dialog when it does
   * not. `remember`: the person approved with "do not ask again" ticked.
   * `asked`: whether it was put to the person, for the audit (PCF-C6) — `"remembered"`: it was not, by the person's own
   * "다시 묻지 않기" on this PC; `grants`: nor was it, and these are the places it runs by.
   */
  private async decide(
    c: PendingCall,
    approve: boolean,
    reason?: string,
    quiet = false,
    remember = false,
    asked: Asking = true,
  ): Promise<boolean> {
    const why = approve ? undefined : clampReason(reason);
    const stops = this.stops;
    const stopped = () => approve && this.stops !== stops;
    let tried = 0;
    try {
      const body: RelayDecisionInput = {
        approve,
        device: this.d.device,
        ...(why ? { reason: why } : {}),
        ...(approve && remember ? { remember: true } : {}),
        asked: asked === true,
        ...(asked === "remembered" ? { remembered: true } : {}),
        ...(typeof asked === "object" ? { grants: [...asked.grants] } : {}),
      };
      const r = await sendAgain(
        (tries) => {
          tried = tries;
          return this.d.api.postJson<{ ok?: boolean } | null>(`/relay/${c.id}/decision`, body);
        },
        { statusOf, over: () => stopped() || Date.parse(c.expiresAt) <= Date.now() },
      );
      // After a lost answer this may be this device's own decision. It can not be told from another device's, so nothing is run:
      // a call run twice is worse than one that ends without a result.
      if (r && r.ok === false) throw new Error("decided elsewhere");
      if (stopped()) {
        void this.sendResult(c, { ok: false, error: NOT_STARTED() });
        throw new Error(NOT_STARTED());
      }
      console.log(`[relay] call ${c.id} ${approve ? "approved" : "refused"}`);
      return true;
    } catch (e) {
      console.log(`[relay] call ${c.id} decision not taken:`, errorText(e));
      if (approve && !quiet) {
        void showMessage({
          kind: "info",
          title: say("relay.approveTitle"),
          message: say("relay.willNotRun"),
          detail: stopped()
            ? say("relay.stoppedAll")
            : tried > 1
              ? say("relay.offline")
              : say("relay.decidedElsewhere"),
          error: errorText(e),
        });
      }
      return false;
    }
  }

  /**
   * [물어봤어야 해요] on a recent call: tells the server it ran without asking and should have been asked
   * (`POST /relay/:id/flag`). The row shows it once the server took it; a failure is said in a dialog and the row stays.
   */
  async flag(id: string): Promise<void> {
    const recent = this.recent;
    if (!recent?.beginFlag(id)) return;
    try {
      const body: RelayFlagInput = {};
      const r = await this.d.api.postJson<{ ok?: boolean } | null>(`/relay/${encodeURIComponent(id)}/flag`, body);
      if (!r || r.ok !== true) throw new Error(say("relay.notAccepted"));
      recent.endFlag(id, true);
    } catch (e) {
      recent.endFlag(id, false);
      void showMessage({ kind: "warning", title: say("recent.shouldAsk"), message: say("relay.notRecorded"), error: errorText(e) });
    }
  }

  private async refuse(c: PendingCall, e: unknown): Promise<void> {
    void showMessage({ kind: "warning", title: say("relay.approveTitle"), message: say("relay.rejected", { domain: c.domain }), error: errorText(e) });
    await this.decide(c, false, errorText(e), false, false, e instanceof RefusedByPerson);
  }

  /**
   * Posts how the call ended. Resolves after the first try: a result quring does not take now is sent again beside the line of
   * approvals, and the person is told only when it could not be sent at all.
   */
  private sendResult(c: PendingCall, r: RelayResult | SecretRequestResult | SealRequestResult): Promise<void> {
    return new Promise((firstTry) => {
      this.sending.add(c.id);
      void postResult(this.d.api, c.id, r, firstTry)
        .then(
          () => console.log(`[relay] call ${c.id} result sent`),
          (e) => {
            console.warn("[relay] result", c.id, errorText(e));
            void showMessage({ kind: "warning", title: say("main.result"), message: say("relay.notUploaded"), error: errorText(e) });
          },
        )
        .finally(() => {
          this.sending.delete(c.id);
          firstTry();
        });
    });
  }
}

const NOT_STARTED = (): string => say("relay.stoppedBefore");

/** `first` and then those of `rest` that say something else. */
function withReasons(first: readonly VerdictReason[], rest: readonly VerdictReason[]): VerdictReason[] {
  return [...first, ...rest.filter((r) => !first.some((f) => f.part === r.part && f.why === r.why))];
}

/** quring's HTTP status of a failed request, null when it did not answer. */
function statusOf(e: unknown): number | null {
  return e instanceof ApiError ? e.status : null;
}

/**
 * Posts a call's result until quring takes it (core/sendAgain.ts); throws when it does not. `firstTry` is called when the first
 * try failed and another follows.
 */
export async function postResult(api: QuringApi, id: string, r: unknown, firstTry: () => void = () => {}): Promise<void> {
  let tried = 0;
  try {
    await sendAgain(
      (tries) => {
        tried = tries;
        return api.postJson(`/relay/${encodeURIComponent(id)}/result`, r).catch((e: unknown) => {
          console.warn(`[relay] result ${id} try ${tries}:`, errorText(e));
          firstTry();
          throw e;
        });
      },
      { statusOf },
    );
  } catch (e) {
    // quring closed the call already: an earlier try reached it and only its answer was lost.
    if (tried > 1 && statusOf(e) === 409) return;
    throw e;
  }
}

type Asking = boolean | "remembered" | { grants: readonly string[] };

const unaskedBy = (p: Prepared): Asking => (p.ranBy ? { grants: p.ranBy() } : false);

/** Whose server the call runs on, as the remembered approvals are kept. */
function kindOfCall(c: PendingCall): CallKind {
  return c.kind ?? DEFAULT_CALL_KIND;
}
