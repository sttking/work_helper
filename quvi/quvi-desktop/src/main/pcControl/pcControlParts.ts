// The use of this PC's screen, mouse and keyboard put together for the app: the call kinds, the bar and the helper's runs. On a
// system other than Windows, or without the helper in the app, there is none of it. Its grants are main/pcUse/pcUseParts.ts's.
import { existsSync } from "node:fs";
import { join } from "node:path";
import { app, powerMonitor } from "electron";
import { secretAsked } from "../localWindow";
import type { CallHandler } from "../relay/callKinds";
import { pcControlCalls, type PcControlDeps } from "../relay/pcControlCalls";
import { HandsBar } from "./bar";
import { runHands } from "./runHands";

export interface PcControlParts {
  handler: CallHandler;
  /** Whether this PC's screen, mouse and keyboard can be used at all. */
  able: boolean;
  stop(): void;
  /** A grant ended. */
  check(): void;
  signedOut(): void;
  style(style: unknown): void;
  close(): void;
}

export function pcControlParts(d: Pick<PcControlDeps, "grants" | "holds" | "anyBlocked" | "blocked">): PcControlParts {
  const exe = join(process.resourcesPath, "hold", "quring-hands.exe");
  const able = process.platform === "win32" && existsSync(exe);
  // An app started behind a locked screen was told of no lock, and one just told of it may not read it yet.
  let locked = false;
  const bar = new HandsBar(() => control.stop());
  const control = pcControlCalls({
    ...d,
    able,
    locked: () => locked || powerMonitor.getSystemIdleState(1) === "locked",
    secretUp: secretAsked,
    app: process.pid,
    run: (line, stopped, closed) => runHands(exe, line, stopped, closed),
    show: (w, area, conversation) => bar.show(w, area, conversation),
    rest: () => bar.rest(),
  });
  powerMonitor.on("lock-screen", () => {
    locked = true;
    control.check();
    bar.hide();
  });
  powerMonitor.on("unlock-screen", () => (locked = false));
  return {
    handler: control.handler,
    able,
    stop: () => {
      control.stop();
      bar.hide();
    },
    check: () => control.check(),
    signedOut: () => {
      control.forget();
      bar.hide();
    },
    style: (s) => bar.style(s),
    close: () => bar.close(),
  };
}
