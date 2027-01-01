// Purpose: invariant — 조회 기준 표는 실행한 SQL 과 뜻이 다르지 않다: 역슬래시가 든 LIKE 패턴은 포함·시작·끝으로 풀지 않고 패턴
// 원문으로 보인다. PostgreSQL·MySQL 은 ESCAPE 없이도 역슬래시가 이스케이프라 `%10\%` 는 "10% 로 끝남"인데, 끝의 `%` 를 와일드카드로
// 읽으면 "10\ 포함"이 된다. `[` 가 든 패턴도 같다 — SQL Server 에서 `[A-C]%` 는 "A·B·C 중 하나로 시작"이다.
import { cleanup, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import en from '../../i18n/en.json';
import { QueryBreakdownPane } from './QueryBreakdown';

afterEach(cleanup);

/** LIKE 조건 하나를 그려 연산 문구와 값 칩을 돌려준다. */
function likeShown(pattern: string) {
  const { container } = render(<QueryBreakdownPane breakdown={{ filters: [{ column: 'name', op: 'LIKE', literals: [pattern] }] }} sqlShown />);
  const value = container.querySelector('.qb-val');
  const shown = {
    ops: [...container.querySelectorAll('.qb-op')].map((n) => n.textContent),
    value: { text: value?.textContent, cls: value?.className ?? '' },
  };
  cleanup();
  return shown;
}

const opWord = (key: string) => (en as unknown as Record<string, string>)[key].replace('{0}', '').trim();

for (const pattern of ['%10\\%', '10\\%', '%a\\_b', '\\%x', '%C:\\dir%']) {
  test(`역슬래시가 든 ${pattern} 은 패턴 원문이다`, () => {
    const shown = likeShown(pattern);
    expect(shown.ops).toEqual([opWord('chat_db.qb.like.pattern')]);
    expect(shown.value.text).toBe(pattern);
    expect(shown.value.cls).toMatch(/qb-val--pattern/);
  });
}

for (const pattern of ['[A-C]%', '%[0-9]', '%[^x]%', '%10[%]%']) {
  test(`대괄호가 든 ${pattern} 은 패턴 원문이다`, () => {
    const shown = likeShown(pattern);
    expect(shown.ops).toEqual([opWord('chat_db.qb.like.pattern')]);
    expect(shown.value.text).toBe(pattern);
    expect(shown.value.cls).toMatch(/qb-val--pattern/);
  });
}

for (const [pattern, key, core] of [
  ['%10%', 'chat_db.qb.like.contains', '10'],
  ['10%', 'chat_db.qb.like.startsWith', '10'],
  ['%10', 'chat_db.qb.like.endsWith', '10'],
] as const) {
  test(`역슬래시도 대괄호도 없는 ${pattern} 은 그대로 풀어 보인다`, () => {
    const shown = likeShown(pattern);
    expect(shown.ops).toEqual([opWord(key)]);
    expect(shown.value.text).toBe(core);
  });
}
