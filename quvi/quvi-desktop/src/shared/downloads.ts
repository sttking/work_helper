// IPC between the download panel (static/downloads.html, a bundled local page the app draws over the bottom-right of the
// main window) and the main process (main/downloads.ts). The console page never reaches these: it only says, through its
// own bridge, that a download is about to start (`downloads.expect`), and gets nothing back.
import type { LanguageApi } from "./language";
export const DownloadsChannel = {
  /** panel → main: one of the row's buttons. */
  act: "quring:downloads-act",
  /** panel → main: the panel's buttons that are not a row's. */
  panel: "quring:downloads-panel",
  /** panel → main: the size the panel needs now, in CSS pixels, its shadow's margin included. */
  size: "quring:downloads-size",
  /** panel → main: the pointer is over the panel (nothing leaves it while it is). */
  hover: "quring:downloads-hover",
  /** main → panel: the rows and whether the panel is open. */
  state: "quring:downloads-state",
  /** main → panel: the console's theme (the one 서버's work space is given). */
  style: "quring:downloads-style",
} as const;

/**
 * A download as the panel shows it. `preparing`: the console said it asked for the file and the server has not answered
 * yet (a stopped sandbox waking, a folder being zipped).
 */
export type DownloadState = "preparing" | "running" | "paused" | "done" | "failed" | "cancelled";

export interface DownloadRow {
  id: number;
  name: string;
  state: DownloadState;
  received: number;
  /** 0 when the server did not say how large it is. */
  total: number;
  /** Bytes a second, smoothed; 0 before there is a measure. */
  rate: number;
  /** A finished file that is no longer where it was saved. */
  missing: boolean;
  /** It can be asked for again (not a page's in-memory file). */
  retryable: boolean;
  /** Why it failed, or stopped on the way, for a person. */
  reason: string;
  /** Its time in the panel is up: it is drawn fading out. */
  leaving: boolean;
}

export interface DownloadsState {
  /** The rows to draw: every download of this run in the list the person opened, else those that have not left. */
  rows: DownloadRow[];
  /** The rows are open; otherwise the folded pill. */
  open: boolean;
  /** The person opened the list from the menu. */
  listing: boolean;
}

export type RowAction = "pause" | "resume" | "cancel" | "retry" | "open" | "show" | "remove";
export type PanelAction = "open" | "fold" | "clear" | "folder";

/** What the panel's preload gives its page as `window.quringDownloads`. */
export interface DownloadsApi extends LanguageApi {
  act(id: number, action: RowAction): void;
  panel(action: PanelAction): void;
  size(width: number, height: number): void;
  hover(over: boolean): void;
  onState(cb: (s: DownloadsState) => void): void;
  onStyle(cb: (s: { scheme: "light" | "dark"; tokens: Record<string, string> }) => void): void;
}
