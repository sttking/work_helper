// Purpose: invariant — 조회 기준 표는 실행한 SQL 과 뜻이 다르지 않다: 집합 연산이 ALL 이면(UNION·INTERSECT·EXCEPT 어느 것이든) 딱지에
// ALL 이 붙고 설명도 중복을 남긴다고 말한다. ALL 을 UNION 에서만 보이면 INTERSECT ALL·EXCEPT ALL 이 중복 제거 연산으로 읽힌다.
// 다른 집합 연산이 이어진 사슬은 갈래마다 자기를 잇는 연산으로 그린다 — 맨 바깥 연산 하나로 그리면 `A UNION ALL B EXCEPT C` 의 B 가
// 빼는 쪽으로 읽힌다. 안쪽 집합 연산의 정렬·개수 제한과 차례로 풀 수 없는 원문 갈래도 사라지지 않는다.
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import en from '../../i18n/en.json';
import type { Breakdown, SetOperation } from './breakdown';
import { QueryBreakdownPane } from './QueryBreakdown';

afterEach(cleanup);

const messages = en as unknown as Record<string, string>;
const branch = { metrics: [{ func: 'COUNT', label: 'n' }] } as unknown as Breakdown;

function textsOf(setOperation: SetOperation): { cls: string; text: string }[] {
  const { container } = render(<QueryBreakdownPane breakdown={{ ...branch, set_operation: { order_by: [], limit: null, ...setOperation } }} sqlShown />);
  const texts = [...container.querySelectorAll('*')]
    .map((n) => ({ cls: typeof n.className === 'string' ? n.className : '', text: n.textContent ?? '' }));
  cleanup();
  return texts;
}

function setOperationHead(op: string, all: boolean) {
  const texts = textsOf({ op, all, branches: [branch, branch] });
  return {
    tag: texts.find((t) => t.cls === 'qb-tag qb-tag--mono')?.text,
    desc: texts.find((t) => t.cls === 'qb-setop-desc')?.text,
  };
}

for (const [op, plainKey] of [['UNION', 'union'], ['INTERSECT', 'intersect'], ['EXCEPT', 'except'], ['MINUS', 'except']]) {
  test(`${op} ALL 은 딱지에 ALL 이 붙고 설명이 ALL 문구다`, () => {
    const all = setOperationHead(op, true);
    expect(all.tag).toBe(`${op} ALL`);
    expect(all.desc).toBe(messages[`chat_db.qb.setop.${plainKey}All`]);
    expect(all.desc).not.toBe(messages[`chat_db.qb.setop.${plainKey}`]);
  });

  test(`${op} (중복 제거)는 ALL 없이 그려진다`, () => {
    const distinct = setOperationHead(op, false);
    expect(distinct.tag).toBe(op);
    expect(distinct.desc).toBe(messages[`chat_db.qb.setop.${plainKey}`]);
  });
}

/** 연산 딱지와 갈래·합친 결과 제목을 그려진 차례대로. */
function sequence(texts: { cls: string; text: string }[]): string[] {
  return texts.filter((t) => t.cls === 'qb-tag qb-tag--mono' || t.cls === 'qb-branch-title').map((t) => t.text);
}

test('갈래마다 자기를 잇는 연산 아래에 그린다', () => {
  const texts = textsOf({
    op: 'EXCEPT', all: false, branches: [branch, branch, branch],
    combinations: [{ op: 'UNION', all: true }, { op: 'EXCEPT', all: false }],
  });
  expect(sequence(texts)).toEqual(['Query 1', 'UNION ALL', 'Query 2', 'EXCEPT', 'Query 3']);
});

test('같은 연산이 이어지면 딱지는 한 번이다', () => {
  const texts = textsOf({
    op: 'UNION', all: true, branches: [branch, branch, branch],
    combinations: [{ op: 'UNION', all: true }, { op: 'UNION', all: true }],
  });
  expect(sequence(texts)).toEqual(['Query 1', 'UNION ALL', 'Query 2', 'Query 3']);
});

test('잇기 목록이 없는 옛 payload 는 맨 바깥 연산 하나로 그린다', () => {
  const texts = textsOf({ op: 'UNION', all: false, branches: [branch, branch, branch] });
  expect(sequence(texts)).toEqual(['Query 1', 'UNION', 'Query 2', 'Query 3']);
});

test('안쪽 집합 연산의 개수 제한은 그때까지 합친 결과로 그린다', () => {
  const texts = textsOf({
    op: 'UNION', all: false, branches: [branch, branch, branch],
    combinations: [{ op: 'UNION', all: false, order_by: [], limit: 5 }, { op: 'UNION', all: false }],
  });
  expect(sequence(texts)).toEqual(['Query 1', 'UNION', 'Query 2', 'Queries 1–2 combined', 'UNION', 'Query 3']);
  expect(texts.some((t) => t.text === messages['chat_db.qb.limit.max'].replace('{0}', '5'))).toBe(true);
});

test('원문 갈래는 SQL 조각으로 그린다 — 풀 항목 없음으로 지우지 않는다', () => {
  const raw = '(SELECT a FROM u UNION SELECT a FROM v)';
  const texts = textsOf({
    op: 'EXCEPT', all: false, branches: [branch, { raw_sql: raw }],
    combinations: [{ op: 'EXCEPT', all: false }],
  });
  expect(texts.some((t) => t.cls === 'qb-raw' && t.text === raw)).toBe(true);
  expect(texts.some((t) => t.text === messages['chat_db.qb.branchEmpty'])).toBe(false);
});
