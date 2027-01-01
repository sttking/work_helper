// 조회 기준(query breakdown)의 모양과 조회 기준 표·「이렇게 이해했어요」 줄이 함께 쓰는 문구 키. 서버는 영문 버킷 키와 연산자
// 코드값만 보낸다 — 버킷 이름·연산자 문구는 화면이 갖는다. 모양을 더 아는 것은 없다: 모르는 칸은 무시한다.
import { t, type StringKey } from '../../i18n';

export interface BreakdownColumnRef {
  column: string;
  label?: string;
}

export interface BreakdownEntry {
  column?: string;
  label?: string;
  table?: string;
  op?: string;
  literals?: unknown[];
  /** 값으로 계산하지 못한 상수식인 `literals` 의 자리. */
  expr_literals?: number[];
  raw_sql?: string;
  columns?: BreakdownColumnRef[];
  clause?: string;
  scope?: string;
  direction?: string;
}

export interface BreakdownMetric {
  name?: string;
  label?: string;
  distinct?: boolean;
  window?: { func?: string; frame?: string };
  /** 집계·분석 함수가 둘 이상이라 DISTINCT·프레임을 지표 하나의 것으로 적을 수 없는 식의 원문. */
  raw_sql?: string;
}

export interface SetJoin {
  op?: string;
  all?: boolean;
  order_by?: BreakdownEntry[];
  limit?: number | null;
}

export interface SetOperation extends SetJoin {
  branches?: BreakdownBranch[];
  combinations?: SetJoin[];
}

export interface Breakdown {
  metrics?: BreakdownMetric[];
  filters?: BreakdownEntry[];
  scoped_filters?: BreakdownEntry[];
  group_by?: BreakdownEntry[];
  order_by?: BreakdownEntry[];
  limit?: number | null;
  partial?: boolean;
  distinct?: boolean;
  set_operation?: SetOperation;
}

/** 차례로 풀 수 없는 안쪽 합친 쿼리는 `raw_sql` 하나로 온다. */
export type BreakdownBranch = Breakdown & { raw_sql?: string };

// 문구 속 {0} 이 값 자리다 — 값의 앞뒤 어느 쪽에 말이 붙는지는 언어마다 다르다.
export const OP_PHRASE: Record<string, StringKey> = {
  NEQ: 'chat_db.qb.op.neq',
  GT: 'chat_db.qb.op.gt',
  GTE: 'chat_db.qb.op.gte',
  LT: 'chat_db.qb.op.lt',
  LTE: 'chat_db.qb.op.lte',
};

export const SET_OPERATION_TEXT: Record<string, (all: boolean) => StringKey> = {
  UNION: (all) => all ? 'chat_db.qb.setop.unionAll' : 'chat_db.qb.setop.union',
  INTERSECT: (all) => all ? 'chat_db.qb.setop.intersectAll' : 'chat_db.qb.setop.intersect',
  EXCEPT: (all) => all ? 'chat_db.qb.setop.exceptAll' : 'chat_db.qb.setop.except',
  MINUS: (all) => all ? 'chat_db.qb.setop.exceptAll' : 'chat_db.qb.setop.except',
};

export function listOf<T>(value: T[] | null | undefined): T[] {
  return Array.isArray(value) ? value : [];
}

export function hasContent(bd: Breakdown | null | undefined): bd is Breakdown {
  if (!bd || typeof bd !== 'object') return false;
  return (['metrics', 'filters', 'scoped_filters', 'group_by', 'order_by'] as const)
    .some((k) => listOf(bd[k] as unknown[] | undefined).length > 0) || bd.limit != null || !!bd.distinct;
}

/** web_quvi 문구의 `{0}`·`{1}` 자리를 차례로 채운다. */
export function tn(key: StringKey, ...args: (string | number)[]): string {
  return args.length === 0 ? t(key) : t(key, Object.fromEntries(args.map((a, i) => [String(i), a])));
}
