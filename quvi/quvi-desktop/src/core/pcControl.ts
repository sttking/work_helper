// What an agent may do with this PC's screen, mouse and keyboard (docs/spec/pc_use.md): the server's request read and judged, the
// request to the helper (hold/src/bin/hands.rs) made of it, and the answer. What a deployment closes of clicks and windows is judged here.
import { randomBytes } from "node:crypto";
import { type About, aboutOf, maybe, type PolicyArgs, policyOf, text as word } from "./pcFileArgs";
import type { Thing } from "./pcUse";

export const LOOK_TOOL = "pc_look";
export const ACT_TOOL = "pc_act";
export const CONTROL_CAP = "pc-control";

const MOST_STEPS = 20;
const MOST_TEXT = 5_000;
/** The longest side of a picture: what a model sees without its provider making it smaller again. */
const MOST_PIXELS = 1_568;
const MOST_NOTCHES = 50;
/** The server clips an answer at 16 KB, and what is left is no JSON. */
const ANSWER_BYTES = 14_000;
const TITLE = 100;
const LOOKS = 100;

/** A picture's place on the screen, as the helper told it. */
export interface Area {
  window: string | null;
  frame: number[];
  rect: number[];
  size: [number, number];
}

export type Step =
  | { do: "move" | "click" | "double_click" | "right_click"; x: number; y: number }
  | { do: "drag"; x: number; y: number; to_x: number; to_y: number }
  | { do: "scroll"; x: number; y: number; down: number; right: number }
  | { do: "type"; text: string }
  | { do: "key"; keys: string }
  | { do: "wait"; ms: number };

export interface Closed {
  clicking: boolean;
  allow: string[];
  block: string[];
  hideApp: boolean;
  /** Windows that show a place the person blocked are neither used nor in a picture (PCU-I13). */
  places: boolean;
}

export interface Wanted {
  /** The turn that asks: once the person stopped it, nothing more is done for it. */
  turn: string;
  closed: Closed;
  /** What the person has to have allowed, the screen always: the steps need it, or the work will need it next. */
  things: Thing[];
  why: string;
  said: string | null;
  about: About;
  policy: PolicyArgs;
  /** The picture the points are in. */
  look: string | null;
  window: string | null;
  screen: number | null;
  part: [number, number, number, number] | null;
  steps: Step[];
}

/** Said to the server as a code; its words for the agent are the server's. */
export class No extends Error {}

type Raw = Record<string, unknown>;
const object = (v: unknown): Raw => (v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Raw) : {});
const text = (v: unknown, most: number): string | null => (typeof v === "string" && v !== "" && v.length <= most ? v : null);
const lines = (v: unknown): string[] => {
  if (v === undefined) return [];
  if (!Array.isArray(v) || !v.every((e) => typeof e === "string")) throw new No("bad_request");
  return v;
};

function number(v: unknown, least = 0, most = 100_000): number {
  if (typeof v !== "number" || !Number.isFinite(v) || v < least || v > most) throw new No("bad_request");
  return v;
}

function step(raw: unknown): Step {
  const s = object(raw);
  const at = () => ({ x: number(s.x), y: number(s.y) });
  switch (s.do) {
    case "move":
    case "click":
    case "double_click":
    case "right_click":
      return { do: s.do, ...at() };
    case "drag":
      return { do: s.do, ...at(), to_x: number(s.to_x), to_y: number(s.to_y) };
    case "scroll": {
      const [down, right] = [s.down ?? 0, s.right ?? 0].map((n) => Math.trunc(number(n, -MOST_NOTCHES, MOST_NOTCHES))) as [number, number];
      if (down === 0 && right === 0) throw new No("bad_request");
      return { do: s.do, ...at(), down, right };
    }
    case "type": {
      const typed = text(s.text, MOST_TEXT);
      if (typed === null) throw new No("bad_request");
      return { do: s.do, text: typed };
    }
    case "key": {
      const keys = text(s.keys, 60);
      if (keys === null) throw new No("bad_request");
      return { do: s.do, keys };
    }
    case "wait":
      return { do: s.do, ms: Math.trunc(number(s.ms, 0, 5_000)) };
    default:
      throw new No("bad_request");
  }
}

/** What of the PC the steps use besides the screen. */
const used = (steps: readonly Step[]): Thing[] => steps.flatMap((s): Thing[] => (s.do === "type" || s.do === "key" ? ["keyboard"] : s.do === "wait" ? [] : ["mouse"]));

/** Throws {@link No} for a request that does not say what it must, or asks for what the deployment has closed. */
export function wanted(tool: string, args: unknown): Wanted {
  const a = object(args);
  const w = object(a.windows);
  // A missing word closes: only a server that says it opens something does.
  const closed: Closed = { clicking: w.clicking === true, allow: lines(w.allow), block: lines(w.block), hideApp: w.hideApp !== false, places: w.places !== false };
  const turn = text(a.turn, 200);
  const steps = tool === ACT_TOOL ? (Array.isArray(a.steps) ? a.steps.map(step) : []) : [];
  if (turn === null || steps.length > MOST_STEPS || (tool === ACT_TOOL && steps.length === 0)) throw new No("bad_request");
  if (!closed.clicking && steps.some((s) => s.do === "click" || s.do === "double_click" || s.do === "right_click" || s.do === "drag")) throw new No("no_clicking");
  const look = text(a.look, 60);
  if (look === null && steps.some((s) => "x" in s)) throw new No("no_picture");
  const part = a.part === undefined ? null : object(a.part);
  if (part && look === null) throw new No("no_picture");
  const things = new Set<Thing>(["screen", ...used(steps), ...lines(a.things).filter((t): t is Thing => t === "mouse" || t === "keyboard")]);
  return {
    turn,
    closed,
    things: [...things],
    ...asks(a),
    look,
    window: text(a.window, 60),
    screen: a.screen === undefined ? null : Math.trunc(number(a.screen, 1, 32)),
    part: part && [number(part.x), number(part.y), number(part.width, 1), number(part.height, 1)],
    steps,
  };
}

/** What the window that asks the person shows, and how long what they allow may last. */
function asks(a: Raw): Pick<Wanted, "why" | "said" | "about" | "policy"> {
  try {
    return { why: word(a.why, "why"), said: maybe(a.said, "said"), about: aboutOf(a.about), policy: policyOf(a.policy) };
  } catch {
    throw new No("bad_request");
  }
}

/** The pictures the agents were given, by conversation: a point is told in the picture it was seen in. */
export class Looks {
  private readonly of = new Map<string, { conversation: string; area: Area }>();

  keep(conversation: string, area: Area): string {
    const id = randomBytes(6).toString("hex");
    this.of.set(id, { conversation, area });
    if (this.of.size > LOOKS) this.of.delete(this.of.keys().next().value!);
    return id;
  }

  area(conversation: string, id: string): Area {
    const k = this.of.get(id);
    if (!k || k.conversation !== conversation) throw new No("no_picture");
    return k.area;
  }

  clear(): void {
    this.of.clear();
  }
}

/** The helper's request. `mine`: when the helper last made input, by its own clock. */
export function request(w: Wanted, area: Area | null, app: number, mine: number): object {
  const window = w.window ?? area?.window ?? null;
  return {
    app,
    steps: w.steps,
    area,
    // A look at a window leaves it where it is; only steps bring it forward.
    window: w.steps.length > 0 ? window : null,
    look: { window, screen: w.screen, part: w.part && area ? { of: area, at: w.part } : null },
    policy: { allow: w.closed.allow, block: w.closed.block, hide_app: w.closed.hideApp },
    most: MOST_PIXELS,
    places: w.closed.places,
    mine,
  };
}

export interface Told {
  done?: number;
  why?: string;
  unseen?: string;
  mine?: number;
  area?: Area;
  pointer?: [number, number];
  screens?: number;
  windows?: { window: string; title: string; program: string; front: boolean; minimized: boolean }[];
}

/** What the helper asks before its answer: which of these paths are in a closed place, and the number its answer is to bear. Null for its answer. */
export function askedPaths(line: Buffer): { no: unknown; paths: string[] } | null {
  if (!line.subarray(0, 7).equals(Buffer.from('{"ask":'))) return null;
  const { ask, no } = JSON.parse(line.toString("utf8")) as { ask: unknown; no: unknown };
  return { no, paths: Array.isArray(ask) ? ask.map(String) : [] };
}

/** The helper's answer apart: a line of JSON, and the picture after it. */
export function parseTold(out: Buffer): { told: Told; picture: Buffer | null } | null {
  const end = out.indexOf(10);
  if (end < 0) return null;
  try {
    const told: unknown = JSON.parse(out.subarray(0, end).toString("utf8"));
    if (told === null || typeof told !== "object" || Array.isArray(told)) return null;
    return { told: told as Told, picture: out.length > end + 1 ? out.subarray(end + 1) : null };
  } catch {
    return null;
  }
}

/** The answer for the server, small enough to arrive whole. */
export function answer(w: Wanted, told: Told, look: string | null, grants: readonly string[]): string {
  const out: Record<string, unknown> = {
    // The server takes nothing by a grant that was withdrawn there, and says in its records which it was.
    granted: grants.map((id) => ({ id })),
    ...(w.steps.length > 0 ? { done: told.done ?? 0, of: w.steps.length } : {}),
    ...(told.why ? { why: told.why } : {}),
    ...(told.unseen ? { unseen: told.unseen } : {}),
  };
  const area = told.area;
  if (look !== null && area) {
    Object.assign(out, { look, width: area.size[0], height: area.size[1], ...(area.window ? { window: area.window } : {}) });
    const at = told.pointer?.map((p, i) => Math.floor(((p - area.rect[i]!) * area.size[i]!) / area.rect[i + 2]!));
    if (at && at.every((p, i) => p >= 0 && p < area.size[i]!)) out.pointer = at;
  }
  if (told.screens !== undefined) out.screens = told.screens;
  const windows = (told.windows ?? []).map((v) => ({
    window: v.window,
    title: [...v.title].slice(0, TITLE).join(""),
    program: v.program,
    ...(v.front ? { front: true } : {}),
    ...(v.minimized ? { minimized: true } : {}),
  }));
  const all = windows.length;
  const size = () => Buffer.byteLength(JSON.stringify({ ...out, windows }));
  while (windows.length > 0 && size() > ANSWER_BYTES) windows.pop();
  if (told.windows) out.windows = windows;
  if (windows.length < all) out.windowsLeftOut = all - windows.length;
  return JSON.stringify(out);
}

interface Box {
  x: number;
  y: number;
  width: number;
  height: number;
}

const EDGE = 16;
const ROOM = 24;

/** Where the bar that tells of it stands: a corner no step goes to, the lower right one if it can. */
export function barPlace(area: Box, size: { width: number; height: number }, points: readonly { x: number; y: number }[]): Box {
  const left = area.x + EDGE;
  const right = area.x + area.width - size.width - EDGE;
  const top = area.y + EDGE;
  const bottom = area.y + area.height - size.height - EDGE;
  const corners = [[right, bottom], [left, bottom], [right, top], [left, top]].map(([x, y]) => ({ x: Math.round(x!), y: Math.round(y!), ...size }));
  const near = (b: Box) => points.some((p) => p.x > b.x - ROOM && p.x < b.x + b.width + ROOM && p.y > b.y - ROOM && p.y < b.y + b.height + ROOM);
  return corners.find((b) => !near(b)) ?? corners[0]!;
}
