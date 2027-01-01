// IPC between the tray's menu (static/tray-menu.html, a bundled local page) and the main process (main/trayMenu.ts).
import type { WorkspaceStyle } from "@contracts/native";
import type { Row } from "../core/trayMenu";
import type { LanguageApi } from "./language";

export const TrayMenuChannel = {
  /** main → menu: what to draw; null empties it. */
  show: "quring:tray-menu-show",
  /** main → menu: the console's theme. */
  style: "quring:tray-menu-style",
  /** menu → main: `seq` is laid out. */
  drawn: "quring:tray-menu-drawn",
  /** menu → main: a row was chosen, by its id. */
  choose: "quring:tray-menu-choose",
  /** menu → main: it was left. `byKey`: with Esc. */
  leave: "quring:tray-menu-leave",
} as const;

export interface TrayMenuShown {
  seq: number;
  /** The product's name and its icon as a data: address. */
  name: string;
  icon: string;
  rows: Row[];
  /** It stands on the pointer and grows upwards; false: it hangs from it. */
  up: boolean;
  /** Opened with the keyboard: the first row has it. */
  byKey: boolean;
}

/** What the menu's preload gives its page as `window.quringTrayMenu`. */
export interface TrayMenuApi extends LanguageApi {
  drawn(seq: number): void;
  choose(id: number): void;
  leave(byKey: boolean): void;
  onShow(cb: (s: TrayMenuShown | null) => void): void;
  onStyle(cb: (s: WorkspaceStyle) => void): void;
}
