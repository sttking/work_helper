// The tray's menu as the app draws it, decided without Electron (main/trayMenu.ts shows it): its rows, taken from the very menu
// Electron would draw, where it stands, and where a key takes the person in it.

/** What is read of Electron's `MenuItem`. */
export interface Item {
  id?: string;
  label: string;
  type: string;
  enabled: boolean;
  visible: boolean;
  checked: boolean;
  submenu?: { items: readonly Item[] } | null;
}

export interface Row {
  /** What is sent back when it is chosen. */
  id: number;
  /** The id it was given in the template, which its picture goes by; empty for none. */
  name: string;
  label: string;
  separator: boolean;
  enabled: boolean;
  /** null: a row that is not on or off. */
  checked: boolean | null;
  /** What it opens; null for a row that does something itself. */
  rows: Row[] | null;
}

/** The rows of a menu, and which item each is. Separators at an end or side by side, and hidden items, are left out, as Electron does. */
export function rowsOf<T extends Item>(items: readonly T[]): { rows: Row[]; byId: Map<number, T> } {
  const byId = new Map<number, T>();
  const read = (list: readonly T[]): Row[] => {
    const rows: Row[] = [];
    for (const item of list) {
      if (!item.visible) continue;
      const separator = item.type === "separator";
      if (separator && (rows.length === 0 || rows.at(-1)!.separator)) continue;
      const id = byId.size + 1;
      byId.set(id, item);
      rows.push({
        id,
        name: item.id ?? "",
        label: separator ? "" : item.label,
        separator,
        enabled: !separator && item.enabled,
        checked: item.type === "checkbox" || item.type === "radio" ? item.checked : null,
        rows: item.submenu ? read(item.submenu.items as readonly T[]) : null,
      });
    }
    if (rows.at(-1)?.separator) rows.pop();
    return rows;
  };
  return { rows: read(items), byId };
}

interface Point {
  x: number;
  y: number;
}
interface Box extends Point {
  width: number;
  height: number;
}

export const inside = (p: Point, b: Box): boolean => p.x >= b.x && p.x < b.x + b.width && p.y >= b.y && p.y < b.y + b.height;

/** The menu's card, and the room its page leaves around it for the shadow. */
export const CARD_WIDTH = 296;
const CARD_HEIGHT = 680;
export const SHADOW = 16;

/**
 * The window of the menu opened at `at`, on the screen whose part free of the taskbar is `area`: on the side of `at` with more room,
 * the card's edge at it, and never outside `area` wherever the taskbar is. The window is as high as the menu can become, so that a
 * row that opens moves nothing but the rows; the page puts the card at its lower end when `up`.
 */
export function placeMenu(at: Point, area: Box): { bounds: Box; up: boolean } {
  const right = area.x + area.width;
  const bottom = area.y + area.height;
  const x = Math.min(Math.max(at.x, area.x), right);
  const y = Math.min(Math.max(at.y, area.y), bottom);
  const up = y - area.y > bottom - y;
  const height = Math.min(CARD_HEIGHT, up ? y - area.y : bottom - y);
  const left = Math.max(area.x, x + CARD_WIDTH <= right ? x : Math.min(x, right) - CARD_WIDTH);
  return {
    bounds: { x: Math.round(left - SHADOW), y: Math.round((up ? y - height : y) - SHADOW), width: CARD_WIDTH + 2 * SHADOW, height: Math.round(height) + 2 * SHADOW },
    up,
  };
}

/** The row `by` steps from `now` among `count`, round the ends; from none, the first or the last. */
export function step(now: number, by: 1 | -1, count: number): number {
  if (count === 0) return -1;
  if (now < 0) return by === 1 ? 0 : count - 1;
  return (now + by + count) % count;
}
