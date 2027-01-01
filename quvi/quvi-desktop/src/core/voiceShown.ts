// What the small window draws, and where it stands. What the console says is checked here before it is drawn: words only, and no more than fit.
import type { NativeVoiceShown, NativeVoiceView } from "@contracts/native";
import type { OrbState } from "../../../quvi-web/frontend/src/voice/orb";
import { heightOf, MOST_RUNNING, type SmallShown } from "../../../quvi-web/frontend/src/voice/smallView";
import { say } from "./i18n";

const STATES = new Set<string>(["listening", "hearing", "thinking", "speaking", "closed"]);
/** The newest words are the ones to be read. */
const MOST = 400;
/** A title or a label is read from its beginning. */
const MOST_OF_LINE = 200;

/** What is spoken into another window (main/dictate.ts). `copy`: its text waits to be copied. */
export interface Spoken {
  state: "hearing" | "thinking" | "closed";
  words: string;
  text: string;
  copy: boolean;
}

type Raw = Record<string, unknown>;
const text = (v: unknown): string => (typeof v === "string" ? v.slice(-MOST) : "");
const line = (v: unknown): string => (typeof v === "string" ? v.slice(0, MOST_OF_LINE) : "");
const label = (v: unknown): string | null => line(v) || null;
const some = (v: unknown): Raw | null => (typeof v === "object" && v !== null ? (v as Raw) : null);

export function parseVoiceShown(raw: unknown): NativeVoiceShown | null {
  const { state, shape, words, person, model, view } = some(raw) ?? {};
  if (typeof state !== "string" || !STATES.has(state)) return null;
  const drawn = some(view);
  return {
    state: state as NativeVoiceShown["state"],
    ...(shape === "opening" || shape === "blocked" ? { shape } : {}),
    words: text(words), person: text(person), model: text(model),
    ...(drawn ? { view: parseView(drawn) } : {}),
  };
}

function parseView(v: Raw): NativeVoiceView {
  const mic = some(v["mic"]), waits = some(v["waits"]), ended = some(v["ended"]), open = label(v["open"]);
  const running = (Array.isArray(v["running"]) ? v["running"] : []).map(some).filter((r) => r !== null && typeof r["id"] === "string") as Raw[];
  return {
    words: text(v["words"]), alert: line(v["alert"]), person: text(v["person"]), model: text(v["model"]),
    isUnsure: v["isUnsure"] === true, isPersonLast: v["isPersonLast"] === true,
    logo: label(v["logo"]), isOn: v["isOn"] === true,
    mic: mic && { label: line(mic["label"]), isClosed: mic["isClosed"] === true },
    end: label(v["end"]),
    ...(open === null ? {} : { open }),
    waits: waits && { text: line(waits["text"]), note: line(waits["note"]), few: line(waits["few"]) },
    running: running.slice(0, MOST_RUNNING).map((r) => ({
      id: line(r["id"]), title: line(r["title"]), doing: line(r["doing"]), ...(Number.isFinite(r["since"]) ? { since: r["since"] as number } : {}),
    })),
    runningFew: line(v["runningFew"]), more: line(v["more"]),
    ended: ended && typeof ended["id"] === "string" ? { id: line(ended["id"]), title: line(ended["title"]), when: line(ended["when"]), isFailed: ended["isFailed"] === true } : null,
  };
}

const HEAD: SmallShown = {
  words: "", alert: "", person: "", model: "", isUnsure: false, isPersonLast: false, logo: null, isOn: true, mic: null, end: null,
  waits: null, running: [], runningFew: "", more: "", ended: null,
};

export const orbOf = ({ state, shape }: Pick<NativeVoiceShown, "state" | "shape">): OrbState => shape ?? (state === "closed" ? "muted" : state);

export function viewOf({ view, words, person, model }: NativeVoiceShown): SmallShown {
  return view ?? { ...HEAD, words, person, model, open: say("voice.openWindow"), end: say("voice.end") };
}

export function viewOfSpoken({ words, text: model, copy }: Spoken): SmallShown {
  return { ...HEAD, words, model, shut: say("common.close"), ...(copy ? { copy: { label: say("common.copy"), isDone: false } } : {}) };
}

type Size = { width: number; height: number };
type Area = Size & { x: number; y: number };

/** The line round the card, above and below. */
const EDGE = 2;
export const voiceSize = (view: SmallShown): Size => ({ width: 380, height: heightOf(view) + EDGE });

/** The small window's place: the bottom right of the screen the person works on. */
export function voicePlace(area: Area, size: Size): Area {
  const GAP = 24;
  return { x: Math.round(area.x + area.width - size.width - GAP), y: Math.round(area.y + area.height - size.height - GAP), ...size };
}

/** Another height for one that stands: its lower edge stays where the person has it, as long as its head stays on the screen. */
export function voiceResized(at: Area, area: Area, size: Size): Area {
  return { x: at.x, y: Math.max(Math.min(area.y, at.y), at.y + at.height - size.height), ...size };
}
