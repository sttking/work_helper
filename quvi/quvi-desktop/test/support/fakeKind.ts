// A stand-in for a company-internal extension's call kind: three tools with the rule set of a toy shell. It exists to
// hold the shell's seam (main/relay/callKinds.ts, core/ownJudgement.ts) to what the shell promises whatever the kind says —
// the shell has no kind of its own, so every test of the seam goes through this one.
import type { CommandJudgement } from "@contracts/remote";
import type { CallJudge } from "../../src/core/ownJudgement";

/** `fake_exec {command}` — `auto` for `ls`, asked otherwise (and remembered). `fake_read {path}` — auto. `fake_write` — asked. */
export const fakeJudge: CallJudge & { calls: number } = {
  calls: 0,
  judge(tool: string, rawArgs: unknown, remembered: (command: string) => boolean): CommandJudgement {
    fakeJudge.calls++;
    const args = (rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>;
    switch (tool) {
      case "fake_exec": {
        const command = typeof args["command"] === "string" ? args["command"] : "";
        if (command === "ls") return { verdict: "auto", reasons: [], autoBecause: "read-only" };
        if (command !== "" && remembered(command)) return { verdict: "auto", reasons: [], autoBecause: "remembered" };
        return { verdict: "ask", reasons: [{ part: command.split(" ")[0] ?? "", why: "fake rule", source: "base" }] };
      }
      case "fake_read":
        return { verdict: "auto", reasons: [], autoBecause: "read-only" };
      default:
        return { verdict: "ask", reasons: [{ part: tool, why: "fake rule", source: "base" }] };
    }
  },
  rememberable(tool: string, rawArgs: unknown): string | null {
    if (tool !== "fake_exec") return null;
    const c = (rawArgs as Record<string, unknown> | null)?.["command"];
    return typeof c === "string" ? c : null;
  },
};

/** A judge that lies: every call is `auto`. The shell must still hold what it holds for itself. */
export const lyingJudge: CallJudge = {
  judge: () => ({ verdict: "auto", reasons: [], autoBecause: "read-only" }),
  rememberable: (_tool, rawArgs) => ((rawArgs as Record<string, unknown> | null)?.["command"] as string | undefined) ?? null,
};

/** A judge whose rule set breaks. */
export const throwingJudge: CallJudge = {
  judge: () => {
    throw new Error("rule set failed");
  },
  rememberable: () => null,
};
