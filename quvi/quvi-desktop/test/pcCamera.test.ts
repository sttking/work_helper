import { beforeEach, describe, expect, it, vi } from "vitest";
import type { Move } from "../src/core/pcUse";
import type { CameraDone, CameraJob, Photo } from "../src/shared/camera";
import { say } from "../src/core/i18n";
import { GoesOn } from "../src/main/relay/callKinds";
import { pcCameraCalls } from "../src/main/relay/pcCameraCalls";

const pc = vi.hoisted(() => ({
  state: "active",
  handlers: new Map<string, (...a: unknown[]) => unknown>(),
  asks: {} as Record<"check" | "request", (...a: unknown[]) => unknown>,
  windows: [] as { webContents: { id: number }; loaded: () => void; destroyed: boolean }[],
}));

vi.mock("electron", () => {
  class BrowserWindow {
    destroyed = false;
    loaded: () => void = () => undefined;
    webContents = {
      id: pc.windows.length + 1,
      on: () => undefined,
      once: (_e: string, go: () => void) => void (this.loaded = go),
      setWindowOpenHandler: () => undefined,
    };
    constructor() {
      pc.windows.push(this);
    }
    on(): void {}
    showInactive(): void {}
    isDestroyed = (): boolean => this.destroyed;
    destroy = (): void => void (this.destroyed = true);
    loadFile = async (): Promise<void> => this.loaded();
  }
  const ses = {
    setPermissionCheckHandler: (fn: (...a: unknown[]) => unknown) => void (pc.asks.check = fn),
    setPermissionRequestHandler: (fn: (...a: unknown[]) => unknown) => void (pc.asks.request = fn),
    webRequest: { onBeforeRequest: () => undefined },
  };
  const hear = (name: string, fn: (...a: unknown[]) => unknown): void => void pc.handlers.set(name, fn);
  return {
    BrowserWindow,
    ipcMain: { handle: hear, on: hear },
    powerMonitor: { getSystemIdleState: () => pc.state },
    screen: { getCursorScreenPoint: () => ({ x: 0, y: 0 }), getDisplayNearestPoint: () => ({ workArea: { x: 0, y: 0, width: 1920, height: 1080 } }) },
    session: { fromPartition: () => ses },
    systemPreferences: { getMediaAccessStatus: () => "granted" },
  };
});
vi.mock("../src/main/language", () => ({ pageWords: () => ({}) }));
const { Camera } = await import("../src/main/pcUse/camera");

const still: Move = { pan: null, tilt: null, zoom: null };
const picture: CameraDone = { photo: { jpeg: new Uint8Array([0xff, 0xd8, 0xff]), width: 2, height: 1, points: {}, cannot: [], atEnd: [] } };
const settle = (): Promise<void> => new Promise((go) => setTimeout(go, 0));
const from = (n: number) => ({ sender: { id: pc.windows[n]!.webContents.id }, senderFrame: { parent: null } });
const jobOf = (n: number): Promise<CameraJob | null> => pc.handlers.get("camera:job")!(from(n)) as Promise<CameraJob | null>;
const answer = (n: number, r: CameraDone): void => void pc.handlers.get("camera:done")!(from(n), r);

/**
 * invariant: the camera is turned on only where its window can be seen, and only for a picture still wanted when its turn comes.
 * A window that was never made has turned on no camera.
 *
 * Rule: PCU-I1, PCU-I2
 */
describe("before the camera is turned on", () => {
  beforeEach(() => {
    pc.state = "active";
    pc.windows.length = 0;
    pc.handlers.clear();
  });

  it("★ takes no picture on a locked screen, and takes one once it is unlocked", async () => {
    const camera = new Camera();
    pc.state = "locked";
    await expect(camera.photo("Cam", "c", still, () => undefined)).rejects.toThrow();
    expect(pc.windows).toHaveLength(0);
    pc.state = "active";
    const taken = camera.photo("Cam", "c", still, () => undefined);
    await settle();
    expect(await jobOf(0)).toMatchObject({ do: "photo", camera: "Cam" });
    answer(0, picture);
    expect(await taken).toMatchObject({ width: 2 });
  });

  it("still tells the names of the cameras on a locked screen: none is turned on for that", async () => {
    pc.state = "locked";
    const names = new Camera().names();
    await settle();
    answer(0, { names: ["Cam"] });
    expect(await names).toEqual(["Cam"]);
  });

  it("★ leaves out a picture that was stopped while it waited behind another, and goes on with the next", async () => {
    const camera = new Camera();
    let stopped = false;
    const first = camera.photo("Cam", "a", still, () => undefined);
    const second = camera.photo("Cam", "b", still, () => {
      if (stopped) throw new Error("stopped");
    });
    const ends = Promise.allSettled([first, second]);
    await settle();
    stopped = true;
    camera.stop();
    expect((await ends).map((e) => e.status)).toEqual(["rejected", "rejected"]);
    expect(pc.windows).toHaveLength(1);
    const third = camera.photo("Cam", "c", still, () => undefined);
    await settle();
    answer(1, picture);
    expect(await third).toMatchObject({ width: 2 });
  });

  it("★ gives the page the camera and never the microphone, a camera's own among them", async () => {
    const taken = new Camera().photo("Cam", "c", still, () => undefined);
    await settle();
    const wc = { id: pc.windows[0]!.webContents.id };
    const asked = (mediaTypes: string[]): unknown => {
      let said: unknown;
      pc.asks.request(wc, "media", (yes: boolean) => (said = yes), { mediaTypes });
      return said;
    };
    expect([asked(["video"]), asked(["audio"]), asked(["video", "audio"])]).toEqual([true, false, false]);
    expect(pc.asks.check(wc, "media", "", { mediaType: "audio" })).toBe(false);
    answer(0, picture);
    await taken;
  });

  it("★ halts the camera's motor however the picture ends, and turns nothing for a page whose picture is over", async () => {
    const motor = { turn: vi.fn(async () => ({ turnedFor: {}, failed: null, notStopped: false })), halt: vi.fn(async () => true) };
    const camera = new Camera(motor as never);
    const turn = (n: number): unknown => pc.handlers.get("camera:turn")!(from(n), "Cam", { pan: 100, tilt: 0 });
    const taken = camera.photo("Cam", "c", still, () => undefined);
    await settle();
    await turn(0);
    expect(motor.turn).toHaveBeenCalledWith("Cam", { pan: 100, tilt: 0 });
    camera.stop();
    await expect(taken).rejects.toThrow();
    expect(motor.halt).toHaveBeenCalledTimes(1);
    expect(turn(0)).toBeNull();
    expect(motor.turn).toHaveBeenCalledTimes(1);
  });

  it("★ tells of a camera that did not take the stop however its picture was broken off, and of no other", async () => {
    for (const took of [true, false]) {
      for (const [end, why] of [
        [(c: InstanceType<typeof Camera>) => c.stop(), "camera.stopped"],
        [(_c: unknown, n: number) => answer(n, { failed: "gone" }), "camera.gone"],
      ] as const) {
        const camera = new Camera({ turn: vi.fn(), halt: async () => took } as never);
        const over = camera.photo("Cam", "c", still, () => undefined).catch((e: unknown) => e);
        await settle();
        end(camera, pc.windows.length - 1);
        const e = await over;
        expect(e instanceof GoesOn).toBe(!took);
        expect((e as Error).message).toBe(took ? say(why) : `${say(why)} ${say("camera.notStopped")}`);
      }
    }
  });
});

/**
 * invariant: a picture that came through and does not leave the PC still tells of a camera that did not take the stop.
 *
 * Rule: PCU-I11
 */
describe("a picture that does not go", () => {
  it.each([
    ["its grant ended", false, "camera.ended"],
    ["everything was stopped", true, "camera.stopped"],
  ] as const)("★ tells of the camera when %s", async (_when, cancelled, why) => {
    let held = true;
    const grant = { id: "g", thing: "camera", name: "Cam", scope: "conversation" };
    const calls = pcCameraCalls({
      able: true,
      names: async () => ["Cam"],
      photo: async () => {
        held = cancelled;
        return { ...(picture as { photo: Photo }).photo, motor: { turnedFor: {}, failed: null, notStopped: true, changed: false } };
      },
      stop: () => undefined,
      grant: async () => grant as never,
      grants: () => [],
      holds: () => held,
    });
    const c = {
      id: "1", domain: "", tool: "pc_camera_photo", conversation: { id: "s", title: "t" },
      args: {
        why: "w",
        about: { server: "https://chat.example.com", model: "m", viewers: [] },
        policy: {
          blocked: [], heldOnly: false, maxBytes: null, change: { readingOnly: false },
          grant: { scope: "conversation", subfolders: true, standingAllowed: true, standingDays: null },
          look: { words: [], labels: [], forms: [], unreadable: "ask" },
        },
      },
      createdAt: "", expiresAt: new Date(Date.now() + 60_000).toISOString(),
    } as never;
    const run = calls.run(c, await calls.prepare(c), { cancelled, onCancel: () => undefined } as never);
    await expect(run).rejects.toThrow(`${say(why)} ${say("camera.notStopped")}`);
    await expect(run).rejects.toBeInstanceOf(GoesOn);
  });
});
