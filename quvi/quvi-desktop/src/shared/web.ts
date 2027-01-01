// IPC between the web console's preload (the narrow `window.quringNative` bridge, contracts/src/native.ts) and the main
// process. Every handler checks that the sender is a top frame on the server's origin, and all but `info` that it is the
// main window's page. An extension's own channels start with `ext:` (core/bridgeExtension.ts) and are checked the same way.
import type { AppUpdated, UpdateWaiting } from "@contracts/native";

export const WebChannel = {
  info: "quring:info",
  notify: "quring:notify",
  attention: "quring:attention",
  /** The console's theme for the app's own panels: a scheme and colour tokens only. */
  workspaceStyle: "quring:workspace-style",
  /** The language the page is written in, which the app's own windows and menus follow (main/language.ts). */
  language: "quring:language",
  /** A download link was clicked (main/downloads.ts): its address and name, so the app's panel shows it at once. */
  downloadExpect: "quring:download-expect",
  /** A page began to read a file it will save, by a key of its own; then the address it saves it from, or null: it could not be read. */
  downloadComing: "quring:download-coming",
  downloadCame: "quring:download-came",
  /** 서버's work space (main/workspace): its rectangle, its hiding, a host to bring forward, and the console's theme for it. */
  spaceShow: "quring:space-show",
  spaceHide: "quring:space-hide",
  spaceOpen: "quring:space-open",
  spaceStyle: "quring:space-style",
  /** A conversation's 원격 서버 picker (main/remotePicker.ts): the conversation's id only. */
  remoteDirsPick: "quring:remote-dirs-pick",
  /** What the app's own windows ask now (core/asks.ts): the page calls, the app answers. */
  asksNow: "quring:asks-now",
  asksRead: "quring:asks-read",
  asksReadForAgent: "quring:asks-read-for-agent",
  asksMark: "quring:asks-mark",
  asksWrite: "quring:asks-write",
  /** A new version waiting to go in: told to the main window's page, and its [업데이트하고 다시 시작]. */
  updateWaiting: "quring:update-waiting",
  updateRestart: "quring:update-restart",
  /** Before a restart, asked of every console window: does the page hold text not sent or saved? And its answer, by number. */
  unsentAsk: "quring:unsent-ask",
  unsentAnswer: "quring:unsent-answer",
  /** Then the text itself, of the conversations' inputs, and its answer; and after the restart the page takes it back, once. */
  draftsAsk: "quring:drafts-ask",
  draftsAnswer: "quring:drafts-answer",
  draftsTake: "quring:drafts-take",
  /** The voice's key and its small window (main/voice.ts). */
  voiceKey: "quring:voice-key",
  voiceEvent: "quring:voice-event",
  voiceShow: "quring:voice-show",
  voiceLevel: "quring:voice-level",
  /** Speaking into another program's window (main/dictate.ts). */
  dictateKey: "quring:dictate-key",
  dictateEvent: "quring:dictate-event",
  dictateLevel: "quring:dictate-level",
  dictateText: "quring:dictate-text",
  /** Before the app searches the page (main/find.ts): draw what is kept folded. And the answer that it is drawn, by number. */
  findDraw: "quring:find-draw",
  findDrawn: "quring:find-drawn",
  /** The find bar went. True: the caret stays where it is — a match is selected, or the person is in the page already. */
  findEnd: "quring:find-end",
  /** Ctrl+W (main/closeTab.ts): close the tab in front. And whether the page took the key, by number. */
  closeTabAsk: "quring:close-tab-ask",
  closeTabAnswer: "quring:close-tab-answer",
} as const;

/** What the preload asks once, synchronously, before it exposes the bridge. */
export interface BridgeInfo {
  version: string;
  serverOrigin: string;
  /** The page is a console window besides the main one: its bridge is the platform and version only (core/bridgeScope.ts). */
  secondary: boolean;
  /** This system gives the app the sound of other programs (main/pcSound.ts). */
  pcSound: boolean;
  /** The version waiting to go in as the page loads, or null. */
  updateWaiting: UpdateWaiting | null;
  /** The update the running version came in by, or null. */
  updated: AppUpdated | null;
  /**
   * What the extensions' main-process halves say about this person for this page load (`ShellExtension.bridgeInfo`), so the
   * extensions' preload members are added only where they are allowed. Plain JSON; empty for a secondary window.
   */
  extension: Record<string, unknown>;
}
