// One work space tab's SSH session, wherever it runs (ADR d0aw9x, ADR k5ws2e): the host as quring states it now (the
// person's own reach row from `GET /native/hosts`, checked strictly, and the customer domain of that name they may use),
// then
//  - an internal box — from this PC with a one-off key and a short certificate as the row's `user`; a Tier-1 box the same
//    way, after the issuer's step-up for its certificate;
//  - a `key` customer domain — the domain's connection as quring states it, followed on this device (relay/pinning.ts:
//    addresses and the account name, never a credential), a one-off key and a certificate;
//  - a `password` customer domain — quring's session on the account it keeps, through the relay link.
// Where the session runs on this PC, the terminal, the files pane and the port forwards share one connection, and the
// files pane can follow the terminal's directory. The page gets the bytes of its own tab and nothing else.
// A session opened for a conversation (`keepFor`, what the 원격 서버 picker browses with) is on this PC the
// conversation's kept connection for that server (core/keptConnections.ts, the same key and signature the conversation's
// calls use), so its first call there runs over it and a Tier-1 box asks the step-up once. Closing the session leaves
// that connection kept; it ends on the kept connections' usual events (the link, [지금 모두 중지], quit, a forgotten pin, a
// drop). While the relay link is down nothing is kept — a plain connection, closed with the session.
import { StringDecoder } from "node:string_decoder";
import type { Client, ClientChannel } from "ssh2";
import type { SshDomain, SshReachRow } from "@contracts/ssh";
import { describeRoute, hostAction, parseHostsAnswer } from "../../core/hosts";
import { type KeptConnections, type KeptKey, keptSigOf } from "../../core/keptConnections";
import { needsStepUp } from "../../core/reach";
import { describeServerPin, endpointsFromDomain } from "../../core/serverPin";
import { describePinned, type PinnedTarget } from "../../core/target";
import { CWD_PROBE, domainTarget, isCustomerRow, parseShells, type SeenShell, wsHosts } from "../../core/workspace";
import type { WsHostList } from "../../shared/workspace";
import type { QuringApi } from "../api";
import type { Certificates } from "../hosts/certificates";
import { connectChain, connectFailure, internalHops } from "../hosts/hosts";
import type { ChangedKeys } from "../hosts/changedKeys";
import type { KnownHosts } from "../hosts/knownHosts";
import type { PinStore } from "../pinStore";
import type { DomainLink, RemoteShell } from "../relay/domainLink";
import { Forwards } from "../relay/forward";
import { ensurePinned, type KeyRoutes } from "../relay/pinning";
import { ensureServerPinned, type ServerPinStore } from "../relay/serverPinning";
import { connect, exec, type KeptSsh, openSftp } from "../relay/ssh";
import { directFiles, relayFiles, type RemoteFiles } from "./remoteFiles";
import { say } from "../../core/i18n";

export interface ShellHandle {
  write(data: string): void;
  resize(cols: number, rows: number): void;
  close(): void;
  onData(cb: (data: string) => void): void;
  onExit(cb: (message: string) => void): void;
}

export interface HostSession {
  readonly host: string;
  readonly route: string;
  readonly tier: number | null;
  readonly forwarding: boolean;
  readonly follow: boolean;
  /** A new shell on the session — one per pane of the tab. */
  shell(cols: number, rows: number): Promise<ShellHandle>;
  /** The tab's files, opened on first use and kept with the tab. */
  files(): Promise<RemoteFiles>;
  readonly forwards: Forwards | null;
  /** The session's shells and their directories now; null when they cannot be read. */
  shells(): Promise<SeenShell[] | null>;
  close(): void;
}

export interface SessionDeps {
  api: QuringApi;
  certs: Certificates;
  known: KnownHosts;
  changed: ChangedKeys;
  pins: PinStore<PinnedTarget>;
  serverPins: ServerPinStore;
  routes: KeyRoutes;
  link: Pick<DomainLink, "openShell" | "openSftp">;
  /** Reads the customer domains again (the route and auth the customer paths read) and answers them. */
  domains(): Promise<SshDomain[]>;
  /** The conversations' kept connections, shared with the call kinds — a `keepFor` session opens on them. */
  kept?: KeptConnections<KeptSsh>;
  /** Whether a connection may be kept now: the relay link is up (kept connections end with it). */
  keepNow?: () => boolean;
}

export interface OpenOptions {
  /**
   * The conversation the session's connection is kept for (what a relayed call's `conversation.id` is for the same
   * conversation): on this PC it is that conversation's kept connection to the server.
   */
  keepFor?: string;
}

/** Where a tab is while it opens: a Tier-1 host waits for the step-up in the browser first. */
export type Opening = "connecting" | "step-up";

type Found = { kind: "internal"; row: SshReachRow } | { kind: "customer"; domain: SshDomain };

/** A shell on a channel this PC holds. */
function channelShell(ch: ClientChannel): ShellHandle {
  const out = new StringDecoder("utf8");
  const err = new StringDecoder("utf8");
  let exitCb: (m: string) => void = () => {};
  ch.on("close", () => exitCb(say("link.cut")));
  return {
    write: (d) => void ch.write(d),
    resize: (cols, rows) => void ch.setWindow(rows, cols, 0, 0),
    close: () => void ch.end(),
    onData: (cb) => {
      ch.on("data", (d: Buffer) => cb(out.write(d)));
      ch.stderr.on("data", (d: Buffer) => cb(err.write(d)));
    },
    onExit: (cb) => {
      exitCb = cb;
    },
  };
}

function remoteShell(s: RemoteShell): ShellHandle {
  return { write: (d) => s.write(d), resize: (c, r) => s.resize(c, r), close: () => s.close(), onData: (cb) => s.onOutput(cb), onExit: (cb) => s.onExit(cb) };
}

/**
 * A session on a connection this PC holds: one SSH client for every shell of the tab, the files and the forwards. `kept`:
 * the connection is a conversation's kept one — closing the session ends its files and forwards, not the connection.
 */
function directSession(host: string, route: string, tier: number | null, conn: { client: Client; close(): void }, dir: string | null, kept = false): HostSession {
  let files: Promise<RemoteFiles> | null = null;
  const forwards = new Forwards(conn);
  return {
    host,
    route,
    tier,
    forwarding: true,
    follow: true,
    forwards,
    shell: (cols, rows) =>
      new Promise<ShellHandle>((resolve, reject) =>
        conn.client.shell({ term: "xterm-256color", cols, rows }, (err, ch) => (err ? reject(err) : resolve(channelShell(ch)))),
      ),
    files() {
      files ??= openSftp(conn.client).then((s) => directFiles(s, dir));
      files.catch(() => (files = null));
      return files;
    },
    async shells() {
      try {
        return parseShells((await exec(conn, CWD_PROBE, 8192)).stdout.toString());
      } catch {
        return null;
      }
    },
    close() {
      forwards.closeAll();
      if (!kept) {
        conn.close();
        return;
      }
      void files?.then((f) => f.close()).catch(() => undefined);
      files = null;
    },
  };
}

/**
 * `s` with `ask` before each new shell and each use of the files: its connection stays up while the person's use of the
 * domain can end, so the use asked when it opened does not answer for what is opened on it later.
 */
function askedSession(s: HostSession, ask: () => Promise<unknown>): HostSession {
  return {
    ...s,
    shell: async (cols, rows) => {
      await ask();
      return s.shell(cols, rows);
    },
    files: async () => {
      await ask();
      return s.files();
    },
  };
}

/** A session quring runs on the account it keeps: each shell and the files over the relay link, nothing forwarded. */
function serverSession(host: string, route: string, link: Pick<DomainLink, "openShell" | "openSftp">): HostSession {
  const shells = new Set<RemoteShell>();
  let files: Promise<RemoteFiles> | null = null;
  return {
    host,
    route,
    tier: null,
    forwarding: false,
    follow: false,
    forwards: null,
    async shell(cols, rows) {
      const sh = await link.openShell(host, cols, rows);
      shells.add(sh);
      const h = remoteShell(sh);
      return {
        ...h,
        close() {
          shells.delete(sh);
          h.close();
        },
      };
    },
    files() {
      files ??= link.openSftp(host).then(relayFiles);
      files.catch(() => (files = null));
      return files;
    },
    shells: async () => null,
    close() {
      for (const sh of shells) sh.close();
      void files?.then((f) => f.close()).catch(() => undefined);
    },
  };
}

export class Sessions {
  constructor(private readonly d: SessionDeps) {}

  /** The person's hosts as the work space lists them. */
  async hosts(): Promise<WsHostList> {
    const [hosts, domains] = await Promise.all([this.reach(), this.d.domains()]);
    return { hosts: wsHosts(hosts, domains), reachUnread: !hosts.available };
  }

  /**
   * Opens `host` as quring states it now. `onState` hears when a Tier-1 host waits for the step-up. `o.keepFor`: on this
   * PC, the connection is that conversation's kept one for the host (reused when there is one).
   */
  async open(host: string, onState: (s: Opening) => void, o: OpenOptions = {}): Promise<HostSession> {
    const f = await this.find(host);
    const pool = o.keepFor && o.keepFor !== "" && this.d.kept && (this.d.keepNow?.() ?? false) ? this.d.kept : null;
    if (f.kind === "internal") {
      if (hostAction(f.row) === "none") throw new Error(say("session.noAccount", { host }));
      const hops = internalHops(f.row);
      const tier = needsStepUp(f.row) ? 1 : (f.row.tier ?? null);
      const route = describeRoute(hops);
      if (pool) {
        // The kind `fleet` calls' key and signature (relay/fleetCalls.ts): the conversation's first call on the box reuses it.
        const key: KeptKey = { conversation: o.keepFor!, kind: "fleet", host };
        if (needsStepUp(f.row) && !pool.has(key, route)) onState("step-up");
        let conn: KeptSsh;
        try {
          ({ conn } = await pool.get(key, route, async () => {
            const chain = await connectChain(host, hops, await this.d.certs.session(host), this.d.known, this.d.changed, { keepalive: true, byPerson: true });
            const made: KeptSsh = { client: chain.client, close: chain.close };
            chain.onClose(() => pool.dropped(key, made));
            return made;
          }));
        } catch (e) {
          throw new Error(connectFailure(e));
        }
        return directSession(host, route, tier, conn, null, true);
      }
      if (needsStepUp(f.row)) onState("step-up");
      let conn;
      try {
        conn = await connectChain(host, hops, await this.d.certs.session(host), this.d.known, this.d.changed, { byPerson: true });
      } catch (e) {
        throw new Error(connectFailure(e));
      }
      return directSession(host, route, tier, conn, null);
    }
    const dom = f.domain;
    if (dom.auth === "password") {
      if (dom.canConnect !== true) throw new Error(dom.unavailable ?? say("session.noKept", { host }));
      const endpoints = endpointsFromDomain(dom.target, dom.jump);
      const pin = await ensureServerPinned(this.d.serverPins, host, endpoints, dom.target.dir?.trim() || null);
      return serverSession(host, say("session.kept", { pin: describeServerPin(pin) }), this.d.link);
    }
    const ask = () => this.find(host);
    const pin = await ensurePinned(this.d.pins, host, domainTarget(dom), this.d.routes);
    if (pool) {
      // The remote server calls' key and signature for a `key` domain (relay/remoteCalls.ts): the conversation's first call reuses it.
      const key: KeptKey = { conversation: o.keepFor!, kind: "key", host };
      const { conn } = await pool.get(key, keptSigOf(pin), async () => {
        const made = await connect(pin, this.d.pins, { keepalive: true });
        const k: KeptSsh = { client: made.client, close: made.close };
        made.onClose(() => pool.dropped(key, k));
        return k;
      });
      return askedSession(directSession(host, describePinned(pin), null, conn, pin.quring.dir, true), ask);
    }
    const conn = await connect(pin, this.d.pins);
    return askedSession(directSession(host, describePinned(pin), null, conn, pin.quring.dir), ask);
  }

  private async reach() {
    return parseHostsAnswer(await this.d.api.getJson<unknown>("/native/hosts"));
  }

  /** The host as quring states it now: the person's own reach row (checked strictly), and a customer's domain. */
  private async find(host: string): Promise<Found> {
    const hosts = await this.reach();
    if (!hosts.available) throw new Error(say("fleet.reachUnread", { host }));
    const row = hosts.hosts.find((r) => r.host === host);
    const domain = (await this.d.domains()).find((x) => x.name === host);
    if (row && !isCustomerRow(row)) return { kind: "internal", row };
    if (!domain) throw new Error(row ? say("session.notMyDomain", { host }) : say("session.notMine", { host }));
    if (!domain.reach) throw new Error(say("session.notReaching", { host }));
    return { kind: "customer", domain };
  }
}
