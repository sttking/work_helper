// Purpose: boundary — SQL 편집기 자동완성의 카탈로그는 대화의 quvi 답(ListTables·GetTableSchema·RetrieveCodeMapping)을 그 모양대로
// 읽는다: 테이블은 Semantic Layer 이름으로 서고 DB 이름(physical)으로도 찾히며, 컬럼은 한 번에 20개 테이블까지 묶어 묻고, 방언·조인은
// 컬럼 답에서, 코드 목록은 Code Mapping 의 columnHint 로 받는다. Access Rule 이 걸린 테이블의 컬럼은 결과 헤더에 있는 것만 후보다.
// 카탈로그는 대화마다 따로다.
import { beforeEach, expect, test, vi } from 'vitest';

vi.mock('./data-api', () => ({ dataLookup: vi.fn() }));

import { dataLookup } from './data-api';
import { SqlCatalog } from './db-sql-catalog';
import { ChatState } from './state';

type Params = Record<string, unknown>;
const calls: { session: string; tool: string; params: Params }[] = [];

function serve(answers: Record<string, (params: Params) => unknown>) {
  vi.mocked(dataLookup).mockImplementation(async (session, tool, params = {}) => {
    calls.push({ session, tool, params });
    // 따로 정하지 않으면 어느 테이블에도 Access Rule 이 걸리지 않은 사람이다.
    if (tool === 'tables.shaped-columns' && !answers[tool]) {
      return { tables: (params.tables as string[]).map((name) => ({ name, accessApplied: false })) };
    }
    return answers[tool](params);
  });
}

beforeEach(() => {
  calls.length = 0;
  vi.mocked(dataLookup).mockReset();
});

const listed = {
  tables: [
    { name: 'orders', description: '주문' },
    { name: 'customers', description: '고객' },
  ],
  count: 2,
};

test('지금 대화가 없으면 카탈로그가 없고 quvi 를 부르지 않는다', async () => {
  ChatState.currentSessionId = null;
  serve({});
  expect(await SqlCatalog.load(0)).toBeNull();
  expect(SqlCatalog.peek(0)).toBeNull();
  expect(calls).toEqual([]);
});

test('테이블은 Semantic Layer 이름으로 서고, 컬럼 답이 알린 DB 이름과 방언·조인을 색인에 더한다', async () => {
  ChatState.currentSessionId = 'session-a';
  serve({
    'tables.list': () => listed,
    'code-mapping.lookup': () => ({ mappings: [{ columnHint: 'GRADE_CD', valueCount: 3 }], count: 1 }),
    'tables.schema': () => ({ groups: [{
      dialect: 'PostgreSQL',
      tables: [
        { name: 'orders', physical: 'sales.ORD_T', columns: [
          { name: 'amount', physical: 'AMT', type: 'number', description: '주문 금액' },
          { name: 'cust_id', type: 'integer' },
        ] },
        { name: 'customers', columns: [
          { name: 'cust_id', type: 'integer' },
          { name: 'grade', physical: 'GRADE_CD', type: 'varchar', label: '등급' },
        ] },
      ],
      expressions: [],
      joins: [{ name: '주문 고객', expr: 'LEFT JOIN customers ON ORD_T.cust_id = customers.cust_id' }],
    }] }),
  });
  const catalog = (await SqlCatalog.load(0))!;
  expect(catalog.tables.map((t) => t.name)).toEqual(['orders', 'customers']);
  expect(catalog.dbType).toBe('');

  await catalog.ensureColumns([catalog.resolveTable('orders'), catalog.resolveTable('customers')]);
  expect(calls.filter((c) => c.tool === 'tables.schema').map((c) => c.params.tables)).toEqual([['orders', 'customers']]);
  expect(catalog.dbType).toBe('POSTGRESQL');

  const orders = catalog.resolveTable('orders')!;
  expect(catalog.resolveTable('ORD_T')).toBe(orders);
  expect(catalog.resolveTable('ORD_T', 'sales')).toBe(orders);
  expect(orders.keys).toContain('sales.ord_t');
  expect(catalog.columnsOf(orders)!.map((c) => [c.name, c.physical, c.comment])).toEqual([
    ['amount', 'AMT', '주문 금액'], ['cust_id', undefined, ''],
  ]);

  // 조인 원문이 DB 이름(ORD_T)으로 쓰였어도 Semantic Layer 테이블끼리의 조인으로 읽힌다.
  const partners = catalog.joinPartners(new Map([['orders', 'o']]), (t) => t.name);
  expect(partners.map((p) => [p.table.name, p.text, p.description])).toEqual([
    ['customers', 'o.cust_id = customers.cust_id', '주문 고객'],
  ]);

  // Code Mapping 은 DB 컬럼 이름으로 걸린다 — Semantic Layer 이름(grade)으로 비교해도 그 컬럼의 코드다.
  expect(catalog.isCodeColumn('GRADE_CD')).toBe(true);
  expect(catalog.isCodeColumn('grade')).toBe(true);
  expect(catalog.columnsOf(catalog.resolveTable('customers')!)!.find((c) => c.name === 'grade')!.code).toBe(true);
});

test('컬럼은 한 번에 20개 테이블까지 묶어 묻고, 모르는 테이블은 빈 목록으로 남아 다시 묻지 않는다', async () => {
  ChatState.currentSessionId = 'session-batch';
  const names = Array.from({ length: 45 }, (_, i) => `t${i + 1}`);
  serve({
    'tables.list': () => ({ tables: names.map((name) => ({ name })), count: names.length }),
    'code-mapping.lookup': () => ({ mappings: [], count: 0 }),
    'tables.schema': (params) => ({
      dialect: 'Oracle',
      tables: (params.tables as string[]).filter((n) => n !== 't7').map((name) => ({ name, columns: [{ name: 'c', type: 'varchar' }] })),
      expressions: [],
      joins: [],
      unknownTables: ['t7'],
    }),
  });
  const catalog = (await SqlCatalog.load(0))!;
  const tables = names.map((n) => catalog.resolveTable(n));
  await catalog.ensureColumns(tables);
  expect(calls.filter((c) => c.tool === 'tables.schema').map((c) => (c.params.tables as string[]).length)).toEqual([20, 20, 5]);
  expect(catalog.columnsOf(catalog.resolveTable('t7')!)).toEqual([]);
  await catalog.ensureColumns(tables);
  expect(calls.filter((c) => c.tool === 'tables.schema')).toHaveLength(3);
});

test('quvi 가 거절한 컬럼 답은 담아 두지 않고 다음에 다시 묻는다', async () => {
  ChatState.currentSessionId = 'session-refused';
  let refuse = true;
  serve({
    'tables.list': () => listed,
    'code-mapping.lookup': () => ({ success: false, error: { code: 'NOT_CONFIGURED' } }),
    'tables.schema': () => (refuse ? { success: false, error: { code: 'PRECONDITION_NOT_MET' } }
      : { tables: [{ name: 'orders', columns: [{ name: 'amount', type: 'number' }] }], expressions: [], joins: [] }),
  });
  const catalog = (await SqlCatalog.load(0))!;
  expect(catalog.isCodeColumn('amount')).toBe(false);
  await catalog.ensureColumns([catalog.resolveTable('orders')]);
  expect(catalog.columnsOf(catalog.resolveTable('orders')!)).toBeUndefined();
  refuse = false;
  await catalog.ensureColumns([catalog.resolveTable('orders')]);
  expect(catalog.columnsOf(catalog.resolveTable('orders')!)!.map((c) => c.name)).toEqual(['amount']);
});

test('코드 목록은 앞글자가 없으면 entries 를, 있으면 candidates 를 받고, 잘리지 않은 entries 는 그 뒤로 여기서 거른다', async () => {
  ChatState.currentSessionId = 'session-codes';
  let truncated = false;
  serve({
    'tables.list': () => listed,
    'code-mapping.lookup': (params) => {
      if (!params.columnHint) return { mappings: [{ columnHint: 'GRADE_CD' }], count: 1 };
      if (params.query) return { columnHint: 'GRADE_CD', query: params.query, candidates: [{ rank: 1, name: '골드', codeValues: ['G'] }] };
      return { columnHint: 'GRADE_CD', entries: [{ name: '골드', codeValues: ['G'] }, { name: '실버', codeValues: ['S'] }],
        total: 2, ...(truncated ? { truncated: true } : {}) };
    },
  });
  const catalog = (await SqlCatalog.load(0))!;
  expect(await catalog.codes('grade_cd', '')).toEqual({
    codes: [{ name: '골드', values: ['G'] }, { name: '실버', values: ['S'] }], truncated: false,
  });
  expect(await catalog.codes('grade_cd', '실')).toEqual({ codes: [{ name: '실버', values: ['S'] }], truncated: false });
  expect(calls.filter((c) => c.params.columnHint).map((c) => c.params)).toEqual([{ columnHint: 'GRADE_CD' }]);

  truncated = true;
  catalog.codeCache.clear();
  await catalog.codes('GRADE_CD', '');
  await catalog.codes('GRADE_CD', '골');
  expect(calls.filter((c) => c.params.query).map((c) => c.params))
    .toEqual([{ columnHint: 'GRADE_CD', query: '골', topK: 50 }]);
});

test('다른 대화로 옮기면 그 대화의 quvi 에서 카탈로그를 새로 받는다', async () => {
  serve({
    'tables.list': () => listed,
    'code-mapping.lookup': () => ({ mappings: [], count: 0 }),
  });
  ChatState.currentSessionId = 'session-x';
  const first = await SqlCatalog.load(0);
  ChatState.currentSessionId = 'session-y';
  expect(SqlCatalog.peek(0)).toBeNull();
  const second = await SqlCatalog.load(0);
  expect(second).not.toBe(first);
  expect(second!.sessionId).toBe('session-y');
  expect(calls.filter((c) => c.tool === 'tables.list').map((c) => c.session)).toEqual(['session-x', 'session-y']);
});

test('Access Rule 이 걸린 테이블은 결과 헤더에 있는 컬럼만 후보이고, 헤더를 모르거나 답에서 빠진 테이블은 후보가 없다', async () => {
  ChatState.currentSessionId = 'session-shaped';
  const columns = [{ name: 'code', physical: 'ASSET_CODE' }, { name: 'status' }, { name: 'salary', physical: 'SAL_AMT' }];
  const names = ['assets', 'unfetched', 'refused', 'open'];
  serve({
    'tables.list': () => ({ tables: names.map((name) => ({ name })), count: names.length }),
    'code-mapping.lookup': () => ({ mappings: [], count: 0 }),
    'tables.schema': () => ({ dialect: 'Oracle', tables: names.map((name) => ({ name, columns })), expressions: [], joins: [] }),
    'tables.shaped-columns': () => ({ tables: [
      { name: 'assets', accessApplied: true, columns: ['asset_code', 'STATUS'] },
      { name: 'unfetched', accessApplied: true, columns: [] },
      { name: 'open', accessApplied: false },
    ] }),
  });
  const catalog = (await SqlCatalog.load(0))!;
  await catalog.ensureColumns(names.map((n) => catalog.resolveTable(n)));
  const shown = Object.fromEntries(names.map((n) => [n, catalog.columnsOf(catalog.resolveTable(n)!)!.map((c) => c.name)]));
  expect(shown).toEqual({ assets: ['code', 'status'], unfetched: [], refused: [], open: ['code', 'status', 'salary'] });
});

test('걸린 규칙을 묻지 못하면 GetTableSchema 의 컬럼으로 물러서지 않고, 다음에 다시 묻는다', async () => {
  ChatState.currentSessionId = 'session-shaped-failed';
  let fail = true;
  serve({
    'tables.list': () => listed,
    'code-mapping.lookup': () => ({ mappings: [], count: 0 }),
    'tables.schema': () => ({ tables: [{ name: 'orders', columns: [{ name: 'amount' }] }], expressions: [], joins: [] }),
    'tables.shaped-columns': () => {
      if (fail) throw new Error('unavailable');
      return { tables: [{ name: 'orders', accessApplied: false }] };
    },
  });
  const catalog = (await SqlCatalog.load(0))!;
  const orders = catalog.resolveTable('orders')!;
  await catalog.ensureColumns([orders]);
  expect(catalog.columnsOf(orders)).toBeUndefined();
  fail = false;
  await catalog.ensureColumns([orders]);
  expect(catalog.columnsOf(orders)!.map((c) => c.name)).toEqual(['amount']);
});
