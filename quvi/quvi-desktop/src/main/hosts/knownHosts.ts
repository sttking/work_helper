// Host keys of the hosts a chain of hops reaches (./hosts.ts — a jump VM, an internal server), pinned on this device on the
// first connection the person confirmed: `host:port` → `SHA256:…`. A changed key is refused, and only the person changes the
// pin, in the app's window (./changedKeys.ts). Host keys are public; the file is plain JSON.
import fs from "node:fs";
import path from "node:path";
import { app } from "electron";

export class KnownHosts {
  private readonly file = path.join(app.getPath("userData"), "known-hosts.json");
  private cache: Record<string, string> | null = null;

  get(key: string): string | null {
    return this.all()[key] ?? null;
  }

  put(key: string, fingerprint: string): void {
    const all = { ...this.all(), [key]: fingerprint };
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    const tmp = this.file + ".tmp";
    fs.writeFileSync(tmp, JSON.stringify(all, null, 1), { mode: 0o600 });
    fs.renameSync(tmp, this.file);
    this.cache = all;
  }

  /** Pins `to` in place of `from`; false when `from` is not what is pinned any more, and nothing changes. */
  replace(key: string, from: string, to: string): boolean {
    if (this.get(key) !== from) return false;
    this.put(key, to);
    return true;
  }

  private all(): Record<string, string> {
    if (this.cache) return this.cache;
    try {
      const v = JSON.parse(fs.readFileSync(this.file, "utf8")) as unknown;
      this.cache = v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, string>) : {};
    } catch {
      this.cache = {};
    }
    return this.cache;
  }
}
