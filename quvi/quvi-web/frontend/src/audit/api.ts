import { authFetch } from '../auth/token';

/** 줄의 행위 종류 — 서버가 읽을 때 가른다. 이 순서가 칩의 순서다. */
export const KINDS = ['EDIT', 'ROLE', 'WRITE', 'LOGIN', 'READ', 'OTHER'] as const;
export type Kind = (typeof KINDS)[number];
/** 기본 보기(바뀐 것·막힌 것)에서 접히는 종류 — 서버의 같은 규칙과 함께 바꾼다. */
export const QUIET: readonly Kind[] = ['LOGIN', 'READ', 'OTHER'];

/** 한 줄. `by` 는 그 줄의 Actor 다(읽는 사람이 아니다). 줄에는 이름·코드·크기만 있고 글은 없다. */
export interface AuditLine {
  id: string;
  at: number;
  by?: string;
  action: string;
  kind: Kind;
  target?: string;
  allowed: boolean;
  reason?: string;
  sessionId?: string;
  workflowId?: string;
  confirmationId?: string;
  argBytes?: number;
  resultBytes?: number;
  /** quvi-data 를 부른 호출이 실은 token 의 jti(결과 줄에만) — quvi-data 의 줄도 같은 Token ID 를 든다. */
  tokenId?: string;
  /** 그 일이 무엇에 따라 돌았거나 막혔는가 — 이 칸이 생기기 전의 줄에는 없다. */
  basis?: string;
  /** 그 순간의 Organization Limit 의 번호 — 근거가 있는 줄에만 있고, 바꾼 기록이 아직 없었으면 0 이다. */
  limitVersion?: number;
  /** quvi-data 를 부른 호출의 id — quvi-data 의 줄이 요청 ID 로 든다. */
  callId?: string;
}

export interface AuditPage {
  items: AuditLine[];
  page: number;
  size: number;
  more: boolean;
}

export interface AuditCounts {
  changes: number;
  all: number;
  kinds: Partial<Record<Kind, number>>;
  blocked: number;
}

/** 표 머리로 고르는 열 — 서버가 정렬을 걸고 쪽을 자른다. Action 은 행위 이름의 글자순이다(칸에 보이는 갈래순이 아니다). */
export const SORT_COLUMNS = ['time', 'actor', 'action', 'target', 'allowed'] as const;
export type SortColumn = (typeof SORT_COLUMNS)[number];
export interface AuditSort { col: SortColumn; dir: 'asc' | 'desc' }
export const DEFAULT_SORT: AuditSort = { col: 'time', dir: 'desc' };

export interface Filters {
  from: string;
  to: string;
  actor: string;
  kind: Kind | '';
  target: string;
  allowed: '' | 'true' | 'false';
  view: 'changes' | 'all';
  sort: AuditSort;
  page: number;
}

/** 읽을 수 없는 사람(403)·로그인이 필요한 사람(401)은 그 코드로 — 화면이 다음 할 일을 고른다. */
export class AuditError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

export const PAGE_SIZE = 50;

// 날짜 칸은 그 사람의 시간대의 하루다 — 끝 날짜는 그다음 날 0시 앞까지.
function dayStart(date: string, plusDays = 0): number | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(date);
  if (!m) return null;
  return new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]) + plusDays).getTime();
}

export function periodOf(f: Pick<Filters, 'from' | 'to'>): { from: number | null; to: number | null } {
  return { from: dayStart(f.from), to: dayStart(f.to, 1) };
}

function query(f: Filters, withPage: boolean): string {
  const q = new URLSearchParams();
  const { from, to } = periodOf(f);
  if (from !== null) q.set('from', String(from));
  if (to !== null) q.set('to', String(to));
  if (f.actor.trim()) q.set('actor', f.actor.trim());
  if (f.kind) q.set('kind', f.kind);
  if (f.target.trim()) q.set('target', f.target.trim());
  if (f.allowed) q.set('allowed', f.allowed);
  if (withPage) {
    q.set('view', f.view);
    if (f.sort.col !== DEFAULT_SORT.col || f.sort.dir !== DEFAULT_SORT.dir) q.set('sort', `${f.sort.col},${f.sort.dir}`);
    q.set('page', String(f.page));
    q.set('size', String(PAGE_SIZE));
  }
  return q.toString();
}

async function read<T>(path: string): Promise<T> {
  const res = await authFetch(path);
  if (!res.ok) {
    const body = (await res.json().catch(() => ({}))) as { message?: string };
    throw new AuditError(res.status, body.message ?? `HTTP ${res.status}`);
  }
  return (await res.json()) as T;
}

export function readLines(f: Filters): Promise<AuditPage> {
  return read(`/api/admin/audit-log?${query(f, true)}`);
}

export function readCounts(f: Filters): Promise<AuditCounts> {
  return read(`/api/admin/audit-log/counts?${query(f, false)}`);
}

/** `absent` 는 이 배포에 화면이 없다는 서버의 답(404)이다 — 그 밖의 실패는 화면이 열려 제 이유를 보인다. */
export type AuditLogAccess = 'readable' | 'refused' | 'absent';

/** 이 사람이 Audit Log 를 읽을 수 있는가 — 서버가 답한다(역할 규칙도 배포 설정도 화면이 다시 두지 않는다). */
export async function auditLogAccess(): Promise<AuditLogAccess> {
  try {
    const res = await authFetch('/api/admin/audit-log?size=1');
    if (res.ok) return 'readable';
    return res.status === 404 ? 'absent' : 'refused';
  } catch {
    return 'refused';
  }
}
