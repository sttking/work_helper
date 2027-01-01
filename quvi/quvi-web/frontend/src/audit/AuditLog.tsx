import { Fragment, useEffect, useId, useMemo, useRef, useState, type MouseEvent, type ReactNode } from 'react';
import { t, currentLang, type StringKey } from '../i18n';
import { AdminFilterActions, AdminFilterGroup, AdminFilterInput, AdminFilters, AdminFilterSelect } from '../components/AdminFilters';
import { AdminList } from '../components/AdminList';
import { AdminPagination } from '../components/AdminPagination';
import { AdminTable, AdminTableEmpty, Clip, SortHeader, type Sort } from '../components/AdminTable';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { InfoTip } from '../components/InfoTip';
import { LoadFailed, Loading } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { ChipButton, Pill, type PillTone } from '../components/Pill';
import { Segmented } from '../components/Segmented';
import { StatusBadge } from '../components/StatusBadge';
import { showAlert } from '../components/Toast';
import { browserZone, useTimePrefs, type TimePrefs } from '../time';
import {
  AuditError,
  DEFAULT_SORT,
  KINDS,
  PAGE_SIZE,
  QUIET,
  SORT_COLUMNS,
  readCounts,
  readLines,
  type AuditCounts,
  type AuditLine,
  type AuditPage,
  type AuditSort,
  type Filters,
  type Kind,
  type SortColumn,
} from './api';
import './audit.css';

/**
 * Audit Log — web_quvi 의 audit-log.html·audit-log.js 를 옮긴 화면. 한 표, 기본은 시간 역순이고 머리를 눌러 서버에 정렬을 건다.
 * 읽기만 한다 — 고치거나 지우는 연산은 서버에도 없다.
 *
 * 줄을 누르면 그 아래로 사유와 이 줄이 속한 Session·Workflow·쓰기 확인·크기가 펼쳐진다. quring 의 줄에는 요청 전문과
 * 출처(접속 IP·채널·요청 ID·단말)가 없다 — 그 자리에 왜 없는지를 적는다.
 *
 * Actor·Action·Target·Allowed·Reason·Basis 가 같은 줄이 잇달아 오면 한 줄로 접고 건수와 시각 범위를 보인다. 쪽 안에서만 접는다.
 *
 * 조건 없이 열면 시작일은 최근 30일이다 — 시작일 칸에 그대로 보이니 비우면 전부다. 조건을 실어 온 주소는 그 조건만으로 연다.
 */

export const AUDIT_LOG_PATH = '/audit-log';

const RECENT_DAYS = 30;

const KIND_LABEL: Record<Kind, StringKey> = {
  EDIT: 'audit.kind.EDIT',
  ROLE: 'audit.kind.ROLE',
  WRITE: 'audit.kind.WRITE',
  LOGIN: 'audit.kind.LOGIN',
  READ: 'audit.kind.READ',
  OTHER: 'audit.kind.OTHER',
};

// 순서가 select 와 칩의 순서다. 분류 칩이라 색은 갈래를 가를 뿐 성패를 뜻하지 않는다 — web_quvi 의 같은 갈래와 같은 색.
const KIND_TONE: Record<Kind, PillTone> = {
  EDIT: 'blue',
  ROLE: 'neutral',
  WRITE: 'red',
  LOGIN: 'neutral',
  READ: 'neutral',
  OTHER: 'neutral',
};

// 서버의 행위 이름 → 화면의 말. 모르는 이름(옛 줄·새 행위)은 이름 그대로 보인다.
const ACTION_LABEL: Record<string, StringKey> = {
  LOGIN: 'audit.action.LOGIN',
  LOGIN_REFUSED: 'audit.action.LOGIN_REFUSED',
  LOGOUT: 'audit.action.LOGOUT',
  SIGNUP: 'audit.action.SIGNUP',
  PASSWORD_CHANGED: 'audit.action.PASSWORD_CHANGED',
  SECOND_FACTOR_ENROLLED: 'audit.action.SECOND_FACTOR_ENROLLED',
  IDP_BOUND: 'audit.action.IDP_BOUND',
  IDP_ROLES_SYNCED: 'audit.action.IDP_ROLES_SYNCED',
  TOKEN_ISSUED: 'audit.action.TOKEN_ISSUED',
  TOKEN_REFUSED: 'audit.action.TOKEN_REFUSED',
  GRANT_REVOKED: 'audit.action.GRANT_REVOKED',
  CUSTOM_ROLE_CHANGED: 'audit.action.CUSTOM_ROLE_CHANGED',
  PERMISSION_REFUSED: 'audit.action.PERMISSION_REFUSED',
  PRESET_CHANGED: 'audit.action.PRESET_CHANGED',
  APP_CHANGED: 'audit.action.APP_CHANGED',
  ANNOUNCEMENT_CHANGED: 'audit.action.ANNOUNCEMENT_CHANGED',
  MCP_SERVER_CHANGED: 'audit.action.MCP_SERVER_CHANGED',
  MCP_CONNECTION_CHANGED: 'audit.action.MCP_CONNECTION_CHANGED',
  ALLOWANCE_CHANGED: 'audit.action.ALLOWANCE_CHANGED',
  PC_CALL: 'audit.action.PC_CALL',
  TOOL_SCREEN_CHANGED: 'audit.action.TOOL_SCREEN_CHANGED',
  ASK_ORDER_CHANGED: 'audit.action.ASK_ORDER_CHANGED',
  ASK_MOVED: 'audit.action.ASK_MOVED',
  SIGNING_KEY_ROTATED: 'audit.action.SIGNING_KEY_ROTATED',
  SETTING_CHANGED: 'audit.action.SETTING_CHANGED',
  TOOL_CALL: 'audit.action.TOOL_CALL',
  TOOL_RESULT: 'audit.action.TOOL_RESULT',
  CONTEXT_READ: 'audit.action.CONTEXT_READ',
  CONFIRMATION_REQUESTED: 'audit.action.CONFIRMATION_REQUESTED',
  CONFIRMATION_APPROVED: 'audit.action.CONFIRMATION_APPROVED',
  CONFIRMATION_REJECTED: 'audit.action.CONFIRMATION_REJECTED',
  CONFIRMATION_EXPIRED: 'audit.action.CONFIRMATION_EXPIRED',
  CONFIRMATION_CANCELLED: 'audit.action.CONFIRMATION_CANCELLED',
  CONFIRMATION_DENIED: 'audit.action.CONFIRMATION_DENIED',
  MESSAGE_SHARED: 'audit.action.MESSAGE_SHARED',
  FILE_SAVED: 'audit.action.FILE_SAVED',
  SESSION_DELETED: 'audit.action.SESSION_DELETED',
  SESSION_FINISHED: 'audit.action.SESSION_FINISHED',
  MESSAGES_RETRACTED: 'audit.action.MESSAGES_RETRACTED',
  AUDIT_LOG_PURGE: 'audit.action.AUDIT_LOG_PURGE',
  CONVERSATION_PURGE: 'audit.action.CONVERSATION_PURGE',
  ROOM_CHANGED: 'audit.action.ROOM_CHANGED',
  NAME_CHANGED: 'audit.action.NAME_CHANGED',
  SECOND_FACTOR_DISABLED: 'audit.action.SECOND_FACTOR_DISABLED',
  RECOVERY_CODES_REPLACED: 'audit.action.RECOVERY_CODES_REPLACED',
  ACCOUNT_CHANGE_REFUSED: 'audit.action.ACCOUNT_CHANGE_REFUSED',
  ACCOUNT_CHANGED: 'audit.action.ACCOUNT_CHANGED',
  SIGNUP_CODE_CHANGED: 'audit.action.SIGNUP_CODE_CHANGED',
  ROLE_IDP_MAPPING_CHANGED: 'audit.action.ROLE_IDP_MAPPING_CHANGED',
  MARKET_CHANGED: 'audit.action.MARKET_CHANGED',
  MARKET_REFUSED: 'audit.action.MARKET_REFUSED',
  SERVER_ACCESS_CHANGED: 'audit.action.SERVER_ACCESS_CHANGED',
  AUDIT_LOG_READ: 'audit.action.AUDIT_LOG_READ',
  AUDIT_LOG_READ_REFUSED: 'audit.action.AUDIT_LOG_READ_REFUSED',
};

export function actionLabel(action: string): string {
  const key = ACTION_LABEL[action];
  return key === undefined ? action : t(key);
}

// 모르는 근거(더 새 서버의 것)는 글자 그대로 보인다.
const BASIS_LABEL: Record<string, StringKey> = {
  person: 'audit.basis.person',
  allowance: 'audit.basis.allowance',
  rule: 'audit.basis.rule',
  limit: 'audit.basis.limit',
  app: 'audit.basis.app',
  product: 'audit.basis.product',
};

function basisLabel(line: AuditLine): string | undefined {
  if (!line.basis) return undefined;
  // 물음의 줄에서 rule 은 도구나 서버가 묻게 했다는 뜻이다 — 돌게 한 줄의 rule 과 반대로 읽힌다.
  if (line.basis === 'rule' && (line.action === 'CONFIRMATION_REQUESTED' || line.reason?.startsWith('asked:'))) return t('audit.basis.ruleAsked');
  const key = BASIS_LABEL[line.basis];
  return key === undefined ? line.basis : t(key);
}

// 서버가 남기는 "<종류>:<이름>" 꼴의 Target — 긴 접두어가 먼저 걸리게 둔다. 이 꼴이 아닌 Target(로그인 수단·tool 이름)은 가공하지 않는다.
const TARGET_KINDS: [string, StringKey][] = [
  ['custom-role:', 'audit.target.customRole'],
  ['signup-code:', 'audit.target.signupCode'],
  ['preset:', 'audit.target.preset'],
  ['app:', 'audit.target.app'],
  ['user:', 'audit.target.user'],
  ['role:', 'audit.target.role'],
];

// 줄마다 같은 접두어가 앞을 차지하면 연달아 선 줄이 같아 보인다 — 종류 칩 + 이름을 앞에, 전문은 칸 title 과 펼친 줄에.
function targetCell(target: string | undefined): ReactNode {
  const text = target ?? '';
  for (const [prefix, key] of TARGET_KINDS) {
    if (text.startsWith(prefix) && text.length > prefix.length) {
      return <><Pill className="audit-log__target-kind" translate="no">{t(key)}</Pill>{text.slice(prefix.length)}</>;
    }
  }
  return text;
}

// 지우기는 갈래가 편집이라 칩이 같다 — 줄 하나로 지운 것인지 고친 것인지 읽히게 칩만 삭제로 세운다. 갈래·세기·거르기는 그대로 편집이다.
function isDeletion(line: AuditLine): boolean {
  return line.kind === 'EDIT' && line.reason === 'delete';
}

function actionChip(line: AuditLine): ReactNode {
  const del = isDeletion(line);
  return (
    <Pill tone={del ? 'red' : (KIND_TONE[line.kind] ?? 'neutral')} title={line.action}>
      {t(del ? 'audit.kind.DELETE' : (KIND_LABEL[line.kind] ?? 'audit.kind.OTHER'))}
    </Pill>
  );
}

// ── 주소 ──

// 주소의 이름은 web_quvi 화면의 것이다 — 걸러 본 화면을 그대로 남에게 보낼 수 있어야 한다.
const FILTER_PARAMS = ['actor', 'actionKind', 'target', 'from', 'to', 'allowed'] as const;

function isoDay(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

function sortOf(value: string | null): AuditSort {
  if (!value) return DEFAULT_SORT;
  const [col, dir] = value.split(',').map((s) => s.trim());
  if (!(SORT_COLUMNS as readonly string[]).includes(col)) return DEFAULT_SORT;
  return { col: col as SortColumn, dir: dir === 'desc' ? 'desc' : 'asc' };
}

/** 주소의 조건 — 조건이 하나도 없으면 시작일이 최근 30일이다(끝은 비운다). 접어 둔 갈래를 실어 온 주소는 전체로 연다. */
export function filtersOf(search: string, today = new Date()): Filters {
  const q = new URLSearchParams(search);
  const any = FILTER_PARAMS.some((k) => q.has(k));
  const kind = q.get('actionKind') ?? '';
  const allowed = q.get('allowed') ?? '';
  const page = Number.parseInt(q.get('page') ?? '0', 10);
  const validKind = (KINDS as readonly string[]).includes(kind) ? (kind as Kind) : '';
  return {
    from: q.get('from') ?? (any ? '' : isoDay(new Date(today.getFullYear(), today.getMonth(), today.getDate() - (RECENT_DAYS - 1)))),
    to: q.get('to') ?? '',
    actor: q.get('actor') ?? '',
    kind: validKind,
    target: q.get('target') ?? '',
    allowed: allowed === 'true' || allowed === 'false' ? allowed : '',
    view: q.get('view') === 'all' || (validKind !== '' && QUIET.includes(validKind)) ? 'all' : 'changes',
    sort: sortOf(q.get('sort')),
    page: Number.isInteger(page) && page > 0 ? page : 0,
  };
}

// 처음 범위·기본 정렬·첫 쪽은 적지 않는다 — 갓 들어온 주소와 아무것도 안 넘긴 주소가 같은 문자열이어야 한다.
export function addressOf(f: Filters): string {
  const q = new URLSearchParams();
  const values: Record<(typeof FILTER_PARAMS)[number], string> = {
    actor: f.actor.trim(), actionKind: f.kind, target: f.target.trim(), from: f.from, to: f.to, allowed: f.allowed,
  };
  for (const k of FILTER_PARAMS) if (values[k]) q.set(k, values[k]);
  if (f.view !== 'changes') q.set('view', f.view);
  if (f.sort.col !== DEFAULT_SORT.col || f.sort.dir !== DEFAULT_SORT.dir) q.set('sort', `${f.sort.col},${f.sort.dir}`);
  if (f.page > 0) q.set('page', String(f.page));
  const qs = q.toString().replace(/%2C/gi, ',');
  return qs ? `${AUDIT_LOG_PATH}?${qs}` : AUDIT_LOG_PATH;
}

// 끝이 시작보다 앞인 기간은 읽지 않는다 — 읽으면 0 건과 '기록이 없습니다' 가 서서 정말 그 기간에 기록이 없는 줄 안다.
// 날짜 칸의 값은 YYYY-MM-DD 라 글자순이 날짜순이다.
function periodInverted(f: Filters): boolean {
  return Boolean(f.from && f.to && f.from > f.to);
}

// ── 시각 ──

function zoneOf(p: TimePrefs): string {
  if (!p.timeZone) return browserZone();
  try {
    new Intl.DateTimeFormat('en', { timeZone: p.timeZone });
    return p.timeZone;
  } catch {
    return browserZone();
  }
}

interface StampParts { date: string; time: string; full: string }

// web_quvi TimeText.parts — 오늘이면 날짜는 빈 글, 올해면 월·일부터, 그 밖에는 연도부터. 한 사건을 다른 화면과 맞대 보는 시각이라 초까지.
export function stampParts(ms: number, p: TimePrefs, now = Date.now()): StampParts {
  const timeZone = zoneOf(p);
  const lang = currentLang();
  const day = (at: number) => new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(at);
  const year = (at: number) => day(at).slice(0, 4);
  const fullDate = new Intl.DateTimeFormat(lang, lang === 'ko'
    ? { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }
    : { timeZone, year: 'numeric', month: 'short', day: 'numeric' }).format(ms);
  const monthDay = new Intl.DateTimeFormat(lang, lang === 'ko'
    ? { timeZone, month: '2-digit', day: '2-digit' }
    : { timeZone, month: 'short', day: 'numeric' }).format(ms);
  const time = new Intl.DateTimeFormat(lang, {
    timeZone, hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: p.clock === '12h' ? 'h12' : 'h23',
  }).format(ms);
  const date = day(ms) === day(now) ? '' : year(ms) === year(now) ? monthDay : fullDate;
  return { date, time, full: `${fullDate} ${time}` };
}

// 날짜와 시각을 두 줄로 쌓아 칸을 좁힌다 — 남는 폭이 사유로 간다. 두 span 사이의 공백이 줄바꿈 자리다.
function timeNodes(at: number, p: TimePrefs): ReactNode {
  const s = stampParts(at, p);
  return <>{s.date && <><span>{s.date}</span>{' '}</>}<span>{s.time}</span></>;
}

// 접은 줄의 시각은 처음 – 끝이다. 같은 날이면 날짜는 한 번만 쓴다.
function rangeNodes(first: number, last: number, p: TimePrefs): ReactNode {
  const from = stampParts(first, p);
  const to = stampParts(last, p);
  if (from.date === to.date) return <>{from.date && <><span>{from.date}</span>{' '}</>}<span>{from.time} – {to.time}</span></>;
  const text = (s: StampParts) => (s.date ? `${s.date} ${s.time}` : s.time);
  return <><span>{text(from)} –</span>{' '}<span>{text(to)}</span></>;
}

// ── 접기 ──

/** 잇단 같은 줄(Actor·Action·Target·Allowed·Reason·Basis)을 한 묶음으로 — 쪽 안에서만 묶는다. Action 으로 접는다(갈래가 아니다). */
export function groupLines(lines: AuditLine[]): AuditLine[][] {
  const same = (a: AuditLine, b: AuditLine) => (a.by ?? '') === (b.by ?? '') && a.action === b.action
    && (a.target ?? '') === (b.target ?? '') && a.allowed === b.allowed && (a.reason ?? '') === (b.reason ?? '')
    && (a.basis ?? '') === (b.basis ?? '');
  const out: AuditLine[][] = [];
  for (const line of lines) {
    const last = out[out.length - 1];
    if (last && same(last[0], line)) last.push(line);
    else out.push([line]);
  }
  return out;
}

const COLUMNS = 7;

type Load<T> = { kind: 'loading' } | { kind: 'done'; value: T } | { kind: 'failed'; error: Error };

function failure(error: Error): string {
  if (error instanceof AuditError && error.status === 403) return t('audit.forbidden');
  return error.message;
}

export function AuditLog() {
  const [filters, setFilters] = useState<Filters>(() => filtersOf(window.location.search));
  // 글자 칸은 칸을 떠나거나 Enter 를 눌러야 걸린다(web_quvi 의 change) — 그 사이의 글은 여기 든다.
  const [draft, setDraft] = useState({ actor: filters.actor, target: filters.target });
  const [lines, setLines] = useState<Load<AuditPage>>({ kind: 'loading' });
  const [counts, setCounts] = useState<Load<AuditCounts>>({ kind: 'loading' });
  // 펼친 줄 — 다시 읽어도 같은 줄이 열려 있게 줄 id 로 든다. 접은 줄은 맨 앞 줄의 id 로 든다.
  const [openRows, setOpenRows] = useState<Set<string>>(new Set());
  const [openGroups, setOpenGroups] = useState<Set<string>>(new Set());
  const latest = useRef(0);
  const prefs = useTimePrefs();
  const inverted = periodInverted(filters);

  // 줄과 건수를 따로 읽고 각자 오는 대로 그린다 — 어느 쪽이 늦을지 모르니 한쪽이 다른 쪽을 기다리지 않는다.
  // 읽는 동안 지난 조건의 줄·건수를 두지 않는다 — 남아 있으면 조건이 걸렸는지, 화면이 멈췄는지 가릴 수 없다.
  useEffect(() => {
    window.history.replaceState(window.history.state, '', addressOf(filters));
    if (inverted) return;
    const token = ++latest.current;
    const current = () => token === latest.current;
    setLines({ kind: 'loading' });
    setCounts({ kind: 'loading' });
    let told = false;
    // 한쪽이 실패해도 다른 쪽은 끝까지 그린다 — 둘 다 실패해도 알림은 하나다.
    const tell = (error: Error) => {
      if (told || !current()) return;
      told = true;
      showAlert(`${t('audit.loadFailed')}: ${failure(error)}`, 'error');
    };
    readLines(filters).then(
      (value) => current() && setLines({ kind: 'done', value }),
      (error: Error) => { if (current()) setLines({ kind: 'failed', error }); tell(error); },
    );
    readCounts(filters).then(
      (value) => {
        if (!current()) return;
        // 손으로 고친 주소나 그사이 줄어든 기록이 끝 쪽 너머를 가리키면 빈 표 대신 마지막 쪽을 다시 읽는다.
        const pages = Math.ceil((filters.view === 'changes' ? value.changes : value.all) / PAGE_SIZE);
        if (pages > 0 && filters.page >= pages) {
          setFilters({ ...filters, page: pages - 1 });
          return;
        }
        setCounts({ kind: 'done', value });
      },
      (error: Error) => { if (current()) setCounts({ kind: 'failed', error }); tell(error); },
    );
  }, [filters, inverted]);

  function apply(next: Partial<Filters>) {
    const merged: Filters = { ...filters, actor: draft.actor, target: draft.target, ...next, page: next.page ?? 0 };
    // 접어 둔 갈래를 고른 사람은 그 갈래의 줄 전부를 보려는 것이다.
    if (next.kind && QUIET.includes(next.kind)) merged.view = 'all';
    setFilters(merged);
  }

  function applyText(name: 'actor' | 'target') {
    if (draft[name] !== filters[name]) apply({});
  }

  const c = counts.kind === 'done' ? counts.value : null;
  const page = lines.kind === 'done' && !inverted ? lines.value : null;
  const pageCount = c === null ? 0 : Math.max(1, Math.ceil((filters.view === 'changes' ? c.changes : c.all) / PAGE_SIZE));
  const groups = useMemo(() => (page === null ? [] : groupLines(page.items)), [page]);
  // 접어 둔 갈래의 건수(막힌 줄 포함)는 범위 옆 i 에 둔다 — 줄을 하나 더 쓰지 않는다.
  const folded = c === null ? '' : QUIET.filter((k) => (c.kinds[k] ?? 0) > 0)
    .map((k) => `${t(KIND_LABEL[k])} ${(c.kinds[k] ?? 0).toLocaleString()}`).join(' · ');
  const chipKinds = c === null ? [] : KINDS.filter((k) => (c.kinds[k] ?? 0) > 0 && !(filters.view === 'changes' && QUIET.includes(k)));
  const zone = zoneOf(prefs);

  function toggle(set: Set<string>, update: (s: Set<string>) => void, id: string) {
    const next = new Set(set);
    if (next.has(id)) next.delete(id);
    else next.add(id);
    update(next);
  }

  async function copy(line: AuditLine) {
    const text = [[t('audit.col.reason'), line.reason] as const, ...detailFields(line)]
      .filter(([, v]) => v !== undefined && v !== '').map(([k, v]) => `${k}: ${v}`).join('\n');
    try {
      await navigator.clipboard.writeText(text);
      showAlert(t('audit.copied'), 'success');
    } catch {
      showAlert(t('part.copyFailed'), 'error');
    }
  }

  useTopLoading(lines.kind === 'loading', lines.kind === 'failed');
  let empty: ReactNode;
  if (inverted) empty = <AdminTableEmpty>{t('audit.filter.periodInverted')}</AdminTableEmpty>;
  else if (lines.kind === 'loading') empty = <AdminTableEmpty><Loading /></AdminTableEmpty>;
  else if (lines.kind === 'failed') empty = <AdminTableEmpty><LoadFailed detail={failure(lines.error)} /></AdminTableEmpty>;
  else if (page !== null && page.items.length === 0) empty = <AdminTableEmpty>{t('audit.empty')}</AdminTableEmpty>;

  const sort: Sort = filters.sort;
  const onSort = (next: Sort) => apply({ sort: next as AuditSort });
  const rowProps = { prefs, onCopy: copy };

  return (
    <AdminList className="audit-log" role="region" aria-label={t('audit.title')}>
      {/* 조건 줄과 범위·갈래 줄, 두 줄이다 — 표가 한 행이라도 더 보이게 칸 폭을 좁게 잡는다(audit.css). */}
      <AdminFilters>
        <AdminFilterGroup label={t('audit.filter.period')} htmlFor="alFrom">
          <AdminFilterInput id="alFrom" type="date" className="audit-log__date" placeholder="YYYY-MM-DD"
            aria-label={t('audit.filter.from')} value={filters.from} onChange={(e) => apply({ from: e.target.value })} />
          <span className="admin-filter-label" aria-hidden="true">–</span>
          <AdminFilterInput type="date" className="audit-log__date" placeholder="YYYY-MM-DD" aria-label={t('audit.filter.to')}
            value={filters.to} onChange={(e) => apply({ to: e.target.value })} />
        </AdminFilterGroup>
        <AdminFilterInput type="text" className="audit-log__text" translate="no" placeholder={t('audit.filter.actor')}
          aria-label={t('audit.filter.actorHint')} data-tooltip={t('audit.filter.actorHint')} value={draft.actor}
          onChange={(e) => setDraft({ ...draft, actor: e.target.value })} onBlur={() => applyText('actor')}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) applyText('actor'); }} />
        <AdminFilterSelect className="audit-log__select" aria-label={t('audit.col.action')} value={filters.kind}
          onChange={(e) => apply({ kind: e.target.value as Kind | '' })}>
          <option value="" translate="no">{t('audit.filter.allActions')}</option>
          {KINDS.map((k) => <option key={k} value={k}>{t(KIND_LABEL[k])}</option>)}
        </AdminFilterSelect>
        <AdminFilterInput type="text" className="audit-log__text" translate="no" placeholder={t('audit.filter.target')}
          aria-label={t('audit.filter.targetHint')} data-tooltip={t('audit.filter.targetHint')} value={draft.target}
          onChange={(e) => setDraft({ ...draft, target: e.target.value })} onBlur={() => applyText('target')}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) applyText('target'); }} />
        <AdminFilterSelect className="audit-log__select" aria-label={t('audit.col.allowed')} value={filters.allowed}
          onChange={(e) => apply({ allowed: e.target.value as Filters['allowed'] })}>
          <option value="" translate="no">{t('audit.filter.allAllowed')}</option>
          <option value="true">{t('audit.allowed')}</option>
          <option value="false">{t('audit.blocked')}</option>
        </AdminFilterSelect>
        <Pill translate="no" title={t('audit.zone.title', { zone })}>{t('audit.zone', { zone })}</Pill>
        <AdminFilterActions>
          <Button variant="dark" size="sm" square aria-label={t('audit.refresh')} data-tooltip={t('audit.refresh')}
            data-tooltip-pos="bottom" onClick={() => apply({})}>
            <Icon name="refresh" />
          </Button>
        </AdminFilterActions>
      </AdminFilters>

      {/* 범위 — 처음 여는 것은 바뀐 것·막힌 것이다. 건수는 범위 선택지의 수 한 곳에서만 보인다. 범위 선택지는 지금 조건을 실은 주소다.
          갈래 칩은 Action 조건과 범위를 뺀 나머지 조건으로 센다. 막힌 줄 칩이 맨 앞 — 칩이 넘치면 오른쪽 끝이 밀려나는데, 막힌 것은
          감사가 먼저 찾는 것이다. */}
      <AdminFilters>
        <Segmented aria-label={t('audit.view.label')} value={filters.view}
          options={(['changes', 'all'] as const).map((v) => ({
            value: v,
            label: t(v === 'changes' ? 'audit.view.changes' : 'audit.view.all'),
            href: addressOf({ ...filters, view: v, page: 0 }),
            count: c === null ? null : (v === 'changes' ? c.changes : c.all),
          }))}
          onChange={(v) => apply({ view: v })} />
        {filters.view === 'changes' && folded !== '' && (
          <InfoTip text={t('audit.view.folded', { counts: folded, all: t('audit.view.all') })} />
        )}
        <div className="audit-log__chips" role="group" aria-label={t('audit.counts.label')}>
          {counts.kind === 'loading' && !inverted && <Loading inline />}
          {c !== null && c.blocked > 0 && (
            <>
              <ChipButton pressed={filters.allowed === 'false'} onClick={() => apply({ allowed: 'false' })}>
                <StatusBadge tone="error">{t('audit.blocked')} {c.blocked.toLocaleString()}</StatusBadge>
              </ChipButton>
              {chipKinds.length > 0 && <span className="audit-log__chips-sep" aria-hidden="true" />}
            </>
          )}
          {c !== null && chipKinds.map((k) => (
            <ChipButton key={k} pressed={filters.kind === k} onClick={() => apply({ kind: k })}>
              <Pill tone={KIND_TONE[k]} rounded>{t(KIND_LABEL[k])} {(c.kinds[k] ?? 0).toLocaleString()}</Pill>
            </ChipButton>
          ))}
        </div>
      </AdminFilters>

      <AdminTable edges stickyHead empty={empty}>
        <thead>
          <tr>
            <th className="audit-log__expand-col" aria-label={t('audit.detail.toggle')} />
            <SortHeader column="time" firstDir="desc" sort={sort} onSort={onSort}>{t('audit.col.time')}</SortHeader>
            <SortHeader column="actor" translate="no" sort={sort} onSort={onSort}>{t('audit.col.actor')}</SortHeader>
            <SortHeader column="action" translate="no" className="audit-log__col-wide" sort={sort} onSort={onSort}>{t('audit.col.action')}</SortHeader>
            <SortHeader column="target" translate="no" className="audit-log__col-wide" sort={sort} onSort={onSort}>{t('audit.col.target')}</SortHeader>
            <SortHeader column="allowed" translate="no" className="audit-log__col-wide" sort={sort} onSort={onSort}>{t('audit.col.allowed')}</SortHeader>
            <th className="audit-log__col-wide" translate="no">{t('audit.col.reason')}</th>
          </tr>
        </thead>
        <tbody>
          {groups.map((g) => {
            const head = g[0];
            if (g.length === 1) {
              return (
                <Line key={head.id} line={head} open={openRows.has(head.id)} {...rowProps}
                  onToggle={() => toggle(openRows, setOpenRows, head.id)} />
              );
            }
            const expanded = openGroups.has(head.id);
            return (
              <Fragment key={`g:${head.id}`}>
                <Row line={head} members={g} open={expanded} prefs={prefs} onToggle={() => toggle(openGroups, setOpenGroups, head.id)} />
                {expanded && g.map((l) => (
                  <Line key={l.id} line={l} member open={openRows.has(l.id)} {...rowProps}
                    onToggle={() => toggle(openRows, setOpenRows, l.id)} />
                ))}
              </Fragment>
            );
          })}
        </tbody>
      </AdminTable>

      {!inverted && page !== null && (
        <AdminPagination steps page={filters.page + 1} pageCount={pageCount} onPage={(n) => apply({ page: n - 1 })} />
      )}
    </AdminList>
  );
}

// 줄 안의 다른 단추·링크와 글을 고르는 중의 누름은 줄을 펼치지 않는다.
function rowClick(e: MouseEvent<HTMLTableRowElement>, onToggle: () => void) {
  const target = e.target as Element;
  if (target.closest('a')) return;
  if (target.closest('button') && !target.closest('.audit-log__expand')) return;
  if (window.getSelection()?.toString()) return;
  onToggle();
}

interface RowProps {
  line: AuditLine;
  open: boolean;
  onToggle: () => void;
  prefs: TimePrefs;
  /** A folded row: `line` is its first and the five compared cells are the same in all of them. */
  members?: AuditLine[];
  /** A line under an expanded folded row. */
  member?: boolean;
}

function Row({ line, open, onToggle, prefs, members, member }: RowProps) {
  const timeId = useId();
  const times = members?.map((m) => m.at).sort((a, b) => a - b);
  const repeat = members && (
    <span className="audit-log__repeat" title={t('audit.repeat', { n: members.length.toLocaleString() })}>
      ×{members.length.toLocaleString()}
    </span>
  );
  const reason = repeat
    ? <div className="audit-log__reason-line"><Clip text={line.reason} />{repeat}</div>
    : <Clip text={line.reason} />;
  const chip = actionChip(line);
  const action = <>{chip} <span title={line.action}>{actionLabel(line.action)}</span></>;
  const allowed = (
    <StatusBadge tone={line.allowed ? 'success' : 'error'}>{t(line.allowed ? 'audit.allowed' : 'audit.blocked')}</StatusBadge>
  );
  // 폰 폭에서는 Action·Target·Allowed·Reason 칸을 접고 시각 아래 줄로 올린다 — Target 은 펼침에 있다.
  const meta = <div className="audit-log__row-meta"><div>{chip} {allowed}</div>{reason}</div>;
  const title = times
    ? `${stampParts(times[0], prefs).full} – ${stampParts(times[times.length - 1], prefs).full}`
    : stampParts(line.at, prefs).full;
  const toggleLabel = t(open ? 'audit.detail.collapse' : 'audit.detail.expand');
  return (
    <tr className={['audit-log__row', open && (members ? 'audit-log__row--group' : 'audit-log__row--open'), member && 'audit-log__row--member'].filter(Boolean).join(' ')}
      data-member={member || undefined} onClick={(e) => rowClick(e, onToggle)}>
      <td className="audit-log__expand-cell">
        <Button variant="ghost" size="xs" data-looks="keeps" aria-describedby={timeId} className="audit-log__expand" aria-expanded={open} aria-label={toggleLabel}>›</Button>
      </td>
      <td className="cell-wrap audit-log__time" title={title}>
        <span id={timeId}>{times ? rangeNodes(times[0], times[times.length - 1], prefs) : timeNodes(line.at, prefs)}</span>
        {meta}
      </td>
      <td>{line.by ?? ''}</td>
      <td className="audit-log__col-wide">{action}</td>
      <td className="cell-clip audit-log__target audit-log__col-wide" title={line.target ?? ''}>{targetCell(line.target)}</td>
      <td className="audit-log__col-wide">{allowed}</td>
      <td className="cell-wrap audit-log__reason audit-log__col-wide">{reason}</td>
    </tr>
  );
}

// web_quvi 가 출처(접속 IP·채널·요청 ID·단말)를 두는 자리에 quring 줄이 가진 것을 둔다. 값이 없는 것은 줄이지 않고 뺀다.
// 셋째 값은 번역기가 바꾸면 안 되는 제품 어휘가 선 자리다 — 이름만, 또는 값까지.
function detailFields(line: AuditLine): (readonly [string, string | number | undefined, ('label' | 'both')?])[] {
  return ([
    [t('audit.col.action'), `${actionLabel(line.action)} (${line.action})`, 'label'],
    [t('audit.col.target'), line.target || '—', 'label'],
    [t('audit.detail.basis'), basisLabel(line), line.basis === 'limit' || line.basis === 'allowance' ? 'both' : 'label'],
    [t('audit.detail.limitVersion'), line.limitVersion || undefined, 'label'],
    [t('audit.detail.session'), line.sessionId, 'label'],
    [t('audit.detail.workflow'), line.workflowId, 'label'],
    [t('audit.detail.confirmation'), line.confirmationId],
    [t('audit.detail.argBytes'), line.argBytes?.toLocaleString()],
    [t('audit.detail.resultBytes'), line.resultBytes?.toLocaleString()],
    [t('audit.detail.tokenId'), line.tokenId],
    [t('audit.detail.callId'), line.callId],
    [t('audit.detail.id'), line.id],
  ] as const).filter(([, v]) => v !== undefined && v !== '');
}

function Line({ line, open, onToggle, prefs, member, onCopy }: Omit<RowProps, 'members'> & { onCopy: (line: AuditLine) => void }) {
  return (
    <>
      <Row line={line} open={open} onToggle={onToggle} prefs={prefs} member={member} />
      {open && (
        <tr className="audit-log__detail" data-member={member || undefined}>
          <td />
          <td colSpan={COLUMNS - 1}>
            <div className="audit-log__detail-body">
              <div>
                <span className="audit-log__detail-label" translate="no">{t('audit.col.reason')}</span>
                <p className="audit-log__detail-text">{line.reason || '—'}</p>
              </div>
              <div>
                <span className="audit-log__detail-label">{t('audit.col.request')}</span>
                <p className="audit-log__detail-text">{t('audit.detail.noText')}</p>
              </div>
              <div className="audit-log__detail-meta">
                {detailFields(line).map(([label, value, terms]) => (
                  <span key={label} translate={terms === 'both' ? 'no' : undefined}><span className="audit-log__detail-label" translate={terms && 'no'}>{label}</span>{value}</span>
                ))}
                <Button variant="dark" size="sm" onClick={() => onCopy(line)}>{t('part.copy')}</Button>
              </div>
            </div>
          </td>
        </tr>
      )}
    </>
  );
}
