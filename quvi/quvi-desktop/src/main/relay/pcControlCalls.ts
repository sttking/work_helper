// The shell's own call kinds on this PC's screen, mouse and keyboard (docs/spec/pc_use.md): a look, and steps. One at a time
// whatever conversation asks. The person allows them once in the window of main/pcUse/useAsk.ts; the bar of main/pcControl/bar.ts
// shows them, and the person's hand on the mouse or the keyboard, the bar's button and [지금 모두 중지] end them.
import type { CommandJudgement } from "@contracts/remote";
import { ACT_TOOL, answer, type Area, CONTROL_CAP, LOOK_TOOL, Looks, No, parseTold, request, type Told, type Wanted, wanted } from "../../core/pcControl";
import type { UseGrant } from "../../core/pcUse";
import { visible } from "../../core/visible";
import { type CallHandler, type PendingCall, Refused, type RelayResult, type RunContext } from "./callKinds";
import { say } from "../../core/i18n";

const TURNS = 200;

export interface PcControlDeps {
  /** Windows, with the helper in the app. */
  able: boolean;
  /** The grants for what the call needs, asked for when one is missing. Throws when the person gives none. */
  grants(c: PendingCall, w: Wanted): Promise<UseGrant[]>;
  holds(id: string): boolean;
  /** The PC is locked: nobody is there to be asked, and nothing is to be seen. */
  locked(): boolean;
  /** A window into which a secret is typed is up. */
  secretUp(): boolean;
  app: number;
  /** Whether the person blocked any place. Throws when that cannot be told. */
  anyBlocked(): boolean;
  /** For each path whether it leads into a place the person blocked. Throws when that cannot be told. */
  blocked(paths: readonly string[]): Promise<boolean[]>;
  /** Runs the helper; `stopped` is given the way to end it, `closed` answers which paths are in a closed place. The bytes of its answer. */
  run(line: string, stopped: (stop: () => void) => void, closed: (paths: readonly string[]) => Promise<boolean[]>): Promise<Buffer>;
  /** Shown while something is done, and for a moment after. Resolves once it stands. */
  show(w: Wanted, area: Area | null, conversation: string): Promise<void>;
  rest(): void;
}

export interface PcControl {
  handler: CallHandler;
  /** The person pressed stop: what runs ends, and nothing more is done for its turn. */
  stop(): void;
  /** A grant ended or the PC was locked: what runs ends when it may no longer. */
  check(): void;
  /** Another person may sign in next. */
  forget(): void;
}

/** What was allowed for a call when it was planned, or why nothing is done. */
type Plan = { w: Wanted; grants: readonly string[] } | { why: string };

export function pcControlCalls(d: PcControlDeps): PcControl {
  const looks = new Looks();
  const plans = new Map<string, Plan>();
  // Turns the person stopped, oldest first.
  const over = new Set<string>();
  let mine = 0;
  let doing: { turn: string; grants: readonly string[]; end: (() => void) | null } | null = null;
  let last: string | null = null;
  let line: Promise<unknown> = Promise.resolve();

  const stopTurn = (turn: string): void => {
    over.add(turn);
    if (over.size > TURNS) over.delete(over.values().next().value!);
  };

  /** Why nothing may be done for the call at this moment. Asked when its turn comes, once the bar stands, and before anything leaves. */
  const barred = (turn: string, grants: readonly string[]): string | null =>
    over.has(turn) ? "stopped" : !grants.every((id) => d.holds(id)) ? "ended" : d.locked() ? "locked" : d.secretUp() ? "secret" : null;

  /** Whether windows are judged by the places they show. With nothing blocked none is refused for not telling its place. */
  const judges = (w: Wanted): boolean => {
    if (!w.closed.places) return false;
    try {
      return d.anyBlocked();
    } catch {
      return true;
    }
  };

  const once = async (c: PendingCall, w: Wanted, grants: readonly string[]): Promise<{ told: Told; look: string | null; picture: Buffer | null }> => {
    const conversation = String(c.conversation?.id ?? "");
    const no = (why: string) => ({ told: { why }, look: null, picture: null });
    const first = barred(w.turn, grants);
    if (first !== null) return no(first);
    const area = w.look === null ? null : looks.area(conversation, w.look);
    last = w.turn;
    doing = { turn: w.turn, grants, end: null };
    try {
      await d.show(w, area, c.conversation?.title ?? "");
      const then = barred(w.turn, grants);
      if (then !== null) return no(then);
      const places = judges(w);
      const out = await d.run(JSON.stringify(request({ ...w, closed: { ...w.closed, places } }, area, d.app, mine)), (stop) => (doing!.end = stop), (paths) => d.blocked(paths));
      const read = parseTold(out);
      if (!read) throw new Error(say("hands.noAnswer"));
      const { told } = read;
      if (typeof told.mine === "number") mine = told.mine;
      // The person took over: nothing more of this turn until they say something.
      if (told.why === "person") stopTurn(w.turn);
      // What was drawn while it was stopped, or a secret was typed, does not leave.
      const now = barred(w.turn, grants);
      if (now !== null) return { told: { done: told.done ?? 0, why: now === "stopped" && (told.why === "person" || told.why === "asked") ? told.why : now }, look: null, picture: null };
      // The person blocked their first place meanwhile, and no window was judged.
      if (!places && judges(w)) return { told: { done: told.done ?? 0, why: told.why ?? "places_unread" }, look: null, picture: null };
      const seen = told.area && read.picture;
      return { told, look: seen ? looks.keep(conversation, told.area!) : null, picture: seen ? read.picture : null };
    } finally {
      doing = null;
      d.rest();
    }
  };

  const plan = async (c: PendingCall): Promise<Plan> => {
    try {
      const w = wanted(c.tool, c.args);
      // Said before the person is asked for what would not be done.
      if (w.look !== null) looks.area(String(c.conversation?.id ?? ""), w.look);
      const why = barred(w.turn, []);
      return why !== null ? { why } : { w, grants: (await d.grants(c, w)).map((g) => g.id) };
    } catch (e) {
      if (e instanceof No) return { why: e.message };
      throw e;
    }
  };

  const work = async (c: PendingCall, p: Plan | undefined, ctx: RunContext): Promise<RelayResult> => {
    const said = (why: string): RelayResult => ({ ok: true, exitCode: 0, stdout: JSON.stringify({ why }) });
    // Stopped while it stood in the line, that is what the agent hears, whatever else would have kept it from being done.
    if (!p) return said(ctx.cancelled ? "stopped" : "ended");
    if ("why" in p) return said(ctx.cancelled ? "stopped" : p.why);
    const { w, grants } = p;
    // Stopped while it stood in the line: this is called at once then.
    ctx.onCancel(() => {
      stopTurn(w.turn);
      doing?.end?.();
    });
    try {
      const { told, look, picture } = await once(c, w, grants);
      return { ok: true, exitCode: 0, stdout: answer(w, told, look, grants), ...(picture ? { contentBase64: picture.toString("base64") } : {}) };
    } catch (e) {
      if (e instanceof No) return said(e.message);
      throw e;
    }
  };

  const handler: CallHandler = {
    judge: (): CommandJudgement => ({ verdict: "auto", reasons: [], autoBecause: "internal" }),
    rememberable: () => null,
    caps: d.able ? [CONTROL_CAP] : [],
    // How many steps were done is told after [지금 모두 중지] too, as after the bar's button.
    tellsStop: true,
    claims: (c) => c.tool === LOOK_TOOL || c.tool === ACT_TOOL,

    prepare: async (c) => {
      if (!d.able) throw new Refused(say("hands.windowsOnly"));
      const p = await plan(c);
      plans.set(c.id, p);
      // The relay says nothing of a call that ran out before it was run.
      setTimeout(() => plans.delete(c.id), Math.max(0, Date.parse(c.expiresAt) - Date.now())).unref();
      const label = say(c.tool === LOOK_TOOL ? "hands.looks" : "hands.acts");
      return {
        // Drawn only when the server asks for it to be asked.
        approval: {
          heading: label,
          rows: [[say("common.conversation"), visible(c.conversation?.title ?? "")]],
          accept: say("use.allow"),
          reject: say("common.decline"),
          terminal: false,
        },
        label,
        detached: true,
        shown: true,
        ranBy: () => ("grants" in p ? p.grants : []),
      };
    },

    run: (c, _p, ctx): Promise<RelayResult> => {
      const p = plans.get(c.id);
      plans.delete(c.id);
      const inLine = line.then(() => work(c, p, ctx));
      line = inLine.catch(() => undefined);
      return inLine;
    },
  };
  return {
    handler,
    stop: () => {
      if (last !== null) stopTurn(last);
      doing?.end?.();
    },
    check: () => {
      if (doing && barred(doing.turn, doing.grants) !== null) doing.end?.();
    },
    forget: () => {
      looks.clear();
      plans.clear();
      doing?.end?.();
    },
  };
}
