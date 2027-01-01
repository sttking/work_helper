// Where a view the app draws over the console sits (서버's work space, an extension's panels), and the
// console's theme for the app's own panels (the download panel, an extension's pages): decided without Electron.
import { WORKSPACE_TOKENS, type WorkspaceStyle } from "@contracts/native";

/** The page's rectangle for the view, in CSS pixels; null when it is not one. */
export interface Rect {
  x: number;
  y: number;
  width: number;
  height: number;
}

export function parseRect(raw: unknown): Rect | null {
  if (!raw || typeof raw !== "object") return null;
  const o = raw as Record<string, unknown>;
  const n = (k: string) => (typeof o[k] === "number" && Number.isFinite(o[k]) ? (o[k] as number) : NaN);
  const r = { x: n("x"), y: n("y"), width: n("width"), height: n("height") };
  if (Object.values(r).some((v) => Number.isNaN(v) || Math.abs(v) > 100_000)) return null;
  if (r.width <= 0 || r.height <= 0) return null;
  return r;
}

/** The view's bounds in the window: the page's CSS pixels times its zoom, whole pixels, never off the page, which starts `top` down. */
export function scaleRect(r: Rect, zoom: number, top: number): Rect {
  const z = Number.isFinite(zoom) && zoom > 0 ? zoom : 1;
  const x = Math.max(0, Math.round(r.x * z));
  const y = Math.max(0, Math.round(r.y * z));
  return { x, y: y + top, width: Math.max(0, Math.round((r.x + r.width) * z) - x), height: Math.max(0, Math.round((r.y + r.height) * z) - y) };
}

/** A colour as the console's tokens write it: hex, or a colour function of numbers — never a url, a var or a string. */
const COLOUR = /^(#[0-9a-f]{3,8}|(rgb|rgba|hsl|hsla|oklch|oklab|lch|lab)\([0-9a-z.%\s,/+-]{1,60}\))$/i;

/** The console's theme for the app's panels: its scheme and the known tokens whose values are colours — the rest dropped. */
export function parseStyle(raw: unknown): WorkspaceStyle | null {
  if (!raw || typeof raw !== "object") return null;
  const o = raw as Record<string, unknown>;
  if (o["scheme"] !== "light" && o["scheme"] !== "dark") return null;
  const given = (o["tokens"] && typeof o["tokens"] === "object" ? o["tokens"] : {}) as Record<string, unknown>;
  const tokens: Record<string, string> = {};
  for (const k of WORKSPACE_TOKENS) {
    const v = given[k];
    if (typeof v === "string" && COLOUR.test(v.trim())) tokens[k] = v.trim();
  }
  return { scheme: o["scheme"], tokens };
}
