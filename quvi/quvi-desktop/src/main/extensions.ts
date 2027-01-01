// Where a company-internal extension (#10570) plugs into the shell. The shell is complete without one: with none
// registered it serves the console window, the login handoff, notifications, the tray, updates, downloads,
// secret slots, sealed values, the network through the PC and a conversation's remote servers, and refuses
// every other relayed call in words (main/relay/callKinds.ts).
// An extension is built into the app by replacing this module (the internal build's bundler alias) — the shell never
// imports an extension by name. What it may give the shell is every member of `ShellExtension`; each is optional.
// The same holds for the two other places an extension reaches: members of the console's bridge (preload/extension.ts) and
// its own local pages (`ExtensionLocalPages`, bundled by scripts/build.mjs from the extension's manifest).
import type { MenuItemConstructorOptions } from "electron";
import type { QuringApi } from "./api";
import type { MainWindow } from "./window";
import type { CallHandler } from "./relay/callKinds";
import type { LinkExtension, ServerLink } from "./relay/link";
import type { RecentRuns } from "../core/recent";
import type { RunningSet } from "../core/running";
import type { SecretSlots } from "../core/secrets";
import type { openLocal } from "./localWindow";

/** What the shell hands an extension when it builds it — everything it may hold on to. */
export interface ExtensionContext {
  api: QuringApi;
  /** This device's name. */
  device: string;
  window: MainWindow;
  link: ServerLink;
  /** Where a running call is listed — [지금 모두 중지] stops what is listed. */
  running: RunningSet;
  recent: RecentRuns;
  secrets: SecretSlots;
  /** Redraws the tray menu (call after anything `tray` reads changes). */
  refreshTray(): void;
  /** One notification, as the console's own. */
  notify(n: { title: string; body: string; url: string; tag?: string }): void;
  /**
   * Receives what a bridge member it added in preload/extension.ts sends on `channel` (an `ext:` name, one handler each).
   * The shell has already checked that the sender is the main window's page on the server's origin, as for its own members;
   * what the arguments hold is the page's word, so the handler checks them again.
   */
  onBridge(channel: string, handler: (...args: unknown[]) => void): void;
  /** Opens one of the app's local pages — an extension's own ones too (`ExtensionLocalPages`), bundled by the build. */
  openLocal: typeof openLocal;
}

export interface ShellExtension {
  /** The call kinds it registers, in the order they claim a call. */
  callHandlers?: readonly CallHandler[];
  /** Its part of the relay link: messages the shell does not read, and a domain's channels. */
  link?: LinkExtension;
  /** Rows it adds to the tray menu. */
  tray?(): { extra?: MenuItemConstructorOptions[]; forgettable?: MenuItemConstructorOptions[] };
  /** Reads what it needs of the server after sign-in changes; `access` is what the shell knows of the person's relay rights. */
  refresh?(access: { relayAvailable: boolean; linking: boolean }): Promise<void>;
  /** [지금 모두 중지], after the shell stopped the running calls and emptied the secret slots: what it closes. Returns what it could not do, in words. */
  stopAll?(): Promise<string[]>;
  /**
   * What the console's preload gets to know of this person for this page load (it sees it as `BridgeInfo.extension`), so a
   * member that depends on a right — say, a relay's — is added only where the person has it. Plain JSON. Read when the
   * page loads: a later change shows with the next load (the shell reloads the window when the person's relay right changes).
   */
  bridgeInfo?(): Record<string, unknown>;
  /**
   * What it has open that a restart of the app would end, one line each in words for the person — a terminal, a connection, a
   * value in memory. The app does not restart into a new version by itself while there is any. Its running calls and its
   * local pages are counted already.
   */
  open?(): string[];
  /** The relay link was stopped by the app (signed out): another person may sign in on this PC next. */
  signedOut?(): void;
  /** The app quits. */
  quit?(): void;
  /** A `quring://` address the shell did not take (a login handoff is the shell's). True when it was this extension's. */
  handleUrl?(url: string): boolean;
}

export type ExtensionFactory = (ctx: ExtensionContext) => ShellExtension;

/** The extensions this build carries — none in the shell. */
export const EXTENSIONS: readonly ExtensionFactory[] = [];

