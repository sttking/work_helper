// The person's internal servers (a row of control-plane's `ssh-reach.json`, as 서버 names it). The app opens every one of
// them from this PC with a one-off key and a short certificate (ADR d0aw9x) — over the person's own VPN (`vpn`), or
// through the jump VM (`jump`, ProxyJump only). A Tier-1 host is no exception: its own leg's certificate needs the issuer's
// step-up first (Google and a WebAuthn approval, core/stepUp.ts) — and so does a row with no tier, read as Tier-1 (fail
// closed; control-plane states a tier on every internal row, so that should not happen). No personal SSH key and no OS ssh are used, and
// quring holds no key for these hosts and opens no session.
import type { SshReachRow } from "@contracts/ssh";
import { type Hop, needsStepUp, parseReachRow } from "./reach";
import { say } from "./i18n";

export type { Hop } from "./reach";
export type HostRow = SshReachRow;

/** What the endpoint answered: no declaration yet (`available: false`), or the person's rows. */
export type HostsAnswer = { available: false } | { available: true; generatedAt: string | null; hosts: HostRow[] };

/** One row as the server sent it, checked strictly; throws on a malformed one. */
export function parseHostRow(raw: unknown): HostRow {
  return parseReachRow(raw);
}

/** `GET /native/hosts`'s body. Anything but `available: true` with a `hosts` array is no declaration; bad rows are dropped. */
export function parseHostsAnswer(body: unknown): HostsAnswer {
  if (!body || typeof body !== "object" || Array.isArray(body)) return { available: false };
  const o = body as Record<string, unknown>;
  if (o["available"] !== true || !Array.isArray(o["hosts"])) return { available: false };
  const hosts: HostRow[] = [];
  for (const raw of o["hosts"]) {
    try {
      hosts.push(parseHostRow(raw));
    } catch (e) {
      console.warn("[hosts] row dropped:", e instanceof Error ? e.message : e);
    }
  }
  return { available: true, generatedAt: typeof o["generatedAt"] === "string" ? o["generatedAt"] : null, hosts };
}

/** How the app opens an internal row: its own windows, or not at all (no account declared). */
export type HostAction = "app" | "none";

export function hostAction(row: HostRow): HostAction {
  return row.user === null ? "none" : "app";
}

/**
 * The hops to connect through, in order, the server itself last; the host's own leg is marked for the step-up unless its
 * tier is stated as 2 or more (the jump VM's leg never is). The jump VM's leg carries its own name, which its certificate
 * is asked for. Throws when the row has no account.
 */
export function resolveRoute(row: HostRow): Hop[] {
  if (row.user === null) throw new Error(say("hosts.noAccount", { host: row.host }));
  const target: Hop = { host: row.address, port: row.port, user: row.user, ...(needsStepUp(row) ? { stepUp: true } : {}) };
  if (row.route !== "jump") return [target];
  if (!row.jump) throw new Error(say("hosts.noJump", { host: row.host }));
  return [{ host: row.jump.address, port: row.jump.port, user: row.jump.user, ...(row.jump.host ? { name: row.jump.host } : {}) }, target];
}

/** The key the local host-key pin is filed under: `host:port`, host lower-cased. */
export function knownHostKey(h: Pick<Hop, "host" | "port">): string {
  const host = h.host.trim().toLowerCase();
  return host.includes(":") ? `[${host}]:${h.port}` : `${host}:${h.port}`;
}

/** One line for a person: `user@host:port (경유 user@jump:port)`. */
export function describeRoute(hops: Hop[]): string {
  const one = (h: Hop) => `${h.user}@${h.host.includes(":") ? `[${h.host}]` : h.host}:${h.port}`;
  const target = hops[hops.length - 1];
  const via = hops.slice(0, -1);
  return `${target ? one(target) : "?"}${via.length > 0 ? say("hosts.via", { via: via.map(one).join(" → ") }) : ""}`;
}

/** A row's settings for a person, whether or not the app can open it: `user@address:port (경유 …)`. */
export function describeRow(row: HostRow): string {
  const target = `${row.user ?? say("hosts.undeclared")}@${row.address}:${row.port}`;
  return row.route === "jump" && row.jump ? say("hosts.targetVia", { target, user: row.jump.user, address: row.jump.address, port: row.jump.port }) : target;
}

/** Appended to a failed certificate connection: control-plane declared the host, its sshd may not trust the CA yet. */
export const NOT_YET_DEPLOYED = (): string => say("hosts.mayNotTrust");
