// One connection per conversation and server, kept while the relay link is up (ADR o4wn7s §2 (3)). A 원격 서버's
// calls (and `fleet_exec`) log in as the person — on a Tier-1 box after the issuer's step-up — so a connection made anew
// for every call would ask the step-up for every command. The app keeps the first call's connection and runs the later
// calls of the same conversation on the same server over it. A kept connection ends when the app stops its relay link
// (the person signed out), the app quits, [지금 모두 중지] is pressed, the person forgets the server's pin, or it drops by
// itself; the next call then connects again (and a Tier-1 box asks again). A restart into a new version ends them too, and
// waits only for those `inUse` (core/idleUpdate.ts). The link's socket dropping — a quring deploy,
// a network blip — does not end it: the connection goes from the PC to the server and not through the link, and the
// calls resume on it once the link is back (ADR m2kq7v). There is no idle timer: nothing here ends a connection for
// being quiet.
// Two aliases of one conversation on one server share the connection — the same account logs in either way.
// What is decided here is pure: the key, whether a kept connection may be reused, one open shared by the calls that come
// while it is being made, and what is closed when.

import type { PinnedTarget } from "./target";
import { say } from "./i18n";

/** A conversation's connection to one server: `fleet` — an internal box; `key` — a `key` customer domain's pinned target. */
export interface KeptKey {
  conversation: string;
  kind: "fleet" | "key";
  host: string;
}

export interface Closable {
  close(): void;
}

/** Why the relay link went down: its socket `dropped` (it reconnects by itself), or the app `stopped` it. */
export type LinkDown = "dropped" | "stopped";

/**
 * Whether the conversations' kept connections close as the link goes down: only when the app stopped it — the person is
 * no longer signed in. A dropped socket comes back, and the connections, which do not run over it, wait for it (ADR m2kq7v).
 */
export function closesKept(why: LinkDown): boolean {
  return why === "stopped";
}

/** The kept connection was closed (the link ended, [지금 모두 중지]) while it was being made — the call does not run. */
export class KeptClosed extends Error {
  constructor() {
    super(say("kept.closed"));
  }
}

interface Entry<C> {
  key: KeptKey;
  /** What the connection was made for (hops, accounts, addresses): a call that needs anything else gets a new one. */
  sig: string;
  opening: Promise<C>;
  conn: C | null;
  /** When a call last began or ended on it. */
  usedAt: number;
}

const idOf = (k: KeptKey): string => JSON.stringify([k.conversation, k.kind, k.host]);

/**
 * What a `key` domain's connection is made for: every hop's address, port and account, and the options — not the host
 * keys, which the first connection pins (the pin is compared with control-plane's every call before this is asked).
 */
export function keptSigOf(pin: Pick<PinnedTarget, "hops" | "target" | "options">): string {
  const ep = (e: PinnedTarget["target"]) => [e.host.toLowerCase(), e.port, e.username];
  return JSON.stringify([[...pin.hops, pin.target].map(ep), pin.options.connectTimeoutSec, pin.options.legacyAlgorithms, pin.options.firstHop ?? null]);
}

export class KeptConnections<C extends Closable> {
  private readonly entries = new Map<string, Entry<C>>();

  constructor(private readonly now: () => number = Date.now) {}

  /** Whether a connection for `key` made for `sig` is kept (open, or being made). */
  has(key: KeptKey, sig: string): boolean {
    return this.entries.get(idOf(key))?.sig === sig;
  }

  /**
   * The kept connection for `key`, or a new one made with `open` and kept. A call that comes while one is being made
   * shares it (so a Tier-1 step-up is asked once); a failed open is not kept, so the next call tries again. A kept
   * connection made for another `sig` is closed first. `reused`: it was there before this call.
   */
  async get(key: KeptKey, sig: string, open: () => Promise<C>): Promise<{ conn: C; reused: boolean }> {
    const id = idOf(key);
    const there = this.entries.get(id);
    if (there && there.sig === sig) {
      there.usedAt = this.now();
      const reused = there.conn !== null;
      return { conn: await there.opening, reused };
    }
    if (there) this.closeEntry(id, there);
    const entry: Entry<C> = { key, sig, opening: undefined as unknown as Promise<C>, conn: null, usedAt: this.now() };
    entry.opening = (async () => {
      let conn: C;
      try {
        conn = await open();
      } catch (e) {
        if (this.entries.get(id) === entry) this.entries.delete(id);
        throw e;
      }
      if (this.entries.get(id) !== entry) {
        // Closed while it was being made: not kept, and not used.
        conn.close();
        throw new KeptClosed();
      }
      entry.conn = conn;
      entry.usedAt = this.now();
      return conn;
    })();
    this.entries.set(id, entry);
    return { conn: await entry.opening, reused: false };
  }

  /** A call on `key`'s connection ended: it counts as used until now. */
  used(key: KeptKey): void {
    const e = this.entries.get(idOf(key));
    if (e) e.usedAt = this.now();
  }

  /** How many are being made, or had a call begin or end on them within `ms`. */
  inUse(ms: number): number {
    const since = this.now() - ms;
    return [...this.entries.values()].filter((e) => e.conn === null || e.usedAt > since).length;
  }

  /** The connection ended by itself: forgotten, when it is still the one kept for `key`. */
  dropped(key: KeptKey, conn: C): void {
    const id = idOf(key);
    const e = this.entries.get(id);
    if (e && e.conn === conn) this.entries.delete(id);
  }

  /** Closes and forgets the connections whose key `pred` picks; the number closed (or being made). */
  closeWhere(pred: (k: KeptKey) => boolean): number {
    let n = 0;
    for (const [id, e] of [...this.entries]) {
      if (!pred(e.key)) continue;
      this.closeEntry(id, e);
      n++;
    }
    return n;
  }

  /** Closes and forgets every kept connection. */
  closeAll(): number {
    return this.closeWhere(() => true);
  }

  keys(): KeptKey[] {
    return [...this.entries.values()].map((e) => e.key);
  }

  private closeEntry(id: string, e: Entry<C>): void {
    this.entries.delete(id);
    // One being made is closed when it arrives (above).
    if (e.conn) {
      try {
        e.conn.close();
      } catch {
        // Already gone.
      }
    }
  }
}
