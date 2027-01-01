// What the app asks the person on its own windows now, and how the ones that just went ended — told to the console's page, so
// that the agent there does not speak of a window the person has already answered. Only what a window is for: never a
// command, a path, a value or what was typed.
import type { NativeAsks } from "@contracts/native";
import type { LocalPage } from "../shared/local";
import { isSaid } from "./i18n";
import { visible } from "./visible";

/** How a window went. `closed`: no answer was given on this PC — it was closed, ran out of time, or was answered elsewhere. */
export type AskEnd = "approved" | "rejected" | "answered" | "closed";

/** What the app remembers of a window that went. */
const ENDED_KEPT_MS = 10 * 60_000;
const ENDED_MAX = 5;
const OPEN_MAX = 10;
const TEXT_MAX = 120;

const text = (v: unknown) => (typeof v === "string" ? visible(v).replace(/\s+/g, " ").trim().substring(0, TEXT_MAX) : "");

/** The approval windows say which server and conversation ask in words of the app's own; every other page is its title. */
function describe(page: LocalPage, title: string, input: unknown): { about: string; conversation?: string } {
  const { heading, rows, conversation } = (input ?? {}) as { heading?: unknown; rows?: unknown; conversation?: unknown };
  const row = Array.isArray(rows) ? rows.find((r) => Array.isArray(r) && isSaid("common.conversation", r[0]))?.[1] : undefined;
  const from = text(row ?? conversation);
  return { about: (page === "approval" && text(heading)) || text(title), ...(from ? { conversation: from } : {}) };
}

/** What an answer of `page` was. The value itself goes no further than this. */
function endOf(page: LocalPage, value: unknown): AskEnd {
  const v = (value ?? {}) as { approve?: unknown; reject?: unknown; cancel?: unknown };
  if (page === "approval") return v.approve === true ? "approved" : "rejected";
  if (v.reject === true) return "rejected";
  return v.cancel === true ? "closed" : "answered";
}

type Open = NativeAsks["open"][number];
type Ended = NativeAsks["ended"][number];

export class Asks {
  private readonly open = new Map<number, Open & { page: LocalPage }>();
  private ended: Ended[] = [];
  private seq = 0;

  constructor(private readonly now: () => number = Date.now) {}

  /** `undefined` for the sign-in page: it is not a question. */
  opened(page: LocalPage, title: string, input: unknown): number | undefined {
    if (page === "login") return undefined;
    const id = ++this.seq;
    this.open.set(id, { page, ...describe(page, title, input), since: this.now() });
    return id;
  }

  answered(id: number | undefined, value: unknown): void {
    const o = id === undefined ? undefined : this.open.get(id);
    if (o) this.end(id!, endOf(o.page, value));
  }

  /** Does nothing for a window that was answered. */
  closed(id: number | undefined): void {
    if (id !== undefined && this.open.has(id)) this.end(id, "closed");
  }

  private end(id: number, end: AskEnd): void {
    const { page: _, since: __, ...what } = this.open.get(id)!;
    this.open.delete(id);
    this.ended = [...this.ended, { ...what, end, at: this.now() }].slice(-ENDED_MAX);
  }

  /** What the window `id` is for, while it is up. */
  of(id: number): Pick<Open, "about" | "conversation"> | undefined {
    const o = this.open.get(id);
    return o && { about: o.about, ...(o.conversation ? { conversation: o.conversation } : {}) };
  }

  list(): NativeAsks {
    const from = this.now() - ENDED_KEPT_MS;
    this.ended = this.ended.filter((e) => e.at >= from);
    return { open: [...this.open.values()].slice(-OPEN_MAX).map(({ page: _, ...o }) => o), ended: [...this.ended] };
  }
}
