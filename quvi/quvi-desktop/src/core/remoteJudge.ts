// The command rules as the shell's `CallJudge` (./ownJudgement.ts) for a remote call: pure, no Electron. The app re-judges
// every call itself and runs one unasked only when both the server and this agree (decided 2026-11-08, control-plane#173):
//  - a command (`remote_exec`, `ssh_exec`, `fleet_exec`) is judged by the same pure rule set the server applies
//    (./commandRules.ts — held to the server's by the shared cases, contracts/fixtures/command-rules.cases.json), with no
//    always-ask patterns: a server's patterns only add asks, and the server applies them itself. An internal box's call
//    (`kind: "fleet"`) is judged by the ask list, any other by the read-only list (ADR rq4vj8) — a fleet call runs only on a
//    box of the fleet list, over the person's certificate, so the looser judgement reaches nothing else. A remote server's
//    command is judged with its start directory, where a file may be written unasked (ADR n6wq3f);
//  - a read or a list by path (`remote_pull`, `sftp_list`, `sftp_read`) by the path rule; a file pushed into the start
//    directory of an internal box too, any other write (`sftp_write`, a push on a customer's server) is asked.
import type { CommandJudgement, VerdictReason } from "@contracts/remote";
import type { CallJudge } from "./ownJudgement";
import { judgeCommand, judgePath } from "./commandRules";
import { say } from "./i18n";

/** The tools whose approval the person may ask the app not to ask again — one exact command line each. */
export const REMEMBERABLE_TOOLS: readonly string[] = ["remote_exec", "ssh_exec", "fleet_exec"];

/** Whose server a call runs on: an internal box (`fleet`) or a customer domain (`ship`). */
export type RemoteKind = "ship" | "fleet";

const argsOf = (raw: unknown): Record<string, unknown> => (raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {});

const NOT_RELAYED = (tool: string): VerdictReason => ({
  part: tool,
  why: say("judge.notReadTool", { tool }),
  source: "base",
});

/** The command a call of a remembered tool would run, as the server remembers it (`args.command`); null for any other. */
export function rememberableCommand(tool: string, rawArgs: unknown): string | null {
  if (!REMEMBERABLE_TOOLS.includes(tool)) return null;
  const c = argsOf(rawArgs)["command"];
  return typeof c === "string" ? c : null;
}

/** The rules, with the trusted git organisation the server reports (`GET /native/command-rules`) read at each call. */
export function remoteJudge(trustedGitOrgs: () => readonly string[] = () => []): CallJudge {
  return {
    judge(tool: string, rawArgs: unknown, remembered: (command: string) => boolean, kind: string): CommandJudgement {
      const args = argsOf(rawArgs);
      const path = typeof args["path"] === "string" ? args["path"] : "";
      const opts = { alwaysAsk: [] as string[] };
      switch (tool) {
        case "sftp_list":
          return judgePath("list", path, opts);
        case "sftp_read":
        case "remote_pull":
          return judgePath("read", path, opts);
        case "sftp_write":
          return judgePath("write", path, opts);
        case "remote_push":
          return judgePath("write", path, {
            ...opts,
            kind: kind === "fleet" ? "fleet" : "ship",
            ...(typeof args["dir"] === "string" ? { dir: args["dir"] } : {}),
          });
        case "remote_exec":
        case "ssh_exec":
        case "fleet_exec": {
          const command = typeof args["command"] === "string" ? args["command"] : "";
          return judgeCommand(command, {
            ...opts,
            kind: kind === "fleet" ? "fleet" : "ship",
            remembered: command !== "" && remembered(command),
            trustedGitOrgs: trustedGitOrgs(),
            ...(tool === "remote_exec" && typeof args["dir"] === "string" ? { cwd: args["dir"] } : {}),
          });
        }
        default:
          return { verdict: "ask", reasons: [NOT_RELAYED(tool)] };
      }
    },
    rememberable: rememberableCommand,
  };
}
