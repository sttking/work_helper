import type { ChildProcess } from "node:child_process";
import { EventEmitter } from "node:events";
import { PassThrough } from "node:stream";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { motorTimes, parseMotorTurn } from "../src/core/cameraMove";
import { CameraMotor } from "../src/main/pcUse/cameraMotor";

const spawned = vi.hoisted(() => vi.fn());
vi.mock("node:child_process", () => ({ spawn: spawned }));

class Program extends EventEmitter {
  stdin = new PassThrough();
  stdout = new PassThrough();
  told = false;
  killed = false;
  constructor(readonly args: string[]) {
    super();
    this.stdin.on("finish", () => (this.told = true));
  }
  kill(): void {
    this.killed = true;
    this.ends("");
  }
  ends(line: string): void {
    this.stdout.end(line);
    setTimeout(() => this.emit("close"), 0);
  }
}
const begun: Program[] = [];
const motor = (): CameraMotor =>
  new CameraMotor((args) => {
    const p = new Program(args);
    begun.push(p);
    return p as unknown as ChildProcess;
  });
const LEFT = { pan: -750, tilt: 0 };
const ran = (stopped: boolean): string => JSON.stringify({ pan: { ms: 756, started: true, stopped }, tilt: null });

/**
 * invariant: a camera that only starts and stops is told to stop however its turn ends, and the turn is told by its time.
 *
 * Rule: PCU-I11
 */
describe("a camera with only a motor", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    begun.length = 0;
  });
  afterEach(() => void vi.useRealTimers());

  it("is turned only where the browser cannot, for a time that grows with the degrees", () => {
    const move = { pan: -30, tilt: 10, zoom: 50 };
    expect(motorTimes(move, ["pan"])).toEqual(LEFT);
    expect(motorTimes(move, ["zoom"])).toBeNull();
    expect(motorTimes({ pan: 1e9, tilt: null, zoom: null }, ["pan"])).toEqual({ pan: 9_000, tilt: 0 });
  });

  it("is told by the time it ran, with no angle", async () => {
    const turn = motor().turn("Cam (046d:0837)", LEFT);
    expect(begun[0]!.args).toEqual(["turn", "Cam (046d:0837)", "-750", "0"]);
    begun[0]!.ends(ran(true));
    await vi.runAllTimersAsync();
    expect(await turn).toEqual({ turnedFor: { pan: { way: "left", seconds: 0.8 } }, failed: null, notStopped: false });
    expect(begun).toHaveLength(1);
  });

  it("★ is told to stop by a second program when the first broke off or its stop was not taken", async () => {
    for (const [line, stopped] of [["", true], [ran(false), true], ["", false]] as const) {
      begun.length = 0;
      const turn = motor().turn("Cam", LEFT);
      begun[0]!.ends(line);
      await vi.advanceTimersByTimeAsync(1);
      expect(begun[1]!.args).toEqual(["stop", "Cam"]);
      begun[1]!.ends(JSON.stringify({ stopped }));
      await vi.runAllTimersAsync();
      expect((await turn).notStopped).toBe(!stopped);
    }
  });

  it("★ hears at once that the picture was stopped, and is not killed while it turns", async () => {
    const one = motor();
    const turn = one.turn("Cam", LEFT);
    const halted = one.halt();
    await vi.advanceTimersByTimeAsync(1);
    expect(begun[0]).toMatchObject({ told: true, killed: false });
    begun[0]!.ends(ran(true));
    await vi.runAllTimersAsync();
    await Promise.all([halted, turn]);
    expect(begun).toHaveLength(1);
  });

  it("★ is stopped by another program when the first hangs", async () => {
    const one = motor();
    const turn = one.turn("Cam", LEFT);
    const halted = one.halt();
    await vi.advanceTimersByTimeAsync(3_001);
    expect(begun[1]!.args[0]).toBe("stop");
    expect(begun[0]!.killed).toBe(false);
    begun[1]!.ends('{"stopped":true}');
    await vi.advanceTimersByTimeAsync(1);
    await halted;
    expect(begun[0]!.killed).toBe(true);
    await vi.advanceTimersByTimeAsync(1);
    begun[2]!.ends('{"stopped":true}');
    await vi.runAllTimersAsync();
    expect((await turn).failed).toBe("silent");
  });

  it("★ says when the picture ends whether the camera took the stop, also of a turn that was over before", async () => {
    for (const stopped of [true, false]) {
      begun.length = 0;
      const one = motor();
      const turn = one.turn("Cam", LEFT);
      begun[0]!.ends(ran(false));
      await vi.advanceTimersByTimeAsync(1);
      begun[1]!.ends(JSON.stringify({ stopped }));
      await vi.runAllTimersAsync();
      await turn;
      const halted = one.halt();
      await vi.runAllTimersAsync();
      expect(await halted).toBe(stopped);
      // The next picture turned nothing, and is told nothing of this one.
      expect(await one.halt()).toBe(true);
    }
  });

  it("★ says so too when the first hangs and the second's stop is not taken", async () => {
    const one = motor();
    void one.turn("Cam", LEFT);
    const halted = one.halt();
    await vi.advanceTimersByTimeAsync(3_001);
    begun[1]!.ends('{"stopped":false}');
    await vi.advanceTimersByTimeAsync(1);
    expect(await halted).toBe(false);
  });

  it("★ runs both programs detached, for Windows ends the others with the app before they send the stop", async () => {
    vi.stubGlobal("process", Object.assign(Object.create(process), { resourcesPath: "/app" }));
    spawned.mockImplementation((_file: string, args: string[]) => {
      const p = new Program(args);
      begun.push(p);
      return p;
    });
    const turn = new CameraMotor().turn("Cam", LEFT);
    begun[0]!.ends("");
    await vi.advanceTimersByTimeAsync(1);
    begun[1]!.ends('{"stopped":true}');
    await vi.runAllTimersAsync();
    await turn;
    expect(spawned.mock.calls.map(([, args, opts]) => [args[0], opts.detached, opts.stdio[0]])).toEqual([
      ["turn", true, "pipe"],
      ["stop", true, "pipe"],
    ]);
    vi.unstubAllGlobals();
  });

  it("tells one it cannot tell apart, and one without the motor", () => {
    expect(parseMotorTurn('{"failed":"which"}', LEFT)).toMatchObject({ failed: "which", turnedFor: {} });
    expect(parseMotorTurn('{"pan":null,"tilt":null}', LEFT)).toEqual({ turnedFor: {}, failed: null, notStopped: false });
    for (const broken of ["", "null", "{}", "[1"]) expect(parseMotorTurn(broken, LEFT)).toBeNull();
  });
});
