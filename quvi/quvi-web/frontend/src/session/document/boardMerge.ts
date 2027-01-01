/** 화이트보드(.excalidraw) 파일의 글과, 두 사람이 따로 고친 판을 하나로 모으는 규칙. 그리는 것은 `Whiteboard.tsx` 다. */

export const isWhiteboard = (name: string): boolean => /\.excalidraw$/i.test(name);

/** 도형 하나 — 라이브러리가 아는 칸을 이 파일이 다시 적지 않는다. */
export type Shape = { id: string } & Record<string, unknown>;

export interface Board {
  elements: Shape[];
  appState: Record<string, unknown>;
  files: Record<string, unknown>;
}

/** @returns 화이트보드가 아니면 null */
export function parseBoard(text: string): (Board & { top: Record<string, unknown> }) | null {
  let top: unknown;
  try {
    top = JSON.parse(text);
  } catch {
    return null;
  }
  if (!isObject(top) || !Array.isArray(top.elements)) return null;
  const elements = top.elements.filter((e): e is Shape => isObject(e) && typeof e.id === 'string' && e.isDeleted !== true);
  return { elements, appState: isObject(top.appState) ? top.appState : {}, files: isObject(top.files) ? top.files : {}, top };
}

/** 파일로 쓸 글 — 우리가 모르는 맨 위 칸은 읽은 그대로 둔다. */
export function boardText(top: Record<string, unknown>, board: Board): string {
  const { source, ...rest } = top;
  return `${JSON.stringify({ type: 'excalidraw', version: 2, ...(source === undefined ? {} : { source }), ...rest, ...board }, null, 2)}\n`;
}

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);

// 고칠 때마다 저절로 바뀌는 칸 — 이것만 다르면 고친 것이 아니다.
const BOOKKEEPING = new Set(['version', 'versionNonce', 'updated', 'index', 'seed', 'isDeleted']);
const LINE = ['x', 'y', 'width', 'height', 'points', 'startBinding', 'endBinding', 'lastCommittedPoint', 'fixedSegments', 'startIsSpecial', 'endIsSpecial'];
const WORDS = ['text', 'originalText', 'width', 'height', 'fontSize', 'fontFamily', 'lineHeight', 'autoResize'];

/** 함께 움직여야 뜻이 있는 칸들. 나머지는 칸 하나가 한 묶음이다. */
function unitOf(shape: Shape, key: string): string {
  if ((shape.type === 'arrow' || shape.type === 'line' || shape.type === 'freedraw') && LINE.includes(key)) return 'line';
  if (shape.type === 'text' && WORDS.includes(key)) return 'words';
  return key === 'x' || key === 'y' ? 'place' : key === 'width' || key === 'height' ? 'size' : key;
}

/** 값이 같은가 — 없는 칸은 null 과 같다. */
export function same(a: unknown, b: unknown): boolean {
  if (a === b || (a ?? null) === (b ?? null)) return true;
  if (Array.isArray(a) && Array.isArray(b)) return a.length === b.length && a.every((v, i) => same(v, b[i]));
  if (isObject(a) && isObject(b)) return [...new Set([...Object.keys(a), ...Object.keys(b)])].every((k) => same(a[k], b[k]));
  return false;
}

const changedKeys = (a: Shape, b: Shape): string[] =>
  [...new Set([...Object.keys(a), ...Object.keys(b)])].filter((k) => !BOOKKEEPING.has(k) && !same(a[k], b[k]));

/** 사람이 볼 것이 달라졌는가 — 순서도 앞뒤로 겹쳐 보이는 것이라 센다. */
export function boardChanged(was: Board, now: Board): boolean {
  return was.elements.length !== now.elements.length
    || was.elements.some((e, i) => e.id !== now.elements[i].id || changedKeys(e, now.elements[i]).length > 0)
    || !same(settingsOf(was), settingsOf(now));
}

const SETTINGS = ['viewBackgroundColor', 'gridSize', 'gridStep', 'gridModeEnabled'];
const settingsOf = (board: Board) => Object.fromEntries(SETTINGS.map((k) => [k, board.appState[k]]));

/**
 * 같은 판(`base`)에서 갈라진 두 판을 모은다. 한쪽만 고친 칸은 고친 쪽을, 둘이 같은 칸을 다르게 고쳤으면 `mine` 을 따르고 센다. 한쪽이 지운
 * 도형을 다른 쪽이 고쳤으면 남긴다.
 */
export function mergeBoards(base: Board, mine: Board, theirs: Board): { board: Board; conflicts: number } {
  const [b, m, t] = [base, mine, theirs].map((x) => new Map(x.elements.map((e) => [e.id, e])));
  const merged = new Map<string, Shape>();
  let conflicts = 0;
  for (const id of new Set([...m.keys(), ...t.keys()])) {
    const [was, my, their] = [b.get(id), m.get(id), t.get(id)];
    if (my === undefined || their === undefined) {
      const left = (my ?? their)!;
      if (was === undefined) merged.set(id, left);
      else if (changedKeys(was, left).length > 0) {
        merged.set(id, left);
        conflicts++;
      }
      continue;
    }
    const one = mergeShape(was ?? { id }, my, their);
    merged.set(id, one.shape);
    if (one.conflict) conflicts++;
  }
  const kept = [...merged.values()].map((shape) => followShapes(shape, merged, m, t));
  const board = {
    elements: inOrder(new Map(kept.map((e) => [e.id, e])), base, mine, theirs),
    appState: { ...theirs.appState, ...mine.appState },
    files: { ...theirs.files, ...mine.files },
  };
  for (const key of SETTINGS) {
    if (same(base.appState[key], mine.appState[key])) board.appState[key] = theirs.appState[key];
  }
  return { board, conflicts };
}

function mergeShape(was: Shape, my: Shape, their: Shape): { shape: Shape; conflict: boolean } {
  const mineChanged = new Set(changedKeys(was, my).map((k) => unitOf(my, k)));
  const shape: Shape = { ...my };
  let changed = false;
  let conflict = false;
  for (const key of changedKeys(my, their)) {
    if (key === 'boundElements') {
      shape[key] = bothBound(was[key], my[key], their[key]);
      changed = true;
    } else if (!mineChanged.has(unitOf(my, key))) {
      shape[key] = their[key];
      changed = true;
    } else if (!same(was[key], their[key])) {
      conflict = true;
    }
  }
  return { shape: changed ? touched(shape, my, their) : my, conflict };
}

/** 라이브러리가 새 판으로 알아보게 한다. */
const touched = (shape: Shape, ...of: Shape[]): Shape => ({ ...shape, version: Math.max(...of.map((e) => Number(e.version) || 0)) + 1 });

function bothBound(was: unknown, my: unknown, their: unknown): unknown[] {
  const list = (v: unknown) => (Array.isArray(v) ? v.filter((x): x is Shape => isObject(x)) : []);
  const has = (v: unknown, id: string) => list(v).some((x) => x.id === id);
  const kept = list(my).filter((x) => !has(was, x.id) || has(their, x.id));
  return [...kept, ...list(their).filter((x) => !has(was, x.id) && !has(kept, x.id))];
}

/** 이은 도형을 한쪽이 옮기고 선은 다른 쪽 것이 남았으면, 선의 그 끝을 도형을 따라 옮긴다. */
function followShapes(line: Shape, merged: Map<string, Shape>, mine: Map<string, Shape>, theirs: Map<string, Shape>): Shape {
  const points = line.points;
  if (line.type !== 'arrow' || line.elbowed === true || !Array.isArray(points) || points.length < 2) return line;
  const source = same(mine.get(line.id)?.points, points) && mine.get(line.id)?.x === line.x && mine.get(line.id)?.y === line.y ? mine : theirs;
  const moved = (end: unknown): [number, number] => {
    const id = isObject(end) ? String(end.elementId) : '';
    const [from, to] = [source.get(id), merged.get(id)];
    return from && to ? [Number(to.x) - Number(from.x), Number(to.y) - Number(from.y)] : [0, 0];
  };
  const [sx, sy] = moved(line.startBinding);
  const [ex, ey] = moved(line.endBinding);
  if (sx === 0 && sy === 0 && ex === 0 && ey === 0) return line;
  const last = points.length - 1;
  const next = (points as [number, number][]).map(([x, y], i) => (i === 0 ? [0, 0] : i === last ? [x - sx + ex, y - sy + ey] : [x - sx, y - sy]));
  const span = (at: 0 | 1) => Math.max(...next.map((p) => p[at])) - Math.min(...next.map((p) => p[at]));
  return touched({ ...line, x: Number(line.x) + sx, y: Number(line.y) + sy, points: next, width: span(0), height: span(1) }, line);
}

/** 앞뒤 순서 — 내가 바꾸지 않았으면 상대의 순서에, 바꿨으면 내 순서에 나머지를 끼운다. */
function inOrder(merged: Map<string, Shape>, base: Board, mine: Board, theirs: Board): Shape[] {
  const ids = (board: Board, among: Set<string>) => board.elements.map((e) => e.id).filter((id) => among.has(id));
  const mineIds = new Set(mine.elements.map((e) => e.id));
  const shared = new Set(base.elements.map((e) => e.id).filter((id) => mineIds.has(id)));
  const [first, second] = same(ids(base, shared), ids(mine, shared)) ? [theirs, mine] : [mine, theirs];
  const all = new Set(merged.keys());
  const order = ids(first, all);
  const placed = new Set(order);
  let before = -1;
  for (const id of ids(second, all)) {
    if (placed.has(id)) {
      before = order.indexOf(id);
    } else {
      order.splice(++before, 0, id);
      placed.add(id);
    }
  }
  return order.map((id) => merged.get(id)!);
}
