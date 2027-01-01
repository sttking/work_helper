// What stood in a file of this PC before an agent's turn first changed it, kept in the app's own data folder until the
// person or the deployment sets a limit. A save goes ahead only when `keep` returned: what cannot be kept is not changed.
// The person's file is only read here; the change and the undo are written by the caller, which judges the place again.
import { createHash, randomUUID } from "node:crypto";
import fs from "node:fs/promises";
import path from "node:path";
import { say } from "../../core/i18n";

export interface KeptVersion {
  id: string;
  /** The file's real place, as the system gave it for the open handle. */
  place: string;
  conversation: string;
  turn: string;
  keptAt: string;
  size: number;
  sha256: string;
}

export interface KeepLimits {
  /** How many versions of one file. Absent: all. */
  count?: number;
  /** For how many days. Absent: for ever. */
  days?: number;
}

/** The change was not made, because what stood in the file could not be kept. */
export class NotKept extends Error {}

const NOT_KEPT = (): string => say("kept.notKept");
const ID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const keyOf = (at: { place: string; conversation: string; turn: string }): string => JSON.stringify([at.conversation, at.turn, at.place.toUpperCase()]);
const samePlace = (a: string, b: string): boolean => a.toUpperCase() === b.toUpperCase();

export class KeptVersions {
  // One at a time: two saves of one file in a turn must find each other's version.
  private line: Promise<unknown> = Promise.resolve();
  /** What each turn last wrote in a file: anything else that stands there is not the turn's own. */
  private readonly wrote = new Map<string, string>();

  constructor(
    private readonly dir: string,
    private readonly now: () => Date = () => new Date(),
  ) {}

  /**
   * Keeps what stands in a file before a turn's first change to it; a later change of the same turn gets the version kept
   * then, unless the person changed the file in between. `content` is read from the very handle the place was judged on.
   */
  keep(at: { place: string; conversation: string; turn: string }, content: Uint8Array): Promise<KeptVersion> {
    return this.inLine(async () => {
      let before: KeptVersion | undefined;
      try {
        const stands = sha256(content);
        const own = (await this.all()).filter((v) => v.turn === at.turn && v.conversation === at.conversation && samePlace(v.place, at.place));
        before = own.find((v) => v.sha256 === stands) ?? (this.wrote.get(keyOf(at)) === stands ? own.at(-1) : undefined);
      } catch (e) {
        throw new NotKept(NOT_KEPT(), { cause: e });
      }
      if (before) return before;
      return this.store(at, content);
    });
  }

  /** The turn put this in the file. */
  changed(at: { place: string; conversation: string; turn: string }, sha256: string): void {
    this.wrote.set(keyOf(at), sha256);
  }

  /** Keeps what stands now, whatever the turn kept before: an undo is a change like any other. */
  keepBeforeUndo(at: { place: string; conversation: string; turn: string }, content: Uint8Array): Promise<KeptVersion> {
    return this.inLine(() => this.store(at, content));
  }

  /** The kept content, checked against what was written when it was kept. */
  async content(id: string): Promise<{ version: KeptVersion; content: Buffer }> {
    const version = await this.read(id);
    if (!version) throw new Error(say("kept.none"));
    const content = await fs.readFile(this.contentPath(id));
    if (sha256(content) !== version.sha256) throw new Error(say("kept.damaged"));
    return { version, content };
  }

  /** The versions of one file, the latest first. */
  async of(place: string): Promise<KeptVersion[]> {
    return (await this.all()).filter((v) => samePlace(v.place, place));
  }

  /** Removes what is over the limits. With none set nothing is removed. */
  prune(limits: KeepLimits): Promise<number> {
    return this.inLine(async () => {
      const oldest = limits.days === undefined ? null : this.now().getTime() - limits.days * 86_400_000;
      const seen = new Map<string, number>();
      let removed = 0;
      for (const v of await this.all()) {
        const key = v.place.toUpperCase();
        const nth = (seen.get(key) ?? 0) + 1;
        seen.set(key, nth);
        const over = (limits.count !== undefined && nth > limits.count) || (oldest !== null && Date.parse(v.keptAt) < oldest);
        if (!over) continue;
        // The note goes first: content without a note is not listed, a note without content would be offered.
        await fs.rm(this.notePath(v.id), { force: true });
        await fs.rm(this.contentPath(v.id), { force: true });
        removed++;
      }
      return removed;
    });
  }

  private inLine<T>(work: () => Promise<T>): Promise<T> {
    const next = this.line.then(work, work);
    this.line = next.catch(() => undefined);
    return next;
  }

  private async store(at: { place: string; conversation: string; turn: string }, content: Uint8Array): Promise<KeptVersion> {
    const v: KeptVersion = {
      id: randomUUID(),
      place: at.place,
      conversation: at.conversation,
      turn: at.turn,
      keptAt: this.now().toISOString(),
      size: content.byteLength,
      sha256: sha256(content),
    };
    try {
      await fs.mkdir(this.dir, { recursive: true, mode: 0o700 });
      await writeThrough(this.contentPath(v.id), content);
      if (sha256(await fs.readFile(this.contentPath(v.id))) !== v.sha256) throw new Error("the copy differs");
      // The note is written last and whole: a version with a note is one that was checked.
      const tmp = this.notePath(v.id) + ".tmp";
      await writeThrough(tmp, Buffer.from(JSON.stringify(v)));
      await fs.rename(tmp, this.notePath(v.id));
      return v;
    } catch (e) {
      await fs.rm(this.contentPath(v.id), { force: true }).catch(() => undefined);
      await fs.rm(this.notePath(v.id) + ".tmp", { force: true }).catch(() => undefined);
      throw new NotKept(NOT_KEPT(), { cause: e });
    }
  }

  private async all(): Promise<KeptVersion[]> {
    let names: string[];
    try {
      names = await fs.readdir(this.dir);
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code === "ENOENT") return [];
      throw e;
    }
    const found = await Promise.all(names.filter((n) => n.endsWith(".json")).map((n) => this.read(n.slice(0, -5))));
    return found.filter((v): v is KeptVersion => v !== null).sort((a, b) => b.keptAt.localeCompare(a.keptAt));
  }

  private async read(id: string): Promise<KeptVersion | null> {
    if (!ID.test(id)) return null;
    try {
      const v = JSON.parse(await fs.readFile(this.notePath(id), "utf8")) as KeptVersion;
      return v.id === id && typeof v.place === "string" && typeof v.sha256 === "string" ? v : null;
    } catch {
      return null;
    }
  }

  private contentPath(id: string): string {
    return path.join(this.dir, `${id}.kept`);
  }

  private notePath(id: string): string {
    return path.join(this.dir, `${id}.json`);
  }
}

const sha256 = (b: Uint8Array): string => createHash("sha256").update(b).digest("hex");

async function writeThrough(file: string, content: Uint8Array): Promise<void> {
  const f = await fs.open(file, "wx", 0o600);
  try {
    await f.writeFile(content);
    await f.sync();
  } finally {
    await f.close();
  }
}
