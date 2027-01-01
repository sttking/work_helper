// Where the app's own pages open (ADR o4wn7s §2 (6), ADR dwl6t2, ADR p6vk3n): the 원격 서버 picker always inside the main
// window — the console opened it, and it belongs to that window; every other page inside the main window while that window
// is on screen — visible and not minimized — and otherwise as a window of its own, so one asked while the app sits in the
// tray is not hidden behind a window the person cannot see.
//
// What comes up by itself while the person works and is answered with a press (an approval, the step-up, a server's first
// key) is a `panel` (core/panel.ts): it covers and holds up nothing. What the person opened, or types a secret into, is a
// dialog. As a dialog inside the main window, a page is the app's own view laid over everything under the title bar, above the console page and the
// work space: it draws a dimmed backdrop and the dialog card itself (static/style.css `body.inside`), and the
// views under it take no click while it is up.

/** `main`: always inside the main window. `main-if-shown`: only while the main window is on screen. `panel`: so too, beside the console and not over it. */
export type Over = "main" | "main-if-shown" | "panel";

/** `inside`: a view over the main window's content. `window`: a window of its own. */
export type LocalMode = "inside" | "window";

interface MainState {
  isDestroyed(): boolean;
  isVisible(): boolean;
  isMinimized(): boolean;
}

export function localMode(over: Over | undefined, main: MainState | null): LocalMode {
  if (!over || !main || main.isDestroyed()) return "window";
  return over === "main" || (main.isVisible() && !main.isMinimized()) ? "inside" : "window";
}

export interface Rect {
  x: number;
  y: number;
  width: number;
  height: number;
}

/** An overlay covers all of the content but the title bar's `top`, so the window can be moved and closed behind it. */
export function overlayBounds(content: { width: number; height: number }, top: number): Rect {
  const size = (n: number) => (Number.isFinite(n) ? Math.max(0, Math.round(n)) : 0);
  return { x: 0, y: top, width: size(content.width), height: size(content.height - top) };
}

/** Where another child view goes so the overlays stay the last children: just below the lowest of them. */
export function underOverlaysIndex(children: number, overlays: number): number {
  return Math.max(0, Math.min(children, children - overlays));
}

/** Esc, pressed (not held, not while an input method is composing), with no modifier: closes an overlay. */
export function closesOverlay(input: { type: string; key: string; isAutoRepeat: boolean; isComposing: boolean; shift: boolean; control: boolean; alt: boolean; meta: boolean }): boolean {
  return input.type === "keyDown" && input.key === "Escape" && !input.isAutoRepeat && !input.isComposing && !input.shift && !input.control && !input.alt && !input.meta;
}

/** The card's largest size inside the backdrop — the size the page had as a window of its own; null: no bound. */
export interface CardSize {
  width: number | null;
  height: number | null;
}

// A page is told it is inside by its address's query, read before it is first painted — its input comes over IPC after
// that, and an opaque window-style frame over the console would flash.

/** The query a page drawn inside the main window is loaded with. */
export function insideQuery(card: { width: number; height: number }): Record<string, string> {
  return { inside: "1", w: String(Math.round(card.width)), h: String(Math.round(card.height)) };
}

/** The query of a page drawn as a panel (core/panel.ts); `framed`: in a window of its own, which has a frame and a name. */
export function panelQuery(framed: boolean): Record<string, string> {
  return framed ? { panel: "1", framed: "1" } : { panel: "1" };
}

/** The page's side: the card's size when its address says it is inside the main window, else null. */
export function parseInside(search: string): CardSize | null {
  const q = new URLSearchParams(search);
  if (q.get("inside") !== "1") return null;
  const px = (k: string) => {
    const raw = q.get(k);
    const v = raw === null || !/^[0-9]{1,5}$/.test(raw) ? NaN : Number(raw);
    return v > 0 ? v : null;
  };
  return { width: px("w"), height: px("h") };
}
