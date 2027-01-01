// The shell's call kind for a conversation's remote server on an internal box (kind `fleet`, SHL-C15): `remote_exec`,
// `remote_pull` and `remote_push` on a box of the person's own reach rows, always run here as the person's own account with
// a one-off key and a short certificate (ADR d0aw9x), the approval window the shell's. The checks (the box is the person's,
// the slots are here) are `prepare`; the run is on the conversation's kept connection to the box (core/keptConnections.ts),
// so a Tier-1 box asks the step-up once per connection rather than once per command. A run leaves the line of approvals:
// the next approval does not wait for a command to finish. quring holds no key for these boxes and opens no session to them.
import type { ClientChannel } from "ssh2";
import { REMOTE_PUSH_MAX_BYTES, type VerdictReason } from "@contracts/remote";
import { judgePath, unaskedWrites, type WrittenFile } from "../../core/commandRules";
import { errorText } from "../../core/format";
import { boxOf, fleetHops, ownAccountNote } from "../../core/fleet";
import { describeRoute, type Hop, parseHostsAnswer } from "../../core/hosts";
import { KeptClosed, type KeptConnections, type KeptKey } from "../../core/keptConnections";
import { remoteJudge } from "../../core/remoteJudge";
import { describeRemote, isRemoteTool, planRemote, remoteApprovalInput, type RemotePlan } from "../../core/remoteTools";
import { STOPPED } from "../../core/running";
import { missingSlotsText, type SecretSlots } from "../../core/secrets";
import type { QuringApi } from "../api";
import type { Certificates, CertSession } from "../hosts/certificates";
import { connectChain, connectFailure } from "../hosts/hosts";
import type { ChangedKeys } from "../hosts/changedKeys";
import type { KnownHosts } from "../hosts/knownHosts";
import { type CallHandler, type PendingCall, type Prepared, Refused, type RelayResult, type RunContext, type RunOutcome } from "./callKinds";
import { runRemote } from "./remoteRun";
import type { KeptSsh } from "./ssh";
import { say } from "../../core/i18n";

export interface FleetCallsDeps {
  api: QuringApi;
  certs: Certificates;
  known: KnownHosts;
  changed: ChangedKeys;
  /** The conversations' kept connections, shared with the customer domains' `key` calls. */
  kept: KeptConnections<KeptSsh>;
  secrets: SecretSlots | null;
  /** The trusted git organisations the server reports, as last read (core/commandRules.ts). */
  trustedGitOrgs(): readonly string[];
}

/** A call that passed the app's own checks, ready to be decided. */
interface PreparedFleetCall {
  remote: RemotePlan;
  hops: Hop[];
  /** The conversation's kept connection to the box this call runs on. */
  kept: KeptKey;
  /** The bytes a push run unasked was judged by, which are the bytes it writes. */
  content?: Buffer;
  /** The files a command run unasked may write. */
  writes?: WrittenFile[];
}

const UNREAD_WHY = (): string => say("fleet.scriptUnread");

export function fleetCalls(d: FleetCallsDeps): CallHandler {
  // By the plan the relay hands back: a call that is not run in the end leaves nothing here.
  const prepared = new WeakMap<Prepared, PreparedFleetCall>();
  const contentOf = (c: PendingCall, max: number) => d.api.getBytes(`/relay/${encodeURIComponent(String(c.id))}/content`, max);

  const slotValues = (c: PendingCall, names: readonly string[]) => {
    const t = d.secrets?.take(String(c.conversation?.id ?? ""), names) ?? { missing: [...names] };
    if ("missing" in t) throw new Refused(missingSlotsText(t.missing));
    return t.values;
  };

  /**
   * The app's own checks at the moment of the call: the box is one of the person's own rows (read again now, the box's own
   * address never the call's), the plan, the slots. Throws {@link Refused} — told to the agent in its words.
   */
  async function prepare(c: PendingCall): Promise<Prepared> {
    let answer;
    try {
      answer = parseHostsAnswer(await d.api.getJson<unknown>("/native/hosts"));
    } catch (e) {
      throw new Refused(say("fleet.listUnread", { domain: c.domain, error: errorText(e) }));
    }
    const box = boxOf(answer, c.domain);
    if ("refused" in box) throw new Refused(box.refused);
    const remote = planRemote(c.tool, c.args);
    // A slot this app holds no value for is said now, never asked for inside the approval.
    if (remote.tool === "remote_exec" && remote.secrets.length > 0) slotValues(c, remote.secrets);
    const hops = fleetHops(box.row);
    const account = box.row.user!;
    const approval = remoteApprovalInput(remote, {
      server: c.domain,
      account: say("fleet.myAccount", { account }),
      conversation: c.conversation?.title ?? "",
      expiresAt: c.expiresAt,
      terminal: false,
      note: ownAccountNote(c.domain, account, say("fleet.above")),
    });
    const call: PreparedFleetCall = { remote, hops, kept: { conversation: String(c.conversation?.id ?? ""), kind: "fleet", host: c.domain } };
    let asks: VerdictReason[] = [];
    if (remote.tool === "remote_exec" && c.auto === true) {
      call.writes = unaskedWrites(remote.command, { kind: "fleet", alwaysAsk: [], remembered: false, cwd: remote.dir, trustedGitOrgs: d.trustedGitOrgs() });
    }
    // A push quring let run unasked: this app judges what it writes too. One quring asks comes with quring's reasons.
    if (remote.tool === "remote_push" && c.auto === true) {
      try {
        call.content = await contentOf(c, REMOTE_PUSH_MAX_BYTES);
        asks = judgePath("write", remote.path, { alwaysAsk: [], kind: "fleet", dir: remote.dir, content: call.content }).reasons;
      } catch (e) {
        console.warn(`[relay] call ${c.id} content:`, errorText(e));
        asks = [{ part: remote.path, why: UNREAD_WHY(), source: "base" }];
      }
    }
    const plan: Prepared = { approval, label: describeRemote(remote), detached: true, asks };
    prepared.set(plan, call);
    return plan;
  }

  /**
   * Runs a decided call on the conversation's kept connection — made now when there is none, its certificates asked as it
   * logs in (a Tier-1 box's after the step-up). A refusal after the decision (no certificate) is a failed result in words,
   * never a run another way.
   */
  async function execute(c: PendingCall, p: PreparedFleetCall, ctx: RunContext): Promise<RelayResult> {
    const sig = describeRoute(p.hops);
    let session: CertSession | null = null;
    if (!d.kept.has(p.kept, sig)) {
      try {
        session = await d.certs.session(c.domain);
      } catch (e) {
        return { ok: false, error: errorText(e) };
      }
    }
    const hold: { connected: boolean; stream: ClientChannel | null } = { connected: false, stream: null };
    ctx.onCancel(() => {
      try {
        hold.stream?.signal("TERM");
      } catch {
        // The box may not take signals; closing the connection below is the stop either way.
      }
      // The conversation's connection to the box goes with it: [지금 모두 중지] closes every kept connection anyway.
      d.kept.closeWhere((k) => k.conversation === p.kept.conversation && k.kind === "fleet" && k.host === p.kept.host);
    });
    try {
      const { conn } = await d.kept.get(p.kept, sig, async () => {
        const chain = await connectChain(c.domain, p.hops, session ?? (await d.certs.session(c.domain)), d.known, d.changed, { keepalive: true });
        const kept: KeptSsh = { client: chain.client, close: chain.close };
        chain.onClose(() => d.kept.dropped(p.kept, kept));
        return kept;
      });
      hold.connected = true;
      if (ctx.cancelled) throw new Refused(STOPPED());
      const out = await runRemote(conn.client, p.remote, {
        content: async (max) => p.content ?? (await contentOf(c, max)),
        secrets: (names) => ctx.slotValues(names),
        judgedByPath: true,
        ...(p.writes ? { writes: p.writes } : {}),
        onStream: (s) => {
          hold.stream = s;
        },
      });
      return ctx.cancelled ? { ok: false, error: STOPPED() } : out;
    } catch (e) {
      // Once connected, a failure is the call's own (an SFTP error, the server's content), not the certificate's rollout.
      const why = ctx.cancelled || e instanceof KeptClosed ? STOPPED() : e instanceof Refused ? e.message : hold.connected ? errorText(e) : connectFailure(e);
      return { ok: false, error: why };
    } finally {
      d.kept.used(p.kept);
    }
  }

  return {
    ...remoteJudge(d.trustedGitOrgs),
    // An internal box's asked call is listed only to an app that says it can ask one (RD-I18).
    caps: ["ask-fleet"],
    claims: (c) => c.kind === "fleet" && isRemoteTool(c.tool),
    prepare,
    run: async (c: PendingCall, plan: Prepared, ctx: RunContext): Promise<RunOutcome> => {
      const p = prepared.get(plan);
      if (!p) return { ok: false, error: say("relay.planLost") };
      return execute(c, p, ctx);
    },
  };
}
