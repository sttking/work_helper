// A conversation's remote server on an internal box (kind `fleet`, RD-I8a, SHL-C15): this app runs its call from the PC as
// the person's own account on the box (their reach row's `user`), with a one-off key and a short certificate (ADR d0aw9x),
// over the route the reach file declares (vpn straight, or jump through the jump VM) — the person's terminal's own hops, a
// Tier-1 box (or one with no tier) after the issuer's step-up. What is decided here is pure: which of the person's rows is a
// box this app may run on, the hops to it, and what the approval window says of the account. The reach row's `agent_user`
// is not read (RD-I8a). The box's switch is quring's to hold, at every call (RD-I8); the app asks the row again.
import type { SshReachRow } from "@contracts/ssh";
import { type HostsAnswer, resolveRoute } from "./hosts";
import type { Hop } from "./reach";
import { say } from "./i18n";

/**
 * Why this app does not run a call on `row` — null when it may: an internal box (route `vpn` or `jump`) where the reach file
 * declares the person an account (`user`). Tier-1 is not refused: its own leg asks the step-up, as the person's terminal does.
 */
export function fleetRefusal(row: SshReachRow): string | null {
  if (row.route !== "vpn" && row.route !== "jump") return say("fleet.customer", { host: row.host });
  if (row.user === null) return say("fleet.noAccount", { host: row.host });
  return null;
}

/** The hops to a box, the box last — exactly the person's terminal's. Throws when it is not one this app may open. */
export function fleetHops(row: SshReachRow): Hop[] {
  const why = fleetRefusal(row);
  if (why !== null) throw new Error(why);
  return resolveRoute(row);
}

/** The person's row for the box a call names, from `GET /native/hosts` — or why there is none, in words. */
export function boxOf(answer: HostsAnswer, host: string): { row: SshReachRow } | { refused: string } {
  if (!answer.available) return { refused: say("fleet.reachUnread", { host }) };
  const row = answer.hosts.find((r) => r.host === host && fleetRefusal(r) === null);
  return row ? { row } : { refused: say("fleet.notMine", { host }) };
}

/** What approving a call on an internal box does, for the approval window: it runs as the person's own account. */
export function ownAccountNote(box: string, account: string, what: string): string {
  return say("fleet.note", { box, account, what });
}
