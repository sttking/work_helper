// The app's one `/native/relay` WebSocket to the server (core/relayProtocol.ts). The shell's part of it:
//  - the link itself: `hello`, the server's `ready`, reconnect after RECONNECT_MS, and what ends with the
//    socket (`onDown` says whether it dropped or the app stopped it);
//  - the network through the PC (`open` with `net`, ADR o4wn7s) — a conversation's sandbox or a registered MCP server —
//    opens the connection straight from this PC, only where it may and the person approved (./netRoute.ts), and carries
//    its bytes as binary channel frames. An `open` with `mcp` (an older server's MCP relay, ADR w8pc3r) is refused: MCP
//    servers now come as `net`;
//  - `run_call`, which tells the server to run an approved call it keeps the run of, and `run_result`, how that ended.
// Everything else on the socket goes to the link's parts (`LinkExtension`) in order: the shell's own part for a domain whose
// account the server keeps (./domainLink.ts — a channel for its pinned address, the questions the server asks the person,
// the 작업 공간's terminals and files), then an extension's. A part gets every message the shell does not read, may answer
// through the same socket, and opens or refuses a domain's channel. A message nobody takes is ignored.
// Authenticated like the app's other calls: the window partition's sign-in cookie, and `Origin: <server origin>`.
// Dropped connections are retried after {@link RECONNECT_MS}.
// Two sockets at once, only while the server is being replaced: a server that says `draining` finishes the turns it has and
// takes no new ones, so the app keeps that socket for them (until the server closes it) and opens a second one, which reaches
// the server that took over. What is new goes out on the newest ready socket; an answer goes on the socket its message came on.
import type { Duplex } from "node:stream";
import type { NetOpenTag } from "@contracts/remote";
import type { RunResultMsg, UpdateWaitsMsg } from "@contracts/relay";
import { decodeFrame, encodeFrame, type ExtensionMessage, parseServerMessage, relayUrl, type ServerMessage } from "../../core/relayProtocol";
import type { QuringApi } from "../api";
import { cookieHeader } from "../../core/session";
import { SERVER_ORIGIN } from "../config";
import { say } from "../../core/i18n";

/** How long a dropped link waits before it connects again. */
export const RECONNECT_MS = 5000;

/** Above this many bytes waiting in the socket's send buffer, the PC-side TCP reads pause until it drains. */
const SEND_HIGH_WATER = 1024 * 1024;
const DRAIN_CHECK_MS = 50;

/** A replaced server may take hours to finish its turns. Past a day a socket nobody closed is taken for a dead one: it holds back nothing. */
const DRAIN_AT_MOST_MS = 24 * 60 * 60 * 1000;

/** Why the relay link went down: its socket `dropped` (it reconnects by itself), or the app `stopped` it. */
export type LinkDown = "dropped" | "stopped";

/**
 * Whether what is kept for the person's conversations (an extension's open connections) closes as the link goes down: only
 * when the app stopped it — the person is no longer signed in. A dropped socket comes back, and what does not run over it
 * waits for it (ADR m2kq7v).
 */
export function closesKept(why: LinkDown): boolean {
  return why === "stopped";
}

/** What an extension may do on the socket. A port is one socket: it stays shut once that socket ended. */
export interface LinkPort {
  /** Sends one JSON message; false when there is no open socket to send on. */
  send(m: { readonly type: string; readonly [key: string]: unknown }): boolean;
  /** The socket is open and the server said `ready`. */
  isReady(): boolean;
}

/** Where something new is started: the newest ready socket, or null when none is. */
export interface LinkSource {
  newest(): LinkPort | null;
}

/** Tells the server to run an approved call it keeps the run of. */
export interface CallRunner {
  isReady(): boolean;
  /** `instance`: the server that waits for the call, as `GET /relay/pending` names it. False when there is no link to tell it on. */
  runCall(relayCallId: number | string, instance?: string): boolean;
}

/** What `open` for a domain's pinned address comes to: refused in words, or a connection to make. */
export type DomainOpen = { refused: string } | { dial: () => Promise<Duplex> };

/** A company-internal extension's part of the link. */
export interface LinkExtension {
  /**
   * A message the shell does not read. True when this extension took it. `link` is the socket it came on: the ids in it
   * (a shell's, a question's) are that server's, and two servers may use the same ones while one replaces the other.
   */
  onMessage(m: ExtensionMessage, link: LinkPort): boolean;
  /** An `open` for `domain`'s pinned address (no `net`): null when the domain is not this extension's. */
  open?(domain: string, host: string, port: number): DomainOpen | null;
  /**
   * `dropped`: what this extension holds on `link` ends with it — another socket may still be up. `stopped`: everything it
   * holds on any socket ends.
   */
  onDown?(reason: string, why: LinkDown, link: LinkPort): void;
}

export interface LinkOptions {
  /**
   * The connection for one connection of a conversation's network through the PC (ADR o4wn7s) — never a range this PC
   * refuses, and only a host:port the person approved for that conversation (asked, the first time, in the app's window).
   */
  netDial?: ((net: NetOpenTag, host: string, port: number) => Promise<Duplex>) | null;
  /** How an approved call that the server ran ended (the conversation is told by the server). */
  runResult?: (m: RunResultMsg) => void;
  /** Nobody waits for the call any more, as when its turn was stopped: what runs of it here is to end. */
  callOver?: (id: string) => void;
  /** The server said a call is waiting for this person, or the link just became ready: read `GET /relay/pending`. */
  waiting?: () => void;
  /** The account the link is for, as the server says it when the link is ready. */
  account?: (user: string) => void;
  /** How often the server wants the app to look for a new version. */
  checkMinutes?: (minutes: number) => void;
  extensions?: readonly LinkExtension[];
  /** One of the extensions answers `asks` (./askCalls.ts); the server is told so. */
  asks?: true;
}

type WsInit = { headers: Record<string, string> };
type WsCtor = new (url: string, init: WsInit) => WebSocket;

const stopped = () => say("link.closed");
const dropped = () => say("link.lost");

/** What a socket needs of the link it belongs to. */
interface Host {
  readonly netDial: NonNullable<LinkOptions["netDial"]> | null;
  readonly extensions: readonly LinkExtension[];
  onReady(s: LinkSocket, user: string | undefined): void;
  onCheckMinutes(minutes: number): void;
  onWaiting(): void;
  onCallOver(id: string): void;
  onDraining(s: LinkSocket): void;
  onRunResult(m: RunResultMsg): void;
}

/** One socket to one server, and the channels that ride it — channel numbers are the server's, so they are kept per socket. */
class LinkSocket implements LinkPort {
  /** The server's name for itself, when it says one. */
  instance: string | undefined;
  /** Something besides `hello` and `ready` passed here: closing it would end that. */
  used = false;
  /** When it last passed here, of what {@link used} counts, or a call was said to wait. */
  usedAt = -Infinity;
  /** A turn there reaches the app again after a restart, though the app then links to the server that took over. */
  follows = false;
  /** The messages about the app itself this server takes. */
  takes: readonly string[] = [];
  private ready = false;
  private ended = false;
  private drainTimer: NodeJS.Timeout | null = null;
  private readonly channels = new Map<number, Duplex>();
  /** Channels the server asked for whose connection is still being made. */
  private readonly dialing = new Set<number>();
  private readonly paused = new Set<Duplex>();

  constructor(
    private readonly ws: WebSocket,
    private readonly host: Host,
  ) {}

  isReady(): boolean {
    return this.ready;
  }

  connections(): number {
    return this.channels.size + this.dialing.size;
  }

  hello(device: string, version: string, beside: boolean, asks: boolean): void {
    this.write({ type: "hello", device, version, handover: true, ...(beside ? { beside: true } : {}), ...(asks ? { asks: true } : {}) });
  }

  send(m: { readonly type: string; readonly [key: string]: unknown }): boolean {
    if (!this.write(m)) return false;
    this.uses();
    return true;
  }

  private uses(): void {
    this.used = true;
    this.usedAt = Date.now();
  }

  private write(m: object): boolean {
    if (this.ended || this.ws.readyState !== 1) return false;
    this.ws.send(JSON.stringify(m));
    return true;
  }

  receive(data: unknown): void {
    if (this.ended) return;
    if (typeof data === "string") {
      const m = parseServerMessage(data);
      if (m && "shell" in m) this.onMessage(m.shell);
      else if (m) this.onExtensionMessage(m.extension);
    } else if (data instanceof ArrayBuffer) {
      this.onFrame(new Uint8Array(data));
    }
  }

  /** Everything tied to the socket ends with it. */
  end(): void {
    this.ended = true;
    this.ready = false;
    for (const s of this.channels.values()) s.destroy();
    this.channels.clear();
    this.dialing.clear();
    this.paused.clear();
    if (this.drainTimer) clearInterval(this.drainTimer);
    this.drainTimer = null;
  }

  close(): void {
    this.end();
    this.ws.close();
  }

  private onMessage(m: ServerMessage): void {
    switch (m.type) {
      case "ready":
        this.ready = true;
        this.instance = m.instance;
        this.takes = m.takes ?? [];
        this.follows = m.follows === true;
        if (m.checkMinutes !== undefined) this.host.onCheckMinutes(m.checkMinutes);
        this.host.onReady(this, m.user);
        return;
      case "draining":
        this.host.onDraining(this);
        return;
      case "pc_call_waiting":
        this.usedAt = Date.now();
        this.host.onWaiting();
        return;
      case "pc_call_over":
        this.host.onCallOver(m.id);
        return;
      case "open":
        this.uses();
        if (m.mcp) {
          // An older server's MCP relay (ADR w8pc3r) — retired: an MCP server through this PC comes as `net` (ADR o4wn7s).
          return void this.send({ type: "open_failed", channel: m.channel, reason: say("link.mcpThroughPc") });
        }
        if (m.net) {
          const tag = m.net;
          const dial = this.host.netDial;
          if (!dial) return void this.send({ type: "open_failed", channel: m.channel, reason: say("link.noPcNet") });
          return this.openWith(m.channel, m.host, m.port, () => dial(tag, m.host, m.port));
        }
        return this.open(m.channel, m.domain, m.host, m.port);
      case "close": {
        const s = this.channels.get(m.channel);
        this.channels.delete(m.channel);
        this.dialing.delete(m.channel);
        s?.destroy();
        return;
      }
      case "run_result":
        this.host.onRunResult(m);
        return;
      case "error":
        console.warn("[link] quring:", m.reason);
        return;
    }
  }

  private onExtensionMessage(m: ExtensionMessage): void {
    this.uses();
    for (const x of this.host.extensions) {
      let taken = false;
      try {
        taken = x.onMessage(m, this);
      } catch (e) {
        console.warn("[link] extension:", e instanceof Error ? e.message : e);
      }
      if (taken) return;
    }
  }

  // ---- relay channels ----

  /** A channel for a domain's pinned address: the extension that pinned it opens or refuses it; with none, it is refused. */
  private open(channel: number, domain: string, host: string, port: number): void {
    for (const x of this.host.extensions) {
      const o = x.open?.(domain, host, port);
      if (!o) continue;
      if ("refused" in o) return void this.send({ type: "open_failed", channel, reason: o.refused });
      return this.openWith(channel, host, port, o.dial);
    }
    this.send({ type: "open_failed", channel, reason: say("link.noDomain") });
  }

  private openWith(channel: number, host: string, port: number, dial: () => Promise<Duplex>): void {
    if (this.channels.has(channel) || this.dialing.has(channel)) return void this.send({ type: "open_failed", channel, reason: say("link.channelUsed") });
    this.dialing.add(channel);
    dial().then(
      (sock) => {
        // The server closed the channel, or the link dropped, while it was being made.
        if (!this.dialing.delete(channel)) return void sock.destroy();
        this.attach(channel, sock);
        this.send({ type: "opened", channel });
      },
      (e: unknown) => {
        if (!this.dialing.delete(channel)) return;
        this.send({ type: "open_failed", channel, reason: `${host}:${port}: ${e instanceof Error ? e.message : String(e)}` });
      },
    );
  }

  private attach(channel: number, sock: Duplex): void {
    this.channels.set(channel, sock);
    let closed = false;
    sock.on("data", (d: Buffer) => {
      if (this.ws.readyState !== 1 || this.channels.get(channel) !== sock) return;
      this.ws.send(encodeFrame(channel, d));
      if (this.ws.bufferedAmount > SEND_HIGH_WATER) this.pause(sock);
    });
    // An error after the connection was made is followed by its close, which tells the server.
    sock.on("error", () => undefined);
    sock.on("close", () => {
      this.paused.delete(sock);
      if (closed) return;
      closed = true;
      // Closed from this side (the far end or the network): the server is told. Closed on the server's word: already gone.
      if (this.channels.get(channel) === sock) {
        this.channels.delete(channel);
        this.send({ type: "close", channel });
      }
    });
  }

  private onFrame(frame: Uint8Array): void {
    const f = decodeFrame(frame);
    if (!f) return;
    this.channels.get(f.channel)?.write(f.payload);
  }

  private pause(sock: Duplex): void {
    sock.pause();
    this.paused.add(sock);
    if (this.drainTimer) return;
    this.drainTimer = setInterval(() => {
      if (this.ws.bufferedAmount > SEND_HIGH_WATER) return;
      for (const s of this.paused) s.resume();
      this.paused.clear();
      if (this.drainTimer) clearInterval(this.drainTimer);
      this.drainTimer = null;
    }, DRAIN_CHECK_MS);
  }
}

export class ServerLink implements LinkPort, LinkSource, CallRunner {
  private running = false;
  /** Sockets being opened or up, but for those of {@link draining}. */
  private current: LinkSocket | null = null;
  /** Sockets of servers that said `draining`, oldest first: kept until the server closes them, and not opened again. */
  private readonly draining: { socket: LinkSocket; since: number }[] = [];
  private timer: NodeJS.Timeout | null = null;
  /** The connect under way: a later one, or a stop, makes it stale. */
  private attempt = 0;
  private readonly extensions: readonly LinkExtension[];
  private readonly host: Host;

  private readonly asks: boolean;

  constructor(
    private readonly api: QuringApi,
    private readonly device: string,
    private readonly version: string,
    opts: LinkOptions = {},
  ) {
    this.extensions = opts.extensions ?? [];
    this.asks = opts.asks === true;
    const waiting = opts.waiting ?? (() => {});
    this.host = {
      netDial: opts.netDial ?? null,
      extensions: this.extensions,
      onReady: (_s, user) => {
        console.log("[link] connected");
        if (user) opts.account?.(user);
        waiting();
      },
      onCheckMinutes: (minutes) => opts.checkMinutes?.(minutes),
      onWaiting: waiting,
      onCallOver: (id) => opts.callOver?.(id),
      onDraining: (s) => this.onDraining(s),
      onRunResult: (m) => opts.runResult?.(m),
    };
  }

  private readonly downListeners: ((why: LinkDown) => void)[] = [];

  /** `cb` every time the link ends — closed here, or dropped with no other socket up. What is kept for it ends with it. */
  onDown(cb: (why: LinkDown) => void): void {
    this.downListeners.push(cb);
  }

  start(): void {
    if (this.running) return;
    this.running = true;
    void this.connect();
  }

  stop(): void {
    this.running = false;
    this.attempt++;
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
    const sockets = this.sockets();
    this.current = null;
    this.draining.length = 0;
    for (const s of sockets) s.close();
    this.down("stopped");
    this.extensionsDown(stopped(), "stopped", this);
  }

  /** The newest socket the server said `ready` on — a draining one only while no other is. */
  newest(): LinkPort | null {
    return this.newestSocket();
  }

  private newestSocket(): LinkSocket | null {
    return this.sockets().findLast((s) => s.isReady()) ?? null;
  }

  /** Oldest first. */
  private sockets(): LinkSocket[] {
    return [...this.draining.map((d) => d.socket), ...(this.current ? [this.current] : [])];
  }

  /** A socket is open and its server said `ready`. */
  isReady(): boolean {
    return this.newestSocket() !== null;
  }

  /** Connections open through this PC, or being opened. */
  connections(): number {
    return this.sockets().reduce((n, s) => n + s.connections(), 0);
  }

  /**
   * A turn on a server being replaced used this PC within `quietMs`, and that server would not find the app again after a restart:
   * the app then links to the other one. Not a server that does ({@link LinkSocket.follows}), nor one that took up its work
   * again (the socket beside it is that same server's), nor past {@link DRAIN_AT_MOST_MS}.
   */
  isHandingOver(quietMs: number): boolean {
    const now = Date.now();
    return this.draining.some(
      ({ socket: s, since }) =>
        !s.follows && now - s.usedAt < quietMs && now - since < DRAIN_AT_MOST_MS && (s.instance === undefined || s.instance !== this.current?.instance),
    );
  }

  runCall(relayCallId: number | string, instance?: string): boolean {
    const waitsFor = instance === undefined ? undefined : this.sockets().findLast((s) => s.isReady() && s.instance === instance);
    return (waitsFor ?? this).send({ type: "run_call", relayCallId: String(relayCallId) });
  }

  /** The app restarts: said to every server that takes it, for a turn of one being replaced may call this PC meanwhile. */
  restarting(): void {
    for (const s of this.sockets()) if (s.isReady() && s.takes.includes("restarting")) s.send({ type: "restarting" });
  }

  /** Something of the app itself, said only to a server that takes it. False when none does. */
  tell(m: UpdateWaitsMsg): boolean {
    const to = this.newestSocket();
    return to !== null && to.takes.includes(m.type) && to.send({ ...m });
  }

  send(m: { readonly type: string; readonly [key: string]: unknown }): boolean {
    return (this.newestSocket() ?? this.current)?.send(m) ?? false;
  }

  // ---- the sockets ----

  private async connect(): Promise<void> {
    if (!this.running) return;
    const attempt = ++this.attempt;
    const Ctor = (globalThis as { WebSocket?: unknown }).WebSocket as WsCtor | undefined;
    if (!Ctor) {
      console.warn("[link] no WebSocket in this runtime");
      return;
    }
    let cookie: string | null = null;
    try {
      cookie = await this.api.sessionCookie();
    } catch {
      cookie = null;
    }
    if (attempt !== this.attempt) return;
    if (!cookie) return this.retry();
    let ws: WebSocket;
    try {
      ws = new Ctor(relayUrl(SERVER_ORIGIN), { headers: { Cookie: cookieHeader(cookie), Origin: SERVER_ORIGIN } });
    } catch (e) {
      console.warn("[link]", e instanceof Error ? e.message : e);
      return this.retry();
    }
    ws.binaryType = "arraybuffer";
    const socket = new LinkSocket(ws, this.host);
    this.current = socket;
    // `beside`: without it the server takes this for the same app come back, and closes the socket it replaces.
    ws.onopen = () => socket.hello(this.device, this.version, this.draining.length > 0, this.asks);
    ws.onmessage = (ev: MessageEvent) => socket.receive(ev.data);
    ws.onerror = () => {
      // onclose follows.
    };
    ws.onclose = (ev?: CloseEvent) => this.closed(socket, ev);
  }

  private closed(socket: LinkSocket, ev?: CloseEvent): void {
    const at = this.draining.findIndex((d) => d.socket === socket);
    // Closed here (a stop, or a second socket to the same draining server): already dealt with.
    if (at < 0 && this.current !== socket) return;
    // Said when a link that was up goes: the retries that follow are not each a line.
    if (socket.isReady()) console.log(`[link] down${at < 0 ? "" : " (the replaced server)"}: ${ev?.code ?? "?"} ${ev?.reason ?? ""}`.trim());
    if (at >= 0) this.draining.splice(at, 1);
    else this.current = null;
    socket.end();
    if (!this.isReady()) this.down("dropped");
    this.extensionsDown(dropped(), "dropped", socket);
    // A replaced server's socket is not opened again: the one beside it is up, or being retried.
    if (at < 0) this.retry();
  }

  /** The server behind `socket` finishes the turns it has and is then replaced. */
  private onDraining(socket: LinkSocket): void {
    if (this.current !== socket) return;
    this.current = null;
    // The address still leads to the server being replaced: nothing is gained by a second socket to it.
    const again = this.draining.some((d) => socket.instance === undefined || d.socket.instance === socket.instance);
    if (again && !socket.used) {
      socket.close();
      return this.retry();
    }
    console.log("[link] the server is being replaced: opening a second link beside this one");
    this.draining.push({ socket, since: Date.now() });
    void this.connect();
  }

  private retry(): void {
    if (!this.running || this.timer) return;
    this.timer = setTimeout(() => {
      this.timer = null;
      void this.connect();
    }, RECONNECT_MS);
  }

  private down(why: LinkDown): void {
    for (const cb of this.downListeners) {
      try {
        cb(why);
      } catch (e) {
        console.warn("[link] down:", e instanceof Error ? e.message : e);
      }
    }
  }

  private extensionsDown(reason: string, why: LinkDown, link: LinkPort): void {
    for (const x of this.extensions) {
      try {
        x.onDown?.(reason, why, link);
      } catch (e) {
        console.warn("[link] extension down:", e instanceof Error ? e.message : e);
      }
    }
  }
}
