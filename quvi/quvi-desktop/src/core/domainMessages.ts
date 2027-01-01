// What the server sends over the relay link for a domain whose session runs on the server (`password`): the questions it
// asks the person — a host key seen for the first time, keyboard-interactive prompts — and the person's 작업 공간 terminals
// and files on that session. The link hands them on as messages it does not read itself (`ExtensionMessage`,
// ./relayProtocol.ts); a malformed one is dropped, never guessed at.
import type { DomainQuestionMsg, SessionMsg, SftpEntry } from "@contracts/ssh";
import type { ExtensionMessage } from "./relayProtocol";

const isId = (v: unknown): v is string => typeof v === "string";
const isStr = (v: unknown): v is string => typeof v === "string";
const isShell = (v: unknown): v is number => typeof v === "number" && Number.isSafeInteger(v);
const isCount = (v: unknown): v is number => typeof v === "number" && Number.isSafeInteger(v) && v >= 0;
const ref = (v: unknown) => (typeof v === "string" ? { ref: v } : {});
const KINDS: readonly SftpEntry["kind"][] = ["dir", "file", "link", "other"];

/** One of the domain's questions, or null when the message is not one (ignored). */
export function parseDomainMessage(m: ExtensionMessage): DomainQuestionMsg | null {
  switch (m.type) {
    case "hostkey_confirm":
      if (!isId(m["id"]) || !isStr(m["domain"]) || !isStr(m["host"]) || !isStr(m["fingerprint"])) return null;
      return { type: "hostkey_confirm", id: m["id"], domain: m["domain"], host: m["host"], fingerprint: m["fingerprint"] };
    case "prompt": {
      const prompts = m["prompts"];
      if (!isId(m["id"]) || !isStr(m["domain"]) || !Array.isArray(prompts)) return null;
      const list = prompts.map((p) => {
        const o = (p && typeof p === "object" ? p : {}) as Record<string, unknown>;
        return { text: isStr(o["text"]) ? o["text"] : "", echo: o["echo"] === true };
      });
      return { type: "prompt", id: m["id"], domain: m["domain"], title: isStr(m["title"]) ? m["title"] : "", prompts: list };
    }
    default:
      return null;
  }
}

/** One entry as the server sent it; null when it is not well formed. */
function entry(raw: unknown): SftpEntry | null {
  const e = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  if (!isStr(e["name"]) || e["name"] === "" || e["name"].includes("/") || !KINDS.includes(e["kind"] as SftpEntry["kind"]) || !isCount(e["size"]) || !isCount(e["mtime"])) {
    return null;
  }
  const mode = isCount(e["mode"]) && e["mode"] <= 0o7777 ? { mode: e["mode"] } : {};
  return { name: e["name"], kind: e["kind"] as SftpEntry["kind"], size: e["size"], mtime: e["mtime"], ...mode };
}

/** A listing as the server sent it; an entry that is not well formed is left out. */
function entries(v: unknown): SftpEntry[] | undefined {
  if (!Array.isArray(v)) return undefined;
  return v.map(entry).filter((e): e is SftpEntry => e !== null);
}

/** One message of a 작업 공간 session on the server — a terminal's or the files pane's — or null when it is not one (ignored). */
export function parseSessionMessage(m: ExtensionMessage): SessionMsg | null {
  switch (m.type) {
    case "shell_opened":
      return isShell(m["shell"]) ? { type: "shell_opened", shell: m["shell"], ...ref(m["ref"]) } : null;
    case "shell_failed":
      return { type: "shell_failed", reason: isStr(m["reason"]) ? m["reason"] : "", ...ref(m["ref"]) };
    case "shell_output":
      return isShell(m["shell"]) && isStr(m["data"]) ? { type: "shell_output", shell: m["shell"], data: m["data"] } : null;
    case "shell_close":
      return isShell(m["shell"]) ? { type: "shell_close", shell: m["shell"] } : null;
    case "sftp_opened":
      return isShell(m["sftp"]) && isStr(m["home"]) ? { type: "sftp_opened", sftp: m["sftp"], home: m["home"], ...ref(m["ref"]) } : null;
    case "sftp_failed":
      return { type: "sftp_failed", reason: isStr(m["reason"]) ? m["reason"] : "", ...ref(m["ref"]) };
    case "sftp_result": {
      if (!isShell(m["sftp"]) || !isStr(m["ref"]) || typeof m["ok"] !== "boolean") return null;
      const list = entries(m["entries"]);
      const one = m["entry"] === undefined ? null : entry(m["entry"]);
      return {
        type: "sftp_result", sftp: m["sftp"], ref: m["ref"], ok: m["ok"],
        ...(isStr(m["error"]) ? { error: m["error"] } : {}),
        ...(list ? { entries: list } : {}),
        // `stat`'s answer: without these a file on a `password` domain is never found to download, nor an upload resumed.
        ...(one ? { entry: one } : {}),
        ...(m["missing"] === true ? { missing: true } : {}),
        ...(isCount(m["handle"]) ? { handle: m["handle"] } : {}),
        ...(isCount(m["size"]) ? { size: m["size"] } : {}),
        ...(isStr(m["data"]) ? { data: m["data"] } : {}),
        ...(typeof m["eof"] === "boolean" ? { eof: m["eof"] } : {}),
      };
    }
    case "sftp_close":
      return isShell(m["sftp"]) ? { type: "sftp_close", sftp: m["sftp"] } : null;
    default:
      return null;
  }
}
