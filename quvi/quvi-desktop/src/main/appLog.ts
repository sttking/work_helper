// Turns the app's own events into its log (core/appLog.ts) — what the main process says on the console, how it ended
// and what crashed — and sends the new lines to quring while the person is signed in. Crash dumps are not sent: they hold
// the process's memory.
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { app, powerMonitor } from "electron";
import { AppLog, goneLine, type LogLevel } from "../core/appLog";
import { errorText } from "../core/format";
import { parseMark, previousRun, type RunMark } from "../core/lastRun";
import type { QuringApi } from "./api";
import { tellWindowsEvents } from "./windowsEvents";

/** How often the new lines are sent while linked. */
const UPLOAD_MS = 30_000;
/** How often a run says on the disk that it is alive. */
const ALIVE_MS = 15_000;
/** Windows writes down a failure a moment after it. */
const EVENTS_AFTER_MS = 5_000;

/** Call once, before the app is ready, in the one instance that runs. `open`: what a run that ends now would leave unfinished. */
export function startAppLog(device: string, open: () => Pick<RunMark, "pages" | "calls">): AppLog {
  const dir = path.join(app.getPath("userData"), "logs");
  const log = new AppLog(dir, device);
  const levels: readonly ["log" | "info" | "warn" | "error", LogLevel][] = [
    ["log", "INFO"],
    ["info", "INFO"],
    ["warn", "WARN"],
    ["error", "ERROR"],
  ];
  for (const [method, level] of levels) {
    const original = console[method].bind(console);
    console[method] = (...args: unknown[]) => {
      original(...args);
      log.write(level, ...args);
    };
  }

  const running = path.join(dir, "app-running");
  const before = fs.existsSync(running) ? readMark(running) : null;
  for (const line of previousRun(before, Date.now() - os.uptime() * 1000)) log.write(...line);
  log.write("INFO", `[app] start ${app.getVersion()} on ${process.platform} ${os.release()} ${process.arch}, electron ${process.versions["electron"] ?? "?"}`);
  const now: RunMark = {};
  const mark = (add: RunMark = {}) => {
    Object.assign(now, add, open(), { at: Date.now(), memoryMb: Math.round(process.memoryUsage.rss() / 1024 / 1024) });
    try {
      fs.writeFileSync(running, JSON.stringify(now), { mode: 0o600 });
    } catch (e) {
      log.write("WARN", "[app] cannot mark this run:", errorText(e));
    }
  };
  mark();
  const alive = setInterval(() => mark(), ALIVE_MS);
  alive.unref();
  // Windows does not wait for a quit: without this the next start would tell of a crash.
  const windowsEnds = () => mark({ windowsEnding: true });
  const gone = (what: string, d: { reason: string; exitCode: number }) => {
    const line = goneLine(what, d);
    log.write(line.level, line.text);
    if (line.windowsEnding) windowsEnds();
  };

  app.on("before-quit", () => log.write("INFO", "[app] quitting"));
  app.on("will-quit", () => {
    log.write("INFO", "[app] quit");
    clearInterval(alive);
    fs.rmSync(running, { force: true });
  });
  // `Monitor`: sees the exception and leaves what happens to it as it was.
  process.on("uncaughtExceptionMonitor", (e) => log.write("ERROR", "[app] uncaught exception:", e));
  process.on("unhandledRejection", (reason) => log.write("ERROR", "[app] unhandled rejection:", reason));
  app.on("render-process-gone", (_e, _wc, d) => gone("a window's", d));
  app.on("child-process-gone", (_e, d) => gone(`a ${d.type}`, d));
  if (process.platform === "win32") app.on("browser-window-created", (_e, w) => w.on("session-end", windowsEnds));
  void app.whenReady().then(() => {
    const power = (event: string, add: RunMark) => () => {
      log.write("INFO", `[power] ${event}`);
      mark(add);
    };
    powerMonitor.on("suspend", power("the PC goes to sleep", { asleep: true }));
    powerMonitor.on("resume", power("the PC woke", { asleep: false }));
    powerMonitor.on("lock-screen", power("the screen was locked", {}));
    powerMonitor.on("unlock-screen", power("the screen was unlocked", {}));
    const last = before?.at;
    if (process.platform === "win32" && typeof last === "number") setTimeout(() => void tellWindowsEvents(last), EVENTS_AFTER_MS).unref();
  });
  return log;
}

function readMark(file: string): RunMark {
  try {
    return parseMark(fs.readFileSync(file, "utf8"));
  } catch {
    return {};
  }
}

/** Sends the log's new lines: when the link is ready, and every {@link UPLOAD_MS} after, until the person is signed out. */
export class LogUpload {
  private timer: NodeJS.Timeout | null = null;
  private sending = false;

  constructor(
    private readonly log: AppLog,
    private readonly api: Pick<QuringApi, "postJson">,
    private readonly device: string,
  ) {}

  start(user: string): void {
    this.log.claim(user);
    if (!this.timer) {
      this.timer = setInterval(() => void this.send(), UPLOAD_MS);
      this.timer.unref();
    }
    void this.send();
  }

  stop(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.log.release();
  }

  private async send(): Promise<void> {
    if (this.sending) return;
    this.sending = true;
    try {
      for (let batch = this.log.nextBatch(); batch; batch = this.log.nextBatch()) {
        await this.api.postJson("/relay/app-log", { user: batch.user, device: this.device, lines: batch.lines });
        this.log.taken(batch);
      }
    } catch (e) {
      // Sent again next time. Said once: the same message again is only counted.
      this.log.write("WARN", "[log] not sent:", errorText(e));
    } finally {
      this.sending = false;
    }
  }
}
