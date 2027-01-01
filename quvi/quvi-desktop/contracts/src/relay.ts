// The relay WebSocket between the app and the server — `GET /native/relay` (upgrade). Text frames are one JSON message;
// binary frames are channel data. The shell's own messages only: the link itself, a channel opened from this PC, and
// the network through the PC. A `password` domain's messages (host-key questions, prompts, the 작업 공간's terminals and
// files) are in ./ssh.ts; an extension's ride the same socket and are that extension's contract. The link passes any
// message it does not read itself to its parts (main/relay/link.ts) and ignores one nobody takes.
import type { NativeAskRead, NativeAskWindow } from "./native";
import type { NetOpenTag } from "./remote";

/** The app's first message. */
export interface HelloMsg {
  type: "hello";
  device: string;
  version: string;
  /** This app knows `draining`: a server says it only to one that does. An older server does not read it. */
  handover: true;
  /**
   * The app holds another socket whose server said `draining`: the server keeps that one beside this. Absent, a socket of the
   * same device replaces the older. An older server does not read it.
   */
  beside?: true;
  /** This app answers {@link AsksMsg}. An older server does not read it. */
  asks?: true;
}
/** The app opened the connection asked for. */
export interface OpenedMsg {
  type: "opened";
  channel: number;
}
export interface OpenFailedMsg {
  type: "open_failed";
  channel: number;
  reason: string;
}
/** Either way: the channel is over (the socket closed, or the server is done with it). */
export interface CloseMsg {
  type: "close";
  channel: number;
}
/** After the person approved a relayed call whose run the server keeps: run it on this socket's slot. */
export interface RunCallMsg {
  type: "run_call";
  /** The relay call's id, as `GET /relay/pending` lists it. */
  relayCallId: string;
}

/** The answer to {@link AsksMsg}: `windows` of a `read`, `did` of the others (`NativeMarked`, `NativeWritten`). Neither when it could not. */
export interface AsksToldMsg {
  type: "asks_told";
  id: string;
  /** Without the names and paths of the PC, which stand in `withheld`, unless `names` was asked. */
  windows?: (NativeAskWindow | NativeAskRead)[];
  /** `windows` answer `agent`. */
  withoutPcNames?: true;
  did?: string;
}

/** The app restarts into a new version and is back within a minute or two: a call made meanwhile waits for it. */
export interface RestartingMsg {
  type: "restarting";
}
/** A received version has waited too long and cannot go in by itself, for what the person can end. Said once. */
export interface UpdateWaitsMsg {
  type: "update_waits";
  /** The version waiting. */
  version: string;
  /** ISO-8601. */
  since: string;
  why: string;
}

export interface ReadyMsg {
  type: "ready";
  /** The signed-in account the link is for — whose the app's log lines are. An older server does not say it. */
  user?: string;
  /** The server's name for itself. An older server, or one that runs alone, may not say it. */
  instance?: string;
  /** What the app may say of itself besides `hello`: {@link RestartingMsg}, {@link UpdateWaitsMsg}. An older server names none. */
  takes?: string[];
  /** A turn on this server goes on reaching the app when it links to the server that took over. An older server does not say it. */
  follows?: true;
  /** Minutes between two of the app's looks for a new version. */
  checkMinutes?: number;
}
/**
 * This server is being replaced: it finishes the turns it has and takes no new ones. The app keeps this socket until the server
 * closes it, and opens a second one. Said once a socket, right after `ready` when the server was already draining.
 */
export interface DrainingMsg {
  type: "draining";
}
/** A call is waiting for this person: read `GET /relay/pending`. What the console's live stream used to say. */
export interface PcCallWaitingMsg {
  type: "pc_call_waiting";
}
/** Nobody waits any more for a call this app took up, as when its turn was stopped elsewhere: what runs of it is to end. */
export interface PcCallOverMsg {
  type: "pc_call_over";
  id: string;
}
/**
 * Open a connection from the PC to host:port. With `net` it is one connection of a conversation's network through the PC
 * (ADR o4wn7s, {@link NetOpenTag}): the app opens it only where it may and the person approved for that conversation,
 * straight from this PC, and relays bytes it cannot read; `domain` is then `""`. Without it the channel is a domain's
 * pinned address — the extension that pinned it opens or refuses it.
 */
export interface OpenMsg {
  type: "open";
  channel: number;
  domain: string;
  host: string;
  port: number;
  /** An older server's MCP relay (ADR w8pc3r), retired: refused; an MCP server through this PC comes as `net`. */
  mcp?: { id: number; name: string };
  net?: NetOpenTag;
}
/**
 * The voice of the same person in a browser's tab asks for the windows on which the app itself asks, or for a mark or words there. Sent only
 * to an app whose `hello` said `asks`. Nothing it can ask presses, ticks or answers.
 */
export interface AsksMsg {
  type: "asks";
  id: string;
  what: "read" | "mark" | "write";
  /** `NativeAskWindow.id`; of a `read`, the one window that is asked about, whose names are then told as well where `names` lets them. */
  window?: number;
  button?: string | null;
  text?: string | null;
  /** Of a `read`: the deployment lets the names and paths of the PC go over the server. Absent, they stay here. */
  names?: boolean;
  /** Of a `read`: for the agent, without the names of the PC and all that lets one be guessed. Stands over `names`. */
  agent?: boolean;
}

/** The outcome of a `run_call`, for the app's own display; the conversation is told by the server as for a result. */
export interface RunResultMsg {
  type: "run_result";
  relayCallId: string;
  ok: boolean;
  error?: string;
}
/** A message the server could not act on (bad JSON, unknown type, not allowed). */
export interface ErrorMsg {
  type: "error";
  reason: string;
}

export type AppToServer = HelloMsg | OpenedMsg | OpenFailedMsg | CloseMsg | RunCallMsg | RestartingMsg | UpdateWaitsMsg;
/** What the shell reads; every other `type` is handed to the extensions as it came. */
export type ServerToApp = ReadyMsg | DrainingMsg | PcCallWaitingMsg | PcCallOverMsg | OpenMsg | CloseMsg | RunResultMsg | ErrorMsg;

/**
 * The relay socket's path. The upgrade is authenticated as the app's other writes: the sign-in cookie, and `Origin` equal
 * to the server's own origin (or `Sec-Fetch-Site: same-origin`); anything else is refused with 401/403 before the upgrade.
 * The first message must be `hello`; anything else first closes the socket (1008). A deploy closes it (1012).
 */
export const RELAY_WS_PATH = "/native/relay";

/** Binary frame: `[u32 big-endian channel][payload]`. */
export function encodeChannelFrame(channel: number, payload: Uint8Array): Uint8Array {
  const out = new Uint8Array(4 + payload.byteLength);
  new DataView(out.buffer, out.byteOffset, out.byteLength).setUint32(0, channel >>> 0, false);
  out.set(payload, 4);
  return out;
}

/** Splits a binary frame; null when it is shorter than the channel header. The payload is a view, not a copy. */
export function decodeChannelFrame(frame: Uint8Array): { channel: number; payload: Uint8Array } | null {
  if (frame.byteLength < 4) return null;
  const channel = new DataView(frame.buffer, frame.byteOffset, frame.byteLength).getUint32(0, false);
  return { channel, payload: frame.subarray(4) };
}
