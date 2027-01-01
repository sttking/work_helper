// A server whose host key is not the one pinned here: refused, and the person may change the pin in the app's window, which
// shows both fingerprints (RD-I36). A server made anew has a new key, and so has someone standing in between; nothing here
// can tell the two apart, so nothing but the person's press changes a pin, and no call of a conversation can.
import { errorText } from "../../core/format";
import type { MessageOptions } from "../message";
import type { KnownHosts } from "./knownHosts";
import { say } from "../../core/i18n";

export const CHANGED_KEYS_ROW = (): string => say("keys.menu");

export interface RefusedKey {
  /** What the pin is filed under (core/hosts.ts `knownHostKey`). */
  key: string;
  /** The server the person knows it by; for a jump leg, the server it leads to. */
  name: string;
  /** `user@host:port`. */
  where: string;
  pinned: string;
  seen: string;
  /** The middle of its file's name on the server, or null for a kind not known here. */
  kind: "ed25519" | "ecdsa" | "rsa" | null;
}

/** The kind a raw public key says it is: its first field. */
export function keyKind(raw: Buffer): RefusedKey["kind"] {
  const name = raw.length > 4 ? raw.subarray(4, 4 + raw.readUInt32BE(0)).toString("latin1") : "";
  if (name === "ssh-ed25519") return "ed25519";
  if (name === "ssh-rsa") return "rsa";
  return name.startsWith("ecdsa-sha2-") ? "ecdsa" : null;
}

/** What the person at a tab, and a conversation's agent, are told. */
export const changedKeyText = (where: string, pinned: string, seen: string): string =>
  say("keys.refused", { where, pinned, seen, row: CHANGED_KEYS_ROW() });

const CHANGE = 1;

/** `failed`: why the change the person pressed was not saved. */
export function changedKeyMessage(r: RefusedKey, failed?: string): MessageOptions {
  return {
    kind: failed === undefined ? "warning" : "error",
    title: CHANGED_KEYS_ROW(),
    message: failed === undefined ? say("keys.differs", { name: r.name }) : say("keys.notSaved", { name: r.name }),
    ...(failed === undefined ? {} : { error: failed }),
    rows: [
      [say("keys.connectedTo"), r.where],
      [say("keys.registered"), r.pinned],
      [say("keys.received"), r.seen],
    ],
    ...(r.kind ? { code: { label: say("keys.consoleCommand"), text: `ssh-keygen -lf /etc/ssh/ssh_host_${r.kind}_key.pub` } } : {}),
    detail:
      failed !== undefined
        ? say("keys.pressAgain")
        : say("keys.explain"),
    // The first is the main button and has the keyboard; closing the window is it too.
    buttons: [say("keys.keep"), say("keys.replace")],
    defaultId: 0,
    cancelId: 0,
    // Each fingerprint on one line, one under the other.
    width: 620,
  };
}

export class ChangedKeys {
  private readonly waiting = new Map<string, RefusedKey>();
  private readonly open = new Set<string>();
  /** The pairs a window was opened for by a conversation's call. */
  private readonly shown = new Set<string>();

  constructor(
    private readonly known: Pick<KnownHosts, "replace">,
    private readonly show: (m: MessageOptions) => Promise<number>,
    private readonly changed: () => void,
  ) {}

  /** The refused servers the person has not decided to take anew. */
  list(): RefusedKey[] {
    return [...this.waiting.values()].sort((a, b) => a.name.localeCompare(b.name));
  }

  /** A connection was refused. The window opens for the person's own; for a conversation's calls once, since an agent may try again and again. */
  refused(r: RefusedKey, byPerson: boolean): void {
    this.waiting.set(r.key, r);
    this.changed();
    const pair = `${r.key} ${r.pinned} ${r.seen}`;
    if (!byPerson && this.shown.has(pair)) return;
    this.shown.add(pair);
    void this.ask(r.key);
  }

  /** The pinned key answered. */
  matched(key: string): void {
    if (this.waiting.delete(key)) this.changed();
  }

  async ask(key: string): Promise<void> {
    const r = this.waiting.get(key);
    if (!r || this.open.has(key)) return;
    this.open.add(key);
    try {
      let failed: string | undefined;
      do {
        if ((await this.show(changedKeyMessage(r, failed))) !== CHANGE) return;
        failed = undefined;
        try {
          // What is pinned is the very fingerprint the window showed, not one refused since.
          if (!this.known.replace(key, r.pinned, r.seen)) return;
        } catch (e) {
          console.warn("[hosts] the changed key was not saved:", errorText(e));
          failed = errorText(e);
        }
      } while (failed !== undefined);
      if (this.waiting.get(key)?.seen === r.seen) this.waiting.delete(key);
      this.changed();
    } finally {
      this.open.delete(key);
    }
  }
}
