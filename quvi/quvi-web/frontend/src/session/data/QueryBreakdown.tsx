// web_quvi chat-js/chat/db-query-breakdown.js 를 옮긴 것 — 조회 기준 표. 답이 실행한 SQL 을 지표·조건·분류 기준·정렬 기준·개수
// 제한으로 풀어, SQL 을 못 읽는 사람도 무엇을 조회했는지 확인하게 한다. 라벨·상수식 값·코드 명칭은 서버가 채워 보낸 것을 그대로 쓴다
// (지표 칸은 결과표 헤더와 같은 글자여야 해서 집계 함수 이름 같은 접미어를 붙이지 않는다).
import { Fragment, type ReactNode } from 'react';
import { Alert } from '../../components/Alert';
import { currentLang, t, type StringKey } from '../../i18n';
import {
  OP_PHRASE, SET_OPERATION_TEXT, hasContent, listOf, tn, type Breakdown, type BreakdownBranch, type BreakdownEntry,
  type BreakdownMetric, type SetJoin, type SetOperation,
} from './breakdown';
import { Pane, phrase } from './InfoPane';

const CLAUSE_TAG: Record<string, { text: StringKey; title: StringKey }> = {
  having: { text: 'chat_db.qb.clause.having', title: 'chat_db.qb.clause.having.title' },
  qualify: { text: 'chat_db.qb.clause.qualify', title: 'chat_db.qb.clause.qualify.title' },
};

// 부분 조건은 결과 전체를 거르지 않는다 — 어디에 걸렸는지를 말하지 않으면 조건 목록과 같게 읽힌다.
const SCOPE_TAG: Record<string, { text: StringKey; title: StringKey }> = {
  nullable: { text: 'chat_db.qb.scope.nullable', title: 'chat_db.qb.scope.nullable.title' },
  sampled: { text: 'chat_db.qb.scope.sampled', title: 'chat_db.qb.scope.sampled.title' },
  set_branch: { text: 'chat_db.qb.scope.setBranch', title: 'chat_db.qb.scope.setBranch.title' },
  inner: { text: 'chat_db.qb.scope.inner', title: 'chat_db.qb.scope.inner.title' },
};

interface Props {
  breakdown: Breakdown;
  /** 이 표 곁에 SQL 원문이 서는가 — 없는 자리를 보라고 하면 안내가 아니라 막다른 길이다. */
  sqlShown: boolean;
  off?: boolean;
}

/** 칸이 설 것이 없으면 null. */
export function QueryBreakdownPane({ breakdown, sqlShown, off }: Props) {
  if (!hasContent(breakdown)) return null;
  return (
    <Pane label={t('chat_page.data.breakdown')} title={t('chat_db.qb.title')} summaryParts={summaryOf(breakdown)} off={off}>
      {bodyOf(breakdown, sqlShown)}
    </Pane>
  );
}

// ===== 요약 줄 =====

function summaryOf(bd: Breakdown): ReactNode[] {
  const parts: ReactNode[] = [];
  const digest = digestOf(bd);
  if (digest) parts.push(<span className="qb-digest">{digest}</span>);
  if (bd.partial) parts.push(<PartialBadge />);
  return parts;
}

export function PartialBadge() {
  return <span className="qb-partial-badge" title={t('chat_db.qb.partial.title')}>{t('chat_db.qb.partial')}</span>;
}

function digestOf(bd: Breakdown): string {
  const parts: string[] = [];
  const count = (name: string, list: unknown[]) => { if (list.length) parts.push(`${name} ${list.length}`); };
  count(t('chat_db.qb.metrics'), listOf(bd.metrics));
  count(t('chat_db.qb.filters'), listOf(bd.filters));
  count(t('chat_db.qb.scoped'), listOf(bd.scoped_filters));
  count(t('chat_db.qb.groupBy'), listOf(bd.group_by));
  count(t('chat_db.qb.orderBy'), listOf(bd.order_by));
  if (bd.limit != null) parts.push(limitText(bd));
  return parts.join(' · ');
}

// ===== 본문 =====

function bodyOf(bd: Breakdown, sqlShown: boolean): ReactNode {
  const head = bd.partial ? partialNote(bd, sqlShown) : null;
  const setOp = bd.set_operation;
  const branches = listOf(setOp?.branches);
  if (!setOp || branches.length < 2) {
    return <div className="qb-body">{head}{gridOf(bd, true, !!bd.partial)}</div>;
  }
  // 합친 결과의 정렬·개수 제한을 따로 싣지 않던 옛 payload — 평평한 버킷이 첫 갈래이고 정렬·제한만 합친 결과의 것이다.
  if (!('order_by' in setOp)) {
    return (
      <div className="qb-body">
        {head}
        <div className="qb-branch-title">{t('chat_db.qb.firstBranch')}</div>
        {gridOf(bd, true, true)}
        {setOperationOf(setOp, branches.slice(1), false)}
      </div>
    );
  }
  // 갈래마다 자기 정렬·개수 제한을 그린다 — 평평한 버킷은 합친 결과의 정렬·제한으로 덮여 있어, 그것으로 첫 갈래를 그리면 첫 갈래
  // 자기 LIMIT 이 사라진다.
  return (
    <div className="qb-body">
      {head}
      <div className="qb-branch-title">{tn('chat_db.qb.branch', 1)}</div>
      {hasContent(branches[0]) ? gridOf(branches[0], true, true) : muted(t('chat_db.qb.branchEmpty'))}
      {setOperationOf(setOp, branches.slice(1), true)}
      {(listOf(setOp.order_by).length > 0 || setOp.limit != null) && (
        <div className="qb-branch">
          <div className="qb-branch-title">{t('chat_db.qb.combined')}</div>
          {rowWindowOf(setOp)}
        </div>
      )}
    </div>
  );
}

function partialNote(bd: Breakdown, sqlShown: boolean): ReactNode {
  let text = t('chat_db.qb.partialNote');
  if (listOf(bd.scoped_filters).length) text += ' ' + t('chat_db.qb.partialNote.scoped');
  return (
    <Alert tone="warning" compact className="qb-partial-note" role="note">
      {text}
      {sqlShown && <span className="qb-partial-note-sql">{' ' + t('chat_db.qb.partialNote.sql')}</span>}
    </Alert>
  );
}

type Row = { name: string; content: ReactNode; title?: string };

function grid(rows: Row[]): ReactNode {
  return (
    <dl className="qb-grid">
      {rows.map((r, i) => (
        <Fragment key={i}>
          <dt className="qb-key" title={r.title || undefined}>{r.name}</dt>
          <dd className="qb-value">{r.content}</dd>
        </Fragment>
      ))}
    </dl>
  );
}

/**
 * @param withOrder 정렬·개수 제한을 그릴지. 옛 payload 의 갈래는 그 둘을 합친 결과 것과 가르지 못한다.
 * @param partial 이 표가 쿼리의 일부만 보이는가. 갈래에는 `partial` 이 따로 오지 않으니 갈래를 그릴 때는 늘 true 다.
 */
function gridOf(bd: Breakdown, withOrder: boolean, partial: boolean): ReactNode {
  const rows: Row[] = [];
  const metrics = listOf(bd.metrics);
  if (metrics.length || bd.distinct) rows.push({ name: t('chat_db.qb.metrics'), content: metricsOf(metrics, !!bd.distinct) });

  // 조건 칸은 비어도 선다 — "조건 없음" 도 확인할 사실이다.
  const filters = listOf(bd.filters);
  const scoped = listOf(bd.scoped_filters);
  rows.push({ name: t('chat_db.qb.filters'), content: filters.length ? conditionsOf(filters) : muted(t(noFiltersText(scoped.length > 0, partial))) });

  if (scoped.length) rows.push({ name: t('chat_db.qb.scoped'), content: conditionsOf(scoped), title: t('chat_db.qb.scoped.title') });

  const groupBy = listOf(bd.group_by);
  if (groupBy.length) rows.push({ name: t('chat_db.qb.groupBy'), content: chipsOf(groupBy.map(keyChip)) });

  if (withOrder) rows.push(...rowWindowRows(bd));
  return grid(rows);
}

// "전체 행" 은 쿼리를 다 보인 표만 말할 수 있다 — 부분 조건이나 표본 추출(TABLESAMPLE)은 조건 칸이 비어도 읽는 행을 줄인다.
function noFiltersText(hasScoped: boolean, partial: boolean): StringKey {
  if (hasScoped) return 'chat_db.qb.noFilters.scoped';
  return partial ? 'chat_db.qb.noFilters.partial' : 'chat_db.qb.noFilters';
}

/** 합친 결과 전체의 정렬·개수 제한만 — 조건 칸을 세우면 "조건 없음" 이 합친 결과의 사실처럼 읽힌다. */
function rowWindowOf(bd: SetJoin): ReactNode {
  return grid(rowWindowRows(bd));
}

function rowWindowRows(bd: SetJoin): Row[] {
  const rows: Row[] = [];
  const orderBy = listOf(bd.order_by);
  if (orderBy.length) rows.push({ name: t('chat_db.qb.orderBy'), content: chipsOf(orderBy.map(orderChip)) });
  if (bd.limit != null) rows.push({ name: t('chat_db.qb.limit'), content: <span className="qb-plain">{limitText(bd)}</span> });
  return rows;
}

/**
 * @param branches 둘째 갈래부터. 갈래마다 그때까지 합친 결과에 잇는 연산(`combinations`)이 있다 — 사슬 전체를 연산 하나로 그리면
 *        `A UNION ALL B EXCEPT C` 의 B 가 빼는 쪽으로 읽힌다. 없는 옛 payload 는 연산 하나다.
 */
function setOperationOf(setOp: SetOperation, branches: BreakdownBranch[], withOrder: boolean): ReactNode {
  const out: ReactNode[] = [];
  const joins = listOf(setOp.combinations);
  let shown: string | null = null;
  branches.forEach((branch, i) => {
    const before = joins[i - 1];
    if (before && hasRowWindow(before)) {
      // 안쪽 집합 연산의 정렬·개수 제한 — 그때까지 합친 결과에 걸린다.
      out.push(
        <div key={`c${i}`} className="qb-branch">
          <div className="qb-branch-title">{tn('chat_db.qb.combinedSoFar', i + 1)}</div>
          {rowWindowOf(before)}
        </div>,
      );
      shown = null;
    }
    const join = joins[i] || setOp;
    const key = String(join.op || '').toUpperCase() + (join.all ? ' ALL' : '');
    if (key !== shown) {
      out.push(<SetOperationHead key={`h${i}`} join={join} />);
      shown = key;
    }
    out.push(
      <div key={`b${i}`} className="qb-branch">
        <div className="qb-branch-title">{tn('chat_db.qb.branch', i + 2)}</div>
        {branchBodyOf(branch, withOrder)}
      </div>,
    );
  });
  return <div className="qb-setop">{out}</div>;
}

function SetOperationHead({ join }: { join: SetJoin }) {
  const op = String(join.op || '').toUpperCase();
  const describe = SET_OPERATION_TEXT[op];
  return (
    <div className="qb-setop-head">
      <span className="qb-tag qb-tag--mono">{op + (join.all ? ' ALL' : '')}</span>
      <span className="qb-setop-desc">{t(describe ? describe(!!join.all) : 'chat_db.qb.setop.other')}</span>
    </div>
  );
}

function branchBodyOf(branch: BreakdownBranch, withOrder: boolean): ReactNode {
  // 차례로 풀 수 없는 안쪽 합친 쿼리 — 원문 그대로 보인다. "풀어 보일 항목 없음" 으로 그리면 갈래가 사라진다.
  if (branch?.raw_sql != null) {
    return <code className="qb-raw" title={t('chat_db.qb.rawBranch.title')}>{branch.raw_sql}</code>;
  }
  return hasContent(branch) ? gridOf(branch, withOrder, true) : muted(t('chat_db.qb.branchEmpty'));
}

function hasRowWindow(bd: SetJoin): boolean {
  return listOf(bd.order_by).length > 0 || bd.limit != null;
}

// ===== 항목 =====

function metricsOf(metrics: BreakdownMetric[], distinctRows: boolean): ReactNode {
  const items = metrics.map((m) => {
    const chip = labeledChip(m.name === '*' ? t('chat_db.qb.allColumns') : (m.label || m.name), m.name);
    const tags: ReactNode[] = [];
    if (m.distinct) tags.push(tag(t('chat_db.qb.distinct'), t('chat_db.qb.distinct.title')));
    if (m.window) {
      // 프레임은 툴팁으로 숨기지 않는다 — 이동합계와 단순합계가 같은 칩으로 읽힌다.
      const text = [t('chat_db.qb.window'), m.window.func, m.window.frame].filter(Boolean).join(' · ');
      tags.push(tag(text, text, true, 'qb-tag--clip'));
    }
    if (m.raw_sql != null) {
      const raw = <code className="qb-raw" title={t('chat_db.qb.rawMetric.title')}>{m.raw_sql}</code>;
      return <span className="qb-group qb-group--raw">{keyed([chip, ...tags, raw])}</span>;
    }
    return tags.length ? group(chip, ...tags) : chip;
  });
  if (distinctRows) items.push(tag(t('chat_db.qb.distinctRows'), t('chat_db.qb.distinctRows.title')));
  return chipsOf(items);
}

function conditionsOf(entries: BreakdownEntry[]): ReactNode {
  return <ul className="qb-conds">{entries.map((entry, i) => <Fragment key={i}>{conditionOf(entry)}</Fragment>)}</ul>;
}

function conditionOf(entry: BreakdownEntry): ReactNode {
  const parts: ReactNode[] = [];
  let raw = false;
  if (entry.raw_sql != null) {
    raw = true;
    parts.push(<code className="qb-raw" title={t('chat_db.qb.raw.title')}>{entry.raw_sql}</code>);
    const refs = listOf(entry.columns).filter((c) => c.label);
    if (refs.length) {
      parts.push(
        <span className="qb-refs" data-label={t('chat_db.qb.refs.label')}>{refs.map((c) => `${c.label}(${c.column})`).join(', ')}</span>,
      );
    }
  } else {
    parts.push(labeledChip(entry.label || entry.column, qualified(entry), 'qb-chip--column'), predicateOf(entry));
  }

  const clause = entry.clause ? CLAUSE_TAG[entry.clause] : undefined;
  if (clause) parts.push(tag(t(clause.text), t(clause.title)));
  const scope = (entry.scope ? SCOPE_TAG[entry.scope] : undefined) || (entry.scope ? SCOPE_TAG.inner : undefined);
  if (scope) parts.push(tag(t(scope.text), t(scope.title), false, 'qb-tag--scope'));
  return <li className={raw ? 'qb-cond qb-cond--raw' : 'qb-cond'}>{keyed(parts)}</li>;
}

/** 연산자 코드값 → 사람이 읽는 문구. 값은 칩, 연산 문구는 옅은 글자다. */
function predicateOf(entry: BreakdownEntry): ReactNode {
  const literals = listOf(entry.literals);
  const exprIdx = new Set(listOf(entry.expr_literals));
  const val = (i: number) => valueChip(literals[i], exprIdx.has(i));
  const word = (text: string) => <span className="qb-op">{text}</span>;
  const op = String(entry.op || '').toUpperCase();
  const parts: ReactNode[] = [];
  let title: string | undefined;

  switch (op) {
    case 'EQ':
      parts.push(val(0));
      break;
    case 'IN': {
      const values = literals.flatMap((_, i) => i > 0 ? [<span key={`s${i}`} className="qb-sep">,</span>, <Fragment key={i}>{val(i)}</Fragment>]
        : [<Fragment key={i}>{val(i)}</Fragment>]);
      if (literals.length > 1) parts.push(...opPhrase('chat_db.qb.op.in', <>{values}</>));
      else parts.push(...values);
      break;
    }
    case 'BETWEEN':
      parts.push(val(0), <span className="qb-sep">~</span>, val(1));
      title = t('chat_db.qb.between.title');
      break;
    case 'IS_NULL':
      parts.push(word(t('chat_db.qb.op.isNull')));
      break;
    case 'LIKE':
    case 'ILIKE':
      parts.push(...likeOf(literals[0], exprIdx.has(0)));
      if (op === 'ILIKE') parts.push(tag(t('chat_db.qb.ilike')));
      break;
    default:
      if (OP_PHRASE[op]) {
        parts.push(...opPhrase(OP_PHRASE[op], val(0)));
      } else {
        // 모르는 연산자 — 지어내지 않고 코드값째 보인다.
        parts.push(word(op));
        literals.forEach((_, i) => parts.push(val(i)));
      }
  }
  return <span className="qb-pred" title={title}>{keyed(parts)}</span>;
}

/**
 * `%x%` 는 포함, `x%` 는 시작, `%x` 는 끝. 와일드카드가 가운데 섞이면 패턴 원문을 그대로 보인다.
 * 역슬래시가 있어도 원문이다 — PostgreSQL·MySQL 은 ESCAPE 없이도 역슬래시가 이스케이프라 `%10\%` 는 "10% 로 끝남"이다.
 * `[` 도 그렇다 — SQL Server 에서 `[A-C]%` 는 "A·B·C 중 하나로 시작"이다.
 */
function likeOf(pattern: unknown, isExpr: boolean): ReactNode[] {
  const text = pattern == null ? '' : String(pattern);
  if (!isExpr) {
    const lead = text.startsWith('%');
    const trail = text.endsWith('%') && text.length > 1;
    const core = text.slice(lead ? 1 : 0, trail ? -1 : undefined);
    if ((lead || trail) && core && !/[%_\\[]/.test(core)) {
      if (lead && trail) return opPhrase('chat_db.qb.like.contains', valueChip(core));
      if (trail) return opPhrase('chat_db.qb.like.startsWith', valueChip(core));
      return opPhrase('chat_db.qb.like.endsWith', valueChip(core));
    }
  }
  return opPhrase('chat_db.qb.like.pattern', valueChip(text, isExpr, true));
}

function keyChip(entry: BreakdownEntry): ReactNode {
  if (entry.raw_sql != null) {
    const refs = listOf(entry.columns).filter((c) => c.label);
    return (
      <code className="qb-chip qb-chip--raw" title={refs.length ? refs.map((c) => `${c.label}(${c.column})`).join(', ') : undefined}>
        {entry.raw_sql}
      </code>
    );
  }
  return labeledChip(entry.label || entry.column, qualified(entry));
}

function orderChip(entry: BreakdownEntry): ReactNode {
  const desc = String(entry.direction || '').toUpperCase() === 'DESC';
  return group(keyChip(entry), <span className="qb-dir">{desc ? t('chat_db.qb.desc') : t('chat_db.qb.asc')}</span>);
}

function limitText(bd: SetJoin): string {
  const n = Number(bd.limit).toLocaleString(currentLang());
  return listOf(bd.order_by).length ? tn('chat_db.qb.limit.top', n) : tn('chat_db.qb.limit.max', n);
}

// ===== 조각 =====

/** @param rawName 라벨 뒤의 원래 이름. 보이는 글자와 같으면 툴팁을 달지 않는다. */
function labeledChip(text: string | undefined, rawName: string | undefined, extra?: string): ReactNode {
  const shown = text == null || text === '' ? '—' : String(text);
  return <span className={extra ? `qb-chip ${extra}` : 'qb-chip'} title={rawName && rawName !== shown ? rawName : undefined}>{shown}</span>;
}

/** @param isExpr 평가하지 못한 상수식이라 값이 아니라 SQL 조각이다 — 글꼴로 구분해 값처럼 읽히지 않게. */
function valueChip(value: unknown, isExpr = false, isPattern = false): ReactNode {
  if (value == null) return <span className="qb-val qb-val--empty">—</span>;
  const text = String(value);
  if (text === '') return <span className="qb-val qb-val--empty">{t('chat_db.qb.emptyValue')}</span>;
  const className = 'qb-val' + (isExpr ? ' qb-val--expr' : '') + (isPattern ? ' qb-val--pattern' : '');
  const title = isExpr ? t('chat_db.qb.expr.title') : undefined;
  return isExpr || isPattern
    ? <code className={className} title={title}>{text}</code>
    : <span className={className}>{text}</span>;
}

function tag(text: string, title = '', mono = false, extra = ''): ReactNode {
  return <span className={['qb-tag', mono ? 'qb-tag--mono' : '', extra].filter(Boolean).join(' ')} title={title || undefined}>{text}</span>;
}

function group(...children: ReactNode[]): ReactNode {
  return <span className="qb-group">{keyed(children)}</span>;
}

function chipsOf(items: ReactNode[]): ReactNode {
  return <div className="qb-chips">{keyed(items)}</div>;
}

function muted(text: string): ReactNode {
  return <span className="qb-muted">{text}</span>;
}

function qualified(entry: BreakdownEntry): string {
  return entry.table ? `${entry.table}.${entry.column}` : (entry.column || '');
}

/** 연산 문구를 옅은 글자와 값 칩으로 편다 — 문구 속 `{0}` 자리에 칩이 선다. */
function opPhrase(key: StringKey, node: ReactNode): ReactNode[] {
  return phrase(key, node, (part) => part.trim() ? <span className="qb-op">{part.trim()}</span> : null);
}

function keyed(nodes: ReactNode[]): ReactNode[] {
  return nodes.map((node, i) => <Fragment key={i}>{node}</Fragment>);
}
