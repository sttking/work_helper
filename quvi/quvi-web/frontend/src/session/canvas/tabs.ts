import { sessionClock } from '../../personal/sessionClock';
import { CANVAS_TABS_KEY } from '../../personal/signOutForgets';
import { isCanvasPage } from '../document/document';

/** Canvas 의 탭 하나 — 대화 작업 공간의 파일이나 대화의 답 하나를 가리킨다. */
export interface CanvasTab {
  key: string;
  /** 파일의 이름. 답이면 탭의 제목이다. */
  name: string;
  /** 보일 답의 턴 — 파일이면 없다. */
  answer?: string;
  /** 파일이 있는 대화 — 다른 대화의 카드에서 연 파일이면 이 대화가 아니다. */
  owner: string;
  size?: number;
  /** 사람이 파일로 눌러 열었다 — 볼 권한이 없어도 탭을 거두지 않고 까닭을 보인다. */
  asFile?: boolean;
  /** 에이전트가 띄웠고 사람이 아직 앞에 세우지 않았다. */
  fresh?: boolean;
  /** 마지막으로 앞에 있었거나 선 때(epoch ms). */
  seenAt?: number;
}

export type NewTab = Omit<CanvasTab, 'key'>;

export const tabKey = (owner: string, name: string): string => `${owner}/${name}`;

export const keyOf = (tab: NewTab): string => (tab.answer === undefined ? tabKey(tab.owner, tab.name) : `answer:${tab.answer}`);

/** 이 대화의 에이전트가 만드는 페이지인가 — 아니면 보기만 하는 파일이다. */
export const isPageOf = (sessionId: string, tab: CanvasTab): boolean => tab.answer === undefined && tab.owner === sessionId && isCanvasPage(tab.name);

/** 폴더에 든 페이지는 모두 index.html 이라 폴더 이름으로 부른다. */
function pathOf(name: string): string[] {
  const parts = name.split('/').filter((part, i) => i > 0 || part !== 'outputs');
  return parts.length > 1 && /^index\.html?$/i.test(parts[parts.length - 1]) ? parts.slice(0, -1) : parts;
}

/** 탭마다의 이름, 탭의 차례대로 — 같은 이름이 둘 이상이면 갈릴 때까지 폴더를 앞에 붙인다. */
export function tabLabels(tabs: Pick<CanvasTab, 'name' | 'answer'>[]): string[] {
  const paths = tabs.map((tab) => (tab.answer === undefined ? pathOf(tab.name) : [tab.name]));
  const tail = (path: string[], depth: number) => path.slice(-depth).join('/');
  return paths.map((path, i) => {
    let depth = 1;
    while (depth < path.length && paths.some((other, j) => j !== i && tail(other, depth) === tail(path, depth))) depth++;
    return tail(path, depth);
  });
}

/** 에이전트의 도구가 그 탭을 부르는 이름, 탭의 차례대로 — 파일이면 그 이름, 답이면 `answer: 제목`. 같은 제목에는 수를 붙인다. */
export function toldNames(tabs: Pick<CanvasTab, 'name' | 'answer'>[]): string[] {
  const met = new Map<string, number>();
  return tabs.map((tab) => {
    if (tab.answer === undefined) return tab.name;
    const nth = (met.get(tab.name) ?? 0) + 1;
    met.set(tab.name, nth);
    return `answer: ${tab.name}${nth > 1 ? ` (${nth})` : ''}`;
  });
}

/**
 * 탭을 더한다 — 같은 파일의 탭이 있으면 그 자리에서 새것으로 바꾼다.
 *
 * @param max  0 이면 제한이 없다. 넘으면 가장 오래 앞에 서지 않은 탭부터 걷되 `keep` 이 고른 것과 방금 더한 것은 남긴다
 */
export function withTab(tabs: CanvasTab[], add: NewTab, max = 0, keep: (key: string) => boolean = () => false): CanvasTab[] {
  const key = keyOf(add);
  const at = tabs.findIndex((tab) => tab.key === key);
  if (at >= 0) return tabs.map((tab, i) => (i === at ? { ...tab, ...add, size: add.size ?? tab.size, key } : tab));
  const next = [...tabs, { ...add, key }];
  if (max <= 0 || next.length <= max) return next;
  const gone = new Set(next.filter((tab) => tab.key !== key && !keep(tab.key)).sort((a, b) => (a.seenAt ?? 0) - (b.seenAt ?? 0))
    .slice(0, next.length - max).map((tab) => tab.key));
  return next.filter((tab) => !gone.has(tab.key));
}

/** 그 탭을 `at` 자리로 — 줄 밖이면 가장 가까운 끝이다. */
export function placedAt(tabs: CanvasTab[], key: string, at: number): CanvasTab[] {
  const tab = tabs.find((t) => t.key === key);
  if (!tab) return tabs;
  const rest = tabs.filter((t) => t !== tab);
  const to = Math.max(0, at);
  return [...rest.slice(0, to), tab, ...rest.slice(to)];
}

/** 닫은 탭 다음에 앞에 설 탭 — SQL 탭처럼 왼쪽, 없으면 오른쪽이다. */
export function besides(tabs: CanvasTab[], key: string): string | null {
  const at = tabs.findIndex((tab) => tab.key === key);
  return (tabs[at - 1] ?? tabs[at + 1])?.key ?? null;
}

// ---------- 이 브라우저가 기억하는 것 — 대화를 다시 열면 같은 탭이 선다. 잃어도 탭만 잃는다. ----------

export interface KeptTabs {
  tabs: CanvasTab[];
  /** 마지막에 보던 탭. */
  active?: string | null;
  /** 여기까지 본 마지막 `canvas` 항목 — 그 뒤에 온 것은 떠나 있는 동안 띄운 것이다. */
  last: string | null;
}

// 오래 열지 않은 대화의 것부터 잊는다.
const MAX_CONVERSATIONS = 50;

// 파일 이름은 그 계정의 것이다 — 다른 계정이 남긴 것은 읽지 않고 지운다.
function stored(person: string): [string, KeptTabs][] {
  try {
    const raw = JSON.parse(window.localStorage.getItem(CANVAS_TABS_KEY) ?? 'null') as { person?: unknown; conversations?: unknown } | null;
    if (raw === null) return [];
    if (raw.person === person && Array.isArray(raw.conversations)) return raw.conversations as [string, KeptTabs][];
    window.localStorage.removeItem(CANVAS_TABS_KEY);
  } catch {
    // 읽지 못하면 남긴 것이 없는 것과 같다.
  }
  return [];
}

/** 누구의 것이든 남긴 탭이 있는가. */
export function anyKept(): boolean {
  try {
    return window.localStorage.getItem(CANVAS_TABS_KEY) !== null;
  } catch {
    return false;
  }
}

export function keptTabs(person: string, sessionId: string): KeptTabs | null {
  const kept = stored(person).find(([id]) => id === sessionId)?.[1];
  return kept && Array.isArray(kept.tabs) ? kept : null;
}

export function keepTabs(person: string, sessionId: string, kept: KeptTabs): void {
  // 로그아웃한 뒤 아직 서 있는 화면이 지운 것을 다시 적지 않게 한다.
  if (sessionClock.expired) return;
  try {
    const others = stored(person).filter(([id]) => id !== sessionId);
    const all = kept.tabs.length === 0 && kept.last === null ? others : [[sessionId, kept] as [string, KeptTabs], ...others];
    window.localStorage.setItem(CANVAS_TABS_KEY, JSON.stringify({ person, conversations: all.slice(0, MAX_CONVERSATIONS) }));
  } catch {
    // 사이트 데이터가 막힌 브라우저 — 이 화면의 탭은 그대로 선다.
  }
}
