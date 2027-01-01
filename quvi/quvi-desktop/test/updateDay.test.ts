import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { KEPT_QUIET_MS, LATE_MS, LOOK_EVERY_MS } from "../src/core/idleUpdate";
import { KeptConnections } from "../src/core/keptConnections";

// 2026-12-28: a person whose agents used this PC all day stayed on 0.4.1 for half a day after newer versions were out. A day is
// played minute by minute: within it the version goes in without a press, and no call, terminal or text is lost for it.

const pc = vi.hoisted(() => ({
  idle: 0, front: true, installed: 0,
  updater: new Map<string, (info: { version: string }) => void>(), app: new Map<string, () => void>(), power: new Map<string, () => void>(),
}));
vi.mock("electron", () => ({
  app: { isPackaged: true, getVersion: () => "0.5.0", once: () => {}, on: (n: string, cb: () => void) => pc.app.set(n, cb) },
  BrowserWindow: { getFocusedWindow: () => (pc.front ? {} : null) },
  powerMonitor: { getSystemIdleTime: () => pc.idle, on: (n: string, cb: () => void) => pc.power.set(n, cb) },
}));
vi.mock("electron-updater", () => ({
  autoUpdater: {
    setFeedURL: () => {},
    on: (n: string, cb: (info: { version: string }) => void) => pc.updater.set(n, cb),
    checkForUpdates: async () => pc.updater.get("update-downloaded")!({ version: "0.5.1" }),
    quitAndInstall: () => pc.installed++,
  },
}));
vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://quring.example" }));
vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));
vi.mock("../src/main/macUpdater", () => ({ MacUpdater: class {}, Refused: class extends Error {} }));
vi.mock("../src/main/receivedUpdate", () => ({ readReceived: () => null, writeReceived: () => true }));
const { Updates } = await import("../src/main/updates");

const platform = Object.getOwnPropertyDescriptor(process, "platform")!;
beforeEach(() => {
  vi.useFakeTimers();
  Object.defineProperty(process, "platform", { value: "win32" });
  Object.assign(pc, { idle: 0, front: true, installed: 0 });
  vi.spyOn(console, "log").mockImplementation(() => {});
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
  Object.defineProperty(process, "platform", platform);
});

interface Day {
  /** A call of `sec` seconds begins every `every` seconds. */
  calls?: { every: number; sec: number };
  open?: string[];
  /** The person at `minute`. */
  person(minute: number): { idle: number; front: boolean };
}

/** The minute the version went in, or null; the calls under way at that moment; how often the agent was told. */
async function play(day: Day, minutes = 24 * 60) {
  const kept = new KeptConnections<{ close(): void }>();
  const key = { conversation: "c", kind: "fleet" as const, host: "h" };
  await kept.get(key, "s", async () => ({ close() {} }));
  const calls = { running: 0, held: false, waiting: 0 };
  const told: string[] = [];
  const begin = () => {
    if (calls.held) return void calls.waiting++;
    calls.running++;
    kept.used(key);
    setTimeout(() => (calls.running--, kept.used(key)), day.calls!.sec * 1000);
  };
  const beginning = day.calls ? setInterval(begin, day.calls.every * 1000) : undefined;
  const u = new Updates({ sessionCookie: async () => "c" } as never, {} as never, {
    signedIn: () => true, waits: () => false, keep: async () => true, forget() {}, leaving() {}, changed() {}, button() {},
    open: async (but) => [
      ...(day.open ?? []),
      ...(!but?.calls && calls.running > 0 ? ["calls"] : []),
      ...(!but?.kept && kept.inUse(KEPT_QUIET_MS) > 0 ? ["kept"] : []),
    ],
    calls: () => calls.running,
    hold: (on) => {
      calls.held = on;
      if (!on) for (; calls.waiting > 0; calls.waiting--) begin();
    },
    overdue: (_v, _s, why) => (told.push(why), true),
  }, null);
  u.start();
  await u.check();
  for (let m = 0; m < minutes; m++) {
    Object.assign(pc, day.person(m));
    await vi.advanceTimersByTimeAsync(LOOK_EVERY_MS);
    if (pc.installed > 0) return (clearInterval(beginning), { at: m, running: calls.running, told });
  }
  clearInterval(beginning);
  return { at: null, running: calls.running, told };
}

/** At the PC all day: ten minutes in the app, twenty in another program, and an hour away at noon. */
const atWork = (m: number) => (m >= 240 && m < 300 ? { idle: (m - 240) * 60, front: false } : { idle: 20, front: m % 30 < 10 });

describe("a day of a person whose agents never stop", () => {
  it("★ goes in while they work in another program, and cuts no call", async () => {
    const r = await play({ calls: { every: 50, sec: 30 }, person: atWork });
    expect(r.at).toBeLessThan(60);
    expect(r.running).toBe(0);
    expect(r.told).toEqual([]);
  });

  it("★ goes in between calls that overlap: new ones wait with the server while those running end", async () => {
    const r = await play({ calls: { every: 20, sec: 45 }, person: atWork });
    expect(r.at).toBeLessThan(60);
    expect(r.running).toBe(0);
  });

  it("goes in within the day with nobody at the PC", async () => {
    const r = await play({ calls: { every: 60, sec: 40 }, person: (m) => ({ idle: m * 60, front: true }) });
    expect(r.at).not.toBeNull();
    expect(r.running).toBe(0);
  });

  it("goes in within the day with the app in front all day, at a pause", async () => {
    const r = await play({ calls: { every: 60, sec: 40 }, person: (m) => ({ idle: m % 60 < 4 ? 60 * (m % 60) + 20 : 20, front: true }) });
    expect(r.at).toBeGreaterThanOrEqual(LATE_MS / LOOK_EVERY_MS - 1);
    expect(r.running).toBe(0);
  });

  it("★ never ends a command that runs for hours, and takes up the calls it held meanwhile", async () => {
    const r = await play({ calls: { every: 3 * 3600, sec: 9 * 3600 }, person: (m) => (m < 200 ? { idle: 5, front: true } : atWork(m)) });
    expect(r.at === null || r.running === 0).toBe(true);
    expect(r.running).toBeGreaterThan(0);
  });

  it("★ leaves an open terminal alone however long, and tells the agent once after most of a day", async () => {
    const r = await play({ open: ["열린 터미널 1개"], person: atWork }, 48 * 60);
    expect(r.at).toBeNull();
    expect(r.told).toHaveLength(1);
  });

  // The app in front for three hours, asleep for eighteen, then somebody types for ten minutes and pauses.
  const slept = (m: number) => {
    if (m === 180) {
      vi.setSystemTime(Date.now() + 18 * 3600_000);
      pc.power.get("resume")!();
    }
    return { idle: m < 190 ? 5 : (m - 190) * 60, front: true };
  };

  it("★ tells nobody that the person is at a PC just woken: nothing of theirs is in the way, and it goes in at the next pause", async () => {
    const r = await play({ person: slept }, 200);
    expect(r.at).toBeGreaterThanOrEqual(190);
    expect(r.told).toEqual([]);
  });

  it("★ still tells of an open terminal after that wake, by its name", async () => {
    const r = await play({ open: ["열린 터미널 1개"], person: slept }, 200);
    expect(r.at).toBeNull();
    expect(r.told).toEqual(["열린 터미널 1개"]);
  });
});
