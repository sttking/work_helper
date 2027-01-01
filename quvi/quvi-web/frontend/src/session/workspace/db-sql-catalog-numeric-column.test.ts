// Purpose: invariant — SQL 편집기 자동완성의 컬럼 숫자 판정은 결과 표처럼 Semantic Layer 의 정규화 타입(integer·number) 하나만
// 따른다. 타입 이름이 숫자처럼 보여도(numeric(10,2)) 정규화 타입이 아니면 숫자가 아니다 — 숫자로 잘못 보면 코드값이 따옴표 없이 들어간다.
// web_quvi sql-catalog-numeric-column.test.mjs 를 옮긴 것 — 서버의 `numeric` 대신 quvi-data 가 주는 타입을 본다.
import { expect, test, vi } from 'vitest';

vi.mock('./data-api', () => ({ dataLookup: vi.fn() }));

import { dataLookup } from './data-api';
import { SqlCatalog } from './db-sql-catalog';
import { ChatState } from './state';

test('컬럼 후보의 숫자 여부는 타입이 integer·number 일 때뿐이고, 타입이 없으면 숫자가 아니다', async () => {
  ChatState.currentSessionId = 'session-numeric';
  vi.mocked(dataLookup).mockImplementation(async (_session, tool) => {
    if (tool === 'tables.list') return { tables: [{ name: 'places' }], count: 1 };
    if (tool === 'code-mapping.lookup') return { mappings: [], count: 0 };
    if (tool === 'tables.shaped-columns') return { tables: [{ name: 'places', accessApplied: false }] };
    return {
      dialect: 'PostgreSQL',
      tables: [{ name: 'places', columns: [
        { name: 'loc', type: 'varchar' },
        { name: 'stay', type: 'datetime' },
        { name: 'qty', type: 'integer' },
        { name: 'amt', type: 'number' },
        { name: 'rate', type: 'numeric(10,2)' },
        { name: 'memo' },
      ] }],
      expressions: [],
      joins: [],
    };
  });
  const catalog = (await SqlCatalog.load(0))!;
  await catalog.ensureColumns([catalog.resolveTable('places')]);
  const numeric = Object.fromEntries(catalog.columnsOf(catalog.resolveTable('places')!)!.map((c) => [c.name, c.numeric]));
  expect(numeric).toEqual({ loc: false, stay: false, qty: true, amt: true, rate: false, memo: false });
});
