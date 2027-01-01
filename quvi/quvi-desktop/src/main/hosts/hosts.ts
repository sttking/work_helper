// Connecting from this PC through a chain of hosts with a one-off key and a short certificate per hop (ADR d0aw9x) —
// straight, or through a jump VM's forwardOut (its own certificate for the jump account). A Tier-1 host is opened the same
// way; its own leg's certificate needs the issuer's step-up first. A `password` domain's relay enters its jump VM this way
// (core/relayDial.ts), and the 작업 공간 opens an internal box this way as the person's own account (main/workspace). Host keys
// are pinned here per host on first connection; a changed one is refused, and the person is shown both (./changedKeys.ts).
import { Client, type ClientChannel, type ConnectConfig } from "ssh2";
import type { Duplex } from "node:stream";
import { errorText } from "../../core/format";
import { type Hop, type HostRow, knownHostKey, NOT_YET_DEPLOYED, resolveRoute } from "../../core/hosts";
import { IssueFailed } from "../../core/issueFailed";
import { fingerprint } from "../relay/ssh";
import type { CertSession } from "./certificates";
import { type ChainOptions, KEEPALIVE_MS, watchEnd } from "./chainEnd";
import { changedKeyText, type ChangedKeys, keyKind } from "./changedKeys";
import type { KnownHosts } from "./knownHosts";
import { showMessage } from "../message";
import { say } from "../../core/i18n";

/** The person declined the host key here: not a failure the certificate's rollout could explain. */
export class DeclinedHere extends Error {}

/**
 * Why a connection failed, for the person and the conversation: a refusal here or the issuer's in its own words; anything else
 * with the note that the server may not trust the issuer's certificates yet.
 */
export function connectFailure(e: unknown): string {
  if (e instanceof DeclinedHere || e instanceof IssueFailed) return e.message;
  return `${errorText(e)}\n${NOT_YET_DEPLOYED()}`;
}

/** A connection through every hop: the host's client, and its end. */
export interface Chain {
  client: Client;
  close(): void;
  /** `cb` once the connection has ended, from either side (any hop's close or error ends the whole chain). */
  onClose(cb: () => void): void;
}

async function connectHop(name: string, hop: Hop, through: (() => Promise<Duplex>) | null, session: CertSession, known: KnownHosts, changed: ChangedKeys, opts: ChainOptions): Promise<Client> {
  const where = `${hop.user}@${hop.host}:${hop.port}`;
  const key = knownHostKey(hop);
  const c = new Client();
  let failure: string | null = null;
  // The certificate first: a step-up waits on the person, and the host's sshd ends a connection that has not signed in within
  // its LoginGraceTime (two minutes by default).
  const authHandler = await session.auth(c, hop.user, hop.stepUp === true, hop.name);
  const sock = await through?.();
  const cfg: ConnectConfig = {
    host: hop.host,
    port: hop.port,
    username: hop.user,
    authHandler,
    ...(sock ? { sock } : {}),
    ...(opts.keepalive ? { keepaliveInterval: KEEPALIVE_MS, keepaliveCountMax: 3 } : {}),
    hostVerifier: (raw: Buffer, verify: (ok: boolean) => void) => {
      const seen = fingerprint(raw);
      const pinned = known.get(key);
      if (pinned) {
        if (pinned === seen) {
          changed.matched(key);
          return verify(true);
        }
        // Refused at once, whatever the person then decides: only a new connection is judged by a changed pin. The refusal
        // ends the client before `verify` returns, so why is said first.
        failure = changedKeyText(where, pinned, seen);
        verify(false);
        changed.refused({ key, name, where, pinned, seen, kind: keyKind(raw) }, opts.byPerson === true);
        return;
      }
      void showMessage({
        kind: "question",
        panel: true,
        title: say("hosts.first"),
        message: say("hosts.firstBody", { name, where }),
        code: { label: say("hosts.fingerprint"), text: seen },
        detail: say("hosts.pinNote"),
        buttons: [say("hosts.accept"), say("common.cancel")],
        defaultId: 1,
        cancelId: 1,
      }).then((r) => {
        if (r !== 0) {
          failure = say("hosts.notConfirmed");
          return verify(false);
        }
        known.put(key, seen);
        verify(true);
      });
    },
  };
  return new Promise<Client>((resolve, reject) => {
    c.once("ready", () => resolve(c));
    c.once("error", (e) => {
      if (failure) return reject(new DeclinedHere(failure));
      const auth = (e as { level?: string }).level === "client-authentication";
      reject(new Error(auth ? say("hosts.certRefused", { where }) : `${where}: ${e.message}`));
    });
    c.connect(cfg);
  });
}

/**
 * Connects through every hop (the jump host's forwardOut) to the host, a certificate for each hop's account on the
 * connection's one-off key. Host keys are pinned per host on this device.
 */
export async function connectChain(name: string, hops: Hop[], session: CertSession, known: KnownHosts, changed: ChangedKeys, opts: ChainOptions = {}): Promise<Chain> {
  const clients: Client[] = [];
  const close = () => {
    for (const c of [...clients].reverse()) c.end();
  };
  try {
    for (const hop of hops) {
      const before = clients.at(-1);
      const through = before
        ? () =>
            new Promise<ClientChannel>((resolve, reject) =>
              before.forwardOut("127.0.0.1", 0, hop.host, hop.port, (err, s) => (err ? reject(new Error(say("hosts.viaError", { host: hop.host, port: hop.port, error: err.message }))) : resolve(s))),
            )
        : null;
      clients.push(await connectHop(name, hop, through, session, known, changed, opts));
    }
  } catch (e) {
    close();
    throw e;
  }
  return { client: clients[clients.length - 1]!, close, onClose: (cb) => watchEnd(clients, close, cb) };
}

/** The person's account on an internal host (a `user` declared) — its hops, a Tier-1 host's own leg marked for the step-up. */
export function internalHops(row: HostRow): Hop[] {
  return resolveRoute(row);
}
