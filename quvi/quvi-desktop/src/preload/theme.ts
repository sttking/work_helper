// The console's theme for the app's own panels, read off the page itself: its `data-theme` and the colour tokens as computed.
// The page is not asked for it — a console never told it anywhere but on 서버, so the panels stood light over a dark console,
// and one from before a new call would leave them so.
import { WORKSPACE_TOKENS, type WorkspaceStyle } from "@contracts/native";

/** Whether the page is the console: an error page has none of its tokens. */
export const isConsole = (): boolean => getComputedStyle(document.documentElement).getPropertyValue("--fill-ground").trim() !== "";

function read(): WorkspaceStyle | null {
  const root = document.documentElement;
  const css = getComputedStyle(root);
  const tokens: Record<string, string> = {};
  for (const k of WORKSPACE_TOKENS) {
    const v = css.getPropertyValue(k).trim();
    if (v !== "") tokens[k] = v;
  }
  // Another page says nothing: the panels keep the last theme.
  if (!isConsole()) return null;
  return { scheme: root.dataset["theme"] === "dark" ? "dark" : "light", tokens };
}

/** Calls `tell` with the theme once the page has one, and again on every change. */
export function watchTheme(tell: (style: WorkspaceStyle) => void): void {
  let last = "";
  const look = () => {
    const style = read();
    const now = JSON.stringify(style);
    if (style === null || now === last) return;
    last = now;
    tell(style);
  };
  document.addEventListener("DOMContentLoaded", () => {
    look();
    new MutationObserver(look).observe(document.documentElement, { attributes: true, attributeFilter: ["data-theme", "data-palette", "data-brand", "style"] });
  });
  // The style sheet may come after the document.
  window.addEventListener("load", look);
}
