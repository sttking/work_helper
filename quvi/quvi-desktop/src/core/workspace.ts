// What the work space (main/workspace/*) decides without Electron: how the person's hosts read in its list — the internal
// boxes of their reach rows and the customer domains they may use, as the server answers them — the target the app pins for
// a domain, the probe that finds the terminal's directory, and where a transfer resumes. Where its view sits and the
// console's theme for it are core/viewRect.ts's, as for the app's other panels.
import { posix } from "node:path";
import type { SshDomain, SshReachRow } from "@contracts/ssh";
import type { WsHost } from "../shared/workspace";
import { describeRow, type HostsAnswer } from "./hosts";
import { needsStepUp } from "./reach";
import { SSH_PORT } from "./serverPin";
import type { QuringTarget } from "./target";
import { say } from "./i18n";

/** The kind of a reach row: a customer VPN, or a row with no account of the declaration's, is a customer's. */
export function isCustomerRow(r: Pick<SshReachRow, "route" | "user">): boolean {
  return r.route === "customer_vpn" || r.user === null;
}

const hostPort = (host: string, port: number) => (port === SSH_PORT ? host : `${host}:${port}`);

/**
 * A customer domain's target as the server states it on a call of the domain — `{host, dir, jumpHost}`, the port written
 * only when it is not 22 — so the work space pins the very values a call of the same domain pins, and neither refuses the
 * other's pin as changed.
 */
export function domainTarget(d: Pick<SshDomain, "target" | "jump">): QuringTarget {
  return { host: hostPort(d.target.host, d.target.port), dir: d.target.dir, jumpHost: d.jump ? hostPort(d.jump.host, d.jump.port) : null };
}

const notADomain = () => say("workspace.notMyDomain");
const passwordUnavailable = () => say("workspace.noKeptAccount");

/** One internal box of the person's reach rows as the host list shows it. */
function internalHost(r: SshReachRow): WsHost {
  return { host: r.host, kind: "internal", where: describeRow(r), tier: needsStepUp(r) ? 1 : (r.tier as number), auth: null, unavailable: null };
}

/** One customer domain the person may use as the host list shows it; null for one they do not reach. */
export function domainHost(d: SshDomain): WsHost | null {
  if (d.reach === null) return null;
  const t = domainTarget(d);
  return {
    host: d.name,
    kind: "customer",
    where: `${t.host}${t.jumpHost ? say("target.jump", { jumpHost: t.jumpHost }) : ""}`,
    tier: null,
    auth: d.auth,
    unavailable: d.auth === "password" && d.canConnect !== true ? (d.unavailable ?? passwordUnavailable()) : null,
  };
}

/**
 * The person's hosts, as the work space lists them: every row of theirs in the reach file (`GET /native/hosts`), the first
 * row of a host standing for it — an internal box as itself, a customer row as the domain of that name they may use
 * (`GET /native/ssh-domains`), or said to be none — and a domain they may use and reach whose row the reach answer lacks.
 */
export function wsHosts(hosts: HostsAnswer, domains: readonly SshDomain[]): WsHost[] {
  const byName = new Map(domains.map((d) => [d.name, d]));
  const out: WsHost[] = [];
  const seen = new Set<string>();
  for (const r of hosts.available ? hosts.hosts : []) {
    if (seen.has(r.host)) continue;
    seen.add(r.host);
    if (!isCustomerRow(r)) {
      out.push(internalHost(r));
      continue;
    }
    const d = byName.get(r.host);
    const h = d ? domainHost(d) : null;
    out.push(h ?? { host: r.host, kind: "customer", where: r.address, tier: null, auth: null, unavailable: notADomain() });
  }
  for (const d of domains) {
    if (seen.has(d.name)) continue;
    const h = domainHost(d);
    if (!h) continue;
    seen.add(d.name);
    out.push(h);
  }
  return out;
}

/**
 * Finds the interactive shells' directories without typing into them: run on the same connection, this command's parent
 * is the connection's sshd, so each shell of the connection is a sibling whose standard input is a terminal; its `cwd` is
 * read from /proc. One line per shell — its pid, its terminal, its directory. A plain POSIX `sh` line (the login shell
 * runs it); on a server without /proc it prints nothing.
 */
export const CWD_PROBE =
  'for p in $(ps -o pid= --ppid "$PPID" 2>/dev/null); do t=$(readlink /proc/$p/fd/0 2>/dev/null); case "$t" in /dev/pts/*) printf \'%s %s %s\\n\' "$p" "$t" "$(readlink /proc/$p/cwd 2>/dev/null)"; esac; done';

/** One shell of a connection as the probe saw it. */
export interface SeenShell {
  pid: number;
  tty: string;
  cwd: string;
}

/** The probe's answer: every shell it printed with an absolute directory, oldest first. */
export function parseShells(out: string): SeenShell[] {
  const seen: SeenShell[] = [];
  for (const line of out.split("\n")) {
    const m = /^(\d+) (\/dev\/pts\/\d+) (\/.*)$/.exec(line.replace(/\r$/, ""));
    if (!m || /[\u0000-\u001f\u007f]/.test(m[3]!)) continue;
    seen.push({ pid: Number(m[1]), tty: m[2]!, cwd: posix.normalize(m[3]!) });
  }
  return seen.sort((a, b) => a.pid - b.pid);
}

/**
 * Which shell a pane's terminal is, the first time its directory is asked: the panes not yet matched take the shells no
 * pane has, in the order they were opened — `rank` is this pane's place among them. Null while its shell is not seen.
 */
export function claimShell(seen: SeenShell[], taken: ReadonlySet<string>, rank: number): string | null {
  return seen.filter((s) => !taken.has(s.tty))[rank]?.tty ?? null;
}

/**
 * Where a transfer goes on from: what is already at the destination when it is a prefix's worth (shorter than or as long
 * as the source); 0 — from the start — when there is nothing there or it is longer than the source.
 */
export function resumeAt(sourceSize: number, destSize: number | null): number {
  if (destSize === null || destSize < 0 || destSize > sourceSize) return 0;
  return destSize;
}

/** A remote child path: `dir` joined with one name — a name with a slash or a dot-dot is refused. */
export function remoteChild(dir: string, name: string): string {
  if (name === "" || name === "." || name === ".." || name.includes("/") || /[\u0000-\u001f\u007f]/.test(name)) {
    throw new Error(say("workspace.badName", { name: JSON.stringify(name) }));
  }
  return posix.join(dir, name);
}
