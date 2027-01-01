import { describe, expect, it } from "vitest";
import { decideRun as shellDecide, ownJudgement as shellOwn, rememberedKey, type CallView } from "../src/core/ownJudgement";
import { rememberableCommand, remoteJudge } from "../src/core/remoteJudge";

// The shell's `decideRun` with the command rules (`remoteJudge`) plugged in.
const judge = remoteJudge();
const decideRun = (c: CallView, remembered: (command: string) => boolean) => shellDecide(c, judge, remembered);
const ownJudgement = (tool: string, args: unknown, remembered: (command: string) => boolean, kind: string = "ship") =>
  shellOwn(judge, tool, args, remembered, kind);

// The PC re-judges every relayed call itself (decided 2026-11-08, control-plane#173): quring's `auto` lets the app skip
// the question only when the app's own rules agree, and the only remembered approvals it trusts are its own.

const none = () => false;
const exec = (tool: string, command: string) => ({ tool, args: { command, alias: "a", dir: "/srv" } });

describe("the app's decision on a relayed call", () => {
  it("lets a command write a file in the start directory of an internal box, and nowhere else", () => {
    const j = (command: string, kind: string, dir?: string) => remoteJudge().judge("remote_exec", { command, ...(dir ? { dir } : {}) }, () => false, kind).verdict;
    expect(j("ls > out.txt", "fleet", "~/app")).toBe("auto");
    expect(j("ls > ~/out.txt", "fleet", "~/app")).toBe("ask");
    expect(j("ls > out.txt", "fleet")).toBe("ask");
    expect(j("ls > out.txt", "ship", "~/app")).toBe("ask");
  });

  it("runs a read-only command quring listed `auto` without asking", () => {
    for (const tool of ["remote_exec", "ssh_exec", "fleet_exec"]) {
      expect(decideRun({ ...exec(tool, "ls -la"), auto: true }, none)).toEqual({ unasked: true, because: "read-only" });
    }
  });

  it("asks a command quring listed `auto` when its own rules do not let it, with its own reasons", () => {
    const d = decideRun({ ...exec("remote_exec", "rm -rf build"), auto: true, judgement: { verdict: "auto", reasons: [], autoBecause: "read-only" } }, none);
    expect(d.unasked).toBe(false);
    if (d.unasked) return;
    expect(d.overruled).toBe(true);
    expect(d.offerRemember).toBe(true);
    expect(d.reasons.map((r) => r.part)).toEqual(["rm"]);
  });

  it("★ asks a command running sudo every time — listed auto, remembered here, whatever — and offers no remembering (ADR k2sp8w)", () => {
    const call = { ...exec("remote_exec", "sudo rm -rf 20261116/"), auto: true, judgement: { verdict: "auto" as const, reasons: [], autoBecause: "remembered" as const } };
    const d = decideRun(call, () => true);
    expect(d.unasked).toBe(false);
    if (d.unasked) return;
    expect(d.offerRemember).toBe(false);
    expect(d.reasons[0]).toMatchObject({ part: "sudo", source: "base" });
    // A word that only contains it is not sudo.
    expect(decideRun({ ...exec("remote_exec", "ls pseudo"), auto: true }, none).unasked).toBe(true);
  });

  it("★ judges an internal box's call by the ask list, any other by the read-only list (ADR rq4vj8)", () => {
    const plan = { ...exec("remote_exec", "terraform plan"), auto: true };
    expect(decideRun({ ...plan, kind: "fleet" }, none)).toEqual({ unasked: true, because: "internal" });
    // A customer's call, or one that says nothing, keeps the read-only list: quring's `auto` is overruled.
    for (const kind of ["ship" as const, undefined]) {
      const d = decideRun({ ...plan, kind }, none);
      expect(d.unasked).toBe(false);
      if (!d.unasked) expect(d.overruled).toBe(true);
    }
    // Something on the ask list is asked on an internal box too.
    expect(decideRun({ ...exec("remote_exec", "terraform apply"), auto: true, kind: "fleet" }, none).unasked).toBe(false);
  });

  it("does not trust quring's `remembered`: only an approval kept on this PC counts", () => {
    const call = { ...exec("fleet_exec", "systemctl restart nginx"), auto: true, judgement: { verdict: "auto" as const, reasons: [], autoBecause: "remembered" as const } };
    expect(decideRun(call, none).unasked).toBe(false);
    const here = (c: string) => c === "systemctl restart nginx";
    expect(decideRun(call, here)).toEqual({ unasked: true, because: "remembered" });
    // Exact string only.
    expect(decideRun({ ...call, args: { command: "systemctl restart nginx " } }, here).unasked).toBe(false);
  });

  it("never runs unasked what quring asks, even when the app would let it", () => {
    const d = decideRun(
      { ...exec("remote_exec", "ls /secrets"), auto: false, judgement: { verdict: "ask", reasons: [{ part: "/secrets", why: "항상 승인받기", source: "always-ask" }] } },
      none,
    );
    expect(d.unasked).toBe(false);
    if (d.unasked) return;
    expect(d.overruled).toBe(false);
    expect(d.reasons).toEqual([{ part: "/secrets", why: "항상 승인받기", source: "always-ask" }]);
    // A remembered approval on this PC does not skip quring's question either.
    expect(decideRun({ ...exec("remote_exec", "rm x"), auto: false }, () => true).unasked).toBe(false);
  });

  it("lists quring's reasons the app did not give itself, once", () => {
    const own = ownJudgement("remote_exec", { command: "rm x" }, none).reasons;
    const d = decideRun(
      { ...exec("remote_exec", "rm x"), auto: false, judgement: { verdict: "ask", reasons: [...own, { part: "x", why: "pattern", source: "always-ask" }] } },
      none,
    );
    if (d.unasked) throw new Error("asked expected");
    expect(d.reasons).toEqual([...own, { part: "x", why: "pattern", source: "always-ask" }]);
  });

  it("judges reads and lists by path, and asks a write on a customer's server", () => {
    expect(decideRun({ tool: "remote_pull", args: { path: "/srv/a", dir: "/srv" }, auto: true }, none).unasked).toBe(true);
    expect(decideRun({ tool: "sftp_list", args: { path: "/srv" }, auto: true }, none).unasked).toBe(true);
    expect(decideRun({ tool: "sftp_read", args: { path: "/srv/a" }, auto: true }, none).unasked).toBe(true);
    for (const tool of ["remote_push", "sftp_write"]) {
      const d = decideRun({ tool, args: { path: "/srv/a", size: 1 }, auto: true }, () => true);
      expect(d.unasked).toBe(false);
      if (!d.unasked) expect(d.offerRemember).toBe(false);
    }
  });

  it("runs a push into an internal box's start directory unasked, only by the directory the call names and never for sftp_write", () => {
    const push = { tool: "remote_push", args: { path: "~/app/x", dir: "~/app", size: 1 }, auto: true, kind: "fleet" };
    expect(decideRun(push, none)).toEqual({ unasked: true, because: "internal" });
    expect(decideRun({ ...push, auto: false }, none).unasked).toBe(false);
    expect(decideRun({ ...push, kind: "ship" }, none).unasked).toBe(false);
    expect(decideRun({ ...push, args: { path: "~/app/x", size: 1 } }, none).unasked).toBe(false);
    expect(decideRun({ ...push, args: { ...push.args, path: "~/.ssh/authorized_keys", dir: "~" } }, none).unasked).toBe(false);
    expect(decideRun({ ...push, tool: "sftp_write" }, none).unasked).toBe(false);
  });

  it("asks an unknown tool, and a package send is never judged unasked (its handler `owns` it: its own confirmation)", () => {
    const d = decideRun({ tool: "something_new", args: {}, auto: true }, () => true);
    expect(d.unasked).toBe(false);
    if (!d.unasked) expect(d.reasons[0]?.part).toBe("something_new");
    const ship = decideRun({ tool: "ship_send", args: { recordId: 1 }, auto: true }, () => true);
    expect(ship.unasked).toBe(false);
  });

  it("asks a command it cannot read, a missing one included", () => {
    expect(decideRun({ tool: "remote_exec", args: {}, auto: true }, () => true).unasked).toBe(false);
    expect(decideRun({ tool: "ssh_exec", args: { command: 7 }, auto: true }, () => true).unasked).toBe(false);
  });
});

describe("the trusted git organisation", () => {
  const clone = { ...exec("remote_exec", "git clone https://github.com/acme/tools"), auto: true, kind: "fleet" };

  it("is the server's to say: a clone from it runs on an internal box unasked, from anywhere else it is asked", () => {
    let orgs: readonly string[] = ["github.com/acme"];
    const j = remoteJudge(() => orgs);
    expect(shellDecide(clone, j, none)).toEqual({ unasked: true, because: "internal" });
    expect(shellDecide({ ...clone, args: { command: "git clone https://github.com/other/tools" } }, j, none).unasked).toBe(false);
    // Read at every call: a changed answer counts at once.
    orgs = ["github.com/other"];
    expect(shellDecide(clone, j, none).unasked).toBe(false);
  });

  it("is none when the server reports none, or a value that is not one host and one owner — every clone is asked", () => {
    for (const org of ["", "acme", "github.com", "ac me/acme", "github.com/acme|evil", "github.com/-acme", "github.com/acme/tools"]) {
      const d = shellDecide(clone, remoteJudge(() => [org]), none);
      expect(d.unasked, org).toBe(false);
    }
    expect(shellDecide(clone, remoteJudge(() => []), none).unasked).toBe(false);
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

  it("are offered only for a command tool with a command", () => {
    expect(rememberableCommand("remote_exec", { command: "rm x" })).toBe("rm x");
    expect(rememberableCommand("fleet_exec", { command: "rm x" })).toBe("rm x");
    expect(rememberableCommand("remote_push", { path: "/a" })).toBeNull();
    expect(rememberableCommand("remote_exec", {})).toBeNull();
  });
});
