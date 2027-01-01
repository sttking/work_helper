// The shell's own call kinds on commands of this PC (docs/spec/pc_use.md, PCU-I5–PCU-I7): run one, see how it is doing, stop it,
// and bring a file back. Which commands are asked about is decided here alone: the server asks for none.
import { open, stat } from "node:fs/promises";
import path from "node:path";
import type { VerdictReason } from "@contracts/remote";
import type { UseGrant } from "../../core/pcUse";
import {
  type AskRules, type AskWay, fetchArgs, type FetchArgs, lookArgs, outputs, runArgs, type RunArgs, SHELL_CAPS, SHELL_FETCH_TOOL, SHELL_LOOK_TOOL, SHELL_RUN_TOOL, SHELL_STOP_TOOL,
  type ShellName, stopArgs, wayNow, waysOf,
} from "../../core/pcShell";
import { aroundBlocks } from "../../core/aroundBlocks";
import { secretPath } from "../../core/pcAsks";
import { TOLD } from "../../core/pcPlaces";
import { hasHidden, visible } from "../../core/visible";
import { dateTime, say } from "../../core/i18n";
import type { ApprovalInput } from "../../shared/local";
import type { CommandKeep, Kept, LooseWhy } from "../pcUse/commandKeep";
import type { Job, ShellHost } from "../pcUse/shell";
import { type CallHandler, type PendingCall, type Prepared, Refused, type RelayResult, type RunContext } from "./callKinds";
import { type Sent, sendParts } from "./pcFileCalls";

export interface PcShellCallsDeps {
  shell: ShellName;
  /** This PC among the person's others, as a call that must come to it names it. */
  at: string;
  /** Whether the conversation still waits for the call. */
  waits(call: string): Promise<boolean>;
  where(): Promise<ShellHost>;
  /** What is asked about in a command, by the rules of its shell. */
  risks(h: ShellHost, script: string, dir: string): Promise<readonly VerdictReason[]>;
  /** What keeps commands out of the places the person blocked (PCU-I12). */
  keep: Pick<CommandKeep, "ready" | "holds" | "check">;
  /** Names and addresses this PC answers to. */
  pcNames(): readonly string[];
  /** The grant for the conversation, asked for when there is none. Throws when the person gives none. */
  grant(c: PendingCall, a: Pick<RunArgs, "why" | "said" | "about" | "policy" | "asks">): Promise<UseGrant>;
  /** The grant as it stands now; null once it is over. */
  holds(id: string): UseGrant | null;
  /** The person's word in the window: no more questions by this grant. */
  stopAsking(id: string): void;
  start(p: { id: string; conversation: string; grant: string; script: string; dir: string; through: string | null }): Promise<Job>;
  job(id: string, conversation: string): Job;
  /** One that goes on after its call was answered: listed for the person, who can stop it. */
  goesOn(job: Job, label: string): void;
  record(line: { act: "ran" | "read"; path: string }): void;
  retryMs?: number;
}

const TOOLS = [SHELL_RUN_TOOL, SHELL_LOOK_TOOL, SHELL_STOP_TOOL, SHELL_FETCH_TOOL];
const PART = 4 * 1024 * 1024;

type Plan = { grant: string; dir: string; run: RunArgs; loose: readonly string[] } | { grant: string; fetch: FetchArgs };

const done = (o: unknown): RelayResult => ({ ok: true, exitCode: 0, stdout: JSON.stringify(o) });

function told(j: Job): RelayResult {
  const { stdout, stderr, cut } = outputs(j.out.toString(), j.err.toString());
  return done({
    grant: j.grant, running: j.end === null, stopped: j.stopped, exitCode: j.end?.exitCode ?? null, error: j.end?.error ?? null,
    seconds: Math.round(((j.end?.at ?? Date.now()) - j.startedAt) / 1000), stdout, stderr, cut: cut || j.out.truncated || j.err.truncated, outputBytes: j.out.bytes + j.err.bytes,
  });
}

export function pcShellCalls(d: PcShellCallsDeps): CallHandler {
  const plans = new Map<string, Plan>();
  /** Stopped before they were started: the turn that wanted them is over. */
  const never = new Set<string>();

  const keep = (c: PendingCall, plan: Plan): void => {
    plans.set(c.id, plan);
    // The relay says nothing of a call that ran out before it was run.
    setTimeout(() => plans.delete(c.id), Math.max(0, Date.parse(c.expiresAt) - Date.now()) + 60_000).unref();
  };

  /** Asked whatever the grant says: Windows does not keep these out of what is blocked. */
  const notKept = (kept: Kept, script: string): VerdictReason[] =>
    kept.blocked.length === 0 ? [] : [...kept.loose.map((l) => ({ part: visible(l.path), why: LOOSE[l.why](), source: "base" as const })), ...aroundBlocks(script, d.pcNames(), kept.blocked)];

  const stopAsking = (rules: AskRules): Pick<ApprovalInput, "option"> => (waysOf(rules).includes("never") ? { option: say("shell.stopAsking") } : {});

  const asking = (c: PendingCall, grant: string, rules: AskRules, asks: readonly VerdictReason[], always: readonly VerdictReason[] = []): Pick<Prepared, "asks" | "asksNow"> => ({
    asks: [...always, ...asks],
    // A window before this one may have settled it.
    asksNow: async () => {
      if (!(await d.waits(c.id))) throw new Refused(say("use.over"));
      return way(d, grant, rules) === "never" ? always : [...always, ...asks];
    },
  });

  const planRun = async (c: PendingCall): Promise<Prepared> => {
    const a = runArgs(c.args);
    const h = await d.where();
    if (a.shell !== h.name) throw new Refused(say("shell.otherShell", { shell: h.name }));
    const dir = a.dir === null ? h.home : path.resolve(h.home, a.dir.replace(/^~(?=[\\/]|$)/, () => h.home));
    const grant = await d.grant(c, a);
    const kept = await d.keep.ready(a.asks.blocked);
    if (kept.blocked.length > 0 && (await d.keep.holds(dir))) throw new Refused(TOLD());
    const always = notKept(kept, a.script);
    let read: Promise<readonly VerdictReason[]> | null = null;
    const risks = (): Promise<readonly VerdictReason[]> => (read ??= d.risks(h, a.script, dir).then((r) => (secretPath(dir) ? [...r, SECRET()] : r)));
    const reasons = async (way: AskWay): Promise<readonly VerdictReason[]> => (way === "never" ? [] : way === "always" ? [ALWAYS(), ...(await risks())] : risks());
    const asks = await reasons(way(d, grant.id, a.asks));
    keep(c, { grant: grant.id, dir, run: a, loose: kept.loose.map((l) => l.path) });
    return {
      ...plan(c, say("shell.runLabel", { script: a.script.trim() }), grant.id, {
        heading: say("shell.wantsRun"),
        rows: [[say("shell.dir"), visible(dir)], [say("grant.why"), visible(a.why)]],
        body: { label: say("shell.command"), text: visible(a.script), hadHidden: hasHidden(a.script) },
        accept: say("shell.run"),
        // Of what is asked every time the option would say what is not so.
        ...(asks.length > 0 ? stopAsking(a.asks) : {}),
      }),
      ...asking(c, grant.id, a.asks, asks, always),
    };
  };

  const planFetch = async (c: PendingCall): Promise<Prepared> => {
    const a = fetchArgs(c.args);
    if ("job" in a.what) d.job(a.what.job, String(c.conversation.id));
    const grant = await d.grant(c, a);
    const secret = "path" in a.what && secretPath(a.what.path) && way(d, grant.id, a.asks) !== "never";
    keep(c, { grant: grant.id, fetch: a });
    return {
      ...plan(c, "path" in a.what ? say("shell.fetchLabel", { path: visible(a.what.path) }) : say("shell.fetchOutput"), grant.id, {
        rows: [[say("grant.why"), visible(a.why)]],
        ...stopAsking(a.asks),
      }),
      ...asking(c, grant.id, a.asks, secret ? [SECRET()] : []),
    };
  };

  const run = async (c: PendingCall, p: Extract<Plan, { run: RunArgs }>, ctx: RunContext): Promise<RelayResult> => {
    if (ctx.asked && ctx.option) d.stopAsking(p.grant);
    if (never.delete(c.id)) throw new Refused(say("shell.ended"));
    // Looked at again: something may have been put into a blocked place while the person was asked.
    const kept = await d.keep.ready(p.run.asks.blocked);
    if (kept.loose.some((l) => !p.loose.includes(l.path))) throw new Refused(say("shell.loosened"));
    if (never.delete(c.id)) throw new Refused(say("shell.ended"));
    // Its plan stands until it is started: a stop that comes in between finds it by that.
    const job = await d.start({ id: c.id, conversation: String(c.conversation.id), grant: p.grant, script: p.run.script, dir: p.dir, through: kept.through }).finally(() => plans.delete(c.id));
    if (never.delete(c.id) || d.holds(p.grant) === null) job.stop();
    d.record({ act: "ran", path: p.run.script.trim() });
    ctx.onCancel(() => job.stop());
    await waited(job, p.run.waitMs);
    if (job.end === null) d.goesOn(job, say("shell.runLabel", { script: p.run.script.trim() }));
    if (d.holds(p.grant) === null) throw new Refused(say("shell.ended"));
    return told(job);
  };

  const fetch = async (c: PendingCall, p: { grant: string; fetch: FetchArgs }, ctx: RunContext): Promise<RelayResult> => {
    if (ctx.asked && ctx.option) d.stopAsking(p.grant);
    const { what, policy, asks } = p.fetch;
    const from = "job" in what ? outputOf(d.job(what.job, String(c.conversation.id))) : await fileAt(what.path, (await d.where()).home, (at, file) => d.keep.check(at, file, asks.blocked));
    try {
      if (policy.maxBytes !== null && from.size > policy.maxBytes) throw new Refused(say("pc.sendTooBig"));
      const sha256 = await sendParts(c, from, ctx, d.retryMs ?? 1_000);
      if (d.holds(p.grant) === null) throw new Refused(say("shell.ended"));
      if ("path" in what) d.record({ act: "read", path: what.path });
      return done({ grant: p.grant, name: from.name, size: from.size, sha256 });
    } finally {
      await from.close();
    }
  };

  return {
    judge: () => ({ verdict: "auto", reasons: [], autoBecause: "internal" }),
    rememberable: () => null,
    caps: [SHELL_CAPS[d.shell], d.at],
    claims: (c) => TOOLS.includes(c.tool),

    prepare: async (c) => {
      if (c.tool === SHELL_RUN_TOOL) return planRun(c);
      if (c.tool === SHELL_FETCH_TOOL) return planFetch(c);
      return plan(c, c.tool === SHELL_STOP_TOOL ? say("shell.stopLabel") : say("shell.jobLabel"), null, {});
    },

    run: async (c, _p, ctx) => {
      const conversation = String(c.conversation.id);
      if (c.tool === SHELL_LOOK_TOOL) {
        const a = lookArgs(c.args);
        const job = d.job(a.job, conversation);
        await waited(job, a.waitMs);
        if (d.holds(job.grant) === null) throw new Refused(say("shell.ended"));
        return told(job);
      }
      if (c.tool === SHELL_STOP_TOOL) {
        const { job: id } = stopArgs(c.args);
        let job: Job;
        try {
          job = d.job(id, conversation);
        } catch (e) {
          if (!plans.has(id)) throw e;
          never.add(id);
          return done({ running: false, stopped: true });
        }
        job.stop();
        await waited(job, 5_000);
        return told(job);
      }
      const p = plans.get(c.id);
      // Withdrawn while the call waited in the line.
      if (!p || d.holds(p.grant) === null) throw new Refused(say("shell.ended"));
      return "run" in p ? run(c, p, ctx) : fetch(c, p, ctx).finally(() => plans.delete(c.id));
    },
  };
}

const LOOSE: Record<LooseWhy, () => string> = {
  network: () => say("shell.looseNetwork"),
  disk: () => say("shell.looseDisk"),
  denied: () => say("shell.looseDenied"),
  link: () => say("shell.looseUnknown"),
  wide: () => say("shell.looseWide"),
  unknown: () => say("shell.looseUnknown"),
};
const SECRET = (): VerdictReason => ({ part: "", why: say("shell.secrets"), source: "base" });
const ALWAYS = (): VerdictReason => ({ part: "", why: say("shell.always"), source: "base" });

/** How the grant is asked now. Throws once it is over. */
function way(d: PcShellCallsDeps, grant: string, rules: AskRules): AskWay {
  const g = d.holds(grant);
  if (g === null) throw new Refused(say("shell.ended"));
  return wayNow(g.ask ?? rules.ask, rules);
}

const waited = (job: Job, ms: number): Promise<unknown> => {
  let timer: NodeJS.Timeout;
  return Promise.race([job.done, new Promise((go) => (timer = setTimeout(go, ms)))]).finally(() => clearTimeout(timer));
};

type Source = Sent & { name: string; close(): Promise<void> };

function outputOf(j: Job): Source {
  const err = j.err.toString();
  const all = Buffer.from(j.out.toString() + (err === "" ? "" : `\n--- stderr ---\n${err}`));
  return { name: "output.txt", size: all.length, part: async (at) => all.subarray(at, at + PART), close: async () => undefined };
}

async function fileAt(said: string, home: string, may: (at: string, file: string) => Promise<void>): Promise<Source> {
  const at = path.resolve(home, said.replace(/^~(?=[\\/]|$)/, () => home));
  const none = (): Refused => new Refused(say("shell.noFile", { path: at }));
  // Looked at first: opening a pipe would wait for its other end.
  const s = await stat(at).catch(() => null);
  const f = s?.isFile() ? await open(at, "r").catch(() => null) : null;
  if (s === null || f === null) throw none();
  try {
    // Of what is opened already: the name could lead elsewhere by now.
    await may(at, String((await f.stat({ bigint: true })).ino));
  } catch (e) {
    await f.close();
    throw e;
  }
  return {
    name: path.basename(at),
    size: s.size,
    part: async (from) => {
      const b = Buffer.alloc(Math.min(PART, Math.max(0, s.size - from)));
      const { bytesRead } = await f.read(b, 0, b.length, from);
      return b.subarray(0, bytesRead);
    },
    close: () => f.close(),
  };
}

function plan(c: PendingCall, label: string, grant: string | null, more: Partial<ApprovalInput>): Prepared {
  return {
    approval: {
      heading: label,
      accept: say("use.allow"),
      reject: say("common.decline"),
      terminal: false,
      ...more,
      rows: [...(more.rows ?? []), [say("common.conversation"), visible(c.conversation?.title ?? "")], [say("common.expires"), dateTime(c.expiresAt)]],
    },
    label,
    detached: true,
    ranBy: () => (grant === null ? [] : [grant]),
  };
}
