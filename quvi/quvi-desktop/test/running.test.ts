import { describe, expect, it } from "vitest";
import { runningLabel, RunningSet } from "../src/core/running";

// What runs, shown, and what [지금 모두 중지] stops.

describe("what runs, shown", () => {
  it("is one line naming the place and the command, hidden characters made visible, long commands cut for display", () => {
    expect(runningLabel("box1", "journalctl -u x\n| tail")).toBe("실행 중: box1 — journalctl -u x ⏎ | tail");
    expect(runningLabel("box1", "echo \u001b[2Jok")).toBe("실행 중: box1 — echo \\x1b[2Jok");
    const long = runningLabel("box1", "x".repeat(500));
    expect(long.length).toBeLessThan(160);
    expect(long.endsWith("…")).toBe(true);
  });

  it("[지금 모두 중지] cancels every running call once, and the list follows add and remove", () => {
    let changes = 0;
    const set = new RunningSet(() => changes++);
    const stopped: string[] = [];
    set.add("a", "box1", "sleep 100", () => stopped.push("a"), 1);
    set.add("b", "box2", "tail -f log", () => stopped.push("b"), 2);
    expect(set.list().map((r) => r.id)).toEqual(["a", "b"]);
    expect(set.cancelAll()).toBe(2);
    expect(set.cancelAll()).toBe(2);
    expect(stopped).toEqual(["a", "b"]);
    expect(set.list().every((r) => r.cancelled)).toBe(true);
    set.remove("a");
    set.remove("a");
    expect(set.list().map((r) => r.id)).toEqual(["b"]);
    expect(changes).toBe(3);
  });
});
