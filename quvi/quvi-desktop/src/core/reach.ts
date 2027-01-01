// control-plane's declaration of who reaches which SSH host (`ssh-reach.json`, `SshReachRow`), as this app reads it: the
// strict checks every address, port and user passes before the app connects to it or puts it on a command line, and the
// route a `key` customer domain takes — through control-plane's jump VM (`jump`: PC → jump → customer, ProxyJump only,
// a short certificate on the jump leg) or straight from this PC to the domain's pinned target (`customer_vpn`).
import { jumpTargets, type SshReachRow, type SshRoute } from "@contracts/ssh";
import { say } from "./i18n";

/** One SSH hop: where to connect and as whom. */
export interface Hop {
  host: string;
  port: number;
  user: string;
  /**
   * control-plane's name for this host, which its certificate is asked for — set on the jump VM's leg (`jump`), whose
   * certificate is not the connection's host's. Absent: the connection's own host.
   */
  name?: string;
  /** A Tier-1 (or tier-less) host's own leg: its certificate needs the issuer's step-up first (core/stepUp.ts, ADR yd4q8m). */
  stepUp?: boolean;
}

const IPV4 = /^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$/;
const HOSTNAME = /^(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$/;
const USER = /^[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}$/;

export function isIpv4(v: string): boolean {
  return IPV4.test(v);
}

/** An IPv4 literal as written; with `hostnameOk`, a DNS name too. Nothing else (no blanks, no `@`, no shell characters). */
export function checkAddress(v: unknown, what: string, hostnameOk = true): string {
  if (typeof v !== "string" || !(IPV4.test(v) || (hostnameOk && HOSTNAME.test(v) && !/^[\d.]+$/.test(v)))) {
    throw new Error(say("reach.badName", { what, value: String(v) }));
  }
  return v;
}

export function checkPort(v: unknown, what: string): number {
  if (typeof v !== "number" || !Number.isInteger(v) || v < 1 || v > 65535) throw new Error(say("reach.badPort", { what, value: String(v) }));
  return v;
}

/** control-plane's name for a host: a DNS label or name, as the issuer knows it. */
export function checkName(v: unknown, what: string): string {
  if (typeof v !== "string" || !HOSTNAME.test(v)) throw new Error(say("reach.badAddress", { what, value: String(v) }));
  return v;
}

/** A login name: letters, digits, `_ . -`, not starting with `-` or `.`. */
export function checkUser(v: unknown, what: string): string {
  if (typeof v !== "string" || !USER.test(v)) throw new Error(say("reach.badUser", { what, value: String(v) }));
  return v;
}

const ROUTES: readonly SshRoute[] = ["vpn", "jump", "customer_vpn"];

/**
 * One row as quring passed it on, checked strictly; throws on a malformed one. The `jump` route's target must be an IPv4
 * literal (control-plane's contract) and needs its jump. An `app_key` field is tolerated and ignored: every host is opened
 * with a one-off key and a certificate, Tier-1 included (ADR d0aw9x). So is `agent_user` (ADR o4wn7s).
 */
export function parseReachRow(raw: unknown): SshReachRow {
  const r = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const host = typeof r["host"] === "string" ? r["host"].trim() : "";
  if (host === "") throw new Error(say("reach.noName"));
  const route = r["route"];
  if (typeof route !== "string" || !ROUTES.includes(route as SshRoute)) throw new Error(say("reach.badRoute", { host, route: String(route) }));
  const row: SshReachRow = {
    host,
    address: checkAddress(r["address"], say("reach.address", { host }), route !== "jump"),
    port: checkPort(r["port"], host),
    user: r["user"] === null || r["user"] === undefined ? null : checkUser(r["user"], host),
    route: route as SshRoute,
  };
  if (typeof r["tier"] === "number" && Number.isInteger(r["tier"])) row.tier = r["tier"];
  // `agent_user` (control-plane#167) is not read: every call on a box logs in as the person's `user` (ADR o4wn7s §2 (1)).
  if (route === "jump") {
    const j = (r["jump"] && typeof r["jump"] === "object" ? r["jump"] : null) as Record<string, unknown> | null;
    if (!j) throw new Error(say("hosts.noJump", { host }));
    row.jump = {
      ...(j["host"] === undefined || j["host"] === null ? {} : { host: checkName(j["host"], say("reach.jumpName", { host })) }),
      address: checkAddress(j["address"], say("reach.jumpAddress", { host })),
      port: checkPort(j["port"], say("reach.jump", { host })),
      user: checkUser(j["user"], say("reach.jump", { host })),
    };
    // Every address the jump VM opens for the project (control-plane writes it beside the first); IPv4 literals only.
    if (r["targets"] !== undefined && r["targets"] !== null) {
      if (!Array.isArray(r["targets"])) throw new Error(say("reach.badTargets", { host }));
      row.targets = (r["targets"] as unknown[]).map((t) => {
        const o = (t && typeof t === "object" ? t : {}) as Record<string, unknown>;
        return { address: checkAddress(o["address"], say("reach.target", { host }), false), port: checkPort(o["port"], say("reach.target", { host })) };
      });
    }
  }
  return row;
}

/**
 * Whether a host's own leg needs the step-up: fail closed — anything but a `tier` stated as a number of 2 or more (tier 1,
 * no tier, or a malformed one) is treated as Tier-1 (ADR d0aw9x). control-plane states `tier` on every internal row, so a row
 * without one should not happen; if it does, it costs a step-up rather than opening a Tier-1 box without one.
 */
export function needsStepUp(row: Pick<SshReachRow, "tier">): boolean {
  return !(typeof row.tier === "number" && Number.isFinite(row.tier) && row.tier >= 2);
}

/** The jump VM leg of a domain on the `jump` route, and the customer addresses behind it. */
export interface JumpVia {
  jump: Hop;
  /** The row's first SSH address (what an older control-plane file names alone). */
  address: string;
  port: number;
  /**
   * Every address the jump VM opens for the project — the domain's target must be one of them. `keyRouteOf` always
   * fills it; a copy kept on the device from before has none and names only `address`/`port`.
   */
  targets?: { address: string; port: number }[];
}

/**
 * How the app reaches a `key` domain: `direct` — this PC to the domain's pinned target (the `customer_vpn` route, or no
 * row); `jump` — through control-plane's jump VM to one of the row's opened addresses. Throws on a malformed `jump` row.
 */
export type KeyRoute = { route: "direct" } | { route: "jump"; via: JumpVia };

export function keyRouteOf(reach: SshReachRow | null | undefined): KeyRoute {
  if (!reach || reach.route !== "jump") return { route: "direct" };
  const row = parseReachRow(reach);
  const j = row.jump!;
  return { route: "jump", via: { jump: { host: j.address, port: j.port, user: j.user, ...(j.host ? { name: j.host } : {}) }, address: row.address, port: row.port, targets: jumpTargets(row) } };
}

/** Whether `host:port` is one of the addresses the jump VM opens on `via`. */
export function jumpOpens(via: Pick<JumpVia, "address" | "port" | "targets">, host: string, port: number): boolean {
  const h = host.trim().toLowerCase();
  return opened(via).some((t) => t.address.toLowerCase() === h && t.port === port);
}

/** `a:22, b:22` — the opened addresses, for a refusal in words. */
export function describeTargets(via: Pick<JumpVia, "address" | "port" | "targets">): string {
  return opened(via).map((t) => `${t.address}:${t.port}`).join(", ");
}

/** A copy kept from before `targets` existed names only its first address. */
const opened = (via: Pick<JumpVia, "address" | "port" | "targets">) => (via.targets?.length ? via.targets : [{ address: via.address, port: via.port }]);

export function sameVia(a: JumpVia | null | undefined, b: JumpVia | null | undefined): boolean {
  if (!a || !b) return !a && !b;
  return a.address === b.address && a.port === b.port && a.jump.host === b.jump.host && a.jump.port === b.jump.port && a.jump.user === b.jump.user;
}

/**
 * Whether the route a domain was pinned with still is control-plane's: null when it is (or when control-plane's answer is
 * not known yet), otherwise why not in words for the person.
 */
export function viaDrift(domain: string, pinned: JumpVia | null | undefined, now: KeyRoute | undefined): string | null {
  if (now === undefined) return null;
  const current = now.route === "jump" ? now.via : null;
  if (sameVia(pinned, current)) return null;
  return (
    say("reach.pinDiffers", { domain, pinned: pinned ? describeVia(pinned) : say("proxy.direct"), now: current ? describeVia(current) : say("proxy.direct") })
  );
}

/** `address:port (경유 user@jump:port)`. */
export function describeVia(v: JumpVia): string {
  return say("reach.via", { address: v.address, port: v.port, user: v.jump.user, jump: v.jump.host, jumpPort: v.jump.port });
}
