// This PC and its lists as the judgement compares them: by real places. The system tells a file's real place, so a folder of
// the lists that is reached through a link or a substituted drive is known by where it leads too.
import { readdir, realpath, stat } from "node:fs/promises";
import { networkInterfaces } from "node:os";
import { win32 } from "node:path";
import type { Lists, Listing, Place, ThisPc } from "../../core/pcPlaces";
import type { PcFacts } from "./fileHelper";

/** The disk as this needs it; the tests give their own. */
export interface Disk {
  /** The real path; the path itself when nothing stands there. */
  real(path: string): Promise<string>;
  /** Whether a folder stands there. */
  there(path: string): Promise<boolean>;
  /** The names of the folders directly in it, links left out; none when it cannot be listed. */
  folders(path: string): Promise<string[]>;
  /** Every name directly in it. Throws when it cannot be listed. */
  names(path: string): Promise<string[]>;
}

const REAL_MS = 5_000;

export const disk: Disk = {
  real: async (path) => {
    // What cannot be resolved for this person cannot be opened by them either; a network place that does not answer is not waited for.
    const late = new Promise<string>((r) => setTimeout(() => r(path), REAL_MS).unref());
    return Promise.race([realpath(path).catch(() => path), late]);
  },
  there: (path) => stat(path).then((s) => s.isDirectory(), () => false),
  folders: async (path) => (await readdir(path, { withFileTypes: true }).catch(() => [])).filter((e) => e.isDirectory()).map((e) => e.name),
  names: (path) => readdir(path),
};

export interface PcNow {
  pc: ThisPc;
  desktop: string | null;
  documents: string | null;
  downloads: string | null;
  drives: Listing[];
  homes: Listing[];
  /** The letters of network drives, as `Z:`. */
  networkDrives: string[];
}

const told = <T>(v: T | null | undefined, what: string): T => {
  if (v === null || v === undefined || v === "") throw new Error(`this PC did not say where its ${what} is`);
  return v;
};

/** `own`: folders of the app's, closed as the system's are. Throws when this PC does not tell a place that is always closed. */
export async function pcNow(f: PcFacts, disk: Disk, own: readonly string[]): Promise<PcNow> {
  const [local, roaming] = f.appData;
  const [windows, programs, , , shared] = f.system;
  const always = [told(windows, "system"), told(programs, "programs"), told(shared, "shared data"), told(local, "application data"), told(roaming, "application data")];
  // Either half may have been moved elsewhere; then each is closed where it is, and not all that stands beside it.
  const parent = win32.dirname(roaming!);
  const appData = win32.dirname(local!).toUpperCase() === parent.toUpperCase() ? parent : win32.join(told(f.home, "home"), "AppData");
  const named = [...new Set([...always, ...f.appData, ...f.system, ...own, appData].filter((p): p is string => !!p))];
  const real = await Promise.all(named.map((p) => disk.real(p)));
  const home = await disk.real(told(f.home, "home"));
  const homes = await disk.real(told(f.homes, "homes"));
  const ownNames = [
    ...f.names.filter((n): n is string => !!n),
    ...Object.values(networkInterfaces()).flatMap((i) => (i ?? []).map((a) => a.address)),
  ];
  const disks = f.drives.filter((d) => d.kind === "fixed" || d.kind === "removable");
  // A letter that stands for a folder (`subst`) is no drive of its own: what is there is found and held in its real place.
  const itself = await Promise.all(disks.map(async (d) => (await disk.real(d.root)).toUpperCase() === d.root.toUpperCase()));
  const drives = disks.filter((_d, i) => itself[i]);
  return {
    pc: { home, homes, appData: await disk.real(appData), system: [...new Set([...named, ...real])], ownNames },
    desktop: f.desktop,
    documents: f.documents,
    downloads: f.downloads,
    drives: await Promise.all(drives.map(async (d) => ({ root: d.root, names: await disk.folders(d.root) }))),
    homes: await Promise.all([homes, home].map(async (root) => ({ root, names: await disk.names(root) }))),
    networkDrives: f.drives.filter((d) => d.kind === "network").map((d) => d.root.slice(0, 2).toUpperCase()),
  };
}

/**
 * The deployment's entries as lists: `%NAME%` is this PC's variable, an entry with no `\` or with `*` or `?` a pattern, any
 * other a full path. An entry with a variable this PC does not have names nothing here. Throws for one that is no full path:
 * what it was to close cannot be told.
 */
export function deploymentLists(entries: readonly string[], env: Readonly<Record<string, string | undefined>>): Omit<Lists, "person"> {
  const variables = new Map(Object.entries(env).map(([k, v]) => [k.toUpperCase(), v]));
  const deployment: Place[] = [];
  const patterns: string[] = [];
  for (const raw of entries) {
    let missing = false;
    const at = raw
      .trim()
      .replaceAll("/", "\\")
      .replace(/%([^%\\]+)%/g, (_all, name: string) => {
        const v = variables.get(name.toUpperCase());
        if (!v) missing = true;
        return v ?? "";
      });
    if (missing || at === "") continue;
    if (!at.includes("\\")) patterns.push(at);
    else if (!/^([a-z]:\\|\\\\[^\\?.]+\\[^\\]+)/i.test(at)) throw new Error("a place the deployment closes is no full path");
    else if (/[*?]/.test(at)) patterns.push(at);
    else deployment.push({ path: at });
  }
  return { deployment, patterns };
}

/** Each place, and where it really is when that is elsewhere. */
export async function realPlaces(places: readonly Place[], disk: Disk): Promise<Place[]> {
  const real = await Promise.all(places.map(async (p) => ({ ...p, path: await disk.real(p.path) })));
  return [...places, ...real.filter((r, i) => r.path !== places[i]!.path)];
}
