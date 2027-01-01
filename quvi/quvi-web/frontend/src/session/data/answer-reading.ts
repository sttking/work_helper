// web_quvi chat-js/chat/answer-reading.js 의 읽기 부분 — 조회 기준(queryBreakdown) → 「이렇게 이해했어요」 칩. 새로 만드는 값이
// 없다: 칩의 글자는 조회 기준 표와 같은 라벨·값·연산 문구이고, 서버가 보내지 않는 것(기간인지 여부, Expression 의 이름)은 짐작해
// 세우지 않는다. 정렬·개수 제한·부분 조건은 칩에 없다.
import type { StringKey } from '../../i18n';
import { OP_PHRASE, SET_OPERATION_TEXT, listOf, tn, type Breakdown, type BreakdownEntry, type BreakdownMetric } from './breakdown';

export interface ReadingChip {
  kind: 'setOp' | 'metric' | 'filter' | 'groupBy';
  key: string;
  text: string;
  title?: string;
}

export interface Reading {
  chips: ReadingChip[];
  partial: boolean;
  distinctRows: boolean;
  used: string[];
  options: string[];
}

/** 분석 근거 — quring은 보내지 않는다. 오면 조회 항목 칩의 다른 계산 후보에만 쓴다. */
export interface Evidence {
  fragments_matched?: boolean;
  expressions?: { expr?: string; description?: string; used?: boolean }[];
}

/** 다른 계산 후보는 분석 근거의 미리보기와 같은 수만 보인다. */
const MAX_OPTIONS = 3;

// 집계·분석 함수 뒤에 걸린 조건은 행을 거르는 조건과 다르게 읽혀야 한다 — 조회 기준 표의 딱지와 같은 말이다.
const CLAUSE_MARK: Record<string, { text: StringKey; title: StringKey }> = {
  having: { text: 'chat_db.qb.clause.having', title: 'chat_db.qb.clause.having.title' },
  qualify: { text: 'chat_db.qb.clause.qualify', title: 'chat_db.qb.clause.qualify.title' },
};

// 왼쪽부터 차례로 묶이므로 `A ∪ B − C` 는 (A ∪ B) − C 로 읽힌다 — 서버가 보내는 사슬 순서와 같다.
const SET_OPERATION_SIGN: Record<string, string> = { UNION: '∪', INTERSECT: '∩', EXCEPT: '−', MINUS: '−' };

/** 칩은 (합친 쿼리)·조회 항목·조건·분류 기준 순이고, 칩이 설 것이 없으면 null. */
export function readingOf(breakdown: Breakdown | null | undefined, evidence?: Evidence | null): Reading | null {
  if (!breakdown || typeof breakdown !== 'object') return null;
  const branches = listOf(breakdown.set_operation?.branches);
  const chips = branches.length < 2 ? chipsOf(breakdown) : chainChipsOf(breakdown, branches);
  if (chips.length === 0) return null;

  const { used, options } = calculationsOf(evidence);
  return { chips, partial: !!breakdown.partial, distinctRows: !!breakdown.distinct, used, options };
}

/**
 * 평평한 버킷은 첫 쿼리의 것이다 — 그대로 칩으로 세우면 합치고 뺀 쿼리가 빠진 채 한 쿼리만 조회한 것처럼 읽힌다. 그래서 모든 쿼리에
 * 같은 칩만 칩으로 세우고, 쿼리마다 다른 조건은 합친 쿼리 칩 하나가 연산 기호로 잇는다. 제 조건이 하나가 아닌 쿼리는 「쿼리 n」 으로 선다.
 */
function chainChipsOf(breakdown: Breakdown, branches: (Breakdown & { raw_sql?: string })[]): ReadingChip[] {
  const setOp = breakdown.set_operation!;
  // 첫 쿼리의 버킷은 평평한 버킷과 같다. 차례로 풀 수 없는 안쪽 합친 쿼리(`raw_sql`)는 무엇이 같은지 가를 수 없다.
  const perBranch = branches.map((branch, i) => i === 0 ? chipsOf(breakdown) : (branch?.raw_sql != null ? null : chipsOf(branch)));
  const same = (a: ReadingChip, b: ReadingChip) => a.kind === b.kind && a.text === b.text;
  const shared = perBranch.includes(null)
    ? []
    : perBranch[0]!.filter((chip) => perBranch.every((list) => list!.some((other) => same(chip, other))));
  const joins = listOf(setOp.combinations);
  const parts: string[] = [];
  const titles: string[] = [];
  perBranch.forEach((list, i) => {
    if (i > 0) {
      const join = joins[i - 1] || setOp;
      const op = String(join.op || '').toUpperCase();
      parts.push(SET_OPERATION_SIGN[op] || op);
      const describe = SET_OPERATION_TEXT[op];
      titles.push(`${tn('chat_db.qb.branch', i + 1)}: ${op}${join.all ? ' ALL' : ''} — ${tn(describe ? describe(!!join.all) : 'chat_db.qb.setop.other')}`);
    }
    const own = (list || []).filter((chip) => chip.kind === 'filter' && !shared.some((s) => same(s, chip)));
    parts.push(own.length === 1 ? own[0].text : tn('chat_db.qb.branch', i + 1));
  });
  const chain: ReadingChip = {
    kind: 'setOp',
    key: tn('chat_conversation.answerReading.setOp'),
    text: parts.join(' '),
    title: titles.join('\n'),
  };
  return [chain, ...shared];
}

function chipsOf(breakdown: Breakdown): ReadingChip[] {
  const chips: ReadingChip[] = [];
  listOf(breakdown.metrics).forEach((m) => {
    const text = m.name === '*' ? tn('chat_db.qb.allColumns') : (m.label || m.name);
    if (text) chips.push(metricChip(m, String(text)));
  });
  listOf(breakdown.filters).forEach((entry) => {
    const text = conditionText(entry);
    if (!text) return;
    const mark = entry.clause ? CLAUSE_MARK[entry.clause] : undefined;
    chips.push(mark
      ? { kind: 'filter', key: tn('chat_db.qb.filters'), text: `${text} (${tn(mark.text)})`, title: tn(mark.title) }
      : { kind: 'filter', key: tn('chat_db.qb.filters'), text });
  });
  listOf(breakdown.group_by).forEach((entry) => {
    const text = entry.raw_sql != null ? entry.raw_sql : (entry.label || entry.column);
    if (text) chips.push({ kind: 'groupBy', key: tn('chat_db.qb.groupBy'), text: String(text) });
  });
  return chips;
}

// 값이 달라지는데 이름만으로는 같아 보이는 것 — 종류 수가 행 수로, 이동합계가 단순합계로 읽히지 않게 조회 기준 표의 딱지와
// 같은 말을 칩에 붙인다. 프레임은 툴팁으로만 숨기지 않는다.
function metricChip(metric: BreakdownMetric, text: string): ReadingChip {
  const marks: string[] = [];
  const titles: string[] = [];
  if (metric.distinct) {
    marks.push(tn('chat_db.qb.distinct'));
    titles.push(tn('chat_db.qb.distinct.title'));
  }
  if (metric.window) {
    const windowText = [tn('chat_db.qb.window'), metric.window.func, metric.window.frame].filter(Boolean).join(' · ');
    marks.push(windowText);
    titles.push(windowText);
  }
  if (metric.raw_sql != null) {
    marks.push(metric.raw_sql);
    titles.push(tn('chat_db.qb.rawMetric.title'));
  }
  const chip: ReadingChip = { kind: 'metric', key: tn('chat_db.qb.metrics'), text: [text, ...marks.map((m) => `(${m})`)].join(' ') };
  if (titles.length) chip.title = titles.join('\n');
  return chip;
}

/** 조건 한 줄 → 글. 조회 기준 표의 칩·연산 문구와 같은 키를 쓴다 — 같은 말이어야 표와 칩이 따로 읽히지 않는다. */
export function conditionText(entry: BreakdownEntry | null | undefined): string {
  if (!entry) return '';
  if (entry.raw_sql != null) return String(entry.raw_sql);
  const column = entry.label || entry.column;
  if (!column) return '';
  const literals = listOf(entry.literals);
  const val = (i: number) => valueText(literals[i]);
  const op = String(entry.op || '').toUpperCase();
  let predicate: string;
  switch (op) {
    case 'EQ':
      predicate = val(0);
      break;
    case 'IN':
      predicate = literals.length > 1
        ? tn('chat_db.qb.op.in', literals.map((_, i) => val(i)).join(', '))
        : val(0);
      break;
    case 'BETWEEN':
      predicate = `${val(0)} ~ ${val(1)}`;
      break;
    case 'IS_NULL':
      predicate = tn('chat_db.qb.op.isNull');
      break;
    case 'LIKE':
      predicate = likeText(literals[0]);
      break;
    case 'ILIKE':
      predicate = `${likeText(literals[0])} (${tn('chat_db.qb.ilike')})`;
      break;
    default:
      // 모르는 연산자는 지어내지 않고 코드값째 보인다.
      predicate = OP_PHRASE[op]
        ? tn(OP_PHRASE[op], val(0))
        : [op, ...literals.map((_, i) => val(i))].join(' ');
  }
  return `${column} ${predicate}`;
}

// 역슬래시가 든 패턴은 원문이다 — 이스케이프인 DB 에서 `%10\%` 는 "10% 로 끝남"이다(조회 기준 표와 같은 규칙).
// `[` 가 든 패턴도 원문이다 — SQL Server 에서 `[A-C]%` 는 "A·B·C 중 하나로 시작"이다.
function likeText(pattern: unknown): string {
  const text = pattern == null ? '' : String(pattern);
  const lead = text.startsWith('%');
  const trail = text.endsWith('%') && text.length > 1;
  const core = text.slice(lead ? 1 : 0, trail ? -1 : undefined);
  if ((lead || trail) && core && !/[%_\\[]/.test(core)) {
    if (lead && trail) return tn('chat_db.qb.like.contains', core);
    if (trail) return tn('chat_db.qb.like.startsWith', core);
    return tn('chat_db.qb.like.endsWith', core);
  }
  return tn('chat_db.qb.like.pattern', text);
}

function valueText(value: unknown): string {
  if (value == null) return '—';
  const text = String(value);
  return text === '' ? tn('chat_db.qb.emptyValue') : text;
}

/**
 * 이번 답이 쓴 Expression 의 설명과, 후보였지만 쓰지 않은 것의 설명. 후보와 썼음을 가를 수 없으면(`fragments_matched` 아님) 빈 목록이다.
 */
function calculationsOf(evidence: Evidence | null | undefined): { used: string[]; options: string[] } {
  const expressions = listOf(evidence?.expressions);
  if (!evidence?.fragments_matched || expressions.length === 0) return { used: [], options: [] };
  const line = (e: { description?: string }) => firstLine(e.description);
  const used = expressions.filter((e) => e.used).map(line).filter(Boolean);
  const options = expressions.filter((e) => !e.used).map(line).filter(Boolean).slice(0, MAX_OPTIONS);
  return { used, options };
}

function firstLine(text: unknown): string {
  return typeof text === 'string' ? text.split('\n')[0].trim() : '';
}
