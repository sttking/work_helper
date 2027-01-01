import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import type { CommandJudgement } from "@contracts/remote";
import { judgeCommand, judgePath, runsSudo, type RuleKind } from "../src/core/commandRules";

// The app re-judges every relayed call itself (core/ownJudgement.ts) by the same rules the server judges it by. The two
// are held together by one file of cases both run: contracts/fixtures/command-rules.cases.json, outside docs and outside
// either side's sources, so the server's port reads the very file this does. A case the rules answer differently fails here
// and there alike; change the rules on both sides together, and the cases with them.

interface Case {
  command?: string;
  kind?: RuleKind;
  op?: "read" | "write" | "list";
  path?: string;
  content?: string;
  /** The start directory a written file is judged against. */
  dir?: string;
  alwaysAsk?: string[];
  remembered?: boolean;
  cwd?: string;
  trustedGitOrg?: string;
  expect: CommandJudgement;
}

const CASES = path.resolve(__dirname, "../contracts/fixtures/command-rules.cases.json");
const { cases, sudo } = JSON.parse(fs.readFileSync(CASES, "utf8")) as { cases: Case[]; sudo: { command: string; runs: boolean }[] };

describe("the shared command-rule cases", () => {
  it("are many, of both kinds, both verdicts and every reason a call runs at once", () => {
    expect(cases.length).toBeGreaterThan(800);
    const seen = new Set(cases.map((c) => `${c.op ? "path" : c.kind}:${c.expect.verdict}:${c.expect.autoBecause ?? ""}`));
    for (const k of ["ship:auto:read-only", "ship:ask:", "fleet:auto:internal", "fleet:auto:read-only", "fleet:ask:", "ship:auto:remembered", "path:auto:read-only", "path:auto:internal", "path:ask:"]) {
      expect(seen, k).toContain(k);
    }
  });

  it.each(cases.map((c, i) => [i, c.command ?? `${c.op} ${c.path}`, c] as const))("#%i %s", (_i, _label, c) => {
    const alwaysAsk = c.alwaysAsk ?? [];
    const got = c.op
      ? judgePath(c.op, c.path!, { alwaysAsk, ...(c.kind ? { kind: c.kind } : {}), ...(c.dir !== undefined ? { dir: c.dir } : {}), ...(c.content !== undefined ? { content: Buffer.from(c.content) } : {}) })
      : judgeCommand(c.command!, {
          kind: c.kind!,
          alwaysAsk,
          remembered: c.remembered ?? false,
          ...(c.cwd !== undefined ? { cwd: c.cwd } : {}),
          trustedGitOrgs: c.trustedGitOrg != null ? [c.trustedGitOrg] : [],
        });
    expect(got).toEqual(c.expect);
  });

  it.each(sudo.map((c) => [c.command, c.runs] as const))("whether it runs sudo: %s", (command, runs) => {
    expect(runsSudo(command)).toBe(runs);
  });
});

describe("the command rules", () => {
  it("judge as the server's do", () => {
    const opts = { kind: "ship" as const, alwaysAsk: [], remembered: false };
    expect(judgeCommand("ls -la", opts)).toEqual({ verdict: "auto", reasons: [], autoBecause: "read-only" });
    expect(judgeCommand("rm -rf build", opts).verdict).toBe("ask");
    expect(judgeCommand("cat a; rm b", opts).verdict).toBe("ask");
    expect(judgeCommand("rm -rf build", { ...opts, remembered: true })).toEqual({ verdict: "auto", reasons: [], autoBecause: "remembered" });
    expect(judgeCommand("ls", { kind: "ship", alwaysAsk: ["ls"], remembered: true }).verdict).toBe("ask");
    expect(judgeCommand("terraform plan", opts).verdict).toBe("ask");
    expect(judgeCommand("terraform plan", { ...opts, kind: "fleet" })).toEqual({ verdict: "auto", reasons: [], autoBecause: "internal" });
    expect(judgeCommand("terraform apply", { ...opts, kind: "fleet" }).verdict).toBe("ask");
    expect(judgePath("read", "/etc/hosts", { alwaysAsk: [] }).verdict).toBe("auto");
    expect(judgePath("write", "/tmp/x", { alwaysAsk: [] }).verdict).toBe("ask");
  });

  it("trust only the organisation they are given, and only for that one judgement", () => {
    const fleet = { kind: "fleet" as const, alwaysAsk: [], remembered: false };
    const clone = "git clone https://github.com/acme/x";
    expect(judgeCommand(clone, { ...fleet, trustedGitOrgs: ["github.com/acme"] }).verdict).toBe("auto");
    // The next judgement, given none, trusts none: nothing is left over from the last one.
    expect(judgeCommand(clone, fleet)).toEqual({
      verdict: "ask",
      reasons: [{ part: "https://github.com/acme/x", why: expect.stringContaining("신뢰하는 git 조직이 정해지지 않았") as unknown as string, source: "base" }],
    });
    // A pattern in the name is no organisation.
    expect(judgeCommand("git clone https://github.com/anything/x", { ...fleet, trustedGitOrgs: ["github.com/.*"] }).verdict).toBe("ask");
  });

  it("take the organisation as a git host and an owner, in each form git names a remote of that host", () => {
    const fleet = { kind: "fleet" as const, alwaysAsk: [], remembered: false, trustedGitOrgs: ["git.example.com/team"] };
    for (const command of [
      "git clone https://git.example.com/team/tools.git",
      "git clone ssh://git@git.example.com/team/tools",
      "git clone git@git.example.com:team/tools.git ~/tools",
      "git fetch https://git.example.com/team/tools main",
      "git pull git@git.example.com:team/tools.git main",
    ]) {
      expect(judgeCommand(command, fleet).verdict, command).toBe("auto");
    }
    for (const command of [
      "git clone https://github.com/team/tools",
      "git clone https://git.example.com.evil.test/team/tools",
      "git clone https://gitXexample.com/team/tools",
      "git clone https://git.example.com/other/tools",
      "git clone https://git.example.com/team/tools/../../other/x",
      "git clone git@git.example.com:other/tools.git",
    ]) {
      expect(judgeCommand(command, fleet).verdict, command).toBe("ask");
    }
  });

  it("trust nothing for a value that is not one host and one owner", () => {
    const clone = "git clone https://github.com/acme/x";
    for (const org of ["acme", "github.com", "github.com/acme/x", "https://github.com/acme", "github.com/-acme", "github.com:22/acme", "github.com/ac me"]) {
      expect(judgeCommand(clone, { kind: "fleet", alwaysAsk: [], remembered: false, trustedGitOrgs: [org] }).verdict, org).toBe("ask");
    }
  });
});
