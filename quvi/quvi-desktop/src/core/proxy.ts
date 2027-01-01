// How the first hop is reached when not by a plain TCP connection: a SOCKS5 proxy (RFC 1928, no authentication) or an
// HTTP CONNECT proxy (no Proxy-Authorization). It is entered by the person on this device when pinning a target — never
// taken from quring or a tool call. No proxy user or password is taken or stored, and no ProxyCommand is run — a command
// the person types could open the connection with their own key (`ssh -i …`); the PC keeps no credential and no
// connection uses a personal key (ADR d0aw9x, decided 2026-11-07).
import net from "node:net";
import { say } from "./i18n";

export interface ProxyHop {
  kind: "socks5" | "http";
  host: string;
  port: number;
}

export type FirstHop = ProxyHop;

function port(v: unknown, what: string): number {
  const n = Number(v);
  if (!Number.isInteger(n) || n < 1 || n > 65535) throw new Error(say("proxy.badPort", { what }));
  return n;
}

/**
 * The person's first-hop setting as stored, or null for a direct connection; throws on an incomplete one. A proxy user or
 * password (an older pin's) is dropped, never kept.
 */
export function validateFirstHop(raw: unknown): FirstHop | null {
  if (raw === null || raw === undefined) return null;
  if (typeof raw !== "object") throw new Error(say("proxy.bad"));
  const r = raw as Record<string, unknown>;
  switch (r["kind"]) {
    case "none":
      return null;
    case "command":
      throw new Error(say("proxy.command"));
    case "socks5":
    case "http": {
      const host = typeof r["host"] === "string" ? r["host"].trim() : "";
      if (host === "" || /[\s/]/.test(host)) throw new Error(say("proxy.badHost"));
      return { kind: r["kind"], host, port: port(r["port"], say("proxy.proxy")) };
    }
    default:
      throw new Error(say("proxy.pick"));
  }
}

/** One line for a person. */
export function describeFirstHop(f: FirstHop | null): string {
  if (!f) return say("proxy.direct");
  return `${f.kind === "socks5" ? "SOCKS5" : "HTTP CONNECT"} ${f.host}:${f.port}`;
}

// ---- the wire ----

export function socks5ConnectRequest(host: string, port: number): Buffer {
  let addr: Buffer;
  if (net.isIPv4(host)) addr = Buffer.from([0x01, ...host.split(".").map(Number)]);
  else if (net.isIPv6(host)) addr = Buffer.concat([Buffer.from([0x04]), ipv6Bytes(host)]);
  else {
    const name = Buffer.from(host);
    if (name.length > 255) throw new Error("host name too long for SOCKS5");
    addr = Buffer.concat([Buffer.from([0x03, name.length]), name]);
  }
  return Buffer.concat([Buffer.from([0x05, 0x01, 0x00]), addr, Buffer.from([port >> 8, port & 0xff])]);
}

export function ipv6Bytes(ip: string): Buffer {
  const [head, tail] = ip.includes("::") ? ip.split("::") : [ip, undefined];
  const h = head ? head.split(":") : [];
  const t = tail ? tail.split(":") : [];
  const groups = tail === undefined ? h : [...h, ...Array(8 - h.length - t.length).fill("0"), ...t];
  const b = Buffer.alloc(16);
  groups.forEach((g, i) => b.writeUInt16BE(parseInt(g, 16), i * 2));
  return b;
}

export function httpConnectRequest(host: string, port: number): string {
  const target = `${net.isIPv6(host) ? `[${host}]` : host}:${port}`;
  return `CONNECT ${target} HTTP/1.1\r\nHost: ${target}\r\n\r\n`;
}

/** Reads exactly what a handshake needs from a socket, leaving the rest in it. */
class Reader {
  private buf = Buffer.alloc(0);
  private wait: (() => void) | null = null;
  private failed: Error | null = null;
  private readonly onData = (d: Buffer) => {
    this.buf = Buffer.concat([this.buf, d]);
    this.wait?.();
  };
  private readonly onEnd = () => this.fail(new Error(say("proxy.closed")));
  private readonly onError = (e: Error) => this.fail(e);

  constructor(private readonly sock: net.Socket) {
    sock.on("data", this.onData);
    sock.on("end", this.onEnd);
    sock.on("error", this.onError);
  }

  private fail(e: Error): void {
    this.failed = e;
    this.wait?.();
  }

  async until(done: (b: Buffer) => number | null): Promise<Buffer> {
    for (;;) {
      if (this.failed) throw this.failed;
      const n = done(this.buf);
      if (n !== null) {
        const out = this.buf.subarray(0, n);
        this.buf = this.buf.subarray(n);
        return out;
      }
      await new Promise<void>((r) => (this.wait = r));
      this.wait = null;
    }
  }

  exactly(n: number): Promise<Buffer> {
    return this.until((b) => (b.length >= n ? n : null));
  }

  /** Stops reading and gives back what was read past the handshake. */
  release(): void {
    this.sock.off("data", this.onData);
    this.sock.off("end", this.onEnd);
    this.sock.off("error", this.onError);
    this.sock.pause();
    if (this.buf.length > 0) this.sock.unshift(this.buf);
  }
}

const SOCKS_REPLY: Record<number, string> = {
  1: "general failure",
  2: "not allowed by ruleset",
  3: "network unreachable",
  4: "host unreachable",
  5: "connection refused",
  6: "TTL expired",
  7: "command not supported",
  8: "address type not supported",
};

async function socks5(sock: net.Socket, r: Reader, _p: ProxyHop, host: string, port: number): Promise<void> {
  // "No authentication" is the only method offered: the PC keeps no proxy credential (ADR d0aw9x).
  sock.write(Buffer.from([0x05, 0x01, 0x00]));
  const [ver, method] = await r.exactly(2);
  if (ver !== 0x05) throw new Error(say("proxy.notSocks"));
  if (method !== 0x00) throw new Error(say("proxy.auth"));
  sock.write(socks5ConnectRequest(host, port));
  const head = await r.exactly(4);
  if (head[1] !== 0x00) throw new Error(say("proxy.socks", { reply: SOCKS_REPLY[head[1]!] ?? `reply ${head[1]}` }));
  const atyp = head[3];
  const addrLen = atyp === 0x01 ? 4 : atyp === 0x04 ? 16 : atyp === 0x03 ? (await r.exactly(1))[0]! : -1;
  if (addrLen < 0) throw new Error(say("proxy.unreadable"));
  await r.exactly(addrLen + 2);
}

async function httpConnect(sock: net.Socket, r: Reader, _p: ProxyHop, host: string, port: number): Promise<void> {
  sock.write(httpConnectRequest(host, port));
  const head = (
    await r.until((b) => {
      const i = b.indexOf("\r\n\r\n");
      return i < 0 ? null : i + 4;
    })
  ).toString("latin1");
  const status = /^HTTP\/1\.[01] (\d{3})/.exec(head);
  if (!status || status[1] !== "200") throw new Error(say("proxy.http", { reply: head.split("\r\n")[0] }));
}

/** A socket to `host:port` through the proxy, ready for ssh2's `sock`. */
export async function openProxyTunnel(
  p: ProxyHop,
  host: string,
  port: number,
  timeoutMs?: number,
): Promise<net.Socket> {
  const sock = net.connect({ host: p.host, port: p.port });
  const timer = timeoutMs ? setTimeout(() => sock.destroy(new Error(say("proxy.timeout", { host: p.host, port: p.port }))), timeoutMs) : null;
  try {
    await new Promise<void>((resolve, reject) => {
      sock.once("connect", resolve);
      sock.once("error", reject);
    });
    const r = new Reader(sock);
    if (p.kind === "socks5") await socks5(sock, r, p, host, port);
    else await httpConnect(sock, r, p, host, port);
    r.release();
    return sock;
  } catch (e) {
    sock.destroy();
    throw e instanceof Error ? new Error(say("proxy.error", { host: p.host, port: p.port, error: e.message })) : e;
  } finally {
    if (timer) clearTimeout(timer);
  }
}
