// The `/native/relay` WebSocket between this app and the server: text frames are JSON control messages, binary frames carry
// channel bytes as `[u32 channel][payload]`. The shell reads its own messages (contracts/src/relay.ts); any other message
// that is a JSON object with a string `type` is handed on as it came, for a company-internal extension to take.

import { decodeChannelFrame, encodeChannelFrame, RELAY_WS_PATH, type AppToServer, type ServerToApp } from "@contracts/relay";

export type ServerMessage = ServerToApp;
export type AppMessage = AppToServer;

/** A message the shell does not read: an object with a string `type`, left as it came. */
export interface ExtensionMessage {
  readonly type: string;
  readonly [key: string]: unknown;
}

/** What one text frame is: a message the shell reads, one it leaves to an extension, or nothing it can use. */
export type ParsedMessage = { shell: ServerMessage } | { extension: ExtensionMessage } | null;

const isChannel = (v: unknown): v is number => typeof v === "number" && Number.isInteger(v) && v >= 0 && v <= 0xffffffff;
const isStr = (v: unknown): v is string => typeof v === "string";
const NET_FROM = ["sandbox", "mcp", "quvi"] as const;

/** One text frame from the server, or null when it is not a message this app knows (ignored, never guessed at). */
export function parseServerMessage(text: string): ParsedMessage {
  let m: Record<string, unknown>;
  try {
    const v = JSON.parse(text) as unknown;
    if (!v || typeof v !== "object" || Array.isArray(v)) return null;
    m = v as Record<string, unknown>;
  } catch {
    return null;
  }
  const shell = readShell(m);
  if (shell) return { shell };
  // A message of a kind the shell reads but malformed is dropped, never handed on as an extension's.
  if (SHELL_TYPES.has(m["type"] as string) || !isStr(m["type"])) return null;
  return { extension: m as unknown as ExtensionMessage };
}

const SHELL_TYPES: ReadonlySet<string> = new Set(["ready", "draining", "pc_call_waiting", "pc_call_over", "open", "close", "run_result", "error"]);

function readShell(m: Record<string, unknown>): ServerMessage | null {
  switch (m["type"]) {
    case "ready":
      return {
        type: "ready",
        ...(isStr(m["user"]) ? { user: m["user"] } : {}),
        ...(isStr(m["instance"]) ? { instance: m["instance"] } : {}),
        ...(Array.isArray(m["takes"]) ? { takes: m["takes"].filter(isStr) } : {}),
        ...(m["follows"] === true ? { follows: true as const } : {}),
        ...(typeof m["checkMinutes"] === "number" ? { checkMinutes: m["checkMinutes"] } : {}),
      };
    case "draining":
      return { type: "draining" };
    case "pc_call_waiting":
      return { type: "pc_call_waiting" };
    case "pc_call_over":
      return isStr(m["id"]) ? { type: "pc_call_over", id: m["id"] } : null;
    case "open":
      if (!isChannel(m["channel"]) || !isStr(m["domain"]) || !isStr(m["host"]) || typeof m["port"] !== "number") return null;
      {
        // An older server's MCP relay (ADR w8pc3r), retired (ADR o4wn7s): kept, however malformed, so link.ts refuses it
        // rather than read it as an open for the top-level `domain`.
        const mcp = (m["mcp"] && typeof m["mcp"] === "object" ? m["mcp"] : {}) as Record<string, unknown>;
        const viaPc =
          m["mcp"] === undefined
            ? {}
            : { mcp: { id: Number.isSafeInteger(mcp["id"]) ? (mcp["id"] as number) : 0, name: isStr(mcp["name"]) ? mcp["name"] : "" } };
        // The network through the PC (ADR o4wn7s): kept as it came, so a malformed one is refused (link.ts, core/pcNet.ts
        // `netTagRefusal`), never read as an open for the top-level `domain`. An unknown `from` empties the session.
        const n = (m["net"] && typeof m["net"] === "object" ? m["net"] : {}) as Record<string, unknown>;
        const from = NET_FROM.find((f) => f === n["from"]);
        const netTag =
          m["net"] === undefined
            ? {}
            : {
                net: {
                  session: from && isStr(n["session"]) ? n["session"] : "",
                  title: isStr(n["title"]) ? n["title"] : null,
                  from: from ?? "sandbox",
                },
              };
        return { type: "open", channel: m["channel"], domain: m["domain"], host: m["host"], port: m["port"], ...viaPc, ...netTag };
      }
    case "close":
      return isChannel(m["channel"]) ? { type: "close", channel: m["channel"] } : null;
    case "run_result":
      if (!isStr(m["relayCallId"]) || typeof m["ok"] !== "boolean") return null;
      return { type: "run_result", relayCallId: m["relayCallId"], ok: m["ok"], ...(isStr(m["error"]) ? { error: m["error"] } : {}) };
    case "error":
      return { type: "error", reason: isStr(m["reason"]) ? m["reason"] : "" };
    default:
      return null;
  }
}

/** A binary frame: the channel as an unsigned 32-bit big-endian number, then the bytes (the contract's codec). */
export function encodeFrame(channel: number, payload: Uint8Array): Uint8Array<ArrayBuffer> {
  if (!isChannel(channel)) throw new Error(`bad channel ${channel}`);
  return encodeChannelFrame(channel, payload) as Uint8Array<ArrayBuffer>;
}

/** The channel and bytes of a binary frame, or null when it is shorter than its header. */
export function decodeFrame(frame: Uint8Array): { channel: number; payload: Uint8Array } | null {
  return decodeChannelFrame(frame);
}

/** `wss://host/native/relay` for `https://host` (ws for http — a development server). */
export function relayUrl(serverOrigin: string): string {
  const u = new URL(RELAY_WS_PATH, serverOrigin);
  u.protocol = u.protocol === "https:" ? "wss:" : "ws:";
  return u.href;
}
