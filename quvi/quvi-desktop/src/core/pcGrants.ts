// What a person has granted of this PC (PCF-I18, PCF-I19). Pure: main/pcFiles/pcGrants.ts keeps the grants, and
// main/pcFiles/pcFiles.ts judges each opened file by them after the blocked places.
import { type OpenedFile, parts, type Place, startsWith, type ThisPc } from "./pcPlaces";

export type Scope = "conversation" | "standing";

export interface Grant {
  id: string;
  /** Its `id` is the folder's own identity; for one file, its folder's: a program that saves puts a new file in the old one's place. */
  place: Place;
  kind: "folder" | "file";
  /** With everything under the folder; otherwise the files directly in it. */
  subfolders: boolean;
  scope: Scope;
  /** For saving, moving and deleting too. */
  changes: boolean;
  /** Null for a standing one. */
  conversation: string | null;
  /** Milliseconds since 1970. */
  at: number;
  until: number | null;
}

/** What the deployment sets for grants (PCF-C5). */
export interface GrantRules {
  scope: Scope;
  subfolders: boolean;
  standingAllowed: boolean;
  standingDays: number | null;
}

const DAY = 86_400_000;

/** Why a grant is over by its time or by the deployment's rules now; null while it holds. The rules never lengthen one. */
export function overWhy(g: Pick<Grant, "scope" | "at" | "until">, rules: GrantRules, now: number): "expired" | "deployment" | null {
  if (g.scope === "standing" && !rules.standingAllowed) return "deployment";
  if (g.until !== null && now >= g.until) return "expired";
  return g.scope === "standing" && rules.standingDays !== null && now >= g.at + rules.standingDays * DAY ? "expired" : null;
}

export const untilOf = (scope: Scope, rules: GrantRules, now: number): number | null =>
  scope === "standing" && rules.standingDays !== null ? now + rules.standingDays * DAY : null;

function covers(g: Grant, own: readonly string[], folder: boolean | null): boolean {
  const head = parts(g.place.path);
  if (!startsWith(own, head)) return false;
  const deeper = own.length - head.length;
  if (g.kind === "file") return deeper === 0 && folder !== true;
  return deeper === 0 ? folder !== false : g.subfolders || (deeper === 1 && folder !== true);
}

/** The grant the opened file or folder is used by, or null. */
export function grantFor(f: OpenedFile & { folder: boolean }, grants: readonly Grant[]): Grant | null {
  const own = parts(f.finalPath);
  return grants.find((g) => covers(g, own, f.folder) && (g.place.id === undefined || (f.ids?.slice(g.kind === "file" ? 1 : 0).includes(g.place.id) ?? false))) ?? null;
}

/** Whether a path reads as one in a granted place. Only to refuse what does not before anything is opened; it lets nothing through. */
export const inGranted = (path: string, grants: readonly Grant[]): boolean => {
  const own = parts(path);
  return grants.some((g) => covers(g, own, null));
};

/** A whole drive, the person's whole home, or a folder with the home in it: too wide to grant (PCF-I18). */
export function tooWide(path: string, folder: boolean, pc: ThisPc): boolean {
  if (!folder) return false;
  const own = parts(path);
  return own.length < 2 || startsWith(parts(pc.home), own);
}

/** The identities of a file whose folders above a held helper could not look at, joined to those its granted place was seen with. */
export function withAbove(f: OpenedFile & { folder: boolean }, seen: readonly { grant: Grant; ids: readonly string[] | null }[]): readonly string[] | null {
  const last = f.ids?.at(-1);
  if (f.ids === null || last === undefined) return null;
  const own = parts(f.finalPath);
  for (const { grant, ids } of seen) {
    if (ids === null || !covers(grant, own, f.folder)) continue;
    // One granted file stands alone, and may have been saved anew since it was seen.
    if (grant.kind === "file" && f.ids.length === 1) return [last, ...ids.slice(1)];
    // Where the two meet: at the granted folder, or at the folder of a granted file while one is saved there.
    const met = ids.indexOf(last);
    if (met >= 0) return [...f.ids, ...ids.slice(met + 1)];
  }
  return null;
}
