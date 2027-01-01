// A ship domain whose account quring keeps (`auth: "password"`): this device pins only the addresses — the target and
// its jump hosts as host:port — that the person confirmed once. No username, no credential: the SSH session runs on
// quring and this device relays bytes. A relay to any address that is not one of a domain's pinned ones is refused.
import type { SshAuth, SshEndpoint } from "@contracts/ssh";
import { parseDestination, parseJumpChain, type QuringTarget } from "./target";
import { say } from "./i18n";

export const SSH_PORT = 22;

export interface HostPort {
  host: string;
  port: number;
}

export interface ServerPin {
  domain: string;
  /** The jump hosts in order, then the target (last). */
  endpoints: HostPort[];
  /** The target directory quring named when pinned (the tools' working directory); null when it named none. */
  dir: string | null;
  pinnedAt: string;
}

/** A host as compared: blanks off, brackets off an IPv6 literal, lower case. */
export function normalizeHost(host: string): string {
  const h = host.trim().toLowerCase();
  return h.startsWith("[") && h.endsWith("]") ? h.slice(1, -1) : h;
}

function hostPort(host: string, port: number | null): HostPort {
  return { host: normalizeHost(host), port: port ?? SSH_PORT };
}

/** The addresses in a ship target as quring states it (OpenSSH destinations, ProxyJump list). Throws when malformed. */
export function endpointsFromQuring(t: QuringTarget): HostPort[] {
  const target = parseDestination(t.host);
  const hops = parseJumpChain(t.jumpHost);
  return [...hops.map((h) => hostPort(h.host, h.port)), hostPort(target.host, target.port)];
}

/** The addresses in a customer domain row (`SSH_DOMAINS_PATH`): `target {host, port}` and `jump {host, port}`. Throws when malformed. */
export function endpointsFromDomain(target: { host: string; port?: number | null }, jump: SshEndpoint | null): HostPort[] {
  const t = parseDestination(target.host);
  const hops: HostPort[] = [];
  if (jump) {
    const j = parseDestination(jump.host);
    hops.push(hostPort(j.host, typeof jump.port === "number" ? jump.port : j.port));
  }
  const all = [...hops, hostPort(t.host, typeof target.port === "number" ? target.port : t.port)];
  for (const e of all) if (!Number.isInteger(e.port) || e.port < 1 || e.port > 65535) throw new Error(say("pin.portRange", { port: e.port }));
  return all;
}

/**
 * How a domain authenticates, as this app routes a terminal, a relay call or a [앱으로 보내기]: quring's answer when it has
 * one for the domain; without one (quring not read yet), a domain pinned here only address-only is `password` (the
 * account quring keeps, the session on quring), anything else `key` (the session on this PC).
 */
export function authOf(row: { auth: SshAuth } | undefined, serverPinned: boolean, personalPinned: boolean): SshAuth {
  if (row) return row.auth === "password" ? "password" : "key";
  return serverPinned && !personalPinned ? "password" : "key";
}

/** Whether two address lists are the same, in order. */
export function sameEndpoints(a: HostPort[], b: HostPort[]): boolean {
  return a.length === b.length && a.every((e, i) => normalizeHost(e.host) === normalizeHost(b[i]!.host) && e.port === b[i]!.port);
}

/**
 * Whether quring may have this device open a TCP connection to `host:port` for `domain`: only to one of the addresses
 * pinned for that very domain. Null when allowed, otherwise why not (sent back as `open_failed`).
 */
export function checkOpen(pin: ServerPin | null, domain: string, host: unknown, port: unknown): string | null {
  if (!pin || pin.domain !== domain) return say("pin.none", { domain });
  if (typeof host !== "string" || host.trim() === "") return say("pin.noAddress");
  if (typeof port !== "number" || !Number.isInteger(port) || port < 1 || port > 65535) return say("pin.badPort");
  const h = normalizeHost(host);
  if (!pin.endpoints.some((e) => normalizeHost(e.host) === h && e.port === port)) {
    return say("pin.notRegistered", { host, port, domain });
  }
  return null;
}

function show(e: HostPort): string {
  return e.host.includes(":") ? `[${e.host}]:${e.port}` : `${e.host}:${e.port}`;
}

/** One line for a person: `host:port (경유 a → b)`. */
export function describeServerPin(p: Pick<ServerPin, "endpoints">): string {
  const target = p.endpoints[p.endpoints.length - 1];
  const hops = p.endpoints.slice(0, -1);
  return `${target ? show(target) : "?"}${hops.length > 0 ? say("pin.via", { hops: hops.map(show).join(" → ") }) : ""}`;
}
