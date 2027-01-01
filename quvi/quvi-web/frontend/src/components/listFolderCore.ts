// Grouping rules of a folder list, shared by the table folders (`ListFolderRows`) and the framed list (`FramedNav`).
// Groups stand in folder order (creation order); everything outside a folder stands last as one group (`NO_FOLDER`), which
// stands even when empty — taking a row out of a folder needs a place to drop it.

export const NO_FOLDER = '';

export interface Folder {
  id: string;
  name: string;
}

export interface FolderState {
  folders: Folder[];
  /** Item id → folder id. */
  assign: Record<string, string>;
}

export interface FolderGroup<T> {
  id: string;
  name: string;
  rows: T[];
  count: number;
}

/** A placement pointing at a folder that no longer exists is outside any folder — someone may have just deleted it. */
export function placeOf(state: FolderState, id: string): string {
  const to = state.assign[id];
  return to !== undefined && state.folders.some((f) => f.id === to) ? to : NO_FOLDER;
}

export function place(state: FolderState, id: string, folderId: string | null): FolderState {
  const assign = { ...state.assign };
  if (folderId === null || folderId === NO_FOLDER) delete assign[id];
  else assign[id] = folderId;
  return { ...state, assign };
}

/**
 * Order inside a group is the order received — sort before grouping. With `filtered`, a folder nothing matched does not stand.
 * `counts` (folder id → count) is for a paged list, counted over every page; without it a group counts its own rows.
 */
export function groupItems<T>(state: FolderState, list: T[], idOf: (x: T) => string, filtered: boolean, noFolderName: string,
  counts?: Record<string, number>): FolderGroup<T>[] {
  return state.folders
    .map((f) => ({ id: f.id, name: f.name, rows: list.filter((x) => placeOf(state, idOf(x)) === f.id) }))
    .filter((g) => g.rows.length > 0 || !filtered)
    .concat([{ id: NO_FOLDER, name: noFolderName, rows: list.filter((x) => placeOf(state, idOf(x)) === NO_FOLDER) }])
    .map((g) => ({ ...g, count: counts ? (counts[g.id] ?? 0) : g.rows.length }));
}

/** Lines a paged list up in folder order before the page is cut, so a group does not scatter across pages. */
export function arrange<T>(state: FolderState, list: T[], idOf: (x: T) => string): T[] {
  if (!state.folders.length) return list;
  const rank = new Map(state.folders.map((f, i) => [f.id, i]));
  const last = state.folders.length;
  return list
    .map((x, i) => ({ x, i, r: rank.get(placeOf(state, idOf(x))) ?? last }))
    .sort((a, b) => a.r - b.r || a.i - b.i)
    .map((e) => e.x);
}

/** Folder id → count; outside any folder is the `NO_FOLDER` key. */
export function countAll<T>(state: FolderState, list: T[], idOf: (x: T) => string): Record<string, number> {
  const counts: Record<string, number> = {};
  list.forEach((x) => {
    const g = placeOf(state, idOf(x));
    counts[g] = (counts[g] ?? 0) + 1;
  });
  return counts;
}

/** Collapsed folders, kept in this browser under `key` — one key per list. */
export function readCollapsed(key: string): Set<string> {
  try {
    const raw: unknown = JSON.parse(localStorage.getItem(key) ?? '[]');
    return new Set(Array.isArray(raw) ? raw.map(String) : []);
  } catch {
    return new Set();
  }
}

export function writeCollapsed(key: string, set: Set<string>): void {
  try {
    localStorage.setItem(key, JSON.stringify([...set]));
  } catch {
    // Not stored: the folder still folds on this screen.
  }
}
