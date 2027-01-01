// What of this PC besides its files a person lets conversations use (PCU-I1). Every kind is granted by the same window, kept in the
// same list, lasts as long and ends the same way; a kind has only its name here, its words (pcUseWords.ts) and calls of its own.
import type { About, PolicyArgs } from "./pcFileArgs";
import { aboutOf, bad, maybe, policyOf, text } from "./pcFileArgs";
import type { Scope } from "./pcGrants";
import type { AskWay } from "./pcShell";

export const THINGS = ["camera", "microphone", "speaker", "screen", "mouse", "keyboard", "shell"] as const;
export type Thing = (typeof THINGS)[number];

/** The id of a grant tells its kind, so that the server's copy needs no more (`camera-…`). */
export interface UseGrant {
  id: string;
  thing: Thing;
  /** Which one, as the system calls it; null for what a PC has one of. */
  name: string | null;
  scope: Scope;
  /** Null for a standing one. */
  conversation: string | null;
  /** Milliseconds since 1970. */
  at: number;
  until: number | null;
  /** The command line's: which commands are asked about (PCU-I6). */
  ask?: AskWay;
}

/** An app that says this has the camera's calls. */
export const CAMERA_CAP = "pc-camera";
export const CAMERA_LIST_TOOL = "pc_camera_list";
export const CAMERA_PHOTO_TOOL = "pc_camera_photo";
export const USE_WITHDRAW_TOOL = "pc_use_withdraw";

/** Where to look. Degrees from where the camera points now, right and up being more; the zoom is a share of its range, 0 the widest. */
export interface Move {
  pan: number | null;
  tilt: number | null;
  zoom: number | null;
}

export interface PhotoArgs {
  /** Null: the one that is granted, else the one the person picks. */
  camera: string | null;
  why: string;
  said: string | null;
  move: Move;
  about: About;
  policy: PolicyArgs;
}

const number = (v: unknown, what: string): number | null =>
  v === null || v === undefined ? null : typeof v === "number" && Number.isFinite(v) ? v : bad(what);

export function photoArgs(a: Record<string, unknown>): PhotoArgs {
  return {
    camera: maybe(a["camera"], "camera"),
    why: text(a["why"], "why"),
    said: maybe(a["said"], "said"),
    move: { pan: number(a["pan"], "pan"), tilt: number(a["tilt"], "tilt"), zoom: number(a["zoom"], "zoom") },
    about: aboutOf(a["about"]),
    policy: policyOf(a["policy"]),
  };
}

export const listPolicy = (a: Record<string, unknown>): PolicyArgs => policyOf(a["policy"]);

/** What to end: all of a kind, or the one with the name. */
export function withdrawArgs(a: Record<string, unknown>): { thing: Thing; name: string | null } {
  return { thing: THINGS.find((t) => t === a["thing"]) ?? bad("thing"), name: maybe(a["name"], "name") };
}

/** Two of one make have one name: the second is told apart by its number. */
export function cameraNames(labels: readonly string[]): string[] {
  const seen = new Map<string, number>();
  return labels.map((label) => {
    const n = (seen.get(label) ?? 0) + 1;
    seen.set(label, n);
    return n === 1 ? label : `${label} #${n}`;
  });
}

/** The one an agent's or a person's words name: the whole name, else the only one that has the words in it. */
export function oneNamed(names: readonly string[], said: string): string | null {
  const plain = (s: string): string => s.normalize("NFC").trim().toLowerCase();
  const whole = names.find((n) => plain(n) === plain(said));
  if (whole !== undefined) return whole;
  const some = names.filter((n) => plain(n).includes(plain(said)));
  return some.length === 1 ? some[0]! : null;
}
