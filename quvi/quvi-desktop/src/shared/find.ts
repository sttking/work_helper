// IPC between the find bar (static/find.html, a bundled local page the app draws over a console window) and the main process
// (main/find.ts). The console page never reaches these, and is not told what is looked for.
import type { WorkspaceStyle } from "@contracts/native";
import type { FindKey, Found } from "../core/find";
import type { LanguageApi } from "./language";

export const FindChannel = {
  /** bar → main: the text in the field, as it changes. */
  text: "quring:find-text",
  /** bar → main: a button or a key of the bar's. */
  key: "quring:find-key",
  /** main → bar: opened, or asked for again: the text to start from. */
  open: "quring:find-open",
  /** main → bar: what was found; null: nothing is looked for. */
  found: "quring:find-found",
  /** main → bar: the console's theme. */
  style: "quring:find-style",
} as const;

/** What the bar's preload gives its page as `window.quringFind`. */
export interface FindApi extends LanguageApi {
  text(text: string): void;
  key(key: FindKey): void;
  onOpen(cb: (text: string) => void): void;
  onFound(cb: (found: Found | null) => void): void;
  onStyle(cb: (style: WorkspaceStyle) => void): void;
}
