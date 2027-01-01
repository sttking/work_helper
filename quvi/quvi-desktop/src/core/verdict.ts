// Why a call is asked (ADR i0qt3s): quring's one rule set judges every agent command on a server, and a call it does not
// let run at once comes to the app with its reasons — the part of the command that triggered each, the person's words,
// and whose rule it is. The approval window lists them and marks the parts inside the command it shows. What is decided
// here is pure: reading the server's judgement defensively, and splitting the shown text into marked and unmarked runs.
// The window puts every run on the page as text; nothing here is ever HTML.
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import { visible } from "./visible";
import { say } from "./i18n";

/** One reason as the approval window shows it: every string already made visible (core/visible.ts). */
export interface ShownReason {
  part: string;
  why: string;
  source: VerdictReason["source"];
  untold?: true;
}

/** The small label under a reason: whose rule asked. */
export const SOURCE_LABEL: Record<VerdictReason["source"], string> = {
  get base() { return say("verdict.base"); },
  get "always-ask"() { return say("verdict.alwaysAsk"); },
};

/** The source's label; an unknown source (a newer server) is shown as it came, never dropped. */
export function sourceLabel(source: string): string {
  return (SOURCE_LABEL as Record<string, string>)[source] ?? source;
}

/**
 * The judgement of a pending call, checked: null when the server sent none (an older server) or something malformed. A
 * reason without a string `part` and `why` is left out; an unknown source is kept as it came.
 */
export function parseJudgement(raw: unknown): CommandJudgement | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const o = raw as Record<string, unknown>;
  if (o["verdict"] !== "auto" && o["verdict"] !== "ask") return null;
  const reasons: VerdictReason[] = [];
  for (const r of Array.isArray(o["reasons"]) ? o["reasons"] : []) {
    if (!r || typeof r !== "object") continue;
    const x = r as Record<string, unknown>;
    if (typeof x["part"] !== "string" || typeof x["why"] !== "string") continue;
    reasons.push({ part: x["part"], why: x["why"], source: (typeof x["source"] === "string" ? x["source"] : "base") as VerdictReason["source"] });
  }
  const because = o["autoBecause"];
  return {
    verdict: o["verdict"],
    reasons,
    ...(because === "read-only" || because === "internal" || because === "remembered" ? { autoBecause: because } : {}),
  };
}

/** The reasons as the window shows them — each string made visible, so a part matches the visible command it is marked in. */
export function shownReasons(j: CommandJudgement | null): ShownReason[] {
  return (j?.reasons ?? []).map((r) => ({ part: visible(r.part), why: visible(r.why), source: r.source, ...(r.untold ? { untold: true } : {}) }));
}

/** What a word is made of, for where a part may start and end — a host name's `-` included. */
const WORD = /[A-Za-z0-9_-]/;

/** A run of the shown text: `marked` when it is a part some reason named. */
export interface Segment {
  text: string;
  marked: boolean;
}

/**
 * `text` cut into runs at every occurrence of every non-empty part — overlapping and adjacent occurrences merge into one
 * marked run. The runs joined are `text` exactly; a part that does not occur marks nothing.
 *
 * An occurrence counts only as a whole word where the part's own edge is a word character: `-c` is marked in `sh -c`, not
 * inside `kite-core`, and `rm` not inside `form`. A part that begins or ends with a symbol (`>`, `$(`) is matched as it is.
 */
export function markSegments(text: string, parts: readonly string[]): Segment[] {
  const spans: [number, number][] = [];
  for (const p of new Set(parts)) {
    if (p === "") continue;
    for (let at = text.indexOf(p); at !== -1; at = text.indexOf(p, at + 1)) {
      if (WORD.test(p[0]!) && at > 0 && WORD.test(text[at - 1]!)) continue;
      const end = at + p.length;
      if (WORD.test(p[p.length - 1]!) && end < text.length && WORD.test(text[end]!)) continue;
      spans.push([at, end]);
    }
  }
  spans.sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  const merged: [number, number][] = [];
  for (const s of spans) {
    const last = merged[merged.length - 1];
    if (last && s[0] <= last[1]) last[1] = Math.max(last[1], s[1]);
    else merged.push([s[0], s[1]]);
  }
  const out: Segment[] = [];
  let pos = 0;
  for (const [from, to] of merged) {
    if (from > pos) out.push({ text: text.slice(pos, from), marked: false });
    out.push({ text: text.slice(from, to), marked: true });
    pos = to;
  }
  if (pos < text.length || out.length === 0) out.push({ text: text.slice(pos), marked: false });
  return out;
}
