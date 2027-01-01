// The network through the PC on this device (ADR o4wn7s §2 (4)–(5), contracts/src/remote.ts `NetOpenTag`): quring opens a
// channel over the relay link for one connection a conversation makes — from its sandbox, or from the app server for a
// registered MCP server — to a host:port that is not public, and this PC opens it straight from its own
// network, relaying bytes it cannot read (TLS is the caller's). A name is resolved here, on the PC.
// What this PC never opens, with no dialog and whatever quring says:
//  - the company VPN (100.64.0.0/10, fd7a:115c:a1e0::/48), this PC itself (loopback, the unspecified address, and every
//    address of its own interfaces), link-local;
//  - any address inside a subnet of the PC's own non-tunnel interfaces — its LAN, a Wi-Fi, a docker or VM bridge;
//  - a public address: quring lets a name it cannot look up come here, so only this PC sees where such a name leads.
// A tunnel interface's subnet (a customer VPN) is not the PC's LAN and is opened. Which interface is a tunnel is a
// heuristic on what the OS tells about it (`isTunnel`): Node gives a name and addresses, no flags, so the name — and on
// Windows the adapter's description, read from the OS — must say so. Anything it does not recognise counts as LAN and is
// refused: a missed tunnel costs a refusal, never an opened LAN.
// Everything else is opened only after the person approved that host:port for that conversation in the app's own window;
// the approval is kept on this PC (`NetApproval`, encrypted in the pin store), and two connections waiting on the same
// approval share one window. A name is checked by every address it resolves to, and the connection goes to the address
// checked, never to a second lookup (main/relay/netRoute.ts).
import type { NetOpenTag } from "@contracts/remote";
import type { ApprovalInput } from "../shared/local";
import { say } from "./i18n";

/** A host as compared: blanks off, brackets off an IPv6 literal, lower case. */
export function normalizeHost(host: string): string {
  const h = host.trim().toLowerCase();
  return h.startsWith("[") && h.endsWith("]") ? h.slice(1, -1) : h;
}

/** A 32-bit IPv4 address of a dotted quad, or null when `s` is not one (no shorthand forms, no leading zeros). */
export function parseIPv4(s: string): number | null {
  const parts = s.split(".");
  if (parts.length !== 4) return null;
  let n = 0;
  for (const p of parts) {
    if (!/^(0|[1-9][0-9]{0,2})$/.test(p)) return null;
    const v = Number(p);
    if (v > 255) return null;
    n = n * 256 + v;
  }
  return n;
}

/** The eight 16-bit groups of an IPv6 address (an embedded IPv4 tail too), or null when `s` is not one. A zone is dropped. */
export function parseIPv6(raw: string): number[] | null {
  const s = raw.replace(/%.*$/, "");
  if (!s.includes(":")) return null;
  let body = s;
  const lastColon = s.lastIndexOf(":");
  if (s.slice(lastColon + 1).includes(".")) {
    // An IPv4 tail (`::ffff:192.0.2.1`) is the last two groups.
    const v4 = parseIPv4(s.slice(lastColon + 1));
    if (v4 === null) return null;
    body = `${s.slice(0, lastColon + 1)}${Math.floor(v4 / 65536).toString(16)}:${(v4 % 65536).toString(16)}`;
  }
  const halves = body.split("::");
  if (halves.length > 2) return null;
  const group = (g: string) => (/^[0-9a-f]{1,4}$/i.test(g) ? parseInt(g, 16) : NaN);
  const head = halves[0] === "" ? [] : halves[0]!.split(":").map(group);
  const rest = halves.length === 2 ? (halves[1] === "" ? [] : halves[1]!.split(":").map(group)) : [];
  if ([...head, ...rest].some((g) => Number.isNaN(g))) return null;
  const known = head.length + rest.length;
  if (halves.length === 1) return known === 8 ? head : null;
  if (known > 7) return null;
  return [...head, ...new Array<number>(8 - known).fill(0), ...rest];
}

/** Whether `host` is an IP literal (so it is checked as it is, and not resolved). */
export function isIpLiteral(host: string): boolean {
  const h = normalizeHost(host);
  return parseIPv4(h) !== null || parseIPv6(h) !== null;
}

/**
 * An address as eight 16-bit groups: an IPv6 address as it is, an IPv4 address as its IPv4-mapped form
 * (`::ffff:a.b.c.d`) — so one rule covers an IPv4 address however it is written. Null when it is not an IP literal.
 */
export function groupsOf(address: string): number[] | null {
  const h = normalizeHost(address);
  const v4 = parseIPv4(h);
  if (v4 !== null) return [0, 0, 0, 0, 0, 0xffff, Math.floor(v4 / 65536), v4 % 65536];
  return parseIPv6(h);
}

/** A range of addresses: its first address as groups, and the prefix length over all 128 bits. */
export interface Subnet {
  base: number[];
  bits: number;
  /** Where it comes from, in the person's words (an interface's name, or the rule's). */
  what: string;
}

export function inSubnet(g: number[], s: Subnet): boolean {
  let left = s.bits;
  for (let i = 0; i < 8 && left > 0; i++) {
    const take = Math.min(16, left);
    const mask = take === 16 ? 0xffff : (0xffff << (16 - take)) & 0xffff;
    if ((g[i]! & mask) !== (s.base[i]! & mask)) return false;
    left -= take;
  }
  return true;
}

/** `a.b.c.d/n` or an IPv6 `addr/n` as a subnet; null when malformed. An IPv4 prefix counts within the mapped form. */
export function subnetOf(cidr: string, what: string): Subnet | null {
  const slash = cidr.lastIndexOf("/");
  if (slash < 0) return null;
  const addr = cidr.slice(0, slash);
  const n = Number(cidr.slice(slash + 1));
  const base = groupsOf(addr);
  if (base === null || !Number.isInteger(n) || n < 0) return null;
  const v4 = parseIPv4(normalizeHost(addr)) !== null;
  if (n > (v4 ? 32 : 128)) return null;
  return { base, bits: v4 ? 96 + n : n, what };
}

/** The prefix length of a netmask (`255.255.255.0` → 24, `ffff:ffff::` → 32); null when it is not a contiguous mask. */
export function prefixOf(netmask: string): number | null {
  const g = groupsOf(netmask);
  if (g === null) return null;
  const v4 = parseIPv4(normalizeHost(netmask)) !== null;
  const groups = v4 ? g.slice(6) : g;
  let bits = 0;
  let ended = false;
  for (const x of groups) {
    for (let b = 15; b >= 0; b--) {
      const on = (x >> b) & 1;
      if (on && ended) return null;
      if (on) bits++;
      else ended = true;
    }
  }
  return bits;
}

/** The ranges this PC never opens, whatever its interfaces — in the person's words. */
const fixed = (): Subnet[] => [
  ["0.0.0.0/8", say("net.unspecified")],
  ["127.0.0.0/8", say("net.loopback")],
  ["169.254.0.0/16", say("net.linkLocal")],
  ["100.64.0.0/10", say("net.vpn")],
  ["::/128", say("net.unspecified")],
  ["::1/128", say("net.loopback")],
  ["fe80::/10", say("net.linkLocal")],
  ["fd7a:115c:a1e0::/48", say("net.vpn")],
].map(([cidr, what]) => subnetOf(cidr!, what!)!);

/**
 * The only ranges that go through the PC; every other address is public. The same ranges as quring's own judgement
 * (quring-agent `NetAddresses`) — without the shared range (100.64.0.0/10), which this PC refuses as the company VPN.
 */
const NOT_PUBLIC: Subnet[] = ["10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "fc00::/7"].map((cidr) => subnetOf(cidr, "")!);

/** One address of `os.networkInterfaces()`, as much of it as is read here. */
export interface InterfaceAddress {
  address: string;
  netmask: string;
  internal: boolean;
  cidr?: string | null;
}

/**
 * Interface names that are tunnels on macOS and Linux (`utun0`, `tun0`, `tap0`, `ppp0`, `wg0`, `tailscale0`, `ipsec0`,
 * GlobalProtect's `gpd0`, AnyConnect's `cscotun0`, ZeroTier's `zt…`, NordVPN's `nordlynx`, `wintun`).
 */
const TUNNEL_NAME = /^(utun|tun|tap|ppp|wg|tailscale|ipsec|gpd|cscotun|zt|nordlynx|wintun)/i;
/**
 * Words that mark a tunnel in a name or, on Windows, an adapter's description (`TAP-Windows Adapter V9`, `WireGuard
 * Tunnel`, `Wintun Userspace Tunnel`, `Tailscale Tunnel`, `Cisco AnyConnect … Virtual Miniport Adapter`, `PANGP Virtual
 * Ethernet Adapter`, `Fortinet SSL VPN Virtual Ethernet Adapter`, a built-in VPN connection named for its customer, …).
 */
const TUNNEL_WORD = /vpn|wireguard|tailscale|wintun|tap-windows|\btap\b|anyconnect|globalprotect|pangp|fortinet|forticlient|sonicwall|netextender|juniper|pulse secure|zerotier|zscaler|\btunnel|point-to-point|\bppp\b/i;

/** Whether an interface is a tunnel by its name, or (Windows) its adapter's description. Unknown = not a tunnel = LAN. */
export function isTunnel(name: string, description?: string | null): boolean {
  return TUNNEL_NAME.test(name) || TUNNEL_WORD.test(name) || (!!description && TUNNEL_WORD.test(description));
}

/** What the PC's own interfaces close: their own addresses (every interface), and the subnets of the non-tunnel ones. */
export interface LanView {
  own: Subnet[];
  lan: Subnet[];
}

/**
 * The PC's own ranges from `os.networkInterfaces()` (and, on Windows, the adapters' descriptions by name). A loopback
 * address is left to the fixed rules; a non-tunnel interface's address without a usable prefix closes its own address and
 * nothing else can be told — so its whole family is closed (fail closed).
 */
export function lanView(ifaces: Record<string, InterfaceAddress[] | undefined>, descriptions: Record<string, string> = {}): LanView {
  const own: Subnet[] = [];
  const lan: Subnet[] = [];
  for (const [name, list] of Object.entries(ifaces)) {
    const tunnel = isTunnel(name, descriptions[name]);
    for (const a of list ?? []) {
      if (a.internal) continue;
      const g = groupsOf(a.address);
      if (g === null) continue;
      const v4 = parseIPv4(normalizeHost(a.address)) !== null;
      own.push({ base: g, bits: 128, what: say("net.self") });
      if (tunnel) continue;
      const what = say("net.pcNetwork", { name });
      const fromCidr = a.cidr ? subnetOf(a.cidr, what) : null;
      const n = fromCidr ? null : prefixOf(a.netmask);
      const net = fromCidr ?? (n !== null ? { base: g, bits: v4 ? 96 + n : n, what } : null);
      lan.push(net ?? { base: v4 ? [0, 0, 0, 0, 0, 0xffff, 0, 0] : [0, 0, 0, 0, 0, 0, 0, 0], bits: v4 ? 96 : 0, what });
    }
  }
  return { own, lan };
}

/**
 * Why this PC never opens `address` for the network through the PC — null when it may (the person is then asked, unless
 * they approved it already). `address` is an IP literal (a resolved address); anything that is not one is refused, so a
 * name is never let through unchecked.
 */
export function netRefusal(address: string, view: LanView): string | null {
  const g = groupsOf(address);
  if (g === null) return say("net.notIp", { address });
  for (const s of [...fixed(), ...view.own, ...view.lan]) {
    if (inSubnet(g, s)) return say("net.refusedKind", { address, what: s.what });
  }
  if (!NOT_PUBLIC.some((s) => inSubnet(g, s))) return say("net.public", { address });
  return null;
}

// ---------------------------------------------------------------- what quring asks, and the person's approval

const FROM: readonly NetOpenTag["from"][] = ["sandbox", "mcp", "quvi"];
const CONTROL = /[\u0000-\u001f\u007f-\u009f]/;

/** What asked, in the person's words. */
export const FROM_LABEL: Record<NetOpenTag["from"], string> = { get sandbox() { return say("net.sandbox"); }, get mcp() { return say("net.mcpServer"); }, get quvi() { return say("net.dataServer"); } };

/** The tag of quring's `open`, checked: null when it may be used, otherwise why not. */
export function netTagRefusal(tag: { session?: unknown; title?: unknown; from?: unknown } | null | undefined): string | null {
  const t = tag ?? {};
  if (typeof t.session !== "string" || t.session.trim() === "" || t.session.length > 256 || CONTROL.test(t.session)) {
    return say("net.noConversation");
  }
  if (t.title !== null && (typeof t.title !== "string" || t.title.length > 1000)) return say("net.badTitle");
  if (!FROM.includes(t.from as NetOpenTag["from"])) return say("net.noOpener");
  return null;
}

/** The host and port of quring's `open`, checked: null when they may be used, otherwise why not. */
export function hostPortRefusal(host: unknown, port: unknown): string | null {
  if (typeof port !== "number" || !Number.isInteger(port) || port < 1 || port > 65535) return say("net.badPort", { port: String(port) });
  if (typeof host !== "string" || host.trim() === "" || host.length > 255 || /[\s/\\@]/.test(host) || CONTROL.test(host)) {
    return say("net.badHost", { host: JSON.stringify(host) });
  }
  return null;
}

/** One approval the person gave on this PC: this conversation may open this host:port through it. */
export interface NetApproval {
  /** The pin store's key: {@link approvalKey}. */
  domain: string;
  session: string;
  title: string | null;
  host: string;
  port: number;
  /** What asked the first time (for the tray's list). */
  from: NetOpenTag["from"];
  approvedAt: string;
}

export const APPROVAL_KEY_PREFIX = "net:";

/** The approval's key: the conversation and the host:port as asked (a name lower-cased), each part URI-encoded. */
export function approvalKey(session: string, host: string, port: number): string {
  return `${APPROVAL_KEY_PREFIX}${encodeURIComponent(session)}:${encodeURIComponent(normalizeHost(host))}:${port}`;
}

/** `host:port`, an IPv6 literal bracketed. */
export function hostPort(host: string, port: number): string {
  const h = normalizeHost(host);
  return h.includes(":") ? `[${h}]:${port}` : `${h}:${port}`;
}

const conversationName = (title: string | null) => (title && title.trim() !== "" ? title : say("net.untitled"));

/** The approval window's title: `PC 경유 네트워크 — <conversation title>`. */
export function approvalTitle(tag: Pick<NetOpenTag, "title">): string {
  return say("net.windowTitle", { title: conversationName(tag.title) });
}

/** One line for the tray's "등록된 대상 지우기". */
export function approvalLabel(a: NetApproval): string {
  return say("net.noticeTitle", { title: conversationName(a.title), host: hostPort(a.host, a.port) });
}

/** The approval window: the conversation, the host:port, what it resolved to here, and what asked. */
export function netApprovalInput(tag: NetOpenTag, host: string, port: number, addresses: string[]): ApprovalInput {
  const rows: [string, string][] = [
    [say("common.conversation"), conversationName(tag.title)],
    [say("net.address"), hostPort(host, port)],
  ];
  if (!isIpLiteral(host)) rows.push([say("net.ips"), addresses.join(", ")]);
  rows.push([say("net.asker"), FROM_LABEL[tag.from]]);
  return {
    heading: say("net.heading"),
    rows,
    accept: say("common.open"),
    reject: say("common.reject"),
    terminal: false,
    noReason: true,
    note:
      say("net.note"),
  };
}

/**
 * One run of `fn` per key at a time: a caller that comes while one is running shares its outcome — two connections to the
 * same unapproved host:port show one window.
 */
export class OnceByKey<T> {
  private readonly running = new Map<string, Promise<T>>();

  run(key: string, fn: () => Promise<T>): Promise<T> {
    const now = this.running.get(key);
    if (now) return now;
    const p = (async () => fn())().finally(() => this.running.delete(key));
    this.running.set(key, p);
    return p;
  }

  has(key: string): boolean {
    return this.running.has(key);
  }
}

// ---------------------------------------------------------------- opening one connection

/** Why this PC did not open a connection, in the person's words (told to quring as the channel's refusal). */
export class NetRefused extends Error {}

/** What the dialer needs of the app: the approvals kept on this PC, the PC's ranges, name resolution, the window, TCP. */
export interface PcNetDeps<S> {
  approvals: { get(key: string): NetApproval | null; put(a: NetApproval): void; available(): boolean };
  lan(): Promise<LanView>;
  /** Every address `host` resolves to on this PC (an IP literal is itself); throws when it does not resolve. */
  resolve(host: string): Promise<string[]>;
  /** The approval window: true when the person pressed 열기. */
  ask(tag: NetOpenTag, host: string, port: number, addresses: string[]): Promise<boolean>;
  connect(address: string, port: number): Promise<S>;
  now?(): Date;
}

/** The addresses `host` resolves to, when none of them is in a range this PC never opens; refused otherwise. */
export async function allowedAddresses(host: string, view: LanView, resolve: (host: string) => Promise<string[]>): Promise<string[]> {
  let list: string[];
  try {
    list = await resolve(normalizeHost(host));
  } catch (e) {
    throw new NetRefused(say("net.lookupFailed", { host, error: e instanceof Error ? e.message : String(e) }));
  }
  if (list.length === 0) throw new NetRefused(say("net.lookupEmpty", { host }));
  for (const a of list) {
    const why = netRefusal(a, view);
    if (why) throw new NetRefused(list.length > 1 || a !== normalizeHost(host) ? `${host} → ${why}` : why);
  }
  return list;
}

/**
 * One connection of a conversation's network through the PC: the tag and the address checked, the name resolved here and
 * every address it resolves to checked against what this PC never opens (before any window), then the person's approval
 * for (conversation, host:port) — kept, or asked once in the app's window, one window for the callers that wait on the
 * same key — and the connection to the first address checked. A refusal is not kept: the next connection asks again.
 */
export function pcNetDialer<S>(d: PcNetDeps<S>): (tag: NetOpenTag, host: string, port: number) => Promise<S> {
  const asking = new OnceByKey<boolean>();
  return async (tag, host, port) => {
    const bad = netTagRefusal(tag) ?? hostPortRefusal(host, port);
    if (bad) throw new NetRefused(bad);
    const addresses = await allowedAddresses(host, await d.lan(), d.resolve);
    const key = approvalKey(tag.session, host, port);
    if (!d.approvals.get(key)) {
      if (!d.approvals.available()) throw new NetRefused(say("net.noVault"));
      const ok = await asking.run(key, async () => {
        if (d.approvals.get(key)) return true;
        if (!(await d.ask(tag, host, port, addresses))) return false;
        d.approvals.put({
          domain: key,
          session: tag.session,
          title: tag.title,
          host: normalizeHost(host),
          port,
          from: tag.from,
          approvedAt: (d.now?.() ?? new Date()).toISOString(),
        });
        return true;
      });
      if (!ok) throw new NetRefused(say("net.rejected"));
    }
    return d.connect(addresses[0]!, port);
  };
}
