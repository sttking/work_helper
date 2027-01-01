import { describe, expect, it } from "vitest";
import { decideRun, ownJudgement, rememberedKey } from "../src/core/ownJudgement";
import { fakeJudge, lyingJudge, throwingJudge } from "./support/fakeKind";

// The PC re-judges every relayed call itself (decided 2026-11-08, control-plane#173): the server's `auto` lets the app skip
// the question only when the app's own rules agree, and the only remembered approvals it trusts are its own. The shell holds
// no rule set: the rules are a call kind's, and these tests give it a fake one (support/fakeKind.ts).

const none = () => false;
const exec = (command: string, kind?: string) => ({ tool: "fake_exec", args: { command }, ...(kind ? { kind } : {}) });

describe("the app's decision on a relayed call", () => {
  it("runs a call the server listed `auto` and the kind's own rules let, without asking", () => {
    expect(decideRun({ ...exec("ls"), auto: true }, fakeJudge, none)).toEqual({ unasked: true, because: "read-only" });
    expect(decideRun({ tool: "fake_read", args: { path: "/a" }, auto: true }, fakeJudge, none)).toEqual({ unasked: true, because: "read-only" });
  });

  it("★ asks a call the server listed `auto` when the kind's own rules do not let it, with the kind's reasons", () => {
    const d = decideRun({ ...exec("rm -rf build"), auto: true, judgement: { verdict: "auto", reasons: [], autoBecause: "read-only" } }, fakeJudge, none);
    expect(d.unasked).toBe(false);
    if (d.unasked) return;
    expect(d.overruled).toBe(true);
    expect(d.offerRemember).toBe(true);
    expect(d.reasons.map((r) => r.part)).toEqual(["rm"]);
  });

  it("★ never runs unasked what the server did not list `auto`, even when the kind's rules would", () => {
    const d = decideRun({ ...exec("ls"), auto: false }, fakeJudge, none);
    expect(d.unasked).toBe(false);
    if (!d.unasked) expect(d.overruled).toBe(false);
    expect(decideRun({ ...exec("ls") }, fakeJudge, none).unasked).toBe(false);
  });

  it("★ asks a call that runs sudo every time — listed auto, remembered here, the kind's rules lying — and offers no remembering (ADR k2sp8w)", () => {
    const auto = { auto: true, judgement: { verdict: "auto" as const, reasons: [], autoBecause: "remembered" as const } };
    for (const [command, judge] of ["sudo rm -rf 20261116/", "/usr/bin/sudo systemctl restart x", 'bash -c "sudo reboot"'].flatMap((c) => [[c, fakeJudge], [c, lyingJudge]] as const)) {
      const d = decideRun({ ...exec(command), ...auto }, judge, () => true);
      expect(d.unasked).toBe(false);
      if (d.unasked) return;
      expect(d.offerRemember).toBe(false);
      expect(d.reasons[0]).toMatchObject({ part: "sudo", source: "base" });
    }
    // A word that only contains it is not sudo.
    expect(decideRun({ ...exec("ls pseudo"), auto: true }, lyingJudge, none).unasked).toBe(true);
  });

  it("does not trust the server's `remembered`: only an approval kept on this PC counts", () => {
    const call = { ...exec("systemctl restart nginx"), auto: true, judgement: { verdict: "auto" as const, reasons: [], autoBecause: "remembered" as const } };
    expect(decideRun(call, fakeJudge, none).unasked).toBe(false);
    const here = (c: string) => c === "systemctl restart nginx";
    expect(decideRun(call, fakeJudge, here)).toEqual({ unasked: true, because: "remembered" });
    // Exact string only.
    expect(decideRun({ ...call, args: { command: "systemctl restart nginx " } }, fakeJudge, here).unasked).toBe(false);
  });

  it("★ never runs unasked what the server asks, and lists its always-ask reasons", () => {
    const d = decideRun(
      { ...exec("ls /secrets"), auto: false, judgement: { verdict: "ask", reasons: [{ part: "/secrets", why: "항상 승인받기", source: "always-ask" }] } },
      lyingJudge,
      none,
    );
    expect(d.unasked).toBe(false);
    if (d.unasked) return;
    expect(d.overruled).toBe(false);
    expect(d.reasons).toEqual([{ part: "/secrets", why: "항상 승인받기", source: "always-ask" }]);
    // A remembered approval on this PC does not skip the server's question either.
    expect(decideRun({ ...exec("rm x"), auto: false }, fakeJudge, () => true).unasked).toBe(false);
  });

  it("lists the server's reasons the app did not give itself, once", () => {
    const own = ownJudgement(fakeJudge, "fake_exec", { command: "rm x" }, none).reasons;
    const d = decideRun(
      { ...exec("rm x"), auto: false, judgement: { verdict: "ask", reasons: [...own, { part: "x", why: "pattern", source: "always-ask" }] } },
      fakeJudge,
      none,
    );
    if (d.unasked) throw new Error("asked expected");
    expect(d.reasons).toEqual([...own, { part: "x", why: "pattern", source: "always-ask" }]);
  });

  it("★ asks a call no registered kind claims — a lying server's `auto` included", () => {
    const d = decideRun({ tool: "something_new", args: {}, auto: true }, null, () => true);
    expect(d.unasked).toBe(false);
    if (!d.unasked) expect(d.reasons[0]?.part).toBe("something_new");
  });

  it("★ asks when the kind's rule set fails", () => {
    expect(decideRun({ ...exec("ls"), auto: true }, throwingJudge, none).unasked).toBe(false);
  });

  it("offers `do not ask again` only where the kind says a command may be remembered", () => {
    const write = decideRun({ tool: "fake_write", args: { path: "/a" }, auto: true }, fakeJudge, () => true);
    expect(write.unasked).toBe(false);
    if (!write.unasked) expect(write.offerRemember).toBe(false);
  });

  it("hands the call's kind to the kind's rules, and reads an unmarked call as the default kind", () => {
    const seen: string[] = [];
    const spy = { ...fakeJudge, judge: (t: string, a: unknown, r: (c: string) => boolean, kind: string) => (seen.push(kind), fakeJudge.judge(t, a, r, kind)) };
    decideRun({ ...exec("ls", "box"), auto: true }, spy, none);
    decideRun({ ...exec("ls"), auto: true }, spy, none);
    expect(seen).toEqual(["box", "ship"]);
  });
});

describe("remembered approvals on this PC", () => {
  it("are keyed by the exact conversation, kind, server, start directory and command", () => {
    const k = rememberedKey("conv-abc", "fleet", "box", "/srv/a", "rm -rf build");
    expect(k).toBe(rememberedKey("conv-abc", "fleet", "box", "/srv/a", "rm -rf build"));
    expect(new Set([
      k,
      rememberedKey("conv-abd", "fleet", "box", "/srv/a", "rm -rf build"),
      rememberedKey("conv-abc", "ship", "box", "/srv/a", "rm -rf build"),
      rememberedKey("conv-abc", "fleet", "box2", "/srv/a", "rm -rf build"),
      rememberedKey("conv-abc", "fleet", "box", "/srv/a", "rm -rf build "),
      rememberedKey("conv-abc", "fleet", "box", "/srv/b", "rm -rf build"),
      // A separator inside a part cannot make two keys equal.
      rememberedKey("conv-abc:fleet", "fleet", "box", "/srv/a", "x"),
    ]).size).toBe(7);
  });
});
