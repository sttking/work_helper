// SSH and SFTP to a pinned target with the `ssh2` package: every endpoint logs in with a one-off key and a short
// certificate from the issuer (ADR d0aw9x) — no key file, ssh-agent, password or keyboard-interactive answer of the
// person's (decided 2026-11-07) — over a multi-hop ProxyJump chain (each hop's forwardOut carries the next connection),
// the old algorithms on request, a connect timeout. Host keys are pinned on first sight: the person confirms the
// fingerprint once, and a changed key is refused.
import { createHash } from "node:crypto";
import { Client, type ClientChannel, type ConnectConfig, type SFTPWrapper } from "ssh2";
import type { Duplex } from "node:stream";
import { HeadTail } from "../../core/capture";
import type { ByteFilter } from "../../core/secrets";
import { IssueFailed } from "../../core/issuer";
import { openProxyTunnel } from "../../core/proxy";
import { describeEndpoint, type Endpoint, type PinnedTarget } from "../../core/target";
import type { Certificates, CertSession } from "../hosts/certificates";
import { type ChainOptions, KEEPALIVE_MS, watchEnd } from "../hosts/chainEnd";
import type { PinStore } from "../pinStore";
import { showMessage } from "../message";
import { say } from "../../core/i18n";

/**
 * How much of a command's stdout (and, separately, stderr) the app keeps, head and tail. Set to the 16 KB the user
 * decided for what reaches the conversation (quring #1555); the server caps again. Open: whether the app should keep more.
 */
export const LOCAL_CAPTURE_BYTES = 16 * 1024;

/** A conversation's kept connection to a server (core/keptConnections.ts): its last hop's client, and its end. */
export type KeptSsh = Pick<Connection, "client" | "close">;

export interface Connection {
  client: Client;
  pin: PinnedTarget;
  close(): void;
  /** `cb` once the connection has ended, from either side (main/hosts/chainEnd.ts `watchEnd`). */
  onClose(cb: () => void): void;
}

/** The OpenSSH-style fingerprint of a raw host key: `SHA256:<base64 without padding>`. */
export function fingerprint(key: Buffer): string {
  return "SHA256:" + createHash("sha256").update(key).digest("base64").replace(/=+$/, "");
}

/** Where `{kind: "cert"}` asks for its certificates (main/hosts/certificates.ts), set once at start. */
let certificates: Certificates | null = null;

export function useCertificates(c: Certificates): void {
  certificates = c;
}

/** Every algorithm ssh2 supports, after its defaults — what "allow old algorithms" adds. */
const ALL_SUPPORTED = /./;
const LEGACY = {
  kex: { append: ALL_SUPPORTED },
  cipher: { append: ALL_SUPPORTED },
  serverHostKey: { append: ALL_SUPPORTED },
  hmac: { append: ALL_SUPPORTED },
} as unknown as ConnectConfig["algorithms"];

async function connectOne(ep: Endpoint, pin: PinnedTarget, pins: PinStore<PinnedTarget>, sock: Duplex | undefined, session: () => Promise<CertSession>, opts: ChainOptions): Promise<Client> {
  const where = describeEndpoint(ep);
  const c = new Client();
  // Every endpoint logs in with its certificate only: nothing of the person's stands in for it.
  const certAuth = await (await session()).auth(c, ep.username, false, ep.name);
  /** Why the connection was refused here, when the refusal is ours (a host key) rather than the server's. */
  let failure: string | null = null;
  const cfg: ConnectConfig = {
    host: ep.host,
    port: ep.port,
    username: ep.username,
    tryKeyboard: false,
    authHandler: certAuth,
    ...(sock ? { sock } : {}),
    ...(pin.options.connectTimeoutSec ? { readyTimeout: pin.options.connectTimeoutSec * 1000 } : {}),
    ...(pin.options.legacyAlgorithms ? { algorithms: LEGACY } : {}),
    ...(opts.keepalive ? { keepaliveInterval: KEEPALIVE_MS, keepaliveCountMax: 3 } : {}),
    hostVerifier: (key: Buffer, verify: (ok: boolean) => void) => {
      const seen = fingerprint(key);
      if (ep.hostKey) {
        // Before `verify`: a refusal ends the client before it returns.
        if (ep.hostKey !== seen) failure = say("ssh.keyChanged", { where, pinned: ep.hostKey, seen });
        verify(ep.hostKey === seen);
        return;
      }
      void showMessage({
        kind: "question",
        panel: true,
        title: say("ssh.first"),
        message: say("ssh.firstBody", { domain: pin.domain, where }),
        code: { label: say("hosts.fingerprint"), text: seen },
        detail: say("ssh.pinNote"),
        buttons: [say("hosts.accept"), say("common.cancel")],
        defaultId: 1,
        cancelId: 1,
      }).then((r) => {
        if (r !== 0) {
          failure = say("ssh.notConfirmed");
          verify(false);
          return;
        }
        ep.hostKey = seen;
        pins.put(pin); // `ep` is one of `pin`'s endpoints
        verify(true);
      });
    },
  };
  return new Promise<Client>((resolve, reject) => {
    c.once("ready", () => resolve(c));
    c.once("error", (e) => {
      const auth = (e as { level?: string }).level === "client-authentication";
      const why = auth ? say("ssh.certRefused", { where }) : `${where}: ${e.message}`;
      reject(new Error(failure ?? why));
    });
    c.connect(cfg);
  });
}

function forwardOut(c: Client, host: string, port: number): Promise<ClientChannel> {
  return new Promise((resolve, reject) => {
    c.forwardOut("127.0.0.1", 0, host, port, (err, stream) => (err ? reject(new Error(say("hosts.viaError", { host, port, error: err.message }))) : resolve(stream)));
  });
}

/** The stream to the first hop when a proxy carries it; undefined for a direct TCP connection. */
async function firstHopSocket(pin: PinnedTarget, ep: Endpoint): Promise<Duplex | undefined> {
  const f = pin.options.firstHop;
  if (!f) return undefined;
  const timeout = pin.options.connectTimeoutSec ? pin.options.connectTimeoutSec * 1000 : undefined;
  return openProxyTunnel(f, ep.host, ep.port, timeout);
}

/**
 * Connects through every hop to the pinned target. `opts.keepalive`: a connection that is kept (a 원격 서버's,
 * core/keptConnections.ts) — keepalives on every hop, and `onClose` says when it ended.
 */
export async function connect(pin: PinnedTarget, pins: PinStore<PinnedTarget>, opts: ChainOptions = {}): Promise<Connection> {
  const chain = [...pin.hops, pin.target];
  const clients: Client[] = [];
  const close = () => {
    for (const c of [...clients].reverse()) c.end();
  };
  // One one-off key per connection, made when the first endpoint needs it.
  let session: Promise<CertSession> | null = null;
  const certSession = () => {
    if (!certificates) return Promise.reject(new IssueFailed(say("ssh.starting")));
    session ??= certificates.session(pin.domain);
    return session;
  };
  try {
    let sock: Duplex | undefined = await firstHopSocket(pin, chain[0]!);
    for (let i = 0; i < chain.length; i++) {
      const c = await connectOne(chain[i]!, pin, pins, sock, certSession, opts);
      clients.push(c);
      const next = chain[i + 1];
      if (next) sock = await forwardOut(c, next.host, next.port);
    }
  } catch (e) {
    close();
    throw e;
  }
  return { client: clients[clients.length - 1]!, pin, close, onClose: (cb) => watchEnd(clients, close, cb) };
}

export interface ExecResult {
  exitCode: number | null;
  signal: string | null;
  stdout: HeadTail;
  stderr: HeadTail;
}

/**
 * What a command is given besides its line: `stdin`, written whole and then ended; `filter`, made once per output stream,
 * through which every byte passes before it is kept (a secret slot's masking, core/secrets.ts).
 */
export interface ExecIo {
  stdin?: Buffer;
  filter?: () => ByteFilter;
}

/**
 * Runs exactly `command` (no shell interpolation by the app) and captures its output. `onStream` is handed the channel as
 * soon as it opens — [지금 모두 중지] signals it.
 */
export function exec(
  conn: Pick<Connection, "client">,
  command: string,
  limit = LOCAL_CAPTURE_BYTES,
  onStream?: (stream: ClientChannel) => void,
  io: ExecIo = {},
): Promise<ExecResult> {
  return new Promise((resolve, reject) => {
    conn.client.exec(command, (err, stream) => {
      if (err) return reject(err);
      onStream?.(stream);
      const out: ExecResult = { exitCode: null, signal: null, stdout: new HeadTail(limit), stderr: new HeadTail(limit) };
      const fo = io.filter?.();
      const fe = io.filter?.();
      stream.on("data", (d: Buffer) => out.stdout.push(fo ? fo.push(d) : d));
      stream.stderr.on("data", (d: Buffer) => out.stderr.push(fe ? fe.push(d) : d));
      stream.on("exit", (code: number | null, signal?: string) => {
        out.exitCode = code ?? null;
        out.signal = signal ?? null;
      });
      stream.on("close", () => {
        if (fo) out.stdout.push(fo.end());
        if (fe) out.stderr.push(fe.end());
        resolve(out);
      });
      stream.on("error", reject);
      // stdin ends at once — after the slots' values when there are any — so a command that reads it gets its end, as
      // under a script, instead of waiting on a channel nobody writes to (ADR 34ffam).
      if (io.stdin) stream.end(io.stdin);
      else stream.end();
    });
  });
}

/**
 * The SFTP channel of `client`. ssh2 emits `error` on it when the server drops the channel or breaks the protocol, and with
 * no listener Node throws that out of the main process as an uncaught exception. Each request already fails through its own
 * callback, so this listener only keeps the drop from being fatal.
 */
export function openSftp(client: Client): Promise<SFTPWrapper> {
  return new Promise((resolve, reject) =>
    client.sftp((err, s) => {
      if (err) return reject(err);
      s.on("error", () => undefined);
      resolve(s);
    }),
  );
}
