import type { ChildProcess } from "node:child_process";
import { EventEmitter } from "node:events";
import vm from "node:vm";
import { describe, expect, it, vi } from "vitest";
import { parseVoiceKey } from "../src/core/voiceKey";
import { MODIFIERS_SCRIPT, watchModifiers } from "../src/main/macModifiers";

// boundary: macOS's own osascript reads the four modifiers. The script runs here with a stand-in for macOS, so its logic is checked and
// not that macOS answers so.
// Rule: SHL-C24

const CTRL = 1 << 18, SHIFT = 1 << 17, META = 1 << 20;

/** What the script writes, and how often it waits, while macOS gives `states` one after another. */
function run(want: number, states: number[]) {
  const out: string[] = [];
  let waits = 0;
  const text = (s: string) => ({ dataUsingEncoding: () => s });
  const $ = Object.assign(text, {
    NSEvent: { get modifierFlags() { return states.length > 1 ? states.shift() : states[0]; } },
    NSFileHandle: { fileHandleWithStandardOutput: { writeData: (s: string) => out.push(s) } },
    NSThread: { sleepForTimeInterval: () => void waits++ },
    NSUTF8StringEncoding: 4,
  });
  vm.runInNewContext(`${MODIFIERS_SCRIPT}\nrun(["${want}"])`, { ObjC: { import: () => undefined }, $ });
  return { out, waits };
}

describe("the script", () => {
  it("says that they are down, and ends when the first of them is let go", () => {
    // 256 and the like: macOS also tells which side a key is on.
    expect(run(CTRL | SHIFT, [CTRL | SHIFT | 256, CTRL | SHIFT, CTRL | SHIFT, CTRL])).toEqual({ out: ["down\n"], waits: 2 });
  });

  it("says nothing when they are up already", () => {
    expect(run(CTRL | SHIFT, [SHIFT])).toEqual({ out: [], waits: 0 });
  });
});

describe("the watch", () => {
  const start = (key = "Ctrl+Shift+X") => {
    const child = Object.assign(new EventEmitter(), { stdout: new EventEmitter(), kill: vi.fn() });
    const args: string[][] = [];
    const seen: boolean[] = [];
    const stop = watchModifiers(parseVoiceKey(key)!, (d) => seen.push(d), (a) => (args.push(a), child as unknown as ChildProcess));
    return { child, args, seen, stop };
  };

  it("asks for the key's own modifiers, and tells of them down and let go once", () => {
    const { child, args, seen } = start();
    expect(args[0]!.at(-1)).toBe(String(CTRL | SHIFT));
    child.stdout.emit("data", "down\n");
    child.emit("close", 0);
    expect(seen).toEqual([true, false]);
  });

  it("of a key with Meta alone, asks for Meta alone", () => {
    expect(start("Meta+E").args[0]!.at(-1)).toBe(String(META));
    expect(run(META, [META | 8, META, 0])).toEqual({ out: ["down\n"], waits: 1 });
  });

  it("an osascript that does not start is an end", () => {
    const { child, seen } = start();
    child.emit("error", new Error("ENOENT"));
    child.emit("close", -2);
    expect(seen).toEqual([false]);
  });

  it("stopped, it ends the program and tells nothing more", () => {
    const { child, seen, stop } = start();
    stop();
    child.stdout.emit("data", "down\n");
    child.emit("close", null);
    expect(seen).toEqual([]);
    expect(child.kill).toHaveBeenCalledOnce();
  });
});
