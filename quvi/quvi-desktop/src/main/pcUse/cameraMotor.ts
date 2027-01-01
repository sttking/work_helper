// The motor of a camera that has no position to be given (PCU-I11): Chromium turns only the others. A program of its own runs it
// (hold/src/bin/camera.rs), and stops it when its standard input ends: so a turn ends with this app, however the app ended.
import { type ChildProcess, spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { join } from "node:path";
import { type MotorAxis, type MotorTurn, parseMotorTurn } from "../../core/cameraMove";

/** Beyond the turn itself: finding the camera, and a stop that is sent again. */
const ANSWER_MS = 5_000;
const HALT_MS = 3_000;

export const motorHelper = (): string => join(process.resourcesPath, "hold", "quring-camera.exe");

export type Start = (args: string[]) => ChildProcess;
// Detached: Windows ends every other child together with this app, before that child could send the stop.
const start: Start = (args) => spawn(motorHelper(), args, { detached: true, windowsHide: true, stdio: ["pipe", "pipe", "ignore"] });

export class CameraMotor {
  /** The turn of the picture under way, kept when it is over: how it ended is asked by {@link halt}. */
  private last: { child: ChildProcess; label: string; over: Promise<MotorTurn> } | null = null;

  constructor(private readonly begin: Start = start) {}

  static offered(): boolean {
    return process.platform === "win32" && existsSync(motorHelper());
  }

  /** `label`: what Chromium calls the camera. */
  async turn(label: string, times: Record<MotorAxis, number>): Promise<MotorTurn> {
    const child = this.begin(["turn", label, String(times.pan), String(times.tilt)]);
    const answer = this.answerOf(child);
    // It hears that it is to stop; it is not killed, for then nobody would send the stop.
    const late = setTimeout(() => child.stdin?.end(), Math.abs(times.pan) + Math.abs(times.tilt) + ANSWER_MS);
    const over = answer.then(async (line) => {
      clearTimeout(late);
      const told = parseMotorTurn(line, times);
      if (told !== null && !told.notStopped) return told;
      const stopped = await this.stopAgain(label);
      return told ? { ...told, notStopped: !stopped } : { turnedFor: {}, failed: "silent", notStopped: !stopped };
    });
    this.last = { child, label, over };
    return over;
  }

  /** Ends the turn of this picture, and waits until the camera was told. False: the camera never took the stop and may turn on. */
  async halt(): Promise<boolean> {
    const now = this.last;
    this.last = null;
    if (now === null) return true;
    now.child.stdin?.end();
    const turn = await Promise.race([now.over, new Promise<null>((go) => setTimeout(() => go(null), HALT_MS))]);
    if (turn !== null) return !turn.notStopped;
    // It hangs in the camera's driver: another one sends the stop, and only then is this one ended.
    const stopped = await this.stopAgain(now.label);
    now.child.kill();
    return stopped;
  }

  private async stopAgain(label: string): Promise<boolean> {
    const child = this.begin(["stop", label]);
    const late = setTimeout(() => child.kill(), ANSWER_MS);
    const line = await this.answerOf(child);
    clearTimeout(late);
    try {
      return (JSON.parse(line) as { stopped?: unknown } | null)?.stopped === true;
    } catch {
      return false;
    }
  }

  private answerOf(child: ChildProcess): Promise<string> {
    return new Promise((resolve) => {
      let out = "";
      child.stdin?.on("error", () => undefined);
      child.stdout?.setEncoding("utf8").on("data", (s: string) => (out += s));
      child.once("error", () => resolve(""));
      child.once("close", () => resolve(out));
    });
  }
}
