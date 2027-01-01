// The calls a conversation's 원격 서버 makes through this app (ADR rd7pcn, contracts/src/remote.ts `RemoteRelayTool`):
// `remote_exec` runs the agent's command with the remote server's start directory as its working directory, `remote_pull` reads one file
// inside it, `remote_push` writes one. What is decided here is pure: the call checked before anything is shown or run,
// the command line the app sends (the agent's command after a `cd` into the directory — nothing from the call is put into
// that line unquoted), the path rule both file calls keep once the host has resolved the paths, and what the approval
// window shows. The person sees the agent's command, never the wrapper; the directory is its own row. A command that
// names secret slots (`secrets`, ADR v7sq2k) gets the lines that read them from stdin before the `cd` (./secrets.ts);
// the window lists the names and what becomes of the values.
import { posix } from "node:path";
import { REMOTE_PUSH_MAX_BYTES, type RemoteRelayTool } from "@contracts/remote";
import type { ApprovalInput } from "../shared/local";
import { shellQuote } from "./remotePath";
import { SECRET_CAUTION, secretNamesOf, secretPreamble } from "./secrets";
import { hasHidden, visible } from "./visible";
import { dateTime, say } from "./i18n";

export const REMOTE_TOOLS: readonly RemoteRelayTool[] = ["remote_exec", "remote_pull", "remote_push"];

export function isRemoteTool(tool: unknown): tool is RemoteRelayTool {
  return typeof tool === "string" && (REMOTE_TOOLS as readonly string[]).includes(tool);
}

export type RemotePlan =
  | { tool: "remote_exec"; alias: string; dir: string; command: string; line: string; secrets: string[] }
  | { tool: "remote_pull"; alias: string; dir: string; path: string }
  | { tool: "remote_push"; alias: string; dir: string; path: string; size: number };

// Control characters (C0 except tab, DEL, C1) — never part of a directory or a path the app accepts (as remotePath.ts).
const CONTROL = /[\u0000-\u0008\u000a-\u001f\u007f-\u009f]/;

/**
 * A directory or a path as a remote server's start directory names it: absolute, `~`, or under `~/`. Anything else — empty, a control
 * character, `~user`, a relative path — is refused (the contract's `RemoteDir.dir`).
 */
export function checkRemoteLocation(p: unknown, what: string): string {
  if (typeof p !== "string" || p.trim() === "" || CONTROL.test(p)) throw new Error(say("remote.badPath", { what, path: JSON.stringify(p) }));
  if (!(p.startsWith("/") || p === "~" || p.startsWith("~/"))) {
    throw new Error(say("remote.notAbsolute", { what, path: JSON.stringify(p) }));
  }
  return p;
}

/**
 * The shell word for `dir`, single-quoted: an absolute one as it is, and the home — `~` or `~/rest` — with the tilde left
 * unquoted so the remote shell expands it (`~/'rest'`: the tilde prefix ends at the first unquoted slash).
 */
export function dirWord(dir: string): string {
  if (dir === "~" || dir === "~/") return "~";
  if (dir.startsWith("~/")) return `~/${shellQuote(dir.slice(2))}`;
  return shellQuote(dir);
}

/**
 * The line the app sends for `remote_exec`: a `cd` into the directory, and the agent's command only if it succeeded. The
 * guard is `|| exit` on a line of its own, not `cd … && <command>`: `&&` binds only the first pipeline of a command, so
 * `cd … && a; b` would run `b` in the login directory after a failed `cd`. A failed `cd` ends the shell with its own status
 * and message — the command's failure.
 */
export function commandInDir(dir: string, command: string): string {
  return `cd -- ${dirWord(checkRemoteLocation(dir, say("remote.directory")))} || exit\n${command}`;
}

/** A path as SFTP is asked for it: the home is SFTP's starting directory, so `~` is `.` and `~/rest` is `rest`. */
export function sftpPath(p: string): string {
  if (p === "~" || p === "~/") return ".";
  if (p.startsWith("~/")) return p.slice(2).replace(/^\/+/, "") || ".";
  return p;
}

/** Whether `path` is `dir` or inside it — both absolute, as the host resolved them (symlinks followed). */
export function isInside(dir: string, path: string): boolean {
  if (!dir.startsWith("/") || !path.startsWith("/")) return false;
  const d = posix.normalize(dir).replace(/\/+$/, "") || "/";
  const p = posix.normalize(path).replace(/\/+$/, "") || "/";
  if (d === "/") return true;
  return p === d || p.startsWith(d + "/");
}

/** The last part of a path a file is written to: a plain name, never `.`, `..` or empty. */
export function fileNameOf(path: string): string {
  const name = posix.basename(path);
  if (name === "" || name === "." || name === ".." || name === "~" || path.endsWith("/")) throw new Error(say("remote.notFile", { path: JSON.stringify(path) }));
  return name;
}

/** The directory a pushed file goes into, as the call names it (`~/x` → `~`). */
export function parentOf(path: string): string {
  if (path.startsWith("~/") && !path.slice(2).includes("/")) return "~";
  return posix.dirname(path);
}

const str = (args: Record<string, unknown>, key: string): string => {
  const v = args[key];
  if (typeof v !== "string") throw new Error(say("remote.notString", { key }));
  return v;
};

/** The call as the app will run it; throws, in words, on anything malformed. */
export function planRemote(tool: string, rawArgs: unknown): RemotePlan {
  const args = (rawArgs && typeof rawArgs === "object" ? rawArgs : {}) as Record<string, unknown>;
  const alias = typeof args["alias"] === "string" ? args["alias"] : "";
  const dir = checkRemoteLocation(args["dir"], say("remote.directory"));
  switch (tool) {
    case "remote_exec": {
      const command = str(args, "command");
      if (command.trim() === "") throw new Error(say("remote.emptyCommand"));
      if (command.includes("\u0000")) throw new Error(say("remote.nul"));
      const secrets = secretNamesOf(args);
      return { tool, alias, dir, command, line: secretPreamble(secrets) + commandInDir(dir, command), secrets };
    }
    case "remote_pull":
      return { tool, alias, dir, path: checkRemoteLocation(args["path"], say("remote.path")) };
    case "remote_push": {
      const path = checkRemoteLocation(args["path"], say("remote.path"));
      fileNameOf(path);
      const size = args["size"];
      if (typeof size !== "number" || !Number.isSafeInteger(size) || size < 0) throw new Error(say("remote.badSize", { size: JSON.stringify(size) }));
      if (size > REMOTE_PUSH_MAX_BYTES) throw new Error(say("remote.tooBig", { size, max: REMOTE_PUSH_MAX_BYTES }));
      return { tool, alias, dir, path, size };
    }
    default:
      throw new Error(say("remote.unknownTool", { tool }));
  }
}

/** One line for a call while it runs and among the recent ones: the command, or what is moved. */
export function describeRemote(p: RemotePlan): string {
  switch (p.tool) {
    case "remote_exec":
      return p.command;
    case "remote_pull":
      return say("remote.getFile", { path: p.path });
    case "remote_push":
      return say("remote.putFile", { path: p.path, size: p.size });
  }
}

/** Where the call runs, as the approval window names it. */
export interface RemoteWhere {
  /** The customer domain or the internal box. */
  server: string;
  /** The account it runs as: the box's agent account, the pinned account name, or "quring이 보관한 계정". */
  account: string;
  conversation: string;
  expiresAt: string;
  /** Offer the human terminal on this server. */
  terminal: boolean;
  /** What approving does, when not this PC running it. */
  note?: string;
}

/**
 * The approval window for a remote server call quring's rules ask: the alias, the server, the directory, the account,
 * the conversation and the expiry, and the agent's exact command (or the path) made visible — the `cd` the app adds is
 * not shown, the directory row says where it runs. The reasons and the remember offer are added from the call.
 */
export function remoteApprovalInput(p: RemotePlan, w: RemoteWhere): ApprovalInput {
  const rows: [string, string][] = [
    [say("common.alias"), visible(p.alias)],
    [say("common.server"), w.server],
    [say("remote.directory"), visible(p.dir)],
    [say("common.account"), w.account],
  ];
  if (p.tool === "remote_push") rows.push([say("common.size"), `${p.size} bytes`]);
  const secrets = p.tool === "remote_exec" ? p.secrets : [];
  if (secrets.length > 0) rows.push([say("remote.secretSlots"), secrets.map((n) => `$${n}`).join(", ")]);
  rows.push([say("common.conversation"), w.conversation], [say("common.expires"), dateTime(w.expiresAt)]);
  const text = p.tool === "remote_exec" ? p.command : p.path;
  const label = p.tool === "remote_exec" ? say("remote.command") : p.tool === "remote_pull" ? say("remote.fileToGet") : say("remote.fileToPut");
  return {
    heading:
      p.tool === "remote_exec" ? say("remote.wantsRun", { server: w.server })
      : p.tool === "remote_pull" ? say("remote.wantsGet", { server: w.server })
      : say("remote.wantsPut", { server: w.server }),
    rows,
    body: { label, text: visible(text), hadHidden: hasHidden(text) },
    accept: p.tool === "remote_exec" ? say("remote.run") : p.tool === "remote_pull" ? say("remote.get") : say("remote.put"),
    reject: say("common.reject"),
    terminal: w.terminal,
    ...(w.note ? { note: w.note } : {}),
    ...(secrets.length > 0 ? { caution: SECRET_CAUTION() } : {}),
  };
}
