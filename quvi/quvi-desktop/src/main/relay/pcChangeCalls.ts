// The shell's own call kinds that change files of this PC or open them in its programs (docs/spec/pc_files.md): a save, a new
// file, the undo of a save, a move, a delete, and an open. As for reads the server asks for none of them to be asked: this PC judges the place
// (PCF-A1) and asks here what is to be asked (PCF-I6, PCF-I9, PCF-I19).
import { createHash } from "node:crypto";
import { win32 } from "node:path";
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import { formatBytes } from "../../core/format";
import { looksSecret, runs, TurnChanges } from "../../core/pcAsks";
import {
  type AskArgs,
  CHANGES_CAP,
  CREATE_TOOL,
  MOVE_CAP,
  MOVE_TOOL,
  type MoveArgs,
  moveArgs,
  type CreateArgs,
  DELETE_CAP,
  DELETE_TOOL,
  deleteArgs,
  createArgs,
  OPEN_TOOL,
  type PolicyArgs,
  readArgs,
  SAVE_TOOL,
  saveArgs,
  UNDELETE_TOOL,
  undeleteArgs,
  UNDO_TOOL,
  undoArgs,
} from "../../core/pcFileArgs";
import type { Grant } from "../../core/pcGrants";
import { nameMarked } from "../../core/pcLook";
import { besideName, saveStep } from "../../core/pcSave";
import { visible } from "../../core/visible";
import type { KeptVersions } from "../pcFiles/keptVersions";
import type { Binned, PcBin } from "../pcFiles/pcBin";
import { WHY } from "../pcFiles/lookAsk";
import { ForReading, type Keep, type Made, type NewContent, PART, type PcFiles, PROTECTED } from "../pcFiles/pcFiles";
import type { RecordLine } from "../pcFiles/pcRecord";
import { type CallHandler, type PendingCall, type Prepared, Refused, RefusedByPerson, type RelayResult, type RunContext } from "./callKinds";
import { idsOf } from "./pcFileCalls";
import { dateTime, say } from "../../core/i18n";

const TRIES = 6;
const TURNS = 200;
const HEAR_MS = 5_000;
export const READING_ONLY = (): string => say("change.readOnlySetting");
export const RUNS = (): string => say("change.runnable");
const NO_MORE = (): string => say("change.noMore");
const STOPPED = (): string => say("change.stopped");

export interface PcChangeCallsDeps {
  files: Pick<PcFiles, "forChanges" | "save" | "create" | "move" | "delete" | "takeBack" | "ready" | "stop">;
  kept: Pick<KeptVersions, "keep" | "keepBeforeUndo" | "changed" | "content" | "prune">;
  bin: Pick<PcBin, "add" | "of" | "drop">;
  able: boolean;
  /** What this conversation may use now. */
  grants(c: PendingCall, policy: PolicyArgs): readonly Grant[];
  /** Asks the person to let the files of a place granted for reading be changed. Throws when they do not. */
  ask(c: PendingCall, a: AskArgs, reading: Grant): Promise<unknown>;
  /** The path behind what a find told by a reference. */
  path(conversation: string, sent: string): string;
  fetch(path: string): Promise<Response>;
  /** Opens the file in the program this PC has for it; what went wrong, or "". */
  openFile(path: string): Promise<string>;
  /** Tells the person that a save waits until their program closes the file (PCF-I11). */
  waits(name: string): void;
  /** Ends here the grants that are over on the server: a place withdrawn in a conversation is not changed. */
  hear(): Promise<void>;
  record(line: Omit<RecordLine, "at">): void;
  /** Milliseconds between two tries of a save that waits. */
  retryMs?(waited: number): number;
}

/** The files a turn does one thing to, each act counted apart (PCF-I9). */
interface Counted {
  /** Those within what runs unasked: changed again, they are not asked about. */
  within: Set<string>;
  /** Whether it may be more files than run unasked. Null: not put to the person yet; a no until they say yes. */
  more: "yes" | "no" | null;
}

interface Turn {
  changes: TurnChanges;
  /** Files this turn made: they did not stand before it. */
  made: Set<string>;
  save: Counted;
  move: Counted;
  delete: Counted;
  /** Places the person did not open for changes: the turn asks no more for them. */
  no: Set<string>;
}

interface Plan {
  path: string;
  content: Buffer;
  sha256: string;
  policy: PolicyArgs;
  turn: Turn;
  at: { conversation: string; turn: string };
  /** The fingerprint of what is replaced; null: nothing may stand there. */
  readAs: string | null;
  samePart: boolean;
  undo: boolean;
  /** It is past the files that run unasked. */
  many: boolean;
}

interface MovePlan extends Pick<MoveArgs, "undo" | "policy"> {
  path: string;
  to: string;
  turn: Turn;
  many: boolean;
}

interface BinPlan {
  /** The file to delete, or where the deleted one goes back to. */
  path: string;
  back: Binned | null;
  policy: PolicyArgs;
  turn: Turn;
  conversation: string;
  many: boolean;
}

const TOOLS = [SAVE_TOOL, CREATE_TOOL, UNDO_TOOL, MOVE_TOOL, DELETE_TOOL, UNDELETE_TOOL, OPEN_TOOL];
const done = (o: unknown): RelayResult => ({ ok: true, exitCode: 0, stdout: JSON.stringify(o) });
const key = (path: string): string => path.toUpperCase();
const sha = (b: Uint8Array): string => createHash("sha256").update(b).digest("hex");

export function pcChangeCalls(d: PcChangeCallsDeps): CallHandler {
  const plans = new Map<string, Plan>();
  const moves = new Map<string, MovePlan>();
  const bins = new Map<string, BinPlan>();
  const opens = new Map<string, string>();
  const running = new Set<string>();
  const turns = new Map<string, Turn>();
  const retryMs = d.retryMs ?? ((waited: number): number => (waited < 60_000 ? 3_000 : 10_000));

  const turnOf = (c: PendingCall, turn: string, askAbove: number): Turn => {
    const k = JSON.stringify([String(c.conversation.id), turn]);
    let t = turns.get(k);
    if (!t) {
      turns.set(k, (t = { changes: new TurnChanges(askAbove), made: new Set(), save: { within: new Set(), more: null }, move: { within: new Set(), more: null }, delete: { within: new Set(), more: null }, no: new Set() }));
      if (turns.size > TURNS) turns.delete(turns.keys().next().value!);
    }
    return t;
  };
  const forgetLater = (c: PendingCall): void => {
    setTimeout(() => {
      if (running.has(c.id)) return;
      plans.delete(c.id);
      moves.delete(c.id);
      bins.delete(c.id);
      opens.delete(c.id);
    }, Math.max(0, Date.parse(c.expiresAt) - Date.now())).unref();
  };

  /** The judged place, once the person has let its files be changed. */
  const place = async (c: PendingCall, path: string, a: Pick<CreateArgs, "why" | "about" | "policy">, turn: Turn): Promise<{ path: string; folder: boolean; grant: Grant }> => {
    const judge = () => d.files.forChanges(path, d.grants(c, a.policy), a.policy);
    try {
      return await judge();
    } catch (e) {
      if (!(e instanceof ForReading) || e.grant === null) throw e;
      const at = key(e.grant.place.path);
      if (turn.no.has(at)) throw e;
      try {
        await d.ask(c, { look: win32.basename(path), why: a.why, said: null, want: e.grant.kind, changes: true, about: a.about, policy: a.policy }, e.grant);
      } catch (no) {
        if (no instanceof RefusedByPerson) turn.no.add(at);
        throw no;
      }
      return judge();
    }
  };

  /** The content that waits on the server, whole and as it was told. */
  const content = async (c: PendingCall, a: CreateArgs): Promise<Buffer> => {
    if (a.policy.maxBytes !== null && a.size > a.policy.maxBytes) throw new Refused(say("change.tooBig"));
    const parts: Buffer[] = [];
    let failed = 0;
    for (let at = 0; at < a.size; ) {
      const part = await partOf(d, c, at);
      if (part === null || part.length === 0) {
        if (++failed >= TRIES) throw new Refused(say("change.cut"));
        await sleep(retryMs(0) * failed);
        continue;
      }
      failed = 0;
      parts.push(part);
      at += part.length;
    }
    const all = Buffer.concat(parts);
    if (all.length !== a.size || sha(all) !== a.sha256) throw new Refused(say("change.damaged"));
    return all;
  };

  const markedByName = (name: string, policy: PolicyArgs): VerdictReason[] => {
    if (looksSecret(name, null)) return [{ part: name, why: WHY["secret-name"](1), source: "base", untold: true }];
    return nameMarked(name, policy.look.words) ? [{ part: name, why: WHY.name(1), source: "base", untold: true }] : [];
  };

  /** Counts a file that stood before the turn; whether it is past those that run unasked. */
  const past = (turn: Turn, act: "save" | "move" | "delete", path: string): boolean => {
    const at = key(path);
    if (turn.made.has(at) || turn[act].within.has(at)) return false;
    const many = turn.changes.asks(act, [path]);
    // Counted before it is done: several calls of a turn are planned at once.
    turn.changes.did(act, [path]);
    if (!many) turn[act].within.add(at);
    return many;
  };

  /** What is asked with the whole of a turn's calls in view: past the limit once, whichever the answer. */
  const asking = (asks: VerdictReason[], many: boolean, turn: Turn, act: "save" | "move" | "delete", name: string, policy: PolicyArgs): { asks: VerdictReason[]; now(): VerdictReason[] } => {
    const does = { save: say("change.saves"), move: say("change.moves"), delete: say("change.deletes") }[act];
    const more: VerdictReason = { part: name, why: say("change.askAbove", { does, n: policy.change.askAbove }), source: "base" };
    return {
      asks: many && turn[act].more !== "yes" ? [...asks, more] : asks,
      now: () => {
        if (!many || turn[act].more === "yes") return asks;
        // The one before it in the line was asked this, and it is over.
        if (turn[act].more === "no") throw new Refused(NO_MORE());
        turn[act].more = "no";
        return [...asks, more];
      },
    };
  };

  const planMove = async (c: PendingCall): Promise<Prepared> => {
    const a = moveArgs(c.args);
    if (a.policy.change.readingOnly) throw new Refused(READING_ONLY());
    const conversation = String(c.conversation.id);
    const turn = turnOf(c, a.turn, a.policy.change.askAbove);
    const from = await place(c, win32.normalize(d.path(conversation, a.path)), a, turn);
    const asked = win32.normalize(d.path(conversation, a.to));
    const into = await place(c, win32.dirname(asked), a, turn);
    const [was, name] = [win32.basename(from.path), win32.basename(asked)];
    const asks = markedByName(was, a.policy);
    if (asks.length === 0) asks.push(...markedByName(name, a.policy));
    if (await holdsKey(c, from.path, a.policy)) asks.push({ part: was, why: WHY.key(1), source: "base", untold: true });
    if (runs(name, null) && !runs(was, null)) asks.push({ part: name, why: say("change.becomesRunnable"), source: "base" });
    const to = win32.join(into.path, name);
    const many = past(turn, "move", from.path);
    moves.set(c.id, { path: from.path, to, undo: a.undo, policy: a.policy, turn, many });
    const q = asking(asks, many, turn, "move", was, a.policy);
    return prepared(c, `${a.undo ? say("change.putBack") : say("change.move")}: ${visible(was)}`, [[say("common.file"), from.path], [say("change.moveTo"), to]], [from.grant, into.grant], q.asks, q.now);
  };

  const planBin = async (c: PendingCall): Promise<Prepared> => {
    const back = c.tool === UNDELETE_TOOL ? undeleteArgs(c.args) : null;
    const a = back ?? deleteArgs(c.args);
    if (a.policy.change.readingOnly) throw new Refused(READING_ONLY());
    const conversation = String(c.conversation.id);
    const turn = turnOf(c, a.turn, a.policy.change.askAbove);
    if (back) {
      const was = d.bin.of(back.deleted, conversation);
      if (!was) throw new Refused(say("change.notTrashedHere"));
      const { grant } = await place(c, win32.dirname(was.place), a, turn);
      bins.set(c.id, { path: was.place, back: was, policy: a.policy, turn, conversation, many: false });
      return prepared(c, say("change.untrash", { name: visible(win32.basename(was.place)) }), [[say("common.file"), was.place]], [grant], []);
    }
    const { path, grant } = await place(c, win32.normalize(d.path(conversation, (a as ReturnType<typeof deleteArgs>).path)), a, turn);
    const name = win32.basename(path);
    const asks = markedByName(name, a.policy);
    if (await holdsKey(c, path, a.policy)) asks.push({ part: name, why: WHY.key(1), source: "base", untold: true });
    const many = past(turn, "delete", path);
    bins.set(c.id, { path, back: null, policy: a.policy, turn, conversation, many });
    const q = asking(asks, many, turn, "delete", name, a.policy);
    return prepared(c, say("change.delete", { name: visible(name) }), [[say("common.file"), path]], [grant], q.asks, q.now);
  };

  const bin = async (c: PendingCall, p: BinPlan, ctx: RunContext): Promise<unknown> => {
    if (p.back === null) {
      const r = await d.files.delete(p.path, d.grants(c, p.policy), p.policy);
      if (r.did !== "binned") return { did: r.did };
      d.record({ act: "delete", path: r.path });
      return { did: "deleted", path: r.path, deleted: d.bin.add({ conversation: p.conversation, place: r.path, at: r.at, file: r.file }), grant: r.grant.id };
    }
    const taken = new Set<string>();
    for (let to = p.path; taken.size < 100; to = besideName(p.path, say("change.revertedSuffix"), (n) => taken.has(key(n)))) {
      if (ctx.cancelled) throw new Refused(STOPPED());
      const r = await d.files.takeBack(p.back, to, d.grants(c, p.policy), p.policy);
      if (r.did === "back") {
        d.bin.drop(p.back.id);
        d.record({ act: "restore", path: r.path });
        return { did: "restored", path: r.path, grant: r.grant.id, ...(taken.size > 0 ? { why: "stands" } : {}) };
      }
      if (r.did !== "stands") return { did: r.did };
      taken.add(key(to));
    }
    return { did: "stands" };
  };

  /** Looked for on this PC alone: nothing of the file is sent. */
  const holdsKey = async (c: PendingCall, path: string, policy: PolicyArgs): Promise<boolean> => {
    try {
      const r = await d.files.ready(path, d.grants(c, policy), { ...policy, maxBytes: null });
      r.close();
      return r.looksSecret;
    } catch (e) {
      // Only its own program can look into it, and neither a move nor a delete takes anything out of it.
      if (e instanceof Refused && e.message === PROTECTED()) return false;
      throw e;
    }
  };

  const move = async (c: PendingCall, p: MovePlan, ctx: RunContext): Promise<unknown> => {
    const taken = new Set<string>();
    for (let to = p.to; taken.size < 100; to = besideName(p.to, say("change.revertedSuffix"), (n) => taken.has(key(n)))) {
      if (ctx.cancelled) throw new Refused(STOPPED());
      const m = await d.files.move(p.path, to, d.grants(c, p.policy), p.policy);
      if (m.did === "moved") {
        // Under its new place it is what it was to the turn: one it made, or one it counted.
        for (const of of [p.turn.made, p.turn.save.within, p.turn.move.within]) if (of.delete(key(m.from))) of.add(key(m.path));
        d.record({ act: "move", path: m.path, from: m.from, ...(p.undo ? { note: say("change.reverted") } : {}) });
        return { did: "moved", path: m.path, from: m.from, grant: m.grant.id, ...(taken.size > 0 ? { why: "stands" } : {}) };
      }
      if (m.did !== "stands" || !p.undo) return { did: m.did };
      taken.add(key(to));
    }
    return { did: "stands" };
  };

  const planOpen = async (c: PendingCall): Promise<Prepared> => {
    const a = readArgs(c.args);
    const r = await d.files.ready(d.path(String(c.conversation.id), a.path), d.grants(c, a.policy), a.policy);
    try {
      const parts: Buffer[] = [];
      for (let at = 0; at < r.size && !runs(r.name, null); at += parts.at(-1)!.length) {
        parts.push(await r.part(at));
        if (parts.at(-1)!.length === 0) break;
      }
      if (runs(r.name, Buffer.concat(parts))) throw new Refused(RUNS());
    } finally {
      r.close();
    }
    opens.set(c.id, r.path);
    return prepared(c, say("change.openOnPc"), [[say("common.file"), r.path]], [r.grant], []);
  };

  const planChange = async (c: PendingCall): Promise<Prepared> => {
    const conversation = String(c.conversation.id);
    let p: Omit<Plan, "many">;
    let grant: Grant;
    if (c.tool === UNDO_TOOL) {
      const a = undoArgs(c.args);
      if (a.policy.change.readingOnly) throw new Refused(READING_ONLY());
      const v = await d.kept.content(a.version).catch((e: unknown) => {
        throw new Refused((e as Error).message, { cause: e });
      });
      if (v.version.conversation !== conversation) throw new Refused(say("kept.none"));
      const turn = turnOf(c, a.turn, a.policy.change.askAbove);
      const at = v.version.place;
      let stands = true;
      try {
        ({ grant } = await place(c, at, a, turn));
      } catch (e) {
        if (!(e instanceof Refused) || e instanceof RefusedByPerson || e instanceof ForReading) throw e;
        // Gone since, it is made again; closed or not granted, its folder's judgement or the making refuses it.
        ({ grant } = await place(c, win32.dirname(at), a, turn));
        stands = false;
      }
      p = { path: at, content: v.content, sha256: v.version.sha256, policy: a.policy, turn, at: { conversation, turn: a.turn }, readAs: stands ? a.readAs : null, samePart: false, undo: true };
    } else {
      const save = c.tool === SAVE_TOOL ? saveArgs(c.args) : null;
      const a = save ?? createArgs(c.args);
      if (a.policy.change.readingOnly) throw new Refused(READING_ONLY());
      const turn = turnOf(c, a.turn, a.policy.change.askAbove);
      const sent = win32.normalize(d.path(conversation, a.path));
      const at = await place(c, save ? sent : win32.dirname(sent), a, turn);
      grant = at.grant;
      const path = save ? at.path : win32.join(at.path, win32.basename(sent));
      const body = await content(c, a);
      p = { path, content: body, sha256: a.sha256, policy: a.policy, turn, at: { conversation, turn: a.turn }, readAs: save?.readAs ?? null, samePart: save?.samePart ?? false, undo: false };
    }
    const { turn } = p;
    const name = win32.basename(p.path);
    const asks = markedByName(name, p.policy);
    // Text in two-byte letters holds a zero beside each; without them the forms read the same.
    if (looksSecret("", p.content.toString("latin1").replaceAll("\0", ""))) asks.push({ part: name, why: WHY.key(1), source: "base", untold: true });
    if (runs(name, p.content)) asks.push({ part: name, why: say("change.runsOnOpen"), source: "base" });
    const many = p.readAs !== null && past(turn, "save", p.path);
    plans.set(c.id, { ...p, many });
    const label = `${p.undo ? say("change.revert") : p.readAs === null ? say("hold.create") : say("change.save")}: ${visible(name)}`;
    const q = asking(asks, many, turn, "save", name, p.policy);
    return prepared(c, label, [[say("common.file"), p.path], [say("common.size"), formatBytes(p.content.length)]], [grant], q.asks, q.now);
  };

  /** Makes the content under a free name beside the file, or says that it stands nowhere. */
  const beside = async (c: PendingCall, p: Plan, from: NewContent, why: string, ctx: RunContext): Promise<unknown> => {
    const taken = new Set<string>();
    while (taken.size < 100) {
      if (ctx.cancelled) throw new Refused(STOPPED());
      const path = besideName(p.path, p.undo ? say("change.revertedSuffix") : say("change.editedSuffix"), (n) => taken.has(key(n)));
      let made: Made;
      try {
        made = await d.files.create(path, from, d.grants(c, p.policy), p.policy);
      } catch (e) {
        // Only the one file is open, and not its folder.
        if (e instanceof Refused) return { did: "not-saved", why };
        throw e;
      }
      if (made.did === "made") return { ...created(p, made), did: "beside", why };
      taken.add(key(path));
    }
    return { did: "not-saved", why };
  };

  const created = (p: Plan, m: Extract<Made, { did: "made" }>): Record<string, unknown> => {
    p.turn.made.add(key(m.path));
    d.kept.changed({ ...p.at, place: m.path }, m.sha256);
    d.record({ act: "create", path: m.path, sha256: m.sha256 });
    return { did: "created", path: m.path, size: m.size, sha256: m.sha256, grant: m.grant.id };
  };

  const land = async (c: PendingCall, p: Plan, ctx: RunContext): Promise<unknown> => {
    const from: NewContent = { size: p.content.length, sha256: p.sha256, part: async (at) => p.content.subarray(at, at + PART) };
    if (p.readAs === null) {
      const m = await d.files.create(p.path, from, d.grants(c, p.policy), p.policy);
      if (m.did === "made") return created(p, m);
      // An undo that finds another file there, or a file only now (PCF-I10).
      return p.undo ? beside(c, p, from, "stands", ctx) : { did: "stands" };
    }
    if (p.samePart) return beside(c, p, from, "same-part", ctx);
    const keep = once(p.undo ? (at, b) => d.kept.keepBeforeUndo({ ...p.at, place: at }, b).then((v) => v.id) : (at, b) => d.kept.keep({ ...p.at, place: at }, b).then((v) => v.id));
    const began = Date.now();
    let told = false;
    for (;;) {
      if (ctx.cancelled) throw new Refused(STOPPED());
      const r = await d.files.save(p.path, p.readAs, from, d.grants(c, p.policy), p.policy, keep);
      if (r.did === "saved") {
        d.kept.changed({ ...p.at, place: r.path }, r.sha256);
        d.record({ act: "save", path: r.path, sha256: r.sha256, was: r.was, ...(p.undo ? { note: say("change.reverted") } : {}) });
        const { keepCount, keepDays } = p.policy.change;
        if (keepCount !== null || keepDays !== null) {
          // The save stands whether or not older versions could be removed.
          await d.kept.prune({ ...(keepCount !== null ? { count: keepCount } : {}), ...(keepDays !== null ? { days: keepDays } : {}) }).catch(() => console.warn("[pc-files] older versions could not be removed"));
        }
        return { did: "saved", path: r.path, size: r.size, sha256: r.sha256, was: r.was, version: r.kept, grant: r.grant.id };
      }
      if (r.did === "cannot") return beside(c, p, from, r.why, ctx);
      const waited = Date.now() - began;
      // `changed` tells that it is not what was read, whatever stands there.
      const step = saveStep({ heldByProgram: r.did === "held", waitedMs: waited, readAs: p.readAs, standsAs: r.did === "held" ? p.readAs : "" });
      if (step.do === "read-again" && !p.undo) return { did: "changed" };
      if (step.do !== "wait") return beside(c, p, from, r.did, ctx);
      if (!told) d.waits(win32.basename(p.path));
      told = true;
      await sleep(retryMs(waited));
      if (!(await wanted(d, c, p.content.length))) throw new Refused(STOPPED());
    }
  };

  return {
    judge: (): CommandJudgement => ({ verdict: "auto", reasons: [], autoBecause: "internal" }),
    rememberable: () => null,
    caps: d.able ? [CHANGES_CAP, MOVE_CAP, DELETE_CAP] : [],
    claims: (c) => TOOLS.includes(c.tool),
    prepare: async (c) => {
      if (!d.able) throw new Refused(say("pc.noFiles"));
      forgetLater(c);
      // A server that does not answer keeps nobody waiting.
      await Promise.race([d.hear().catch(() => undefined), sleep(HEAR_MS)]);
      return c.tool === OPEN_TOOL ? planOpen(c) : c.tool === MOVE_TOOL ? planMove(c) : c.tool === DELETE_TOOL || c.tool === UNDELETE_TOOL ? planBin(c) : planChange(c);
    },
    run: async (c, _p, ctx) => {
      running.add(c.id);
      try {
        ctx.onCancel(() => d.files.stop());
        if (c.tool === OPEN_TOOL) {
          const path = opens.get(c.id);
          if (path === undefined) throw new Refused(say("change.again"));
          if ((await d.openFile(path)) !== "") throw new Refused(say("change.notOpened"));
          d.record({ act: "open", path });
          return done({ did: "opened" });
        }
        if (c.tool === MOVE_TOOL) {
          const m = moves.get(c.id);
          if (!m) throw new Refused(say("change.again"));
          if (m.many && ctx.asked) m.turn.move.more = "yes";
          return done(await move(c, m, ctx));
        }
        if (c.tool === DELETE_TOOL || c.tool === UNDELETE_TOOL) {
          const b = bins.get(c.id);
          if (!b) throw new Refused(say("change.again"));
          if (b.many && ctx.asked) b.turn.delete.more = "yes";
          return done(await bin(c, b, ctx));
        }
        const p = plans.get(c.id);
        if (!p) throw new Refused(say("change.again"));
        if (p.many && ctx.asked) p.turn.save.more = "yes";
        return done(await land(c, p, ctx));
      } finally {
        running.delete(c.id);
        plans.delete(c.id);
        moves.delete(c.id);
        bins.delete(c.id);
        opens.delete(c.id);
      }
    },
  };
}

const sleep = (ms: number): Promise<void> => new Promise((go) => setTimeout(go, ms));

/** A save that waits tries again and again: the same content is kept once. */
function once(keep: Keep): Keep {
  const had = new Map<string, Promise<string>>();
  return (place, content) => {
    const is = sha(content);
    const was = had.get(is) ?? keep(place, content);
    had.set(is, was);
    was.catch(() => had.delete(is));
    return was;
  };
}

/** Whether the call still stands on the server: the turn that waits for a save may have been stopped meanwhile. */
async function wanted(d: PcChangeCallsDeps, c: PendingCall, size: number): Promise<boolean> {
  const res = await d.fetch(`/relay/${encodeURIComponent(c.id)}/part?offset=${size}`).catch(() => null);
  return res?.status !== 404;
}

/** Null when no answer came and it is worth another try. */
async function partOf(d: PcChangeCallsDeps, c: PendingCall, offset: number): Promise<Buffer | null> {
  let res: Response;
  try {
    res = await d.fetch(`/relay/${encodeURIComponent(c.id)}/part?offset=${offset}`);
    if (res.status === 200) return Buffer.from(await res.arrayBuffer());
  } catch {
    return null;
  }
  if (res.status >= 500 || res.status === 429) return null;
  throw new Refused(say("change.noContent", { status: res.status }));
}

const WORDS = {
  open: { get heading() { return say("change.askOpen"); }, get accept() { return say("common.open"); }, note: "" },
  move: { get heading() { return say("change.askMove"); }, get accept() { return say("change.acceptMove"); }, get note() { return say("change.moveNote"); } },
  delete: { get heading() { return say("change.askTrash"); }, get accept() { return say("change.acceptTrash"); }, get note() { return say("change.trashNote"); } },
  back: { get heading() { return say("change.askUntrash"); }, get accept() { return say("change.acceptUntrash"); }, note: "" },
  save: { get heading() { return say("change.askSave"); }, get accept() { return say("change.acceptSave"); }, get note() { return say("change.saveNote"); } },
};

function prepared(c: PendingCall, label: string, rows: [string, string][], by: readonly Grant[], asks: readonly VerdictReason[], asksNow?: () => readonly VerdictReason[]): Prepared {
  const w = c.tool === OPEN_TOOL ? WORDS.open : c.tool === MOVE_TOOL ? WORDS.move : c.tool === DELETE_TOOL ? WORDS.delete : c.tool === UNDELETE_TOOL ? WORDS.back : WORDS.save;
  return {
    approval: {
      heading: w.heading,
      rows: [
        ...rows.map(([k, v]): [string, string] => [k, visible(v)]),
        [say("common.conversation"), visible(c.conversation?.title ?? "")],
        [say("common.expires"), dateTime(c.expiresAt)],
      ],
      pcNames: [say("common.file"), say("change.moveTo")],
      accept: w.accept,
      reject: say("common.decline"),
      terminal: false,
      note: say("change.note", { note: w.note }),
    },
    label,
    detached: true,
    asks,
    ...(asksNow ? { asksNow } : {}),
    ranBy: () => idsOf(by),
  };
}
