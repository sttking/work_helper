// What a `key` domain connects to: the domain's settings as its managers wrote them in quring, on the route control-plane
// declares — read again for every connection and followed when they change (decided 2026-11-08, ADR v3hq8d). Nothing is
// registered by the person on the PC and nothing has to be cleared from the tray when a setting moves. What this device
// keeps is only what quring does not say: each host's key once confirmed (checked again on every connection to the same
// host:port; a new host:port is asked again) and the connection options a pin from before carried.
import { describeTargets, jumpOpens, type KeyRoute } from "./reach";
import {
  type ConnectOptions,
  type Destination,
  type Endpoint,
  normalizeQuringTarget,
  parseDestination,
  parseJumpChain,
  type PinnedTarget,
  type QuringTarget,
} from "./target";
import { say } from "./i18n";

const DEFAULT_OPTIONS: ConnectOptions = { connectTimeoutSec: null, legacyAlgorithms: false, firstHop: null };

const sameHost = (a: Pick<Endpoint, "host" | "port">, b: Pick<Endpoint, "host" | "port">) =>
  a.host.trim().toLowerCase() === b.host.trim().toLowerCase() && a.port === b.port;

/**
 * The endpoints of `domain` as quring (`quring`) and control-plane (`route`) state them now. `previous` — this device's
 * last copy — lends its confirmed host keys to the same host:port and its options. Throws, in words for the person, when
 * quring's settings cannot be connected as written (no account on a host, no directory, a malformed address).
 */
export function followPin(domain: string, quring: QuringTarget, route: KeyRoute, previous: PinnedTarget | null, now = new Date()): PinnedTarget {
  const q = normalizeQuringTarget(quring);
  const via = route.route === "jump" ? route.via : null;
  if (q.dir === "" || q.host === "") throw new Error(say("follow.noTarget", { domain }));
  let target: Destination;
  let hops: Destination[];
  try {
    target = parseDestination(q.host);
    // On control-plane's jump route the jump VM is control-plane's; the domain's own jump host setting is not used.
    hops = via ? [] : parseJumpChain(q.jumpHost);
  } catch (e) {
    throw new Error(say("follow.unreadable", { domain, error: e instanceof Error ? e.message : e }));
  }
  const account = (d: Destination, what: string): string => {
    if (d.username === null || d.username.trim() === "") {
      throw new Error(say("follow.noAccount", { domain, what }));
    }
    return d.username.trim();
  };
  const known = [...(previous?.hops ?? []), ...(previous ? [previous.target] : [])];
  const keep = (e: Endpoint): Endpoint => {
    const k = known.find((p) => p.hostKey && sameHost(p, e))?.hostKey;
    return k ? { ...e, hostKey: k } : e;
  };
  // On the jump route the target is the domain's own, and it must be one the jump VM opens (a project is one row however
  // many servers it holds) — never silently another of the project's.
  if (via && !jumpOpens(via, target.host, target.port ?? 22)) {
    throw new Error(
      say("follow.notOpened", { domain, host: target.host, port: target.port ?? 22, via: describeTargets(via) }),
    );
  }
  const targetEp = keep({
    host: target.host,
    port: target.port ?? 22,
    username: account(target, say("follow.targetHost")),
    auth: { kind: "cert" },
  });
  const hopEps: Endpoint[] = via
    ? [keep({ host: via.jump.host, port: via.jump.port, username: via.jump.user, auth: { kind: "cert" }, ...(via.jump.name ? { name: via.jump.name } : {}) })]
    : hops.map((h) => keep({ host: h.host, port: h.port ?? 22, username: account(h, say("follow.jumpHost", { host: h.host })), auth: { kind: "cert" } }));
  return {
    domain,
    quring: q,
    target: targetEp,
    hops: hopEps,
    options: previous?.options ?? DEFAULT_OPTIONS,
    via,
    pinnedAt: now.toISOString(),
  };
}

/** Whether two copies connect the same way (the same endpoints, accounts and route) — a copy that does is not rewritten. */
export function sameConnection(a: PinnedTarget, b: PinnedTarget): boolean {
  const ep = (e: Endpoint) => `${e.username}@${e.host.toLowerCase()}:${e.port}#${e.name ?? ""}#${e.hostKey ?? ""}`;
  const all = (p: PinnedTarget) => [...p.hops, p.target].map(ep).join(">");
  const n = (p: PinnedTarget) => normalizeQuringTarget(p.quring);
  return all(a) === all(b) && JSON.stringify(n(a)) === JSON.stringify(n(b)) && JSON.stringify(a.via ?? null) === JSON.stringify(b.via ?? null);
}
