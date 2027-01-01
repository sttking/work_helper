// The find bar (main/find.ts), decided without Electron: what a key in it means, which answers of the page count, and its place.
import type { Rect } from "./viewRect";

/** The bar's view: its card and the room for the shadow. It ends where the ask panel begins (core/panel.ts), so neither covers the other. */
export const FIND_BAR = { width: 384, height: 62 } as const;

export function findBarBounds(content: { width: number; height: number }, top: number): Rect {
  const width = Math.min(FIND_BAR.width, Math.max(0, content.width));
  return { x: Math.max(0, content.width - width), y: top, width, height: Math.min(FIND_BAR.height, Math.max(0, content.height - top)) };
}

export type FindKey = "next" | "previous" | "close";

/** Null while an input method composes: that Enter or Esc is the input method's, and ends the syllable. */
export function findKey(k: { key: string; shiftKey: boolean; ctrlKey: boolean; altKey: boolean; metaKey: boolean; isComposing: boolean }): FindKey | null {
  if (k.isComposing || k.ctrlKey || k.altKey || k.metaKey) return null;
  if (k.key === "Enter") return k.shiftKey ? "previous" : "next";
  return k.key === "Escape" && !k.shiftKey ? "close" : null;
}

export interface Found {
  active: number;
  matches: number;
}

/** What the page has answered to the newest request. A long page answers an older one after it, and one request several times. */
export class Tally {
  private request: number | null = null;
  private found: Found | null = null;

  asked(request: number): void {
    this.request = request;
  }

  /** Null for an answer to another request. */
  answered(r: { requestId: number; activeMatchOrdinal: number; matches: number; finalUpdate: boolean }): Found | null {
    if (r.requestId !== this.request) return null;
    // Matches are counted frame by frame: a first "none" is only known to be so when the count is over.
    if (r.matches === 0 && !r.finalUpdate) return null;
    this.found = { active: r.activeMatchOrdinal, matches: r.matches };
    return this.found;
  }

  clear(): void {
    this.request = null;
    this.found = null;
  }

  now(): Found | null {
    return this.found;
  }
}
