// Which places to offer for a piece of work (PCF-I20), picked on this PC by names and dates only. What comes out stands in the
// app's window and nowhere else.
import type { Folders, Start } from "./pcFind";
import { parts, startsWith } from "./pcPlaces";

export interface Hit {
  path: string;
  folder: boolean;
  modified: number;
}

export interface Offer {
  path: string;
  kind: "folder" | "file";
  why: "name" | "recent" | "before";
}

const folded = (s: string): string => s.normalize("NFC").toUpperCase();

/** Words of nearly every request: they are in names everywhere and pick nothing. */
const COMMON = new Set(
  "파일 폴더 문서 자료 엑셀 워드 한글 내용 관련 찾기 최근 최신 작업 정리 목록 그리고 있는 어디 이름 FILE FILES FOLDER DOCUMENT DOCUMENTS THE AND FOR WITH FROM XLSX DOCX PPTX PDF HWP HWPX USERS".split(" "),
);
const ENDINGS = /(에서|으로|에게|까지|부터|이나|하고|에|의|을|를|은|는|이|가|로|과|와|도)$/;

/** The words to look for. A path is only words too: its names, one by one. */
export function offerWords(look: string): string[] {
  const words = folded(look)
    .split(/[^\p{L}\p{N}]+/u)
    .flatMap((w) => {
      const bare = /[가-힣]{3,}$/.test(w) ? w.replace(ENDINGS, "") : w;
      return [...bare].length >= 2 && !COMMON.has(bare) && !COMMON.has(w) ? [bare] : [];
    });
  return [...new Set(words)].slice(0, 12);
}

const KNOWN: [RegExp, "desktop" | "documents" | "downloads"][] = [
  [/바탕\s*화면|DESKTOP/, "desktop"],
  [/내\s*문서|문서\s*폴더|MY DOCUMENTS/, "documents"],
  [/다운로드|내려받은|DOWNLOADS?/, "downloads"],
];
export const knownNamed = (look: string): ("desktop" | "documents" | "downloads")[] => KNOWN.filter(([re]) => re.test(folded(look))).map(([, k]) => k);

const count = (text: string, words: readonly string[]): number => {
  const t = folded(text);
  return words.filter((w) => t.includes(w)).length;
};
const nameOf = (path: string): string => path.slice(path.lastIndexOf("\\") + 1);

const MAX_HITS = 2_000;

/** Files and folders whose own name has one of the words, the nearest first, until `ended`; put into `hits` as they are found. */
export async function hitsIn(words: readonly string[], starts: readonly Start[], at: Pick<Folders, "list">, ended: () => boolean, hits: Hit[] = []): Promise<Hit[]> {
  if (words.length === 0) return hits;
  const seen = new Set<string>();
  const queue = starts.flatMap((s) => s.folders);
  for (let next = 0; next < queue.length && !ended() && hits.length < MAX_HITS; next++) {
    const folder = await at.list(queue[next]!);
    if (folder === null || seen.has(folder.key)) continue;
    seen.add(folder.key);
    for (const e of folder.entries) {
      if (e.link) continue;
      const path = folder.path.endsWith("\\") ? folder.path + e.name : `${folder.path}\\${e.name}`;
      if (e.folder) queue.push(path);
      if (count(e.name, words) > 0) hits.push({ path, folder: e.folder, modified: e.modified });
    }
  }
  return hits;
}

export interface OfferFrom {
  words: readonly string[];
  hits: readonly Hit[];
  /** This PC's own list of recent documents. */
  recent: readonly Hit[];
  /** Places granted before, in any conversation. */
  before: readonly string[];
  /** The desktop, the documents or the downloads, where the words name them. */
  named: readonly string[];
  /** Folders so wide that a file directly in one is offered itself: the home and the known folders. */
  wide: readonly string[];
  want: "folder" | "file" | null;
  now: number;
}

const RECENT_MS = 30 * 86_400_000;
const same = (a: readonly string[], b: readonly string[]): boolean => a.length === b.length && startsWith(a, b);

/** The best first. The caller opens and judges each and shows the first few that may be granted. */
export function offers(o: OfferFrom): Offer[] {
  const wide = o.wide.map(parts);
  const found = new Map<string, Offer & { own: string[]; score: number }>();
  const add = (path: string, kind: Offer["kind"], why: Offer["why"], score: number): void => {
    const own = parts(path);
    const key = own.join("\\");
    const was = found.get(key);
    // More of what is looked for in one folder counts a little; more words in one name count much.
    if (was) {
      was.score = Math.max(was.score, score) + 0.2;
      if (was.why === "name" && why !== "name") was.why = why;
    } else found.set(key, { path, kind, why, own, score });
  };
  const from = (h: Hit, why: Offer["why"], more: number): void => {
    const score = 10 * count(h.path, o.words) + more + (o.now - h.modified < RECENT_MS ? 1 : 0);
    if (h.folder) return o.want === "file" ? undefined : add(h.path, "folder", why, score);
    const parent = h.path.slice(0, h.path.lastIndexOf("\\"));
    const up = parts(parent);
    if (o.want === "file" || up.length < 2 || wide.some((w) => same(w, up))) add(h.path, "file", why, score);
    else add(parent, "folder", why, score - 1);
  };
  for (const p of o.named) add(p, "folder", "name", 10);
  for (const h of o.hits) from(h, "name", 0);
  for (const h of o.recent) if (count(h.path, o.words) > 0) from(h, "recent", 3);
  for (const p of o.before) if (count(nameOf(p), o.words) > 0) add(p, "folder", "before", 10 * count(p, o.words) + 2);
  const best = [...found.values()].sort((a, b) => b.score - a.score || a.own.length - b.own.length);
  // One inside a better one is granted with it.
  return best
    .filter((x) => !best.some((y) => y !== x && y.kind === "folder" && y.own.length < x.own.length && startsWith(x.own, y.own) && y.score >= x.score - 0.9))
    .map(({ path, kind, why }) => ({ path, kind, why }));
}
