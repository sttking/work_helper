// A ship target as quring states it (the domain settings TARGET_HOST, TARGET_DIR, JUMP_HOST) and as this device pinned
// it. The pin keeps quring's three values verbatim next to the connection settings the person entered — addresses, ports,
// account names and host keys, never a credential (ADR d0aw9x); afterwards a quring value that differs from the pinned one
// is refused rather than followed (quring #1555).
import { describeFirstHop, type FirstHop, validateFirstHop } from "./proxy";
import type { JumpVia } from "./reach";
import { say } from "./i18n";

/** The target quring names for a domain. `host` is an OpenSSH destination (`user@host`), `jumpHost` a ProxyJump list. */
export interface QuringTarget {
  host: string;
  dir: string;
  jumpHost: string | null;
}

/**
 * How an endpoint logs in: always a one-off key and a short certificate from the issuer (ADR d0aw9x). No key file, ssh-agent,
 * password or keyboard-interactive answer of the person's is used or stored (decided 2026-11-07); a pin made before
 * (`device`, `key`, `password`, `agent`, `keyboard-interactive`) is read as this and rewritten without its credential
 * (`scrubPin`).
 */
export type Auth = { kind: "cert" };

/** One machine the app connects to — a jump host or the target itself. */
export interface Endpoint {
  host: string;
  port: number;
  username: string;
  auth: Auth;
  /** control-plane's name for the host, which its certificate is asked for — the jump VM's (`jump`); absent: the domain's. */
  name?: string;
  /** The host key's `SHA256:…` fingerprint, pinned on the first connection the person confirmed. */
  hostKey?: string;
}

export interface ConnectOptions {
  /** Seconds to wait for the connection and handshake; null leaves ssh2's own default. */
  connectTimeoutSec: number | null;
  /** Also offer the old algorithms ssh2 supports but does not offer by default (sha1 kex, cbc ciphers, ssh-dss, …). */
  legacyAlgorithms: boolean;
  /** How the first hop is reached: a SOCKS5 or HTTP CONNECT proxy without authentication; absent or null is direct. */
  firstHop?: FirstHop | null;
}

export interface PinnedTarget {
  domain: string;
  /** quring's values when the person pinned them. */
  quring: QuringTarget;
  /** The jump hosts in order, then the target. */
  hops: Endpoint[];
  target: Endpoint;
  options: ConnectOptions;
  /**
   * control-plane's `jump` route the pin was made with (the first hop is then its jump VM, the target its address);
   * absent or null for a direct pin. A different route later is refused, never followed (core/reach.ts `viaDrift`).
   */
  via?: JumpVia | null;
  pinnedAt: string;
}

/** The quring values with surrounding blanks removed and an empty jump host as none. */
export function normalizeQuringTarget(t: QuringTarget): QuringTarget {
  const jump = t.jumpHost?.trim() ?? "";
  return { host: t.host.trim(), dir: t.dir.trim(), jumpHost: jump === "" ? null : jump };
}

/** The names of the fields where quring's target differs from the pinned one; empty when they agree. */
export function targetDrift(fromQuring: QuringTarget, pinned: QuringTarget): (keyof QuringTarget)[] {
  const a = normalizeQuringTarget(fromQuring);
  const b = normalizeQuringTarget(pinned);
  const out: (keyof QuringTarget)[] = [];
  if (a.host !== b.host) out.push("host");
  if (a.dir !== b.dir) out.push("dir");
  if (a.jumpHost !== b.jumpHost) out.push("jumpHost");
  return out;
}

export interface Destination {
  username: string | null;
  host: string;
  port: number | null;
}

/**
 * An OpenSSH destination: `host`, `user@host`, `user@host:port`, `ssh://user@host:port`, `[v6addr]:port`.
 * Throws on an empty or malformed one.
 */
export function parseDestination(raw: string): Destination {
  let s = raw.trim();
  if (s.startsWith("ssh://")) s = s.slice("ssh://".length).replace(/\/$/, "");
  if (s === "") throw new Error(say("target.emptyHost"));
  let username: string | null = null;
  const at = s.lastIndexOf("@");
  if (at >= 0) {
    username = s.slice(0, at);
    s = s.slice(at + 1);
    if (username === "") throw new Error(say("target.emptyUser", { target: raw }));
  }
  let host = s;
  let port: number | null = null;
  const v6 = /^\[([^\]]+)\](?::(\d+))?$/.exec(s);
  if (v6) {
    host = v6[1]!;
    port = v6[2] ? Number(v6[2]) : null;
  } else if ((s.match(/:/g) ?? []).length === 1) {
    const [h, p] = s.split(":");
    if (!/^\d+$/.test(p!)) throw new Error(say("target.portNotNumber", { target: raw }));
    host = h!;
    port = Number(p);
  }
  if (host === "" || /[\s/]/.test(host)) throw new Error(say("target.badHost", { target: raw }));
  if (port !== null && (port < 1 || port > 65535)) throw new Error(say("target.portRange", { target: raw }));
  return { username, host, port };
}

/** A ProxyJump list (`a,user@b:2222`) in order; null or blank is no hop. */
export function parseJumpChain(raw: string | null): Destination[] {
  if (raw === null || raw.trim() === "") return [];
  return raw.split(",").map(parseDestination);
}

/** One line for a person: `user@host:port`. */
export function describeEndpoint(e: Pick<Endpoint, "username" | "host" | "port">): string {
  const host = e.host.includes(":") ? `[${e.host}]` : e.host;
  return `${e.username}@${host}:${e.port}`;
}

/** The whole route for a person: `user@host:port:/dir (경유 a → b)`. */
export function describePinned(p: PinnedTarget): string {
  const route = [...(p.options.firstHop ? [describeFirstHop(p.options.firstHop)] : []), ...p.hops.map(describeEndpoint)];
  const via = route.length > 0 ? say("target.route", { route: route.join(" → ") }) : "";
  return `${describeEndpoint(p.target)}:${p.quring.dir}${via}`;
}

/** quring's values in one line, as the domain settings say them. */
export function describeQuring(t: QuringTarget): string {
  const n = normalizeQuringTarget(t);
  return `${n.host}:${n.dir}${n.jumpHost ? say("target.jump", { jumpHost: n.jumpHost }) : ""}`;
}

/**
 * A stored pin as this app reads it now: every endpoint logs in with a certificate, and nothing the person once entered as
 * a credential — a key path and its passphrase, a password, an agent socket, a proxy's user and password — survives, and
 * a ProxyCommand first hop (which could run the person's own `ssh -i …`) becomes a direct connection.
 * `changed` says the stored form held something to drop (the store then rewrites it, so the file keeps none).
 */
export function scrubPin(pin: PinnedTarget): { pin: PinnedTarget; changed: boolean } {
  const before = JSON.stringify(pin);
  const ep = (e: Endpoint): Endpoint => ({
    host: e.host,
    port: e.port,
    username: e.username,
    auth: { kind: "cert" },
    ...(typeof e.hostKey === "string" ? { hostKey: e.hostKey } : {}),
  });
  let firstHop: FirstHop | null;
  try {
    firstHop = validateFirstHop(pin.options?.firstHop ?? null);
  } catch {
    firstHop = null;
  }
  const out: PinnedTarget = {
    ...pin,
    hops: (pin.hops ?? []).map(ep),
    target: ep(pin.target),
    options: { ...pin.options, firstHop },
  };
  return { pin: out, changed: JSON.stringify(out) !== before };
}
