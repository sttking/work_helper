import { getTimePrefs } from '../time';
import type { SessionSummary } from '../session/types';

// web_quvi chat-history.js 와 같은 수.
export const PAGE = 20;
// quring-agent SessionController 의 MAX_PAGE — 더 물어도 이만큼만 준다.
export const READ_MAX = 200;
// 한 글자는 거의 모든 대화에 맞는다.
export const SEARCH_MIN = 2;
export const SEARCH_DEBOUNCE_MS = 300;

/** 읽어 둔 목록 — `next` 가 있으면 서버에 더 있다. */
export interface Listed {
  items: SessionSummary[];
  next?: string;
}

/** 너무 짧은 말은 지운 것과 같다 — 거른 목록을 풀어 전체로 돌아간다. */
export function searchTermOf(value: string): { term: string; tooShort: boolean } {
  const q = value.trim();
  const tooShort = q.length > 0 && q.length < SEARCH_MIN;
  return { term: tooShort ? '' : q, tooShort };
}

/** 글에서 찾은 말이 걸린 자리 — 앞을 잘랐으면 `before` 가 「…」로 시작한다. 뒤는 자르지 않는다. */
export interface Found {
  before: string;
  hit: string;
  after: string;
}

// 한글·한자는 로마자 두 글자의 폭이다.
const widthOf = (text: string) => [...text].reduce((sum, ch) => sum + (ch >= '\u1100' ? 2 : 1), 0);

/**
 * `text` 에서 `term` 이 처음 걸린 자리. 앞에서부터 `room` 안에 다 들면 앞을 자르지 않고, 넘치면 걸린 말 앞을 `lead` 까지만 낱말
 * 단위로 남긴다 — 폭은 로마자 글자 수다. 서버가 걸었어도 여기서 찾지 못하면 null 이다.
 */
export function foundIn(text: string, term: string, room: number, lead: number): Found | null {
  if (term === '') return null;
  // 소문자로 바꾼 글은 길이가 달라질 수 있어 자리가 어긋난다 — 원래 글에서 찾는다.
  const at = new RegExp(term.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'iu').exec(text);
  if (at === null) return null;
  const hit = at[0];
  const after = text.slice(at.index + hit.length);
  const before = text.slice(0, at.index);
  if (widthOf(before + hit) <= room) return { before, hit, after };
  const chars = [...before];
  let from = chars.length;
  for (let left = lead; from > 0 && (left -= widthOf(chars[from - 1])) >= 0;) from--;
  const kept = chars.slice(from).join('');
  // 낱말 가운데서 잘렸으면 다음 낱말부터 — 걸린 말에 붙은 낱말 하나뿐이면 그 가운데서 자른다.
  const cutsWord = from > 0 && !/\s/.test(chars[from - 1]);
  const next = cutsWord ? kept.replace(/^\S+\s+/, '') : kept;
  return { before: `…${next.trimStart()}`, hit, after };
}

/**
 * 목록을 처음부터 최근 순서로 `depth` 줄까지 다시 읽는다 — 첫 쪽만 다시 읽으면 그 아래 읽어 둔 줄에 바뀐 제목이나 지운 대화가 남는다.
 * 서버는 한 번에 {@link READ_MAX} 줄까지 주므로 더 깊으면 이어 읽는다.
 */
export async function readDown(depth: number, read: (limit: number, cursor?: string) => Promise<Listed>): Promise<Listed> {
  const items = new Map<string, SessionSummary>();
  let next: string | undefined;
  for (let left = depth; left > 0; left -= READ_MAX) {
    const page = await read(Math.min(left, READ_MAX), next);
    // 첫 쪽은 쪽 밖의 고정한 대화도 싣는다 — 이어 읽은 쪽에 또 있어도 한 줄이다.
    for (const row of page.items) if (!items.has(row.id)) items.set(row.id, row);
    next = page.next;
    if (next === undefined) break;
  }
  return next === undefined ? { items: [...items.values()] } : { items: [...items.values()], next };
}

/** 대화를 연 시각 — "11/5 17:23", 그 사람이 정한 시간대로. */
export function formatRunTime(ms: number | undefined): string {
  if (ms === undefined || !Number.isFinite(ms)) return '';
  const zone = getTimePrefs().timeZone;
  let format: Intl.DateTimeFormat;
  try {
    format = new Intl.DateTimeFormat('en-US', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone: zone });
  } catch {
    // 이 브라우저가 모르는 시간대는 브라우저의 것으로 적는다.
    format = new Intl.DateTimeFormat('en-US', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
  }
  const part = (type: string) => format.formatToParts(new Date(ms)).find((p) => p.type === type)?.value ?? '';
  return `${part('month')}/${part('day')} ${part('hour')}:${part('minute')}`;
}

/** 확인창에 싣는 제목 — 40자에서 자른다. */
export function shortQuestion(title: string | undefined): string {
  const label = (title ?? '').trim();
  return label.length > 40 ? `${label.slice(0, 40)}…` : label;
}
