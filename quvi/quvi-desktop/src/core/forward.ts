// Port forwarding for the person's terminal session (never for agent tools), in OpenSSH's own spelling:
//   L [bind_address:]port:host:hostport   local port → host:hostport seen from the target
//   R [bind_address:]port:host:hostport   port on the target → host:hostport seen from this device
//   D [bind_address:]port                 a SOCKS5 proxy on this device, exits from the target
// A missing bind address is the loopback (OpenSSH's default), so nothing is opened to the network by accident.
import { say } from "./i18n";

export interface TunnelForward {
  kind: "local" | "remote";
  bindHost: string;
  bindPort: number;
  host: string;
  port: number;
}

export type ForwardSpec = TunnelForward | { kind: "dynamic"; bindHost: string; bindPort: number };

/** Splits on ':' outside [brackets]; brackets around an IPv6 address are removed. */
function fields(s: string): string[] {
  const out: string[] = [];
  let cur = "";
  let depth = 0;
  for (const ch of s) {
    if (ch === "[") depth++;
    else if (ch === "]") depth--;
    else if (ch === ":" && depth === 0) {
      out.push(cur);
      cur = "";
      continue;
    } else cur += ch;
    if (depth < 0 || depth > 1) throw new Error(say("forward.brackets"));
  }
  if (depth !== 0) throw new Error(say("forward.brackets"));
  out.push(cur);
  return out;
}

function port(s: string, allowZero: boolean): number {
  if (!/^\d+$/.test(s)) throw new Error(say("forward.portNotNumber", { port: s }));
  const n = Number(s);
  if (n > 65535 || (n === 0 && !allowZero)) throw new Error(say("forward.portRange", { port: s }));
  return n;
}

function host(s: string): string {
  if (s === "" || /\s/.test(s)) throw new Error(say("forward.badHost", { host: JSON.stringify(s) }));
  return s;
}

const KIND: Record<string, ForwardSpec["kind"]> = { L: "local", R: "remote", D: "dynamic" };

/** One forwarding line, e.g. `L 8080:localhost:80`, `-R 9000:127.0.0.1:3000`, `D 1080`. Throws on anything else. */
export function parseForward(line: string): ForwardSpec {
  const m = /^\s*-?([LRD])\s*(\S+)\s*$/i.exec(line);
  if (!m) throw new Error(say("forward.kind"));
  const kind = KIND[m[1]!.toUpperCase()]!;
  const f = fields(m[2]!);
  const loopback = kind === "remote" ? "localhost" : "127.0.0.1";
  if (kind === "dynamic") {
    if (f.length === 1) return { kind, bindHost: loopback, bindPort: port(f[0]!, false) };
    if (f.length === 2) return { kind, bindHost: host(f[0]!), bindPort: port(f[1]!, false) };
    throw new Error(say("forward.dynamic"));
  }
  // A remote forward may ask the target to choose the port (0); a local one names its own.
  if (f.length === 3) return { kind, bindHost: loopback, bindPort: port(f[0]!, kind === "remote"), host: host(f[1]!), port: port(f[2]!, false) };
  if (f.length === 4) return { kind, bindHost: host(f[0]!), bindPort: port(f[1]!, kind === "remote"), host: host(f[2]!), port: port(f[3]!, false) };
  throw new Error(say("forward.local", { kind: m[1]!.toUpperCase() }));
}

export function describeForward(f: ForwardSpec): string {
  const b = (h: string) => (h.includes(":") ? `[${h}]` : h);
  if (f.kind === "dynamic") return `D ${b(f.bindHost)}:${f.bindPort} (SOCKS5)`;
  return `${f.kind === "local" ? "L" : "R"} ${b(f.bindHost)}:${f.bindPort} → ${b(f.host)}:${f.port}`;
}

// ---- the SOCKS5 server side of a dynamic forward ----

/** The client's greeting: null until complete; whether it offers "no authentication". */
export function parseSocksGreeting(b: Buffer): { length: number; noAuth: boolean } | null {
  if (b.length < 2) return null;
  if (b[0] !== 0x05) throw new Error("not SOCKS5");
  const n = b[1]!;
  if (b.length < 2 + n) return null;
  return { length: 2 + n, noAuth: b.subarray(2, 2 + n).includes(0x00) };
}

/** A CONNECT request: null until complete. Other commands are refused. */
export function parseSocksConnect(b: Buffer): { length: number; host: string; port: number } | null {
  if (b.length < 5) return null;
  if (b[0] !== 0x05) throw new Error("not SOCKS5");
  if (b[1] !== 0x01) throw new Error("only CONNECT");
  const atyp = b[3];
  let at = 4;
  let h: string;
  if (atyp === 0x01) {
    if (b.length < at + 4 + 2) return null;
    h = [...b.subarray(at, at + 4)].join(".");
    at += 4;
  } else if (atyp === 0x03) {
    const len = b[4]!;
    if (b.length < 5 + len + 2) return null;
    h = b.subarray(5, 5 + len).toString("utf8");
    at = 5 + len;
  } else if (atyp === 0x04) {
    if (b.length < at + 16 + 2) return null;
    const g: string[] = [];
    for (let i = 0; i < 8; i++) g.push(b.readUInt16BE(at + i * 2).toString(16));
    h = g.join(":");
    at += 16;
  } else {
    throw new Error("address type");
  }
  return { length: at + 2, host: h, port: b.readUInt16BE(at) };
}

/** The server's reply: `rep` 0 succeeded, 1 general failure, 7 command not supported, 8 address type not supported. */
export function socksReply(rep: number): Buffer {
  return Buffer.from([0x05, rep, 0x00, 0x01, 0, 0, 0, 0, 0, 0]);
}
