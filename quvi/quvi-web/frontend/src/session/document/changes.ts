import type { Sheet, SheetRow } from './document';
import { MAX_COLUMNS } from './plainFile';

/** 파일의 앞 판과 지금 판을 견준다 — 무엇이 바뀌었는지는 화면이 두 판을 읽어 안다. */

// 이만큼 넘게 다르면 짝을 더 찾지 않는다 — 다 고쳐 쓴 긴 문서가 탭을 멈추지 못하게.
const MAX_EDITS = 2000;
const MAX_PAIRED = 40_000;
const EARLIER = 'earlier versions';

export const isEarlier = (name: string): boolean => name.split('/').slice(1, 3).includes(EARLIER);

/** 앞 판이 놓이는 이름의 머리와 꼬리 — `x/y/a.docx` 의 판은 `x/earlier versions/y/a (N).docx` 다(SBX-I23). */
function earlierName(name: string): { head: string; ext: string } | null {
  const parts = name.split('/');
  if (parts[0] !== 'outputs' || parts.length < 2) return null;
  const path = parts.slice(1);
  if (path.slice(0, 2).includes(EARLIER) && path.length > 1) return null;
  const file = path.pop()!;
  const dot = file.lastIndexOf('.');
  const stem = dot > 0 ? file.slice(0, dot) : file;
  const [top, ...rest] = path;
  return { head: ['outputs', ...(top === undefined ? [] : [top]), EARLIER, ...rest, `${stem} (`].join('/'), ext: file.slice(stem.length) };
}

/** 이름 `name` 의 마지막 앞 판 — 없으면 null. */
export function lastEarlier(name: string, files: { name: string }[]): string | null {
  const like = earlierName(name);
  if (like === null) return null;
  let best: { n: number; name: string } | null = null;
  for (const file of files) {
    if (!file.name.startsWith(like.head) || !file.name.endsWith(`)${like.ext}`)) continue;
    const n = file.name.slice(like.head.length, file.name.length - like.ext.length - 1);
    if (/^\d{1,9}$/.test(n) && (best === null || Number(n) > best.n)) best = { n: Number(n), name: file.name };
  }
  return best?.name ?? null;
}

/** 바뀐 것을 표시할 수 있는 형식. */
export const comparable = (name: string): boolean =>
  /\.(pdf|docx?|rtf|pptx?|xlsx|xls|csv|tsv|md|markdown|txt|json|xml|ya?ml|sql|log)$/i.test(name);

/** 같지 않은 한 토막 — 앞의 [`a0`, `a1`) 자리에 뒤의 [`b0`, `b1`) 가 왔다. */
export interface Hunk {
  a0: number;
  a1: number;
  b0: number;
  b1: number;
}

/** 두 줄의 다른 토막들, 앞에서부터. 너무 많이 다르면 남은 가운데를 한 토막으로 준다. */
export function hunksOf(a: readonly string[], b: readonly string[]): Hunk[] {
  let start = 0;
  while (start < a.length && start < b.length && a[start] === b[start]) start++;
  let aEnd = a.length;
  let bEnd = b.length;
  while (aEnd > start && bEnd > start && a[aEnd - 1] === b[bEnd - 1]) {
    aEnd--;
    bEnd--;
  }
  const n = aEnd - start;
  const m = bEnd - start;
  if (n === 0 && m === 0) return [];
  if (n === 0 || m === 0) return [{ a0: start, a1: aEnd, b0: start, b1: bEnd }];

  // Myers — d 번의 넣기·빼기로 닿는 가장 먼 자리를 대각선마다 적는다.
  const most = Math.min(MAX_EDITS, n + m);
  const reach = new Int32Array(2 * most + 3);
  const steps: Int32Array[] = [];
  let found = -1;
  for (let d = 0; d <= most && found < 0; d++) {
    steps.push(reach.slice(most - d, most + d + 3));
    for (let k = -d; k <= d; k += 2) {
      const down = k === -d || (k !== d && reach[most + k] < reach[most + k + 2]);
      let x = down ? reach[most + k + 2] : reach[most + k] + 1;
      let y = x - k;
      while (x < n && y < m && a[start + x] === b[start + y]) {
        x++;
        y++;
      }
      reach[most + k + 1] = x;
      if (x >= n && y >= m) {
        found = d;
        break;
      }
    }
  }
  if (found < 0) return [{ a0: start, a1: aEnd, b0: start, b1: bEnd }];

  const hunks: Hunk[] = [];
  let x = n;
  let y = m;
  for (let d = found; d > 0; d--) {
    const at = (k: number) => steps[d][k + d + 1];
    const k = x - y;
    const down = k === -d || (k !== d && at(k - 1) < at(k + 1));
    const px = down ? at(k + 1) : at(k - 1);
    const py = px - (down ? k + 1 : k - 1);
    const edit = { a0: start + px, a1: start + px + (down ? 0 : 1), b0: start + py, b1: start + py + (down ? 1 : 0) };
    const next = hunks[hunks.length - 1];
    if (next !== undefined && next.a0 === edit.a1 && next.b0 === edit.b1) {
      next.a0 = edit.a0;
      next.b0 = edit.b0;
    } else {
      hunks.push(edit);
    }
    x = px;
    y = py;
  }
  return hunks.reverse();
}

// ===== 글 =====

export interface Line {
  text: string;
  kind: 'same' | 'added' | 'removed';
  /** 바뀐 토막의 번호(0부터) — 그 토막의 첫 줄에만 있다. */
  change?: number;
}

/** 읽은 글 — `cut` 이면 앞부분뿐이다. */
interface Text {
  text: string;
  cut?: boolean;
}

/** 지금 판의 줄 사이에 지워진 줄을 끼운다. 잘린 끝 너머로 밀렸거나 거기서 들어온 줄은 바뀐 것이 아니다. */
export function linesOf(before: Text, after: Text): { lines: Line[]; count: number } {
  const a = split(before.text);
  const b = split(after.text);
  const lines: Line[] = [];
  let count = 0;
  let at = 0;
  for (const h of hunksOf(a, b)) {
    for (; at < h.b0; at++) lines.push({ text: b[at], kind: 'same' });
    let { a1, b1 } = h;
    if (a1 === a.length && b1 === b.length) {
      const endA = lengthOf(a, a.length);
      const endB = lengthOf(b, b.length);
      const shift = lengthOf(a, h.a0) - lengthOf(b, h.b0);
      if (after.cut) for (let end = endA; a1 > h.a0 && end - shift > endB; a1--) end -= a[a1 - 1].length + 1;
      if (before.cut) for (let end = endB; b1 > h.b0 && end + shift > endA; b1--) end -= b[b1 - 1].length + 1;
    }
    const first = lines.length;
    for (let i = h.a0; i < a1; i++) lines.push({ text: a[i], kind: 'removed' });
    for (; at < b1; at++) lines.push({ text: b[at], kind: 'added' });
    if (lines.length > first) lines[first].change = count++;
  }
  for (; at < b.length; at++) lines.push({ text: b[at], kind: 'same' });
  return { lines, count };
}

/** 앞의 `n` 줄이 차지하는 글자 수. */
const lengthOf = (lines: string[], n: number): number => lines.slice(0, n).reduce((sum, line) => sum + line.length + 1, 0);

const split = (text: string): string[] => {
  const lines = text.split(/\r\n|\r|\n/);
  if (lines[lines.length - 1] === '') lines.pop();
  return lines;
};

// ===== 쪽으로 된 문서 =====

/** 한 쪽에 표시할 자리 — `item` 번째 글 조각의 [`from`, `to`). */
export interface Mark {
  item: number;
  from: number;
  to: number;
  change: number;
  /** 이 자리에 있던 글. */
  was: string;
  /** 새 글이 없다 — 이 앞에서 글이 지워졌다. */
  gone?: boolean;
}

interface Word {
  page: number;
  item: number;
  from: number;
  to: number;
  text: string;
}

/** 쪽마다의 글 조각을 낱말로 — 조각의 경계에서도 끊는다. */
function wordsOf(pages: string[][]): Word[] {
  const words: Word[] = [];
  pages.forEach((items, page) => items.forEach((text, item) => {
    for (const m of text.matchAll(/\S+/g)) words.push({ page, item, from: m.index, to: m.index + m[0].length, text: m[0] });
  }));
  return words;
}

/**
 * 두 판의 쪽마다 뽑은 글 조각을 견준다. 줄이 밀려 낱말이 다른 자리에서 끊긴 것은 바뀐 것이 아니다.
 *
 * @returns 쪽(1부터) → 표시할 자리들
 */
export function pageMarks(before: string[][], after: string[][]): { marks: Map<number, Mark[]>; count: number; pageOf: number[] } {
  const a = wordsOf(before);
  const b = wordsOf(after);
  const marks = new Map<number, Mark[]>();
  const pageOf: number[] = [];
  const add = (w: Word, mark: Omit<Mark, 'item' | 'change'>) => {
    const page = w.page + 1;
    const list = marks.get(page) ?? [];
    marks.set(page, list);
    list.push({ item: w.item, change: pageOf.length, ...mark });
  };
  for (const h of hunksOf(a.map((w) => w.text), b.map((w) => w.text))) {
    const old = a.slice(h.a0, h.a1).map((w) => w.text);
    const now = b.slice(h.b0, h.b1);
    if (old.join('') === now.map((w) => w.text).join('')) continue;
    const was = old.join(' ');
    if (now.length === 0) {
      const next = b[h.b0] ?? b[h.b0 - 1];
      if (next === undefined) continue;
      add(next, { from: next.from, to: next.to, was, gone: true });
      pageOf.push(next.page + 1);
    } else {
      for (const w of now) add(w, { from: w.from, to: w.to, was });
      pageOf.push(now[0].page + 1);
    }
  }
  return { marks, count: pageOf.length, pageOf };
}

// ===== 시트 =====

export interface SheetChanges {
  /** `행:열` → 그 칸에 있던 글. 새 행·새 열의 칸이면 null. */
  cells: Map<string, string | null>;
  /** 지워진 행들의 글. */
  removedRows: string[];
  removedColumns: number;
  /** 앞 판에 없던 시트. */
  isNew: boolean;
}

type Table = { n: number; cells: Map<number, string> }[];

const tableOf = (rows: SheetRow[] | undefined): Table => (rows ?? []).map((r) => ({
  n: r.n, cells: new Map((r.cells ?? []).filter((c) => c.text !== '').map((c) => [c.at ?? 0, c.text])),
})).filter((r) => r.cells.size > 0);

/**
 * 시트 하나의 바뀐 칸 — 행이나 열이 끼어들어 밀린 칸은 바뀐 것이 아니다. 잘린 시트(`more`)에서 끝 너머로 밀렸거나 거기서 들어온 행과 열도
 * 바뀐 것으로 세지 않는다.
 */
export function sheetChanges(before: Sheet | undefined, after: Sheet): SheetChanges {
  const out: SheetChanges = { cells: new Map(), removedRows: [], removedColumns: 0, isNew: before === undefined };
  if (before === undefined) return out;
  const a = tableOf(before.rows);
  const b = tableOf(after.rows);

  const columnsOf = (table: Table) => {
    const columns = new Map<number, string[]>();
    for (const row of table) for (const [at, text] of row.cells) columns.set(at, [...(columns.get(at) ?? []), text]);
    return [...columns].sort((x, y) => x[0] - y[0]);
  };
  const oldColumns = columnsOf(a);
  const newColumns = columnsOf(b);
  const columnPairs = besides(pair(oldColumns.map((c) => c[1]), newColumns.map((c) => c[1])), oldColumns.length, newColumns.length, true);
  // 지금 열 → 앞 판의 열.
  const from = new Map(columnPairs.map(([x, y]) => [newColumns[y][0], oldColumns[x][0]]));
  const [lastOld, lastNew] = columnPairs[columnPairs.length - 1] ?? [-1, -1];
  const columnShift = lastOld < 0 ? 0 : oldColumns[lastOld][0] - newColumns[lastNew][0];
  const pushedOut = after.more ? oldColumns.filter(([at], x) => x > lastOld && at - columnShift >= MAX_COLUMNS).length : 0;
  out.removedColumns = oldColumns.length - columnPairs.length - pushedOut;
  const pulledIn = new Set(before.more ? newColumns.filter(([at], y) => y > lastNew && at + columnShift >= MAX_COLUMNS).map(([at]) => at) : []);

  const kept = [...from];
  const oldKeys = a.map((r) => JSON.stringify(kept.map(([, was]) => r.cells.get(was) ?? '')));
  const newKeys = b.map((r) => JSON.stringify(kept.map(([now]) => r.cells.get(now) ?? '')));
  const compare = (was: Table[number] | null, now: Table[number]) => {
    for (const at of new Set([...now.cells.keys(), ...(was === null ? [] : from.keys())])) {
      if (pulledIn.has(at)) continue;
      const text = now.cells.get(at) ?? '';
      const column = from.get(at);
      if (was === null || column === undefined) {
        if (text !== '') out.cells.set(`${now.n}:${at}`, null);
      } else if ((was.cells.get(column) ?? '') !== text) {
        out.cells.set(`${now.n}:${at}`, was.cells.get(column) ?? '');
      }
    }
  };
  const endOfOld = a[a.length - 1]?.n ?? 0;
  const endOfNew = b[b.length - 1]?.n ?? 0;
  let i = 0;
  let j = 0;
  // 짝지은 마지막 행이 밀린 만큼.
  let shift = 0;
  for (const h of [...hunksOf(oldKeys, newKeys), { a0: a.length, a1: a.length, b0: b.length, b1: b.length }]) {
    for (; j < h.b0; i++, j++) {
      compare(a[i], b[j]);
      shift = a[i].n - b[j].n;
    }
    const gone = a.slice(h.a0, h.a1);
    const came = b.slice(h.b0, h.b1);
    const alike = pair(gone.map((r) => [...r.cells.values()]), came.map((r) => [...r.cells.values()]));
    const pairs = new Map(besides(alike, gone.length, came.length, false).map(([x, y]) => [y, x]));
    const matched = new Set(pairs.values());
    const lastGone = Math.max(-1, ...matched);
    const lastCame = Math.max(-1, ...pairs.keys());
    if (lastCame >= 0) shift = gone[lastGone].n - came[lastCame].n;
    const atEnd = h.a1 === a.length && h.b1 === b.length;
    came.forEach((row, y) => {
      if (atEnd && before.more && y > lastCame && row.n + shift > endOfOld) return;
      compare(pairs.has(y) ? gone[pairs.get(y)!] : null, row);
    });
    gone.forEach((row, x) => {
      if (atEnd && after.more && x > lastGone && row.n - shift > endOfNew) return;
      if (!matched.has(x)) out.removedRows.push([...row.cells.values()].join(' · '));
    });
    i = h.a1;
    j = h.b1;
  }
  return out;
}

/** 차례를 지키며 닮은 것끼리 짝짓는다 — [앞의 자리, 뒤의 자리]. 셋에 하나보다 덜 닮았으면 짝이 아니다. */
function pair(a: string[][], b: string[][]): [number, number][] {
  if (a.length * b.length > MAX_PAIRED) return a.slice(0, b.length).map((_, i) => [i, i]);
  const best = Array.from({ length: a.length + 1 }, () => new Float64Array(b.length + 1));
  const likes = a.map((x) => b.map((y) => likeness(x, y)));
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      const like = likes[i][j] >= 1 / 3 ? likes[i][j] + best[i + 1][j + 1] : 0;
      best[i][j] = Math.max(like, best[i + 1][j], best[i][j + 1]);
    }
  }
  const pairs: [number, number][] = [];
  for (let i = 0, j = 0; i < a.length && j < b.length;) {
    if (likes[i][j] >= 1 / 3 && best[i][j] === likes[i][j] + best[i + 1][j + 1]) pairs.push([i++, j++]);
    else if (best[i][j] === best[i + 1][j]) i++;
    else j++;
  }
  return pairs;
}

/** 닮지 않아 남은 것들 — 짝 사이에 남은 수가 같으면 값이 모두 바뀐 것으로 본다. `uneven` 이면 수가 달라도 앞에서부터 짝짓는다. */
function besides(pairs: [number, number][], a: number, b: number, uneven: boolean): [number, number][] {
  const all: [number, number][] = [];
  let i = 0;
  let j = 0;
  for (const [x, y] of [...pairs, [a, b] as [number, number]]) {
    if (uneven || x - i === y - j) for (; i < x && j < y; i++, j++) all.push([i, j]);
    if (x < a) all.push([x, y]);
    i = x + 1;
    j = y + 1;
  }
  return all;
}

/** 0 에서 1 — 머리(첫 칸)가 같으면 나머지가 다 바뀌었어도 반은 닮았다. */
function likeness(a: string[], b: string[]): number {
  const left = new Map<string, number>();
  for (const x of a) left.set(x, (left.get(x) ?? 0) + 1);
  let shared = 0;
  for (const y of b) {
    const n = left.get(y) ?? 0;
    if (n > 0) {
      shared++;
      left.set(y, n - 1);
    }
  }
  const like = a.length + b.length === 0 ? 1 : (2 * shared) / (a.length + b.length);
  return a.length > 0 && a[0] === b[0] ? Math.max(like, 0.5) : like;
}
