import { describe, expect, it } from "vitest";
import { chance, endsWithRestart, IDLE_SEC, IdleClock, type Kept, LATE_MS, LOOK_EVERY_MS, onScreen, type OpenNow, readKept, restartsByItself } from "../src/core/idleUpdate";

// The app restarts by itself only while nobody is there and nothing would end with it, and a version that did not go in is not
// tried by itself again. A wrong answer here loses a person's text or restarts their app under them.

describe("how long the person has been away", () => {
  const clock = () => {
    const pc = { at: 1_000_000_000, idle: 0 };
    return { pc, idle: new IdleClock(() => pc.idle, () => pc.at) };
  };

  it("is the PC's own idle time while the PC is awake", () => {
    const { pc, idle } = clock();
    for (let i = 0; i < 12; i++) {
      pc.at += LOOK_EVERY_MS;
      pc.idle += LOOK_EVERY_MS / 1000;
      idle.look();
    }
    expect(idle.idleSec()).toBe(720);
    expect(idle.idleSec()).toBeGreaterThan(IDLE_SEC);
  });

  it("does not count a night's sleep, though the wake event never came", () => {
    const { pc, idle } = clock();
    idle.look();
    pc.at += 8 * 3600_000;
    pc.idle = 8 * 3600;
    expect(idle.look()).toBe(0);
    pc.at += LOOK_EVERY_MS;
    pc.idle += 60;
    expect(idle.look()).toBe(60);
  });

  it("starts again at a wake that came between two looks", () => {
    const { pc, idle } = clock();
    idle.look();
    pc.at += 90_000;
    pc.idle = 5000;
    idle.woke();
    pc.at += 10_000;
    expect(idle.look()).toBe(10);
  });
});

describe("where the person is", () => {
  const here = { idle: 5, locked: 0, aside: 0 };

  it("lets a new version in only while they are away: ten minutes without input, or a minute behind a locked screen", () => {
    expect(chance(here, 0)).toBeNull();
    expect(chance({ ...here, idle: 599 }, 0)).toBeNull();
    expect(chance({ ...here, idle: 600 }, 0)).toEqual({ minds: true });
    expect(chance({ ...here, locked: 60 }, 0)).toEqual({ minds: true });
  });

  it("★ lets it in beside another program after two minutes, and never under the person who has the app in front and types", () => {
    expect(chance({ ...here, aside: 119 }, 0)).toBeNull();
    expect(chance({ ...here, aside: 120 }, 0)).toEqual({ minds: false });
    expect(chance({ ...here, idle: 120 }, LATE_MS - 1)).toBeNull();
    expect(chance({ ...here, idle: 120 }, LATE_MS)).toEqual({ minds: false });
    expect(chance({ ...here, idle: 119 }, LATE_MS)).toBeNull();
  });

  it("counts neither a lock nor another program in front from before a sleep", () => {
    const pc = { at: 0 };
    const clock = new IdleClock(() => 0, () => pc.at);
    clock.locks(true);
    clock.front(false);
    clock.look();
    pc.at = 8 * 3600_000;
    clock.look();
    expect(clock.presence()).toMatchObject({ locked: 0, aside: 0 });
    pc.at += 60_000;
    expect(clock.presence()).toMatchObject({ locked: 60, aside: 60 });
    clock.locks(false);
    clock.front(true);
    expect(clock.presence()).toMatchObject({ locked: 0, aside: 0 });
  });
});

it("★ never restarts by itself on macOS, where the keychain may ask the new version with nobody there to answer", () => {
  expect(restartsByItself("darwin")).toBe(false);
  expect(restartsByItself("win32")).toBe(true);
});

describe("what a restart would end", () => {
  const nothing: OpenNow = {
    calls: 0, terminals: 0, transfers: 0, kept: 0, throughPc: 0, downloads: 0, secrets: 0, windows: 0, unsent: false, sound: false, extension: [],
  };

  it("is nothing when nothing is open", () => expect(endsWithRestart(nothing)).toEqual([]));

  it("names every single thing that is open", () => {
    for (const key of ["calls", "terminals", "transfers", "kept", "throughPc", "downloads", "secrets", "windows"] as const) {
      expect(endsWithRestart({ ...nothing, [key]: 1 }), key).toHaveLength(1);
    }
    expect(endsWithRestart({ ...nothing, unsent: true })).toHaveLength(1);
    expect(endsWithRestart({ ...nothing, sound: true })).toHaveLength(1);
    expect(endsWithRestart({ ...nothing, extension: ["배포 1개"] })).toEqual(["배포 1개"]);
  });
});

describe("what the last run left", () => {
  const at = 1_000_000_000_000;
  const kept: Kept = {
    to: "0.4.1",
    at,
    asked: false,
    session: "s",
    view: { state: "hidden", maximized: false, bounds: { x: 0, y: 0, width: 900, height: 640 }, url: "https://quring.example/session/a", windows: [] },
  };
  const raw = JSON.stringify(kept);

  it("comes back whole in the version it was kept for", () => {
    expect(readKept(raw, "0.4.1", at + 40_000)).toEqual({ kept, failed: null });
  });

  it("still comes back from what an older app kept, which also names the tabs of a browser the app no longer has", () => {
    const older = JSON.stringify({ ...kept, view: { ...kept.view, tabs: ["https://quring.example/session/b"] } });
    expect(readKept(older, "0.4.1", at + 40_000)).toEqual({ kept, failed: null });
  });

  it("still brings the person back when the version did not go in, and names the version", () => {
    expect(readKept(raw, "0.4.0", at + 40_000)).toEqual({ kept, failed: "0.4.1" });
  });

  it("is not a start hours later — the sign-in is not brought back then", () => {
    expect(readKept(raw, "0.4.1", at + 3 * 3600_000)).toEqual({ kept: null, failed: null });
    expect(readKept(raw, "0.4.1", at - 60_000).kept).toBeNull();
  });

  it("is nothing when there is no file or it cannot be read", () => {
    for (const bad of [null, "", "{", "null", "[]", "{}", JSON.stringify({ ...kept, view: { ...kept.view, bounds: { x: 0, y: 0, width: 0, height: 0 } } })]) {
      expect(readKept(bad, "0.4.1", at), String(bad)).toEqual({ kept: null, failed: null });
    }
  });
});

it("a window is put back only where a screen still is", () => {
  const screens = [{ x: 0, y: 0, width: 1920, height: 1080 }];
  expect(onScreen({ x: 100, y: 100, width: 900, height: 640 }, screens)).toBe(true);
  expect(onScreen({ x: 2000, y: 100, width: 900, height: 640 }, screens)).toBe(false);
  expect(onScreen({ x: 1890, y: 100, width: 900, height: 640 }, screens)).toBe(false);
});
