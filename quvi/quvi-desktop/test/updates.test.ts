import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { IDLE_SEC, LOOK_EVERY_MS } from "../src/core/idleUpdate";
import type { UpdateWaiting } from "@contracts/native";
import type { UpdateButton } from "../src/core/updateButton";

// A Windows app that has received a version: when it goes in by itself, and what the log says while it does not.

const pc = vi.hoisted(() => ({ idle: 0, front: true, on: new Map<string, (info: { version: string; releaseNotes?: string; message?: string }) => void>(), installed: 0, checks: 0, focused: [] as (() => void)[] }));
vi.mock("electron", () => ({
  app: { isPackaged: true, getVersion: () => "0.5.0", once: () => {}, on: (name: string, cb: () => void) => void (name === "browser-window-focus" && pc.focused.push(cb)) },
  BrowserWindow: { getFocusedWindow: () => (pc.front ? {} : null) },
  powerMonitor: { getSystemIdleTime: () => pc.idle, on: () => {} },
}));
vi.mock("electron-updater", () => ({
  autoUpdater: {
    setFeedURL: () => {},
    on: (name: string, cb: (info: { version: string }) => void) => pc.on.set(name, cb),
    checkForUpdates: async () => (pc.checks++, pc.on.get("update-downloaded")!({ version: "0.5.1" })),
    quitAndInstall: () => pc.installed++,
  },
}));
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example" }));
const showMessage = vi.hoisted(() => vi.fn<(o: { detail?: string }) => Promise<number>>(async () => 0));
vi.mock("../src/main/message", () => ({ showMessage }));
vi.mock("../src/main/receivedUpdate", () => ({ readReceived: () => null, writeReceived: () => true }));
vi.mock("../src/main/macUpdater", () => ({ MacUpdater: class {}, Refused: class extends Error {} }));
const { Updates } = await import("../src/main/updates");

const platform = Object.getOwnPropertyDescriptor(process, "platform")!;
let log: string[];
beforeEach(() => {
  vi.useFakeTimers();
  Object.defineProperty(process, "platform", { value: "win32" });
  log = [];
  vi.spyOn(console, "log").mockImplementation((m: string) => void log.push(m));
  pc.idle = 0;
  pc.front = true;
  pc.installed = 0;
  pc.focused.length = 0;
  showMessage.mockClear();
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
  Object.defineProperty(process, "platform", platform);
});

async function received(open: string[], said: (UpdateWaiting | null)[] = [], every?: number, buttons: (UpdateButton | null)[] = []) {
  return (await app(open, said, every, buttons)).pass;
}

async function app(open: string[], said: (UpdateWaiting | null)[] = [], every?: number, buttons: (UpdateButton | null)[] = []) {
  const host = {
    signedIn: () => true, open: async () => open, waits: () => false, keep: async () => true, forget: () => {}, leaving: () => {}, changed: (w: UpdateWaiting | null) => void said.push(w), button: (b: UpdateButton | null) => void buttons.push(b),
    calls: () => 0, hold: () => {}, overdue: () => true,
  };
  const u = new Updates({ sessionCookie: async () => "c" } as never, {} as never, host, null);
  u.start();
  await u.check();
  if (every !== undefined) u.checkEvery(every);
  pc.checks = 0;
  return { u, pass: (minutes: number) => vi.advanceTimersByTimeAsync(minutes * LOOK_EVERY_MS) };
}

describe("a version received", () => {
  it("★ goes in once the person is away and nothing is open, and not before", async () => {
    const pass = await received([]);
    await pass(3);
    expect(pc.installed).toBe(0);
    pc.idle = IDLE_SEC;
    await pass(1);
    expect(pc.installed).toBe(1);
    expect(log[0]).toBe("[updates] 0.5.1 received, waiting to go in");
    expect(log.at(-1)).toBe("[updates] restarting into 0.5.1, by itself");
  });

  it("★ waits for what is open, says once what it is, and goes in when that is over", async () => {
    const open = ["열린 터미널 1개"];
    const pass = await received(open);
    pc.idle = IDLE_SEC;
    await pass(15);
    expect(pc.installed).toBe(0);
    expect(log.slice(1)).toEqual(["[updates] 0.5.0 runs, 0.5.1 has waited 0.0h and does not go in by itself now: 열린 터미널 1개"]);
    open.length = 0;
    await pass(1);
    expect(pc.installed).toBe(1);
  });

  it("★ goes in within minutes of the person turning to another program", async () => {
    const pass = await received([]);
    await pass(30);
    expect(pc.installed).toBe(0);
    pc.front = false;
    await pass(3);
    expect(pc.installed).toBe(1);
  });

  it("★ tells the person what it waits for, once per change", async () => {
    const open = ["열린 터미널 1개", "보내지 않은 글"];
    const said: (UpdateWaiting | null)[] = [];
    const pass = await received(open, said);
    await pass(3);
    pc.front = false;
    await pass(5);
    expect(said).toEqual([
      { version: "0.5.1", holds: [] },
      { version: "0.5.1", holds: ["열린 터미널 1개", "보내지 않은 글", "이 앱의 창을 쓰는 중"] },
      { version: "0.5.1", holds: ["열린 터미널 1개", "보내지 않은 글"] },
    ]);
  });

  it.each([[undefined, 12], [10, 6], [0, 12], [1.5, 12]])("★ is looked for every five minutes, or as often as the server says (%s)", async (every, times) => {
    const pass = await received(["열린 터미널 1개"], [], every);
    await pass(60);
    expect(pc.checks).toBe(times);
  });
});

// Rule: SHL-C29
describe("the button on the title bar", () => {
  const come = (version: string, releaseNotes?: string) => pc.on.get("update-available")!({ version, ...(releaseNotes ? { releaseNotes } : {}) });
  const down = (version: string, releaseNotes?: string) => pc.on.get("update-downloaded")!({ version, ...(releaseNotes ? { releaseNotes } : {}) });

  it("★ stands once a version is received, and a press restarts into it without a question when nothing is open", async () => {
    const buttons: (UpdateButton | null)[] = [];
    const { u } = await app([], [], undefined, buttons);
    expect(buttons).toEqual([{ version: "0.5.1", changes: [], phase: "ready" }]);
    await u.restartNow();
    expect([buttons.at(-1)?.phase, pc.installed]).toEqual(["restarting", 1]);
    expect(showMessage).not.toHaveBeenCalled();
  });

  it("★ asks first what would end, and stays when the answer is no", async () => {
    const buttons: (UpdateButton | null)[] = [];
    const { u } = await app(["열린 터미널 1개"], [], undefined, buttons);
    showMessage.mockResolvedValueOnce(1);
    await u.restartNow();
    expect(showMessage.mock.calls[0]![0].detail).toBe("· 열린 터미널 1개");
    expect([u.button()?.phase, pc.installed]).toEqual(["ready", 0]);
  });

  it("★ is one button for the newest: it stays while a newer version comes, and a press meanwhile goes into that one", async () => {
    const buttons: (UpdateButton | null)[] = [];
    const { u } = await app([], [], undefined, buttons);
    come("0.5.2", JSON.stringify(["새 문장"]));
    expect(buttons.at(-1)).toEqual({ version: "0.5.2", changes: ["새 문장"], phase: "ready" });
    await u.restartNow();
    expect([buttons.at(-1)?.phase, pc.installed]).toEqual(["coming", 0]);
    down("0.5.2");
    await vi.advanceTimersByTimeAsync(0);
    expect([buttons.at(-1)?.version, buttons.at(-1)?.phase, pc.installed]).toEqual(["0.5.2", "restarting", 1]);
    expect(buttons).not.toContain(null);
  });

  it("goes when the newer version did not come, and says so to who had pressed", async () => {
    const { u } = await app([]);
    come("0.5.2");
    await u.restartNow();
    vi.spyOn(console, "warn").mockImplementation(() => {});
    pc.on.get("error")!({ version: "", message: "net::ERR" });
    expect(u.button()).toBeNull();
    expect(showMessage).toHaveBeenCalledTimes(1);
  });

  it("★ is looked for as the person comes back to a window, once a minute at most", async () => {
    const { pass } = await app(["열린 터미널 1개"]);
    const focus = () => pc.focused.forEach((cb) => cb());
    focus();
    expect(pc.checks).toBe(0);
    await pass(2);
    focus();
    focus();
    await vi.advanceTimersByTimeAsync(0);
    expect(pc.checks).toBe(1);
  });
});
