// Turning a camera: from what a conversation asks (degrees, a share of the zoom) to what Chromium takes (arc seconds, the camera's
// own numbers for the zoom), and back. A camera has a part only when it says a range for it; one that says none may have a motor (PCU-I11).
import type { Move } from "./pcUse";

type Axis = "pan" | "tilt" | "zoom";
const AXES: readonly Axis[] = ["pan", "tilt", "zoom"];
const ARC = 3600;

export interface Range {
  min: number;
  max: number;
  step?: number;
}
export type Ranges = { [A in Axis]?: Range };
export type Points = { [A in Axis]?: number };

export interface Turn {
  /** What to set, in the camera's numbers. Empty: nothing to turn. */
  set: Points;
  /** Asked for, and this camera cannot. */
  cannot: Axis[];
  /** Asked for further than it goes. */
  atEnd: Axis[];
}

const has = (r: Range | undefined): r is Range => r !== undefined && r.max > r.min;

export function turnOf(move: Move, ranges: Ranges, now: Points): Turn {
  const turn: Turn = { set: {}, cannot: [], atEnd: [] };
  for (const a of AXES) {
    const asked = move[a];
    if (asked === null) continue;
    const r = ranges[a];
    if (!has(r)) {
      turn.cannot.push(a);
      continue;
    }
    const want = a === "zoom" ? r.min + ((r.max - r.min) * asked) / 100 : (now[a] ?? 0) + asked * ARC;
    const step = r.step !== undefined && r.step > 0 ? r.step : 1;
    const near = r.min + Math.round((want - r.min) / step) * step;
    turn.set[a] = Math.min(r.max, Math.max(r.min, near));
    if (want < r.min || want > r.max) turn.atEnd.push(a);
  }
  return turn;
}

/** Where it points and how far it goes, in a conversation's numbers; a part it does not have is left out. */
export function pointsAt(ranges: Ranges, now: Points): Record<string, { at: number; min: number; max: number }> {
  const round = (n: number): number => Math.round(n * 10) / 10;
  return Object.fromEntries(
    AXES.flatMap((a) => {
      const r = ranges[a];
      const at = now[a];
      if (!has(r) || at === undefined) return [];
      const said = (n: number): number => round(a === "zoom" ? ((n - r.min) / (r.max - r.min)) * 100 : n / ARC);
      return [[a, { at: said(at), min: said(r.min), max: said(r.max) }]];
    }),
  );
}

/** The parts a camera may have only a motor for: it starts and stops, and tells no position. The zoom has no such motor here. */
export type MotorAxis = "pan" | "tilt";

/** Degrees a second. ⚠ A guess, no camera tells its own: so what is told afterwards is the time and never an angle. */
const GUESSED_SPEED = 40;
/** Once around: further is no other wish than to its end. */
const MOST_DEGREES = 360;

/** How long to run the motors for what was asked and the browser cannot turn, in milliseconds, right and up being more. Null: nothing to turn. */
export function motorTimes(move: Move, cannot: readonly Axis[]): Record<MotorAxis, number> | null {
  const ms = (a: MotorAxis): number =>
    cannot.includes(a) ? Math.round((Math.min(MOST_DEGREES, Math.max(-MOST_DEGREES, move[a] ?? 0)) / GUESSED_SPEED) * 1000) : 0;
  const times = { pan: ms("pan"), tilt: ms("tilt") };
  return times.pan === 0 && times.tilt === 0 ? null : times;
}

export interface MotorTurn {
  /** How long each ran. */
  turnedFor: { [A in MotorAxis]?: { way: "left" | "right" | "up" | "down"; seconds: number } };
  /** Why one did not: `which` when it cannot be told from another camera, `start`, `silent`, or the system's number. */
  failed: string | null;
  /** The camera did not take the stop. */
  notStopped: boolean;
}

/** What `quring-camera turn` answers; null when it broke off, and may have left the camera turning. */
export function parseMotorTurn(line: string, times: Record<MotorAxis, number>): MotorTurn | null {
  try {
    const said = JSON.parse(line) as Record<string, unknown> | null;
    if (typeof said?.["failed"] === "string") return { turnedFor: {}, failed: said["failed"].slice(0, 40), notStopped: false };
    if (said === null || !("pan" in said) || !("tilt" in said)) return null;
    const turn: MotorTurn = { turnedFor: {}, failed: null, notStopped: false };
    for (const a of ["pan", "tilt"] as const) {
      const r = said[a] as { ms?: unknown; started?: unknown; stopped?: unknown } | null;
      if (r === null || times[a] === 0) continue;
      if (r.stopped !== true) turn.notStopped = true;
      if (r.started === false) turn.failed = "start";
      else if (typeof r.ms === "number" && r.ms > 0) {
        const more = times[a] > 0;
        turn.turnedFor[a] = { way: a === "pan" ? (more ? "right" : "left") : more ? "up" : "down", seconds: Math.round(r.ms / 100) / 10 };
      }
    }
    return turn;
  } catch {
    return null;
  }
}
