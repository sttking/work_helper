// The camera of this PC, on only while a picture is taken (PCU-I2). The page that takes it is the small window the person sees
// meanwhile: Chromium turns a camera only for a page that is visible, and what is on cannot then be without its sign.
import path from "node:path";
import { BrowserWindow, ipcMain, type IpcMainEvent, type IpcMainInvokeEvent, powerMonitor, screen, session, systemPreferences } from "electron";
import type { MotorAxis } from "../../core/cameraMove";
import { cornerBounds } from "../../core/panel";
import type { Move } from "../../core/pcUse";
import { say } from "../../core/i18n";
import { type CameraDone, CameraChannel, type CameraJob, type Photo } from "../../shared/camera";
import { pageWords } from "../language";
import { GoesOn, Refused, RefusedByPerson } from "../relay/callKinds";
import { CameraMotor } from "./cameraMotor";

/** Its own session: the console's and the other pages' never get a camera. */
const PARTITION = "pc-camera";
const HEIGHT = 330;
/** A driver that never answers must not hold the camera. */
const MOST_MS = 40_000;
/** Long enough to read that the picture was taken and the camera is off. */
const TOLD_MS = 1_500;

interface Doing {
  win: BrowserWindow;
  job: CameraJob;
  /** The page gets its job, and so turns the camera on, only after this. */
  shown: Promise<void>;
  end(r: CameraDone | "stopped" | "silent" | "lost"): void;
}

const WHY = (name: string): string => {
  if (name === "gone") return say("camera.gone");
  if (name === "NotAllowedError") return say("camera.systemRefuses");
  if (name === "NotReadableError" || name === "AbortError") return say("camera.inUse");
  return say("camera.failed", { name });
};

export class Camera {
  private doing: Doing | null = null;
  private chain: Promise<unknown> = Promise.resolve();
  private ready = false;

  constructor(private readonly motor: CameraMotor | null = CameraMotor.offered() ? new CameraMotor() : null) {}

  /** The names of the cameras; none is turned on. */
  async names(): Promise<string[]> {
    const r = await this.inTurn({ do: "list" });
    return "names" in r ? r.names : [];
  }

  /** `mayStart` throws when the picture is no longer to be taken: asked once its turn has come, before anything is turned on. */
  async photo(camera: string, conversation: string, move: Move, mayStart: () => void): Promise<Photo> {
    const r = await this.inTurn({ do: "photo", camera, conversation, move }, () => {
      mayStart();
      // The window opens behind a locked screen all the same, and nobody would see that the camera is on.
      if (powerMonitor.getSystemIdleState(1) === "locked") throw new Refused(say("camera.locked"));
    });
    if (!("photo" in r)) throw new Refused(say("camera.failed", { name: "?" }));
    return r.photo;
  }

  /** Ends the picture under way; the camera goes off with its window. */
  stop(): void {
    this.doing?.end("stopped");
  }

  private inTurn(job: CameraJob, first: () => void = () => undefined): Promise<CameraDone> {
    const turn = this.chain.then(() => {
      first();
      return this.run(job);
    });
    this.chain = turn.catch(() => undefined);
    return turn;
  }

  private install(): void {
    if (this.ready) return;
    this.ready = true;
    const ses = session.fromPartition(PARTITION);
    const mine = (id: number | undefined): boolean => id !== undefined && id === this.doing?.win.webContents.id;
    // The check for turning comes as `media` with no type of media beside it.
    ses.setPermissionCheckHandler((wc, permission, _origin, details) => permission === "media" && mine(wc?.id) && details.mediaType !== "audio");
    ses.setPermissionRequestHandler((wc, permission, cb, details) => {
      const types = "mediaTypes" in details ? (details.mediaTypes ?? []) : [];
      cb(permission === "media" && mine(wc.id) && types.every((t) => t === "video"));
    });
    ses.webRequest.onBeforeRequest((details, cb) => cb({ cancel: !/^(file|devtools):/.test(details.url) }));
    const from = (e: IpcMainEvent | IpcMainInvokeEvent): Doing | null => (mine(e.sender.id) && e.senderFrame?.parent === null ? this.doing : null);
    ipcMain.handle(CameraChannel.job, async (e) => {
      const d = from(e);
      await d?.shown;
      return d?.job ?? null;
    });
    ipcMain.handle(CameraChannel.turn, (e, label: string, times: Record<MotorAxis, number>) => (from(e)?.job.do === "photo" ? (this.motor?.turn(label, times) ?? null) : null));
    ipcMain.on(CameraChannel.done, (e, r: CameraDone) => from(e)?.end(r));
    ipcMain.on(CameraChannel.stop, (e) => from(e)?.end("stopped"));
  }

  private async run(job: CameraJob): Promise<CameraDone> {
    this.install();
    const area = screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea;
    const win = new BrowserWindow({
      ...cornerBounds(area, HEIGHT),
      title: say("camera.title"),
      show: false,
      frame: false,
      resizable: false,
      minimizable: false,
      maximizable: false,
      fullscreenable: false,
      skipTaskbar: true,
      // The person goes on with what they type; the button still takes a press.
      focusable: false,
      alwaysOnTop: true,
      webPreferences: {
        session: session.fromPartition(PARTITION),
        preload: path.join(__dirname, "preload", "camera.js"),
        contextIsolation: true,
        sandbox: true,
        nodeIntegration: false,
        webviewTag: false,
        spellcheck: false,
        // Visible to Chromium also behind a full-screen window, where it would not turn the camera.
        backgroundThrottling: false,
      },
    });
    win.webContents.on("will-navigate", (e) => e.preventDefault());
    win.webContents.setWindowOpenHandler(() => ({ action: "deny" }));
    const shown = new Promise<void>((go) =>
      win.webContents.once("did-finish-load", () => {
        if (job.do === "photo") win.showInactive();
        go();
      }),
    );
    let timer: NodeJS.Timeout | undefined;
    const over = new Promise<CameraDone | "stopped" | "silent" | "lost">((end) => {
      this.doing = { win, job, shown, end };
      timer = setTimeout(() => end("silent"), MOST_MS);
      win.on("closed", () => end("lost"));
      win.webContents.on("render-process-gone", () => end("lost"));
    });
    void win.loadFile(path.join(__dirname, "static", "pc-camera.html"), { query: pageWords() }).catch(() => this.doing?.end("lost"));
    const r = await over;
    clearTimeout(timer);
    this.doing = null;
    // However it ended: the camera must not go on turning with nobody looking.
    const turnsOn = (await this.motor?.halt()) === false;
    const taken = typeof r === "object" && "photo" in r;
    setTimeout(() => !win.isDestroyed() && win.destroy(), taken ? TOLD_MS : 0);
    const why = this.brokenOff(r);
    if (why !== null && turnsOn) throw new GoesOn(`${why} ${say("camera.notStopped")}`);
    if (why !== null) throw r === "stopped" ? new RefusedByPerson(why) : new Refused(why);
    return r as CameraDone;
  }

  /** Null: it came to its end. */
  private brokenOff(r: CameraDone | "stopped" | "silent" | "lost"): string | null {
    if (r === "stopped") return say("camera.stopped");
    if (r === "silent" || r === "lost") return say("camera.silent");
    if ("failed" in r) return this.systemSaysNo() ? say("camera.systemRefuses") : WHY(r.failed);
    return null;
  }

  private systemSaysNo(): boolean {
    return process.platform === "win32" && ["denied", "restricted"].includes(systemPreferences.getMediaAccessStatus("camera"));
  }
}
