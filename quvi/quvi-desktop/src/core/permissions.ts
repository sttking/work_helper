// Which permissions the server's own pages get inside the app: those a console uses, and nothing else (ADR 3352iq, lagmih).

/** What the page's request to hear the PC, or to see one window, is asked as; the main process decides what it gets, and never gives a whole screen (main/pcSound.ts). */
const CAPTURE = "display-capture";

const SERVER_PERMISSIONS = new Set([CAPTURE, "clipboard-sanitized-write", "clipboard-read", "fullscreen", "notifications", "speaker-selection"]);

/** Whether a server page may have `permission`; `media` only for the microphone — never the camera. */
export function serverMayHave(permission: string, mediaTypes: readonly string[] = []): boolean {
  if (permission === "media") return mediaTypes.length > 0 && mediaTypes.every((t) => t === "audio");
  return SERVER_PERMISSIONS.has(permission);
}
