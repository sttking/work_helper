// The shell's own call kinds on the files of this PC (docs/spec/pc_files.md): a place asked for, a find, a check of several
// files, a read, and a grant withdrawn. The server asks for none of them to be asked: this PC judges every place (PCF-A1)
// and asks here what is to be asked (PCF-I6, PCF-I18).
import { createHash, randomUUID } from "node:crypto";
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import { formatBytes } from "../../core/format";
import {
  type About,
  type AskArgs,
  ASK_TOOL,
  askArgs,
  CHECK_TOOL,
  checkArgs,
  FIND_TOOL,
  findArgs,
  GRANTS_CAP,
  type PolicyArgs,
  READ_TOOL,
  readArgs,
  WITHDRAW_TOOL,
  withdrawArgs,
} from "../../core/pcFileArgs";
import type { Found, FoundFile } from "../../core/pcFind";
import type { Grant } from "../../core/pcGrants";
import { visible } from "../../core/visible";
import { CHANGED, type HeldBy, type PcFiles, PROTECTED, type Ready } from "../pcFiles/pcFiles";
import { type CallHandler, type PendingCall, type Prepared, Refused, RefusedByPerson, type RelayResult, type RunContext } from "./callKinds";
import { dateTime, say } from "../../core/i18n";

/** The most a find's answer may hold: past it the server clips the text, and what is left is no JSON. */
const ANSWER_BYTES = 16_000;
const TRIES = 6;
/** Not why: neither that something marked it nor what (PCF-I6). */
export const LEFT = (): string => say("pc.notRead");

/** What came of the look through a file: `left` by the person, `locked` with a password or by a protection program. */
export type Looked = "read" | "left" | "locked";

export interface PcFileCallsDeps {
  files: PcFiles;
  /** Whether this app can do it at all: Windows, with the helper in it. */
  able: boolean;
  /** Asks the person for a place; the places granted. Throws when none was. */
  ask(c: PendingCall, a: AskArgs): Promise<Grant[]>;
  /** What this conversation may use now. */
  grants(c: PendingCall, policy: PolicyArgs): readonly Grant[];
  /** How many were withdrawn. */
  withdraw(by: { id: string } | { path: string }): number;
  /** What is asked before a read because others see the conversation (PCF-I12). */
  viewers(c: PendingCall, about: About): readonly VerdictReason[];
  /** The person approved this read in the window. */
  approved?(c: PendingCall, about: About): void;
  /** Whether a name alone marks the file: a find tells it by number only (PCF-I6). */
  marked(name: string, policy: PolicyArgs): boolean;
  /** Looks through the files and asks the person, in one window, about those that look sensitive; what came of each, in order. */
  look(c: PendingCall, files: readonly Ready[], about: About, policy: PolicyArgs): Promise<Looked[]>;
  /** For this PC's own record. */
  found?(count: number): void;
  readOut?(r: Ready): void;
  left?(r: Ready): void;
  retryMs?: number;
}

/** Files a find told by a reference, until the person lets them be read; by conversation, on this PC only. */
export class Withheld {
  private readonly of = new Map<string, { byRef: Map<string, string>; byPath: Map<string, string>; named: Set<string> }>();

  private in(conversation: string) {
    let k = this.of.get(conversation);
    if (!k) this.of.set(conversation, (k = { byRef: new Map(), byPath: new Map(), named: new Set() }));
    return k;
  }

  /** Null when the person let it be read, so its name may be told. */
  ref(conversation: string, path: string): string | null {
    const k = this.in(conversation);
    if (k.named.has(path)) return null;
    const was = k.byPath.get(path);
    if (was) return was;
    const ref = `pcref:${randomUUID()}`;
    k.byPath.set(path, ref);
    k.byRef.set(ref, path);
    return ref;
  }

  path(conversation: string, sent: string): string {
    if (!sent.startsWith("pcref:")) return sent;
    const path = this.in(conversation).byRef.get(sent);
    // The app was started anew since the find, or the reference is another conversation's.
    if (path === undefined) throw new Refused(say("pc.findAgain"));
    return path;
  }

  letRead(conversation: string, path: string): void {
    this.in(conversation).named.add(path);
  }

  clear(): void {
    this.of.clear();
  }
}

const told = (g: Grant): Record<string, unknown> => ({ id: g.id, path: g.place.path, kind: g.kind, subfolders: g.subfolders, scope: g.scope, changes: g.changes });
/** Each once, for the audit. */
export const idsOf = (grants: readonly Grant[]): string[] => [...new Set(grants.map((g) => g.id))];
const TOOLS = [ASK_TOOL, FIND_TOOL, CHECK_TOOL, READ_TOOL, WITHDRAW_TOOL];
const done = (o: unknown): RelayResult => ({ ok: true, exitCode: 0, stdout: JSON.stringify(o) });

export function pcFileCalls(d: PcFileCallsDeps, withheld = new Withheld()): CallHandler {
  const opened = new Map<string, Ready>();
  const reading = new Set<string>();
  /** What the plan came to, for the run that follows it. */
  const outcomes = new Map<string, unknown>();
  const letGo = (id: string): void => {
    opened.get(id)?.close();
    opened.delete(id);
    outcomes.delete(id);
  };
  // The relay says nothing of a call that was refused or ran out: what is kept for it ends with the call itself.
  const forgetLater = (c: PendingCall): void => {
    setTimeout(() => !reading.has(c.id) && letGo(c.id), Math.max(0, Date.parse(c.expiresAt) - Date.now())).unref();
  };

  const planCheck = async (c: PendingCall): Promise<Prepared> => {
    const a = checkArgs(c.args);
    const conversation = String(c.conversation.id);
    const grants = d.grants(c, a.policy);
    const files: { sent: string; r: Ready }[] = [];
    const locked: string[] = [];
    try {
      for (const sent of a.paths) {
        try {
          files.push({ sent, r: await d.files.ready(withheld.path(conversation, sent), grants, a.policy) });
        } catch (e) {
          if (!(e instanceof Refused)) throw e;
          if (e.message === PROTECTED()) locked.push(sent);
        }
      }
      const looked = await d.look(c, files.map((f) => f.r), a.about, a.policy);
      const as = (is: Looked): typeof files => files.filter((_f, i) => looked[i] === is);
      for (const f of as("read")) withheld.letRead(conversation, f.r.path);
      for (const f of as("left")) d.left?.(f.r);
      const left = as("left").length;
      const readable = as("read").map((f) => f.sent);
      locked.push(...as("locked").map((f) => f.sent));
      // `locked` as it was sent, so a reference tells no name. `failed` counts them too: an older server reads only that.
      outcomes.set(c.id, { readable, left, failed: a.paths.length - readable.length - left, locked });
    } finally {
      for (const f of files) f.r.close();
    }
    return plan(c, say("pc.checking", { n: a.paths.length }), [[say("common.file"), say("pc.files", { n: a.paths.length })]], [], () => files.map((f) => f.r.grant));
  };

  const planRead = async (c: PendingCall): Promise<Prepared> => {
    const a = readArgs(c.args);
    const conversation = String(c.conversation.id);
    const r = await d.files.ready(withheld.path(conversation, a.path), d.grants(c, a.policy), a.policy);
    try {
      const [looked] = await d.look(c, [r], a.about, a.policy);
      if (looked === "locked") throw new Refused(say("pc.locked"));
      if (looked !== "read") {
        d.left?.(r);
        throw new RefusedByPerson(LEFT());
      }
    } catch (e) {
      r.close();
      throw e;
    }
    withheld.letRead(conversation, r.path);
    opened.set(c.id, r);
    return plan(c, say("pc.readLabel", { name: visible(r.name) }), [[say("common.file"), r.path], [say("common.size"), formatBytes(r.size)]], d.viewers(c, a.about), () => [r.grant]);
  };

  return {
    judge: (): CommandJudgement => ({ verdict: "auto", reasons: [], autoBecause: "read-only" }),
    rememberable: () => null,
    caps: d.able ? [GRANTS_CAP] : [],
    claims: (c) => TOOLS.includes(c.tool),

    prepare: async (c): Promise<Prepared> => {
      if (!d.able) throw new Refused(say("pc.noFiles"));
      forgetLater(c);
      switch (c.tool) {
        case ASK_TOOL:
          outcomes.set(c.id, { granted: (await d.ask(c, askArgs(c.args))).map(told) });
          return plan(c, say("grant.title"), [], []);
        case CHECK_TOOL:
          return planCheck(c);
        case READ_TOOL:
          return planRead(c);
        case WITHDRAW_TOOL:
          withdrawArgs(c.args);
          return plan(c, say("pc.revokeLabel"), [], []);
        default: {
          const a = findArgs(c.args);
          return plan(c, say("pc.findLabel"), [[say("pc.findName"), a.query.name ?? say("pc.all")]], [], () => d.grants(c, a.policy));
        }
      }
    },

    run: async (c, _p, ctx) => {
      try {
        if (c.tool === ASK_TOOL || c.tool === CHECK_TOOL) {
          const outcome = outcomes.get(c.id);
          if (outcome === undefined) throw new Refused(CHANGED());
          return done(outcome);
        }
        if (c.tool === WITHDRAW_TOOL) return done({ withdrawn: d.withdraw(withdrawArgs(c.args)) });
        if (c.tool === FIND_TOOL) {
          ctx.onCancel(() => d.files.stop());
          const a = findArgs(c.args);
          const grants = d.grants(c, a.policy);
          const found = await d.files.find({ ...a.query, in: a.in }, grants, a.policy, () => ctx.cancelled);
          d.found?.(found.files.length);
          const refOf = (f: FoundFile): string | null =>
            d.marked(f.path.slice(f.path.lastIndexOf("\\") + 1), a.policy) ? withheld.ref(String(c.conversation.id), f.path) : null;
          return answer(found, grants, refOf);
        }
        reading.add(c.id);
        if (ctx.asked) d.approved?.(c, readArgs(c.args).about);
        const r = opened.get(c.id);
        if (!r) throw new Refused(CHANGED());
        ctx.onCancel(() => d.files.stop());
        await send(c, r, ctx, d.retryMs ?? 1_000);
        d.readOut?.(r);
        return done({ name: r.name, path: r.path, size: r.size, sha256: r.sha256, modified: new Date(r.modified).toISOString(), held: r.held, grant: r.grant.id });
      } finally {
        reading.delete(c.id);
        letGo(c.id);
      }
    },
  };
}

function plan(c: PendingCall, label: string, rows: [string, string][], asks: readonly VerdictReason[], by?: () => readonly Grant[]): Prepared {
  return {
    approval: {
      heading: c.tool === READ_TOOL ? say("pc.askRead") : say("pc.askOther", { label }),
      rows: [
        ...rows.map(([k, v]): [string, string] => [k, visible(v)]),
        [say("common.conversation"), visible(c.conversation?.title ?? "")],
        [say("common.expires"), dateTime(c.expiresAt)],
      ],
      ...(c.tool === READ_TOOL ? { pcNames: [say("common.file")] } : {}),
      accept: c.tool === READ_TOOL ? say("pc.acceptRead") : say("pc.acceptOther"),
      reject: say("common.decline"),
      terminal: false,
      note: say("pc.note"),
    },
    label,
    detached: true,
    asks,
    ...(by ? { ranBy: () => idsOf(by()) } : {}),
  };
}

/** Whole files only, and the answer's own words for what was left out. One `ref` gives a reference for is told without its name. */
function answer(f: Found & { held: HeldBy }, grants: readonly Grant[], ref: (f: FoundFile) => string | null): RelayResult {
  const files: Record<string, unknown>[] = [];
  const withheld: Record<string, unknown>[] = [];
  for (const x of f.files) {
    const modified = new Date(x.modified).toISOString();
    const r = ref(x);
    if (r === null) files.push({ ...x, modified });
    else withheld.push({ ref: r, size: x.size, modified });
  }
  const places = grants.map(told);
  let more = f.more;
  const text = (): string =>
    JSON.stringify({ files, withheld, places, more, complete: !more && f.notLookedAt.length === 0, notLookedAt: f.notLookedAt, blockedSkipped: true, held: f.held });
  while (files.length + withheld.length > 0 && Buffer.byteLength(text()) > ANSWER_BYTES) {
    (files.length >= withheld.length ? files : withheld).pop();
    more = true;
  }
  return { ok: true, exitCode: 0, stdout: text() };
}

async function send(c: PendingCall, r: Ready, ctx: RunContext, retryMs: number): Promise<void> {
  if ((await sendParts(c, r, ctx, retryMs)) !== r.sha256) throw new Refused(CHANGED());
}

export interface Sent {
  size: number;
  /** What stands from there on, at most as much as the server takes at once. */
  part(at: number): Promise<Buffer>;
}

/** Sends the content in parts, and goes on from where the server says it has got to. The fingerprint of what was sent. */
export async function sendParts(c: PendingCall, r: Sent, ctx: RunContext, retryMs: number): Promise<string> {
  const hash = createHash("sha256");
  let hashed = 0;
  let failed = 0;
  for (let at = 0; at < r.size; ) {
    if (ctx.cancelled) throw new Refused(CHANGED());
    const part = await r.part(at);
    if (part.length === 0) throw new Refused(CHANGED());
    if (at <= hashed && at + part.length > hashed) {
      hash.update(part.subarray(hashed - at));
      hashed = at + part.length;
    }
    const next = await sendPart(c, at, part, ctx);
    if (next === null || next < 0 || next > hashed) {
      if (++failed >= TRIES) throw new Refused(say("pc.sendCut"));
      await new Promise((go) => setTimeout(go, retryMs * 2 ** (failed - 1)));
      continue;
    }
    if (next > at) failed = 0;
    else if (++failed >= TRIES) throw new Refused(say("pc.sendRefused"));
    at = next;
  }
  return hash.digest("hex");
}

/** Where to go on; null when no answer came and it is worth another try. */
async function sendPart(c: PendingCall, offset: number, part: Buffer, ctx: RunContext): Promise<number | null> {
  let res: Response;
  try {
    res = await ctx.api.fetch(`/relay/${encodeURIComponent(c.id)}/part?offset=${offset}`, {
      method: "POST",
      headers: { "Content-Type": "application/octet-stream" },
      body: new Uint8Array(part),
    });
  } catch {
    return null;
  }
  if (res.status === 413) throw new Refused(say("pc.sendTooBig"));
  if (res.status !== 200 && res.status !== 409) {
    if (res.status >= 500 || res.status === 429) return null;
    throw new Refused(say("pc.sendFailed", { status: res.status }));
  }
  const next = ((await res.json().catch(() => null)) as { next?: unknown } | null)?.next;
  return typeof next === "number" && Number.isInteger(next) ? next : null;
}
