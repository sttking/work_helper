// IPC between the bar that tells an agent is using this PC (static/hands.html, a bundled local page) and main/pcControl/bar.ts.
import type { LanguageApi } from "./language";

export const HandsChannel = {
  /** bar → main: the person pressed stop. */
  stop: "quring:hands-stop",
  /** main → bar. */
  show: "quring:hands-show",
  style: "quring:hands-style",
} as const;

export interface HandsShown {
  /** `rests`: nothing runs at this moment, and the agent may go on. */
  doing: "looks" | "acts" | "rests";
  /** The conversation's title. */
  conversation: string;
}

export interface HandsApi extends LanguageApi {
  stop(): void;
  onShow(cb: (s: HandsShown) => void): void;
  onStyle(cb: (s: { scheme: "light" | "dark"; tokens: Record<string, string> }) => void): void;
}
