// The places of this PC the person closed, and the identities of the folders the deployment closes. Kept in the app's own data
// folder, which no file action reaches (PCF-I3), and never sent anywhere.
import fs from "node:fs";
import path from "node:path";
import type { Place } from "../../core/pcPlaces";
import { Refused } from "../relay/callKinds";
import { say } from "../../core/i18n";

interface Kept {
  blocked: Place[];
  /** Each folder seen at a path the deployment closes; one path can have had several. */
  deployment: Place[];
}

const samePlace = (a: string, b: string): boolean => a.toUpperCase() === b.toUpperCase();
export const UNREADABLE = (): string => say("pc.blockListUnread");

const isPlace = (p: unknown): p is Place => {
  const x = p as Place | null;
  return x !== null && typeof x === "object" && typeof x.path === "string" && (x.id === undefined || typeof x.id === "string");
};

export class PcLists {
  private kept: Kept | null = null;

  constructor(private readonly file: string) {}

  /** Throws when the file is there and cannot be read: taken as empty, it would open every place the person closed. */
  private read(): Kept {
    if (this.kept) return this.kept;
    let text: string;
    try {
      text = fs.readFileSync(this.file, "utf8");
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code === "ENOENT") return (this.kept = { blocked: [], deployment: [] });
      throw new Refused(UNREADABLE(), { cause: e });
    }
    try {
      // An app before this one kept no identities of the deployment's folders.
      const { blocked, deployment = [] } = JSON.parse(text) as Partial<Kept>;
      if (![blocked, deployment].every((l) => Array.isArray(l) && l.every(isPlace))) throw new Error("not a list of places");
      return (this.kept = { blocked: blocked!, deployment });
    } catch (e) {
      throw new Refused(UNREADABLE(), { cause: e });
    }
  }

  private write(next: Kept): void {
    fs.mkdirSync(path.dirname(this.file), { recursive: true });
    const tmp = this.file + ".tmp";
    fs.writeFileSync(tmp, JSON.stringify(next), { mode: 0o600, flush: true });
    fs.renameSync(tmp, this.file);
    this.kept = next;
  }

  blocked(): readonly Place[] {
    return this.read().blocked;
  }

  /** False when it was there already. */
  block(p: Place): boolean {
    const k = this.read();
    if (k.blocked.some((b) => samePlace(b.path, p.path) && b.id === p.id)) return false;
    this.write({ ...k, blocked: [...k.blocked, p] });
    return true;
  }

  /** Only for a press in the app's window (PCF-I2). */
  unblock(at: string): boolean {
    const k = this.read();
    const blocked = k.blocked.filter((b) => !samePlace(b.path, at));
    if (blocked.length === k.blocked.length) return false;
    this.write({ ...k, blocked });
    return true;
  }

  /** The folders seen at these paths of the deployment's list, whatever they are called now. */
  deploymentSeen(paths: readonly string[]): Place[] {
    return this.read().deployment.filter((s) => paths.some((p) => samePlace(p, s.path)));
  }

  /** What was seen stays: a folder that was renamed is still closed when another takes its old name. */
  sawDeployment(places: readonly Place[]): void {
    const k = this.read();
    const more = places.filter((p) => !k.deployment.some((s) => samePlace(s.path, p.path) && s.id === p.id));
    if (more.length > 0) this.write({ ...k, deployment: [...k.deployment, ...more] });
  }
}
