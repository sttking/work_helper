// IPC between the voice's small window (static/voice.html, a bundled local page) and the main process (main/voice.ts).
import type { OrbState } from "../../../quvi-web/frontend/src/voice/orb";
import type { SmallButton, SmallShown } from "../../../quvi-web/frontend/src/voice/smallView";
import type { LanguageApi } from "./language";

export const VoiceChannel = {
  /** window → main: one of its buttons or lines. */
  press: "quring:voice-press",
  /** main → window. */
  state: "quring:voice-state",
  level: "quring:voice-loud",
  style: "quring:voice-style",
} as const;

/** `down`, `held`, `up`: a press of the logo, which is `mic` when it was a tap. */
export type VoicePress = SmallButton | "down" | "held" | "up" | "waits" | { work: string };

/** What the window draws. */
export interface VoiceDrawn {
  orb: OrbState;
  view: SmallShown;
}

/** What the small window's preload gives its page as `window.quringVoice`. */
export interface VoiceApi extends LanguageApi {
  press(what: VoicePress): void;
  onState(cb: (s: VoiceDrawn) => void): void;
  onLevel(cb: (level: number) => void): void;
  onStyle(cb: (s: { scheme: "light" | "dark"; tokens: Record<string, string> }) => void): void;
}
