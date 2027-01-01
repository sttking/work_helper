// Keeps commands on this PC out of the places the person blocked (PCU-I12): Windows does it, by the permissions of those
// places and the mark on a command's token (quvi-desktop/hold, keep/mod.rs). This says which places are to be closed, remembers how
// they were, and tells what could not be closed.
import fs from "node:fs";
import path from "node:path";
import { errorText } from "../../core/format";
import { parts, type Place, startsWith, TOLD } from "../../core/pcPlaces";
import { Refused } from "../relay/callKinds";

/** `denied`: the person may not change its permissions, or those of something in it. `wide`: the system or programs live in it. */
export type LooseWhy = "network" | "disk" | "denied" | "link" | "wide" | "unknown";

export interface KeepPrograms {
  /** `why` null: closed, with all in it. `was`: the permissions a place had when it was closed just now. */
  close(places: readonly Place[]): Promise<{ path: string; why: LooseWhy | "gone" | null; was: string | null }[]>;
  open(place: Place, was: string | null, keep: readonly string[]): Promise<void>;
  /** Which file a command would open at this path, by its number on the disk; null when it would not open. */
  reach(path: string): Promise<string | null>;
  /** The program a command is started through. */
  through: string;
}

export interface CommandKeepDeps {
  /** Null where the system does not do this: then no command is kept out of anything. */
  programs: KeepPrograms | null;
  blocked(): readonly Place[];
  /** Folders without which no command runs, and the app's own. Closing one that holds them would close them. */
  needed(): Promise<readonly string[]>;
  real(path: string): Promise<string>;
  /** Remembers what the permissions were. */
  file: string;
  now?(): number;
}

export interface Kept {
  /** The places commands are to be kept out of. */
  blocked: readonly string[];
  /** Those that are not closed. */
  loose: { path: string; why: LooseWhy }[];
  /** What a command is started through; null: started as it is. */
  through: string | null;
}

/** How long a look at the places holds: a command that is not asked about starts right after it. */
const FRESH_MS = 10_000;
const same = (a: string, b: string): boolean => a.toUpperCase() === b.toUpperCase();

export class CommandKeep {
  private chain: Promise<unknown> = Promise.resolve();
  private last: { of: string; at: number; kept: Kept } | null = null;
  /** What the deployment said last (PCU-C7). Unknown until a call says it, and a command closes the places before it runs. */
  private wanted = false;
  private readonly now: () => number;

  constructor(private readonly d: CommandKeepDeps) {
    this.now = d.now ?? Date.now;
  }

  /** Before a command: closes what is not closed yet. `on` false: the deployment wants none of it, and what was closed is opened again. */
  ready(on: boolean): Promise<Kept> {
    this.wanted = on;
    return this.inTurn(async () => {
      const { programs } = this.d;
      if (programs === null) return { blocked: [], loose: [], through: null };
      if (!on) {
        await this.openAll(programs);
        return { blocked: [], loose: [], through: null };
      }
      const places = this.d.blocked();
      const of = JSON.stringify(places);
      if (this.last?.of === of && this.now() - this.last.at < FRESH_MS) return this.last.kept;
      const kept = { blocked: places.map((p) => p.path), loose: places.length === 0 ? [] : await this.close(programs, places), through: programs.through };
      this.last = { of, at: this.now(), kept };
      return kept;
    });
  }

  /** One was blocked just now: closed at once for the commands that run, where the deployment is known to want it. */
  async blockedNow(): Promise<void> {
    if (this.wanted) await this.ready(true);
  }

  private async close(programs: KeepPrograms, places: readonly Place[]): Promise<Kept["loose"]> {
    let needed: readonly string[];
    try {
      needed = await this.d.needed();
    } catch (e) {
      console.warn("[pc-shell] this PC did not tell its folders:", errorText(e));
      return places.map((p) => ({ path: p.path, why: "unknown" }));
    }
    const wide = (p: Place): boolean => (parts(p.path).length < 2 && !p.path.startsWith("\\\\")) || needed.some((n) => startsWith(parts(n), parts(p.path)));
    const loose: Kept["loose"] = places.filter(wide).map((p) => ({ path: p.path, why: "wide" }));
    const toClose = places.filter((p) => !wide(p));
    if (toClose.length === 0) return loose;
    try {
      const done = await programs.close(toClose);
      this.remember(done.flatMap((p) => (p.was === null ? [] : [{ path: p.path, was: p.was }])));
      return [...loose, ...done.flatMap((p) => (p.why === null || p.why === "gone" ? [] : [{ path: p.path, why: p.why }]))];
    } catch (e) {
      console.warn("[pc-shell] the blocked places were not closed:", errorText(e));
      return [...loose, ...toClose.map((p) => ({ path: p.path, why: "unknown" as const }))];
    }
  }

  /** The person took this one off the list. */
  unblocked(place: Place): Promise<void> {
    return this.inTurn(async () => {
      this.last = null;
      if (this.d.programs !== null) await this.open(this.d.programs, place);
    });
  }

  private async open(programs: KeepPrograms, place: Place): Promise<void> {
    const was = this.remembered().find((r) => same(r.path, place.path))?.was ?? null;
    await programs.open(place, was, this.d.blocked().map((b) => b.path));
    this.write(this.remembered().filter((r) => !same(r.path, place.path)));
  }

  private async openAll(programs: KeepPrograms): Promise<void> {
    this.last = null;
    for (const r of this.remembered()) {
      // Each of the others is given back what it had by its own turn.
      await programs.open({ path: r.path }, r.was, this.remembered().filter((o) => !same(o.path, r.path)).map((o) => o.path));
      this.write(this.remembered().filter((o) => !same(o.path, r.path)));
    }
  }

  /** Whether this path leads into a blocked place. */
  async holds(at: string): Promise<boolean> {
    const blocked = this.d.blocked();
    if (blocked.length === 0) return false;
    const real = async (p: string): Promise<string[]> => parts(await this.d.real(p));
    const mine = [parts(at), await real(at)];
    const theirs = (await Promise.all(blocked.map(async (b) => [parts(b.path), await real(b.path)]))).flat();
    return mine.some((m) => theirs.some((t) => startsWith(m, t)));
  }

  /** Throws when a command would be kept out of the file the app has opened at `at`; `file` is its number on the disk. */
  async check(at: string, file: string, on: boolean): Promise<void> {
    const kept = await this.ready(on);
    if (kept.blocked.length === 0) return;
    if ((await this.holds(at)) || (await this.d.programs!.reach(at).catch(() => null)) !== file) throw new Refused(TOLD());
  }

  private inTurn<T>(run: () => Promise<T>): Promise<T> {
    const turn = this.chain.then(run);
    this.chain = turn.catch(() => undefined);
    return turn;
  }

  private remembered(): { path: string; was: string }[] {
    try {
      const all = JSON.parse(fs.readFileSync(this.d.file, "utf8")) as { path: string; was: string }[];
      return Array.isArray(all) ? all.filter((r) => typeof r?.path === "string" && typeof r.was === "string") : [];
    } catch {
      // Without it a place that is opened again keeps as its own what it inherited before.
      return [];
    }
  }

  /** The first one stays: it is how the place was before the app touched it. */
  private remember(more: { path: string; was: string }[]): void {
    const had = this.remembered();
    const added = more.filter((m) => !had.some((h) => same(h.path, m.path)));
    if (added.length > 0) this.write([...had, ...added]);
  }

  private write(all: { path: string; was: string }[]): void {
    try {
      fs.mkdirSync(path.dirname(this.d.file), { recursive: true });
      fs.writeFileSync(`${this.d.file}.tmp`, JSON.stringify(all), { mode: 0o600 });
      fs.renameSync(`${this.d.file}.tmp`, this.d.file);
    } catch (e) {
      console.warn("[pc-shell] how a blocked place was is not remembered:", errorText(e));
    }
  }
}
