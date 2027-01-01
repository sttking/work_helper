// 서버's work space: the app's own page, drawn inside the main window over the console's 서버 screen — a host
// list, a tab per open server, its terminals (the tab split into panes) and its files on the same connection. This is what its preload gives it and
// what it is handed. Like every local page it is bundled, never remote, and nothing it is sent is parsed as HTML.
import type { WorkspaceStyle } from "@contracts/native";
import type { SftpEntry } from "@contracts/ssh";
import type { LanguageApi } from "./language";

/** One host of the person's 서버 list, as the work space draws it. Addresses are shown, never a credential. */
export interface WsHost {
  host: string;
  kind: "internal" | "customer";
  /** `user@address:port (경유 …)` for a person, or the customer domain's target setting. */
  where: string;
  /** The tier as the reach file states it; null for a customer server. A missing tier on an internal row reads as 1. */
  tier: number | null;
  /** `password` — the account quring keeps; `key` — this PC with a certificate; null for an internal box. */
  auth: "key" | "password" | null;
  /** Why it cannot be opened now, in words for the person; null when it can. */
  unavailable: string | null;
}

/** The person's hosts. `reachUnread`: the reach file cannot be read now, so `hosts` lacks what only it says. */
export interface WsHostList {
  hosts: WsHost[];
  reachUnread: boolean;
}

export type WsHostsAnswer = ({ ok: true } & WsHostList) | { ok: false; error: string };

/** What an open terminal (a pane of a tab) can do — decided by where its SSH session runs. */
export interface WsSessionInfo {
  sid: number;
  host: string;
  /** How it is reached, for the status bar. */
  route: string;
  tier: number | null;
  /** L/R/D port forwards — only where the session runs on this PC. */
  forwarding: boolean;
  /** The files pane can follow the terminal's directory — only where the session runs on this PC. */
  follow: boolean;
}

/** The terminal is made at once; how its shell opens comes as `state` events (`ready` carries what it can do). */
export type WsOpenAnswer = { ok: true; sid: number } | { ok: false; error: string };

/** A file row: `mode` is the permission bits when the server told them. */
export type WsEntry = SftpEntry & { mode?: number };

/** One transfer of the queue. `resumable`: a failed or stopped one can go on from where it stopped. */
export interface WsTransfer {
  id: number;
  /** The tab's connection it runs on. */
  conn: number;
  host: string;
  dir: "up" | "down";
  /** The remote path. */
  remote: string;
  /** The file's name for the row. */
  name: string;
  size: number;
  done: number;
  state: "queued" | "running" | "done" | "failed" | "stopped";
  error?: string;
  resumable: boolean;
}

/** The main process's messages to the page. */
export type WsEvent =
  | { type: "data"; sid: number; data: string }
  | { type: "state"; sid: number; state: "connecting" | "step-up" | "ready" | "closed"; message?: string; session?: WsSessionInfo }
  | { type: "cwd"; sid: number; path: string }
  | { type: "transfers"; list: WsTransfer[] }
  /** Open (or bring forward) this host's tab — the console's bridge, the tray or an approval window asked for it. */
  | { type: "focus"; host: string }
  /** The console's theme (설정): its scheme and colour tokens, checked by the main process. */
  | { type: "style"; style: WorkspaceStyle }
  /** A file changed under `dir` on this tab's server (a transfer finished): list it again if shown. */
  | { type: "changed"; sid: number; dir: string };

/** What the page asks about files; every answer is `WsFilesAnswer`. Paths are absolute or under the tab's start directory. */
export type WsFilesRequest =
  | { op: "list"; path: string }
  | { op: "mkdir"; path: string }
  | { op: "rename"; from: string; to: string }
  | { op: "remove"; path: string; dir: boolean }
  | { op: "chmod"; path: string; mode: number }
  /** Pick files (or a folder) on this PC in the system dialog and queue them up into `dir`. */
  | { op: "upload-pick"; dir: string; folder: boolean }
  /** Queue these PC paths (dropped on the pane — a folder is sent with what is in it) up into `dir`. */
  | { op: "upload-paths"; dir: string; paths: string[] }
  /** Ask where to save in the system dialog and queue these remote entries down (a folder with what is in it). */
  | { op: "download"; items: { path: string; dir: boolean }[] };

export type WsFilesAnswer =
  | { ok: true; home?: string; path?: string; entries?: WsEntry[]; queued?: number; cancelled?: boolean }
  | { ok: false; error: string };

export type WsForwardAnswer = { ok: true; forwards: { id: number; label: string }[] } | { ok: false; error: string };

/** `window.quringWorkspace` in the work space page. */
export interface WorkspaceApi extends LanguageApi {
  hosts(): Promise<WsHostsAnswer>;
  /** A new tab on `host`: its own connection and its first terminal. */
  open(host: string, cols: number, rows: number): Promise<WsOpenAnswer>;
  /** A new pane beside `sid`'s: another shell on the same tab's connection (no second step-up). */
  split(sid: number, cols: number, rows: number): Promise<WsOpenAnswer>;
  /** Closes the terminal; the tab's connection closes with its last one. */
  close(sid: number): void;
  /** A new shell for a closed terminal — on the tab's connection while it is up, on a new one otherwise. */
  reconnect(sid: number, cols: number, rows: number): Promise<WsOpenAnswer>;
  input(sid: number, data: string): void;
  resize(sid: number, cols: number, rows: number): void;
  files(sid: number, req: WsFilesRequest): Promise<WsFilesAnswer>;
  /** This terminal's directory now, when the tab can follow it. */
  cwd(sid: number): Promise<string | null>;
  forward(sid: number, req: { add: string } | { remove: number } | { list: true }): Promise<WsForwardAnswer>;
  transfer(id: number, action: "stop" | "resume" | "forget"): void;
  /** The PC paths of files dropped on the page (Electron gives them only to the preload). */
  pathsOf(files: File[]): string[];
  /** The system clipboard, as text — the terminal's copy and paste (the local session grants the page no permission). */
  clipboard: { read(): Promise<string>; write(text: string): void };
  onEvent(cb: (e: WsEvent) => void): void;
}

export const WorkspaceChannel = {
  hosts: "ws:hosts",
  open: "ws:open",
  split: "ws:split",
  close: "ws:close",
  reconnect: "ws:reconnect",
  input: "ws:input",
  resize: "ws:resize",
  files: "ws:files",
  cwd: "ws:cwd",
  forward: "ws:forward",
  transfer: "ws:transfer",
  clipboardRead: "ws:clipboard-read",
  clipboardWrite: "ws:clipboard-write",
  event: "ws:event",
} as const;
