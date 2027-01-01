// The panel an ask of the app is drawn on (main/localWindow.ts): a small card in the main window's upper right that leaves
// everything around it to the console — a press and a key outside it go where they went before, and it never takes the
// keyboard by itself. Decided here without Electron: where it stands, whose turn it is, and which presses on it count.
import type { Rect } from "./windowParent";

export const PANEL_WIDTH = 440;
/** The console's head row stays free: the buttons of the screen the person is on, a voice conversation's among them. */
const HEAD = 62;
const EDGE = 16;
/** What stays free at the bottom, where the composer and the newest words are. */
const FOOT = 220;
/** A window too low for both keeps the panel usable. */
const LEAST = 180;

/** Where the panel stands in a window whose title bar takes `top`, for content of `height`. */
export function panelBounds(content: { width: number; height: number }, top: number, height: number): Rect {
  const width = Math.max(0, Math.min(PANEL_WIDTH, content.width - EDGE * 2));
  const y = top + HEAD;
  const most = Math.min(Math.max(LEAST, content.height - y - FOOT), Math.max(0, content.height - y - EDGE));
  return { x: content.width - width - EDGE, y, width, height: Math.min(Math.max(0, Math.ceil(height)), most) };
}

/** A panel with no main window to stand in: the same corner of the screen, `area` being what the taskbar leaves. */
export function cornerBounds(area: Rect, height: number): Rect {
  const width = Math.min(PANEL_WIDTH, area.width - EDGE * 2);
  return { x: area.x + area.width - width - EDGE, y: area.y + EDGE, width, height: Math.min(Math.ceil(height), Math.round(area.height * 0.8)) };
}

/** A page's word for its content's height, or null. */
export function parseHeight(raw: unknown): number | null {
  return typeof raw === "number" && Number.isFinite(raw) && raw > 0 && raw < 20_000 ? raw : null;
}

/**
 * The asks that share one place: one is shown, the oldest first. One that now waits on something elsewhere (the browser)
 * steps `aside` — behind every ask the person can answer here, those that come later included.
 */
export class Line<T> {
  private readonly asking: T[] = [];
  private readonly elsewhere: T[] = [];

  add(x: T): void {
    this.asking.push(x);
  }

  aside(x: T): void {
    if (!this.asking.includes(x)) return;
    this.remove(x);
    this.elsewhere.push(x);
  }

  remove(x: T): void {
    for (const l of [this.asking, this.elsewhere]) if (l.includes(x)) l.splice(l.indexOf(x), 1);
  }

  get front(): T | null {
    return this.asking[0] ?? this.elsewhere[0] ?? null;
  }

  get all(): readonly T[] {
    return [...this.asking, ...this.elsewhere];
  }
}

/** As long as Chromium holds back its own permission prompts. */
export const SETTLE_MS = 500;

/**
 * A press meant for what stood there before the panel — or for the ask before it in the same place, the second half of a
 * double click — answers nothing: none counts until the panel has stood still for `SETTLE_MS`, and each one too early starts
 * the wait again. A press is judged by when it began. Times are in ms on one clock.
 */
export class Settled {
  private since = Number.POSITIVE_INFINITY;

  shown(now: number): void {
    this.since = now;
  }

  /** A press begins: whether it counts. */
  counts(now: number): boolean {
    if (now - this.since >= SETTLE_MS) return true;
    if (this.since !== Number.POSITIVE_INFINITY) this.since = now;
    return false;
  }
}

interface Key {
  type: string;
  key: string;
  shift: boolean;
  control: boolean;
  alt: boolean;
  meta: boolean;
}

/** F6, as browsers and Windows go between the parts of a window: to the panel and back. */
export function goesToPanel(k: Key): boolean {
  return k.type === "keyDown" && k.key === "F6" && !k.shift && !k.control && !k.alt && !k.meta;
}

/** A shortcut on Space or Enter (the voice's Ctrl+Shift+Space): Chromium would press the focused button with it. */
export function pressesByShortcut(k: Key): boolean {
  return (k.key === " " || k.key === "Enter") && (k.control || k.alt || k.meta);
}
