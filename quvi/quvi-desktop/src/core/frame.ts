// The app's own title bar, decided without Electron (main/frame.ts draws it): where the page under it sits, the colour of the
// window's buttons on it, and when Alt alone was pressed.

/** The title bar's height. Windows draws its own buttons over the right end of it at this height. */
export const TITLE_BAR = 36;

/** The page's place in the window's content: under the title bar, or all of it in full screen, where there is none. */
export function underTitleBar(content: { width: number; height: number }, fullScreen: boolean): { x: number; y: number; width: number; height: number } {
  const y = fullScreen ? 0 : TITLE_BAR;
  return { x: 0, y, width: Math.max(0, content.width), height: Math.max(0, content.height - y) };
}

/** A colour as a page computes it, `rgb(r, g, b)`; null for anything else, and for one that is not opaque. */
export function parseGround(raw: unknown): [number, number, number] | null {
  const m = typeof raw === "string" ? /^rgb\((\d{1,3}), (\d{1,3}), (\d{1,3})\)$/.exec(raw) : null;
  if (!m) return null;
  const c = [Number(m[1]), Number(m[2]), Number(m[3])] as [number, number, number];
  return c.every((v) => v <= 255) ? c : null;
}

export function hex(c: readonly [number, number, number]): string {
  return "#" + c.map((v) => v.toString(16).padStart(2, "0")).join("");
}

const LIGHT = [243, 244, 246] as const;
const DARK = [31, 41, 55] as const;

function luminance(c: readonly [number, number, number]): number {
  const [r, g, b] = c.map((v) => (v / 255 <= 0.04045 ? v / 255 / 12.92 : ((v / 255 + 0.055) / 1.055) ** 2.4)) as [number, number, number];
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function contrast(a: readonly [number, number, number], b: readonly [number, number, number]): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
  return (hi + 0.05) / (lo + 0.05);
}

/**
 * The colour of the window's buttons and the name on `ground`. Never one the page gives: it could give the ground's own and
 * hide the buttons.
 */
export function inkOn(ground: readonly [number, number, number]): readonly [number, number, number] {
  return contrast(ground, DARK) >= contrast(ground, LIGHT) ? DARK : LIGHT;
}

interface Key {
  type: string;
  code: string;
  isAutoRepeat: boolean;
  shift: boolean;
  control: boolean;
  meta: boolean;
}

/**
 * The left Alt pressed and let go with nothing in between, which shows the menu of a window with no menu bar. Not the right
 * one: on a Korean keyboard it is 한/영.
 */
export class AltTap {
  private down = false;

  /** True when this key event ends a tap. */
  feed(k: Key): boolean {
    if (k.code !== "AltLeft" || k.shift || k.control || k.meta) {
      this.down = false;
      return false;
    }
    if (k.type === "keyDown" || k.type === "rawKeyDown") {
      // Held down it repeats, and stays a tap: only another key makes it a shortcut.
      if (!k.isAutoRepeat) this.down = true;
      return false;
    }
    const tapped = k.type === "keyUp" && this.down;
    this.down = false;
    return tapped;
  }

  reset(): void {
    this.down = false;
  }
}
