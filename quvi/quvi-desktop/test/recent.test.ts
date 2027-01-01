import { describe, expect, it } from "vitest";
import { RECENT_SHOWN, RecentRuns, recentLabel } from "../src/core/recent";

// The calls that ran here without asking (ADR i0qt3s): the tray lists the most recent, each with [물어봤어야 해요].

describe("the recent list", () => {
  it("keeps the newest first, at most the display bound", () => {
    const r = new RecentRuns();
    for (let i = 1; i <= RECENT_SHOWN + 3; i++) r.add(String(i), "quring", `ls ${i}`, "running", i);
    const ids = r.list().map((x) => x.id);
    expect(RECENT_SHOWN).toBe(10);
    expect(ids).toHaveLength(RECENT_SHOWN);
    expect(ids[0]).toBe(String(RECENT_SHOWN + 3));
    expect(ids).not.toContain("3");
    expect(ids).toContain("4");
  });

  it("lists a call once even if added again", () => {
    const r = new RecentRuns();
    r.add("1", "a", "ls");
    r.add("1", "a", "ls");
    expect(r.list()).toHaveLength(1);
  });

  it("takes how a call ended from its result: its exit code, stopped, or failed to run", () => {
    const r = new RecentRuns();
    for (const id of ["a", "b", "c", "d"]) r.add(id, "box", "cmd");
    r.ended("a", { ok: true, exitCode: 0 });
    r.ended("b", { ok: false, exitCode: 2 });
    r.ended("c", { ok: false, exitCode: 0 }, true);
    r.ended("d", { ok: false });
    r.ended("gone", { ok: true });
    expect(r.list().map((x) => [x.id, x.outcome, x.exitCode])).toEqual([
      ["d", "failed", undefined],
      ["c", "stopped", undefined],
      ["b", "done", 2],
      ["a", "done", 0],
    ]);
  });

  it("flags once: a second press while sending or after does nothing; a failure lets it be pressed again", () => {
    let changes = 0;
    const r = new RecentRuns(() => changes++);
    r.add("1", "box", "cmd");
    expect(r.beginFlag("1")).toBe(true);
    expect(r.get("1")?.flag).toBe("sending");
    expect(r.beginFlag("1")).toBe(false);
    r.endFlag("1", false);
    expect(r.get("1")?.flag).toBe("none");
    expect(r.beginFlag("1")).toBe(true);
    r.endFlag("1", true);
    expect(r.get("1")?.flag).toBe("flagged");
    expect(r.beginFlag("1")).toBe(false);
    expect(r.beginFlag("missing")).toBe(false);
    expect(changes).toBe(5);
  });

  it("a row is one line: server, command made visible and cut, outcome", () => {
    const r = new RecentRuns();
    r.add("1", "quring", "cat a\nb‮", "handed");
    expect(recentLabel(r.list()[0]!)).toBe("quring — cat a ⏎ b\\u{202e} · QUVI가 실행");
    r.add("2", "box", "x".repeat(200));
    r.ended("2", { ok: true, exitCode: 0 });
    const label = recentLabel(r.list()[0]!);
    expect(label).toMatch(/^box — x{79}… · 끝남 \(종료 코드 0\)$/);
  });
});
