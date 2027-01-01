// The shell's own call kind: a conversation's remote server on a customer domain (`remote_exec`, `remote_pull`,
// `remote_push`), as a `CallHandler` (./callKinds.ts). The relay reads the waiting calls, asks in its approval window,
// decides, lists what runs and posts the result; this kind says which calls are its own, how it judges them
// (core/remoteJudge.ts), what the window shows, and how each runs:
//  - a `key` domain runs here, on the pinned target, as the person's own account — on one connection kept per conversation
//    (core/keptConnections.ts);
//  - a `password` domain (the server keeps the account) is run by the server over this PC after the decision: the addresses
//    are this PC's pin as always, and `run` only tells the server to go on (`{ handed }`).
import type { ClientChannel } from "ssh2";
import { errorText } from "../../core/format";
import { type KeptConnections, type KeptKey, keptSigOf } from "../../core/keptConnections";
import { remoteJudge } from "../../core/remoteJudge";
import { describeRemote, isRemoteTool, planRemote, remoteApprovalInput, type RemotePlan } from "../../core/remoteTools";
import { missingSlotsText, type SecretSlots, secretOnServer, usesSecrets } from "../../core/secrets";
import { endpointsFromQuring } from "../../core/serverPin";
import type { PinnedTarget, QuringTarget } from "../../core/target";
import type { PinStore } from "../pinStore";
import { type CallHandler, type PendingCall, type Prepared, Refused, type RelayResult, type RunContext, type RunOutcome } from "./callKinds";
import type { CallRunner } from "./link";
import { ensurePinned, type KeyRoutes } from "./pinning";
import { runRemote } from "./remoteRun";
import { ensureServerPinned, type ServerPinStore } from "./serverPinning";
import { connect, type KeptSsh } from "./ssh";
import { say } from "../../core/i18n";

const SERVER_ACCOUNT = (): string => say("relay.serverAccount");
const SERVER_NOTE =
  (): string => say("relay.serverNote");

type Plan = { password: true } | { password: false; plan: RemotePlan; pin: PinnedTarget };

export interface RemoteCallsDeps {
  pins: PinStore<PinnedTarget>;
  serverPins: ServerPinStore;
  routes: KeyRoutes;
  /** The conversations' kept connections — a `key` domain's calls run on them. */
  kept: KeptConnections<KeptSsh>;
  /** The relay link, for a `password` domain: whether it is up, and telling the server to run an approved call. */
  link: CallRunner;
  secrets: SecretSlots | null;
  /** The trusted git organisation the server reports, as last read (core/commandRules.ts). */
  trustedGitOrgs(): readonly string[];
  /** [터미널] of the approval window: the domain's tab in 서버's work space. */
  openTerminal(domain: string): void;
}

const targetOf = (c: PendingCall): QuringTarget | null => (c.target ?? null) as QuringTarget | null;

/** One line for a call while it runs: the command, or what is moved. */
export function describeCall(c: PendingCall): string {
  try {
    return describeRemote(planRemote(c.tool, c.args));
  } catch {
    return c.tool;
  }
}

export function remoteCalls(d: RemoteCallsDeps): CallHandler {
  /** What `prepare` decided, for the `run` of the same call. */
  const plans = new Map<string, Plan>();

  async function prepareServer(c: PendingCall): Promise<Prepared> {
    // The value would have to leave this PC for the server, which runs this domain's session (ADR v7sq2k).
    if (usesSecrets(c.args)) throw new Refused(secretOnServer());
    const target = targetOf(c);
    if (!target) throw new Refused(say("relay.noTarget", { domain: c.domain }));
    if (!d.link.isReady()) throw new Refused(say("relay.noRelayRun"));
    let endpoints;
    try {
      endpoints = endpointsFromQuring(target);
    } catch (e) {
      throw new Refused(say("relay.targetUnread", { domain: c.domain, error: errorText(e) }));
    }
    // The addresses this PC will relay the session to (core/serverPin.ts checkOpen): followed as the server states them now.
    await ensureServerPinned(d.serverPins, c.domain, endpoints, target.dir.trim() || null);
    const input = remoteApprovalInput(planRemote(c.tool, c.args), {
      server: c.domain,
      account: SERVER_ACCOUNT(),
      conversation: c.conversation?.title ?? "",
      expiresAt: c.expiresAt,
      terminal: true,
    });
    plans.set(c.id, { password: true });
    return { approval: { ...input, note: SERVER_NOTE() }, label: describeCall(c) };
  }

  async function prepareKey(c: PendingCall): Promise<Prepared> {
    const target = targetOf(c);
    if (!target) throw new Refused(say("relay.noTargetRun", { domain: c.domain }));
    const pin = await ensurePinned(d.pins, c.domain, target, d.routes);
    const plan = planRemote(c.tool, c.args);
    // A slot this app holds no value for is said now, never asked for inside the approval.
    if (plan.tool === "remote_exec" && plan.secrets.length > 0) slotValues(c, plan.secrets);
    const approval = remoteApprovalInput(plan, {
      server: c.domain,
      account: pin.target.username,
      conversation: c.conversation?.title ?? "",
      expiresAt: c.expiresAt,
      terminal: true,
    });
    plans.set(c.id, { password: false, plan, pin });
    return { approval, label: describeCall(c), detached: true };
  }

  function slotValues(c: PendingCall, names: readonly string[]) {
    const t = d.secrets?.take(String(c.conversation?.id ?? ""), names) ?? { missing: [...names] };
    if ("missing" in t) throw new Refused(missingSlotsText(t.missing));
    return t.values;
  }

  const keyOf = (c: PendingCall): KeptKey => ({ conversation: String(c.conversation?.id ?? ""), kind: "key", host: c.domain });

  /** A `key` domain's connection for the call's conversation: the kept one, or one made now and kept. */
  async function keptConnection(c: PendingCall, pin: PinnedTarget): Promise<KeptSsh> {
    const key = keyOf(c);
    const { conn } = await d.kept.get(key, keptSigOf(pin), async () => {
      const made = await connect(pin, d.pins, { keepalive: true });
      const kept: KeptSsh = { client: made.client, close: made.close };
      made.onClose(() => d.kept.dropped(key, kept));
      return kept;
    });
    return conn;
  }

  async function execute(
    c: PendingCall,
    plan: RemotePlan,
    pin: PinnedTarget,
    ctx: RunContext,
    hooks: { onConn: (conn: { close(): void }) => void; onStream: (s: ClientChannel) => void },
  ): Promise<RelayResult> {
    // The conversation's kept connection to the domain (made now when there is none), left open for its next call.
    const kept = await keptConnection(c, pin);
    hooks.onConn(kept);
    try {
      return await runRemote(kept.client, plan, {
        content: (max) => ctx.api.getBytes(`/relay/${encodeURIComponent(c.id)}/content`, max),
        secrets: (names) => ctx.slotValues(names),
        onStream: hooks.onStream,
      });
    } finally {
      d.kept.used(keyOf(c));
    }
  }

  return {
    ...remoteJudge(d.trustedGitOrgs),
    claims: (c) => c.kind !== "fleet" && isRemoteTool(c.tool),

    prepare: (c) => (c.auth === "password" ? prepareServer(c) : prepareKey(c)),

    run: async (c: PendingCall, _p: Prepared, ctx: RunContext): Promise<RunOutcome> => {
      const plan = plans.get(c.id);
      plans.delete(c.id);
      if (!plan) return { ok: false, error: say("relay.planLost") };
      if (plan.password) {
        // The server runs it on the account it keeps, over this PC, and says how it ended over the link (`run_result`).
        if (!d.link.runCall(c.id, c.instance)) return { ok: false, error: say("relay.approvedCut") };
        return { handed: true };
      }
      const hold: { conn: { close(): void } | null; stream: ClientChannel | null } = { conn: null, stream: null };
      ctx.onCancel(() => {
        try {
          hold.stream?.signal("TERM");
        } catch {
          // The server may not take signals; closing the connection is the stop either way.
        }
        hold.conn?.close();
      });
      return execute(c, plan.plan, plan.pin, ctx, {
        onConn: (conn) => {
          hold.conn = conn;
          if (ctx.cancelled) conn.close();
        },
        onStream: (s) => {
          hold.stream = s;
        },
      });
    },

    action: (name, c) => {
      if (name === "terminal") d.openTerminal(c.domain);
    },
  };
}
