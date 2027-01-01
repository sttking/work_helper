// What a kept connection (core/keptConnections.ts) needs of an SSH chain, shared by a chain of hops (./hosts.ts) and a
// `key` customer domain's (../relay/ssh.ts): keepalives, and one notice when the chain has ended.
import type { Client } from "ssh2";

/**
 * How often a kept connection checks that the other end is still there — a bound on how soon a dead connection is
 * noticed (three missed answers drop it), not a policy: nothing ends a live connection for being quiet.
 */
export const KEEPALIVE_MS = 15_000;

export interface ChainOptions {
  /** Send SSH keepalives every {@link KEEPALIVE_MS} on every hop — for a connection that is kept. */
  keepalive?: boolean;
  /** The person opens it themselves (a tab, the picker), not a call of a conversation's. */
  byPerson?: boolean;
}

/**
 * Calls `cb` once when any of `clients` ends or fails, after closing them all. Also keeps a listener on each client's
 * `error` for as long as it lives — a connection kept past its first call must not take the app down with a late error.
 */
export function watchEnd(clients: Client[], close: () => void, cb: () => void): void {
  let ended = false;
  const end = () => {
    if (ended) return;
    ended = true;
    close();
    cb();
  };
  for (const c of clients) {
    c.on("close", end);
    c.on("error", (e) => {
      console.warn("[ssh] connection:", e instanceof Error ? e.message : e);
      end();
    });
  }
}
