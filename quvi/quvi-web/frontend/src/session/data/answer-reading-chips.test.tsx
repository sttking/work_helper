// Purpose: invariant — 답의 「이렇게 이해했어요」 칩은 조회 기준(queryBreakdown)이 이미 든 것만 보이고, 서버가 보내지 않는 것(기간인지
// 여부)을 짐작해 세우지 않는다. 글자는 조회 기준 표와 같은 라벨·값·연산·딱지 문구 키를 쓴다.
// Rule: QB-C8
import { cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import type { Breakdown } from './breakdown';

// 문구 대신 키와 채운 값을 그대로 — 어느 문구 키를 썼는지가 보인다.
vi.mock('../../i18n', () => ({
  t: (k: string, p?: Record<string, unknown>) => (p ? `${k}(${Object.values(p).join(',')})` : k),
  currentLang: () => 'ko',
}));

const { readingOf, conditionText } = await import('./answer-reading');
const { AnswerReading } = await import('./AnswerReading');
const { QueryBreakdownPane } = await import('./QueryBreakdown');

afterEach(cleanup);

const breakdown: Breakdown = {
  metrics: [{ name: 'net_sales', label: '순매출' }],
  filters: [
    { column: 'order_date', label: '주문일자', op: 'BETWEEN', literals: ['2026-10-01', '2026-10-31'] },
    { column: 'channel', label: '판매채널', op: 'EQ', literals: ['오프라인(OFF)'] },
    { column: 'status', label: '주문상태', op: 'IN', literals: ['완료(C)', '배송(S)'] },
  ],
  group_by: [{ column: 'branch_name', label: '지점명' }],
  order_by: [{ column: 'net_sales', direction: 'DESC' }],
  limit: 10,
  partial: false,
};

test('조회 항목·조건·분류 기준 순으로 칩이 서고 정렬·개수 제한은 칩이 되지 않는다', () => {
  const { chips } = readingOf(breakdown, null)!;
  expect(chips.map((c) => c.kind)).toEqual(['metric', 'filter', 'filter', 'filter', 'groupBy']);
  expect(chips[0].text).toBe('순매출');
  expect(chips[4].text).toBe('지점명');
});

test('날짜 컬럼에 걸린 조건도 조건 칩이다 — 기간 칩을 짐작해 세우지 않는다', () => {
  const { chips } = readingOf(breakdown, null)!;
  expect(chips.every((c) => ['metric', 'filter', 'groupBy'].includes(c.kind))).toBe(true);
  expect(chips[1].text).toBe('주문일자 2026-10-01 ~ 2026-10-31');
});

test('조건 글은 조회 기준 표와 같은 연산 문구 키를 쓴다', () => {
  expect(conditionText({ label: '금액', column: 'amt', op: 'GTE', literals: [100] })).toBe('금액 chat_db.qb.op.gte(100)');
  expect(conditionText({ column: 'name', op: 'LIKE', literals: ['%강남%'] })).toBe('name chat_db.qb.like.contains(강남)');
  expect(conditionText({ column: 'name', op: 'LIKE', literals: ['%10\\%'] })).toBe('name chat_db.qb.like.pattern(%10\\%)');
  expect(conditionText({ column: 'name', op: 'LIKE', literals: ['[A-C]%'] })).toBe('name chat_db.qb.like.pattern([A-C]%)');
  expect(conditionText({ column: 'name', op: 'ILIKE', literals: ['%강남%'] })).toBe('name chat_db.qb.like.contains(강남) (chat_db.qb.ilike)');
  expect(conditionText({ column: 'x', op: 'IS_NULL', literals: [] })).toBe('x chat_db.qb.op.isNull');
  expect(conditionText({ raw_sql: "a || b = 'c'" })).toBe("a || b = 'c'");
});

test('집계 후·분석 함수 계산 후 조건은 칩에도 조회 기준 표와 같은 딱지 말이 붙는다', () => {
  const { chips } = readingOf({
    filters: [
      { column: 'region', op: 'EQ', literals: ['서울'] },
      { column: 'net_sales', label: '순매출', op: 'GT', literals: [1000], clause: 'having' },
      { raw_sql: 'rn <= 3', clause: 'qualify' },
    ],
  }, null)!;
  expect(chips.map((c) => c.text)).toEqual([
    'region 서울',
    '순매출 chat_db.qb.op.gt(1000) (chat_db.qb.clause.having)',
    'rn <= 3 (chat_db.qb.clause.qualify)',
  ]);
  expect(chips[0].title).toBeUndefined();
  expect(chips[1].title).toBe('chat_db.qb.clause.having.title');
});

test('값을 바꾸는 사실(집계 안 DISTINCT·분석 함수 프레임·중복 행 제거)은 칩에도 조회 기준 표와 같은 딱지 말이 붙는다', () => {
  const reading = readingOf({
    metrics: [
      { name: 'cnt', label: '고객 수', distinct: true },
      { name: 'moving_sum', label: '이동합계', window: { func: 'SUM', frame: 'ROWS BETWEEN 2 PRECEDING AND CURRENT ROW' } },
      { name: 'net_sales', label: '순매출' },
    ],
    distinct: true,
  }, null)!;
  expect(reading.chips.map((c) => c.text)).toEqual([
    '고객 수 (chat_db.qb.distinct)',
    '이동합계 (chat_db.qb.window · SUM · ROWS BETWEEN 2 PRECEDING AND CURRENT ROW)',
    '순매출',
  ]);
  expect(reading.chips[0].title).toBe('chat_db.qb.distinct.title');
  expect(reading.chips[2].title).toBeUndefined();
  expect(reading.distinctRows).toBe(true);
  expect(readingOf(breakdown, null)!.distinctRows).toBe(false);
});

test('집계가 둘 이상인 지표는 칩과 조회 기준 표에 이름과 식 원문이 함께 선다', () => {
  const raw = 'COUNT(DISTINCT c) * 100.0 / COUNT(*)';
  const ratio: Breakdown = { metrics: [{ name: 'pct', label: '비율', raw_sql: raw }] };
  expect(readingOf(ratio, null)!.chips[0].text).toBe(`비율 (${raw})`);
  const { container } = render(<QueryBreakdownPane breakdown={ratio} sqlShown={false} />);
  expect(container.querySelector('.qb-chips .qb-chip')!.textContent).toBe('비율');
  expect(container.querySelector('.qb-chips .qb-raw')!.textContent).toBe(raw);
});

test('후보였지만 쓰지 않은 Expression 은 다른 계산으로 보이되 맞춰 보지 못한 근거면 비운다', () => {
  const evidence = {
    fragments_matched: true,
    expressions: [
      { expr: 'e1', description: '판매금액에서 할인과 반품을 뺀 금액\n세부', used: true },
      { expr: 'e2', description: '할인·반품을 빼기 전 판매금액', used: false },
      { expr: 'e3', used: false },
    ],
  };
  const matched = readingOf(breakdown, evidence)!;
  expect(matched.used).toEqual(['판매금액에서 할인과 반품을 뺀 금액']);
  expect(matched.options).toEqual(['할인·반품을 빼기 전 판매금액']);

  const unmatched = readingOf(breakdown, { ...evidence, fragments_matched: false })!;
  expect(unmatched.used).toEqual([]);
  expect(unmatched.options).toEqual([]);
});

test('일부만 표시는 줄까지 이어지고, 칩이 설 것이 없으면 줄이 없다', () => {
  expect(readingOf({ ...breakdown, partial: true }, null)!.partial).toBe(true);
  expect(readingOf({ metrics: [], filters: [], group_by: [], limit: 5 }, null)).toBeNull();
  expect(readingOf(null, null)).toBeNull();
});

const noop = () => undefined;
const chipsList = (root: HTMLElement) => root.querySelector('.answer-reading__chips') as HTMLElement;
/** 묶음 안의 칩은 머리 이름 뒤에, 「외 n개」·「조건 더하기」는 제 li 하나에 선다. */
const chipsOf = (root: HTMLElement) => [...chipsList(root).children]
  .flatMap((item) => item.className === 'answer-reading__group' ? [...item.children].slice(1) : [...item.children]);

test('칩이 한도를 넘으면 열 곳이 없는 답에서도 「외 n개」가 남는다 — 누를 수 없는 표시로', () => {
  const many: Breakdown = {
    metrics: [{ name: 'net_sales', label: '순매출' }],
    filters: Array.from({ length: 6 }, (_, i) => ({ column: `c${i}`, op: 'EQ', literals: [i] })),
    group_by: [{ column: 'branch_name' }, { column: 'region' }, { column: 'channel' }],
  };
  const moreOf = (root: HTMLElement) => chipsOf(root).find((n) => n.textContent === 'chat_conversation.answerReading.more(3)');

  const openAll = vi.fn();
  const saved = render(<AnswerReading breakdown={many} onAsk={noop} onFill={noop} onOpenAll={openAll} />);
  const button = moreOf(saved.container)!;
  expect(button.tagName).toBe('BUTTON');
  fireEvent.click(button);
  expect(openAll).toHaveBeenCalledTimes(1);
  cleanup();

  const unsaved = render(<AnswerReading breakdown={many} onAsk={noop} onFill={noop} />);
  const rest = moreOf(unsaved.container);
  expect(rest, '열 곳이 없는 답에서도 잘린 칩 수가 보여야 한다').toBeTruthy();
  expect(rest!.tagName).toBe('SPAN');
  expect(chipsOf(unsaved.container)).toHaveLength(9); // 칩 7 + 외 3개 + 추가
});

test('칩은 종류별로 묶이고 종류 이름은 묶음 머리에 한 번만 선다 — 칩에는 값만 있다', () => {
  const { container } = render(<AnswerReading breakdown={breakdown} onAsk={noop} onFill={noop} onOpenAll={noop} />);
  const groups = [...chipsList(container).children].filter((n) => n.className === 'answer-reading__group');
  expect(groups.map((g) => g.children[0].textContent)).toEqual(['chat_db.qb.metrics', 'chat_db.qb.filters', 'chat_db.qb.groupBy']);
  expect(groups.map((g) => g.children.length - 1)).toEqual([1, 3, 1]);
  const chip = groups[1].children[1];
  expect(chip.tagName).toBe('BUTTON');
  expect([...chip.children].map((n) => n.textContent)).toEqual(['주문일자 2026-10-01 ~ 2026-10-31']);
});

// 집합 연산의 평평한 버킷은 첫 쿼리의 것이다 — 그것만 칩으로 세우면 합친 해와 뺀 해가 빠진 채 한 해만 조회한 것처럼 읽힌다.
const year = (y: number) => ({ column: 'yr', label: '연도', op: 'EQ', literals: [y] });
const channel = { column: 'channel', label: '판매채널', op: 'EQ', literals: ['온라인'] };
const chained: Breakdown = {
  metrics: [{ name: 'net_sales', label: '순매출' }],
  filters: [year(2025), channel],
  group_by: [{ column: 'region', label: '지역' }],
  partial: true,
  set_operation: {
    op: 'EXCEPT', all: false, order_by: [], limit: null,
    combinations: [{ op: 'UNION', all: false }, { op: 'EXCEPT', all: false }],
    branches: [2025, 2024, 2023].map((y) => ({
      metrics: [{ name: 'net_sales', label: '순매출' }], filters: [year(y), channel], group_by: [{ column: 'region', label: '지역' }],
    })),
  },
};

test('집합 연산으로 이은 답은 쿼리마다 다른 조건을 합친 쿼리 칩 하나가 사슬 순서대로 잇고, 모든 쿼리에 같은 것만 칩이 된다', () => {
  const { chips, partial } = readingOf(chained, null)!;
  expect(chips.map((c) => c.kind)).toEqual(['setOp', 'metric', 'filter', 'groupBy']);
  expect(chips[0].text).toBe('연도 2025 ∪ 연도 2024 − 연도 2023');
  expect(chips[0].title).toBe(
    'chat_db.qb.branch(2): UNION — chat_db.qb.setop.union\nchat_db.qb.branch(3): EXCEPT — chat_db.qb.setop.except');
  expect(chips.slice(1).map((c) => c.text)).toEqual(['순매출', '판매채널 온라인', '지역']);
  expect(chips.some((c) => c.kind === 'filter' && c.text.startsWith('연도')), '첫 쿼리의 해가 답 전체의 조건 칩으로 서면 안 된다').toBe(false);
  expect(partial).toBe(true);
});

test('제 조건이 하나가 아니거나 풀 수 없는 쿼리는 「쿼리 n」 으로 서고, 같음을 가를 수 없으면 공통 칩도 세우지 않는다', () => {
  const raw: Breakdown = {
    ...chained,
    set_operation: {
      ...chained.set_operation,
      branches: [chained.set_operation!.branches![0], { filters: [] }, { raw_sql: 'SELECT a FROM t UNION ALL SELECT a FROM u' }],
    },
  };
  const { chips } = readingOf(raw, null)!;
  expect(chips.map((c) => c.kind)).toEqual(['setOp']);
  expect(chips[0].text).toBe('chat_db.qb.branch(1) ∪ chat_db.qb.branch(2) − chat_db.qb.branch(3)');
});

test('합친 쿼리 칩은 다시 묻지 않고 조회 기준 전체로 가며, 그 칩만 선 줄에는 눌러서 바꾸라는 안내가 없다', () => {
  const only: Breakdown = { set_operation: { op: 'UNION', branches: [{ filters: [year(2025)] }, { filters: [year(2024)] }] }, filters: [year(2025)] };
  const hint = (root: HTMLElement) => root.querySelector('.answer-reading__head .answer-reading__hint');
  const chainOf = (root: HTMLElement) => chipsList(root).children[0].children[1] as HTMLElement;

  const openAll = vi.fn();
  const ask = vi.fn();
  const saved = render(<AnswerReading breakdown={only} onAsk={ask} onFill={noop} onOpenAll={openAll} />);
  expect(chainOf(saved.container).tagName).toBe('BUTTON');
  fireEvent.click(chainOf(saved.container));
  expect(openAll).toHaveBeenCalledTimes(1);
  expect(ask).not.toHaveBeenCalled();
  expect(hint(saved.container)).toBeNull();
  cleanup();

  const unsaved = render(<AnswerReading breakdown={only} onAsk={noop} onFill={noop} />);
  expect(chainOf(unsaved.container).tagName).toBe('SPAN');
  cleanup();

  const withShared = render(<AnswerReading breakdown={chained} onAsk={noop} onFill={noop} onOpenAll={noop} />);
  expect(hint(withShared.container)).not.toBeNull();
});

test('칩의 펼침에서 고르면 그것이 새 질문이다 — 조건 빼기는 바로 보내고, 값 바꾸기는 입력칸에 넣고 멈춘다', () => {
  const ask = vi.fn();
  const fill = vi.fn();
  const { container } = render(<AnswerReading breakdown={breakdown} onAsk={ask} onFill={fill} onOpenAll={noop} />);
  const filterChip = [...chipsList(container).children][1].children[2] as HTMLElement;
  fireEvent.click(filterChip);
  expect(filterChip.getAttribute('aria-expanded')).toBe('true');
  const options = () => [...container.querySelectorAll('.reading-pop__opt')] as HTMLElement[];

  fireEvent.click(options()[1]);
  expect(ask).toHaveBeenCalledWith('chat_conversation.answerReading.ask.filter.remove(판매채널 오프라인(OFF))');
  expect((container.querySelector('.reading-pop') as HTMLElement).hidden).toBe(true);

  fireEvent.click(filterChip);
  fireEvent.click(options()[0]);
  expect(fill).toHaveBeenCalledWith('chat_conversation.answerReading.ask.filter.edit(판매채널 오프라인(OFF)) ');
});
