// What one of the app's own windows shows and what may be done there for the voice: its words are told, a button is marked, and words
// the person said are put into the field for them. Nothing is pressed or ticked. The page's side is renderer/eye.ts;
// here is what is let through: the text made visible, secrets masked, and lengths kept.
import type { NativeAskWindow } from "@contracts/native";
import { maskSecrets } from "./appLog";
import { visible } from "./visible";

/** What the app asks a page of its own. */
/** `names`: those of the PC too, not now, or never, for the agent. */
export type PageAsk = { what: "read"; names: boolean | "never" } | { what: "mark"; button: string } | { what: "write"; text: string };

export type PageShown = Pick<NativeAskWindow, "lines" | "buttons" | "choices" | "fields" | "onAsking" | "withheld">;

const LINE_MAX = 2_000;
const LINES_MAX = 60;
const PARTS_MAX = 20;
const NAME_MAX = 200;

const text = (v: unknown, max: number) => (typeof v === "string" ? maskSecrets(visible(v)).trim().substring(0, max) : "");
const list = (v: unknown, max: number): Record<string, unknown>[] => (Array.isArray(v) ? v.slice(0, max).map((one) => (typeof one === "object" && one !== null ? (one as Record<string, unknown>) : {})) : []);

/** The server takes no longer message from the app; what waits further behind is left out. */
const BESIDE_MAX = 400_000;

export function upToMost<T>(windows: T[]): T[] {
  let left = BESIDE_MAX;
  return windows.filter((one) => (left -= JSON.stringify(one).length) >= 0);
}

/** For a page outside this app, where nobody lets the names of the PC go there: they are the person's to read here, asked or not. */
export function besideTold(windows: NativeAskWindow[]): NativeAskWindow[] {
  return upToMost(windows.map(({ onAsking, withheld, ...one }) => (onAsking || withheld ? { ...one, withheld: [...new Set([...(withheld ?? []), ...(onAsking ?? [])])] } : one)));
}

/** What the page told, or null when it is no such thing. */
export function shownOf(raw: unknown): PageShown | null {
  if (typeof raw !== "object" || raw === null) return null;
  const r = raw as Record<string, unknown>;
  if (!Array.isArray(r.lines)) return null;
  const names = (v: unknown) => list(v, PARTS_MAX).map((one) => ({ one, name: text(one.name, NAME_MAX) })).filter(({ name }) => name !== "");
  const choices = names(r.choices).map(({ one, name }) => ({ name, on: one.on === true }));
  const fields = names(r.fields).map(({ one, name }) => ({ name, writable: one.writable === true }));
  const kinds = (v: unknown) => (Array.isArray(v) ? [...new Set(v.map((w) => text(w, NAME_MAX)).filter(Boolean))].slice(0, PARTS_MAX) : []);
  const [onAsking, withheld] = [kinds(r.onAsking), kinds(r.withheld)];
  return {
    lines: r.lines.slice(0, LINES_MAX).map((l) => text(l, LINE_MAX)).filter(Boolean),
    buttons: names(r.buttons).map(({ one, name }) => ({
      name,
      ...(one.answers === "approve" || one.answers === "reject" ? { answers: one.answers } : {}),
      ...(one.disabled === true ? { disabled: true as const } : {}),
    })),
    ...(choices.length > 0 ? { choices } : {}),
    ...(fields.length > 0 ? { fields } : {}),
    ...(onAsking.length > 0 ? { onAsking } : {}),
    ...(withheld.length > 0 ? { withheld } : {}),
  };
}
