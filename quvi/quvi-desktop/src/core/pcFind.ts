// Finding files on this PC by name, place and date (PCF-C4), over folders the caller opens and judges. Pure but for what it
// is given: it sees only names in folders that were let through, and tells a file only when that file was let through too.

export interface FindQuery {
  /** Words that must all be in the file's name; `*` and `?` make a word the pattern of the whole name. Null: any name. */
  name: string | null;
  /** Milliseconds since 1970. */
  after: number | null;
  before: number | null;
  limit: number;
}

/** Folders to look in, in order; `label` names them in words to the conversation when they were not looked at. */
export interface Start {
  label: string;
  folders: readonly string[];
  /** Single files, looked at by name as those in a folder are. */
  files?: readonly string[];
}

export interface Listed {
  name: string;
  folder: boolean;
  link: boolean;
  size: number;
  modified: number;
}

export interface FoundFile {
  path: string;
  size: number;
  modified: number;
  onlineOnly: boolean;
  /** The id of the grant it is found by. */
  grant?: string;
}

export interface Folders {
  /** What is in the folder, and one text for it whatever name led here. Null: closed, not there, or not a folder. */
  list(path: string): Promise<{ key: string; path: string; entries: readonly Listed[] } | null>;
  /** The file as it really is. Null: closed, or gone. */
  file(path: string): Promise<FoundFile | null>;
}

export interface Found {
  files: FoundFile[];
  /** There are more than the limit. */
  more: boolean;
  /** The labels of the starts not looked at to the end. */
  notLookedAt: string[];
}

const folded = (s: string): string => s.normalize("NFC").toUpperCase();

export function nameMatcher(name: string | null): (fileName: string) => boolean {
  const words = folded(name ?? "").split(/\s+/).filter((w) => w !== "");
  const tests = words.map((w) => {
    if (!/[*?]/.test(w)) return (n: string) => n.includes(w);
    const re = new RegExp(`^${w.replace(/[.+^${}()|[\]\\]/g, "\\$&").replaceAll("*", ".*").replaceAll("?", ".")}$`, "su");
    return (n: string) => re.test(n);
  });
  return (n) => {
    const f = folded(n);
    return tests.every((t) => t(f));
  };
}

const join = (folder: string, name: string): string => (folder.endsWith("\\") ? folder + name : `${folder}\\${name}`);

/** Folder by folder, the nearest first, until everything is looked at, the limit is passed, or `ended` says so. */
export async function find(q: FindQuery, starts: readonly Start[], at: Folders, ended: () => boolean): Promise<Found> {
  const matches = nameMatcher(q.name);
  const files: FoundFile[] = [];
  const seenFolders = new Set<string>();
  const seenFiles = new Set<string>();
  for (const [i, start] of starts.entries()) {
    const queue = [...start.folders];
    const rest = (): string[] => starts.slice(i).map((s) => s.label);
    for (const path of start.files ?? []) {
      if (!matches(path.slice(path.lastIndexOf("\\") + 1))) continue;
      const f = await at.file(path);
      if (f === null || seenFiles.has(f.path) || (q.after !== null && f.modified < q.after) || (q.before !== null && f.modified > q.before)) continue;
      seenFiles.add(f.path);
      if (files.length === q.limit) return { files, more: true, notLookedAt: rest() };
      files.push(f);
    }
    // By place, not shift(): a drive holds some hundred thousand folders.
    for (let next = 0; next < queue.length; next++) {
      if (ended()) return { files, more: false, notLookedAt: rest() };
      const folder = await at.list(queue[next]!);
      if (folder === null || seenFolders.has(folder.key)) continue;
      seenFolders.add(folder.key);
      for (const e of folder.entries) {
        // A link is not followed: where it leads is looked at in its own place, and one may lead round in a circle.
        if (e.folder) {
          if (!e.link) queue.push(join(folder.path, e.name));
          continue;
        }
        if (!matches(e.name) || (q.after !== null && e.modified < q.after) || (q.before !== null && e.modified > q.before)) continue;
        if (ended()) return { files, more: false, notLookedAt: rest() };
        const f = await at.file(join(folder.path, e.name));
        if (f === null || seenFiles.has(f.path)) continue;
        seenFiles.add(f.path);
        if (files.length === q.limit) return { files, more: true, notLookedAt: rest() };
        files.push(f);
      }
    }
  }
  return { files, more: false, notLookedAt: [] };
}
