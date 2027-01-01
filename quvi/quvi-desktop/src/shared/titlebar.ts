// IPC between a window's title bar (static/titlebar.html, the window's own page) and the main process (main/frame.ts). The page
// under it, the server's or one of the app's, never reaches these.
import type { WorkspaceStyle } from "@contracts/native";
import type { UpdateButton } from "../core/updateButton";
import type { LanguageApi } from "./language";

export const TitleBarChannel = {
  /** title bar → main: the ground it is painted with, as computed. The window's buttons are coloured after it. */
  ground: "quring:titlebar-ground",
  /** title bar → main: pressed twice (macOS, where the system does not see it). */
  twice: "quring:titlebar-twice",
  /** title bar → main: [업데이트] was pressed. */
  update: "quring:titlebar-update",
  /** title bar → main: the keyboard goes back to the page. */
  leave: "quring:titlebar-leave",
  /** main → title bar: the keyboard comes to [업데이트]. */
  toUpdate: "quring:titlebar-to-update",
  /** main → title bar: what to draw. */
  state: "quring:titlebar-state",
} as const;

export interface TitleBarState {
  /** The product's name, or what one of the app's own windows is for. */
  name: string;
  /** An ask of the app waits in this window: said here, where no page can write. */
  asking: boolean;
  /** The window is in front. */
  active: boolean;
  /** The console's theme; null: light or dark as the app is. */
  style: WorkspaceStyle | null;
  /** The version received, offered on every window; null: none. */
  update: UpdateButton | null;
}

/** What the title bar's preload gives its page as `window.quringTitleBar`. */
export interface TitleBarApi extends LanguageApi {
  ground(colour: string): void;
  twice(): void;
  update(): void;
  leave(): void;
  onToUpdate(cb: () => void): void;
  onState(cb: (s: TitleBarState) => void): void;
}
