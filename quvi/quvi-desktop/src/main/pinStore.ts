// What this PC keeps for the app between runs — an approval the person made here ("다시 묻지 않기", a host:port for the
// network through the PC) or an extension's pin — one entry per `domain`, in userData, encrypted with the OS keychain
// through safeStorage, and never sent to the server, a conversation or a tool call. A store whose file cannot be
// decrypted (another OS user, a keychain reset) is read as empty; without encryption nothing is written.
import fs from "node:fs";
import path from "node:path";
import { app, safeStorage } from "electron";
import { say } from "../core/i18n";

export class PinStore<T extends { domain: string }> {
  private readonly file: string;
  private cache: Record<string, T> | null = null;
  private readonly listeners: (() => void)[] = [];

  constructor(
    fileName: string,
    /** How a stored entry is read now; `changed` makes the store write itself again without what was dropped. */
    private readonly scrub?: (v: T) => { pin: T; changed: boolean },
  ) {
    this.file = path.join(app.getPath("userData"), fileName);
  }

  /** Whether the OS can encrypt for this app; without it nothing is pinned (no plain-text credentials on disk). */
  available(): boolean {
    return safeStorage.isEncryptionAvailable();
  }

  get(domain: string): T | null {
    return this.all()[domain] ?? null;
  }

  domains(): string[] {
    return Object.keys(this.all()).sort();
  }

  put(pin: T): void {
    const all = { ...this.all(), [pin.domain]: pin };
    this.write(all);
  }

  forget(domain: string): void {
    const all = { ...this.all() };
    delete all[domain];
    this.write(all);
  }

  onChange(cb: () => void): void {
    this.listeners.push(cb);
  }

  private all(): Record<string, T> {
    if (this.cache) return this.cache;
    if (!fs.existsSync(this.file)) return (this.cache = {});
    let stored: Record<string, T>;
    try {
      stored = JSON.parse(safeStorage.decryptString(fs.readFileSync(this.file))) as Record<string, T>;
    } catch (e) {
      // An unreadable store (another OS user, a keychain reset) pins nothing; registering again overwrites it.
      console.warn("[pins] cannot read the pinned targets:", e instanceof Error ? e.message : e);
      return (this.cache = {});
    }
    if (!this.scrub) return (this.cache = stored);
    let changed = false;
    const all: Record<string, T> = {};
    for (const [domain, v] of Object.entries(stored)) {
      try {
        const r = this.scrub(v);
        all[domain] = r.pin;
        changed ||= r.changed;
      } catch (e) {
        // A pin this app cannot read any more is dropped; the domain is registered again on its next use.
        console.warn("[pins] dropped", domain, e instanceof Error ? e.message : e);
        changed = true;
      }
    }
    this.cache = all;
    if (changed) {
      try {
        this.write(all);
      } catch (e) {
        console.warn("[pins] cannot rewrite the pinned targets:", e instanceof Error ? e.message : e);
      }
    }
    return this.cache;
  }

  private write(all: Record<string, T>): void {
    if (!this.available()) throw new Error(say("pin.noVault"));
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    const tmp = this.file + ".tmp";
    fs.writeFileSync(tmp, safeStorage.encryptString(JSON.stringify(all)), { mode: 0o600 });
    fs.renameSync(tmp, this.file);
    this.cache = all;
    for (const cb of this.listeners) cb();
  }
}
