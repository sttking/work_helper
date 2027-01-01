// What the app put in this PC's recycle bin for a conversation, so that it can take back that and nothing else (PCF-I7). Kept in
// the app's own data folder, and never sent anywhere.
import { randomUUID } from "node:crypto";
import fs from "node:fs";
import path from "node:path";

export interface Binned {
  id: string;
  conversation: string;
  /** Where the file stood. */
  place: string;
  /** Where it stands in the recycle bin, and its own identity on the disk. */
  at: string;
  file: string;
}

/** Older ones are taken back from the recycle bin by the person. */
const MOST = 1_000;

export class PcBin {
  constructor(private readonly file: string) {}

  private all(): Binned[] {
    try {
      const all = JSON.parse(fs.readFileSync(this.file, "utf8")) as unknown;
      return Array.isArray(all) ? (all as Binned[]) : [];
    } catch {
      return [];
    }
  }

  private write(all: Binned[]): void {
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    fs.writeFileSync(this.file + ".tmp", JSON.stringify(all), { mode: 0o600, flush: true });
    fs.renameSync(this.file + ".tmp", this.file);
  }

  /** Null when it could not be noted: the file is in the recycle bin all the same. */
  add(b: Omit<Binned, "id">): string | null {
    const id = randomUUID();
    try {
      this.write([...this.all(), { id, ...b }].slice(-MOST));
      return id;
    } catch {
      console.warn("[pc-files] a deleted file could not be noted");
      return null;
    }
  }

  of(id: string, conversation: string): Binned | null {
    return this.all().find((b) => b.id === id && b.conversation === conversation) ?? null;
  }

  drop(id: string): void {
    try {
      this.write(this.all().filter((b) => b.id !== id));
    } catch {
      // It names what is no longer there, which is told when it is asked for.
    }
  }
}
