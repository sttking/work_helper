import { requireOptionalNativeModule } from "expo";

interface Push {
  phoneName: string;
  canShow(): boolean;
  /** True once an installation for each thing to ask. */
  firstAsk(what: "notifications" | "awake"): boolean;
  /** What this phone opens its link to that server with. */
  keyFor(server: string): string;
  /** The language of every notification from now on. */
  speak(language: string): void;
  start(): void;
  stop(): void;
  askToStayAwake(): void;
}

/** Null where the app holds no link: iOS lets no app keep one in the background. */
export const push = requireOptionalNativeModule<Push>("QuringPush");
