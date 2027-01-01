// Purpose: invariant — SQL 편집기·테이블 보기의 Semantic Layer 재료(Model·라벨)는 테이블의 스키마로 갈린다. 빈 스키마는 소스의
// 기본 스키마이고, 같은 이름의 DB 테이블이 여러 스키마에서 Semantic Layer 테이블이 되었는데 어느 것의 라벨인지 가를 수 없으면 아무 라벨도
// 붙이지 않는다.
// web_quvi sql-catalog-schema.test.mjs 를 옮긴 것 — 스키마는 quvi GetTableSchema 의 `physical`(`schema.table`)에서 온다.
// 스키마를 싣지 않는 라벨은 `physical` 에 스키마가 없는 답(소스 여럿을 묶은 Universe)에서 생긴다.
import { expect, test, vi } from 'vitest';

vi.mock('./data-api', () => ({ dataLookup: vi.fn() }));

import { dataLookup } from './data-api';
import { SqlCatalog } from './db-sql-catalog';
import { ChatState } from './state';

interface Table {
  name: string;
  physical?: string;
  columns: { name: string; physical?: string; label?: string }[];
}

let nextSession = 1;
async function catalogOf(tables: Table[]) {
  ChatState.currentSessionId = `session-schema-${nextSession++}`;
  vi.mocked(dataLookup).mockImplementation(async (_session, tool) => {
    if (tool === 'tables.list') return { tables: tables.map((t) => ({ name: t.name })), count: tables.length };
    if (tool === 'code-mapping.lookup') return { mappings: [], count: 0 };
    if (tool === 'tables.shaped-columns') return { tables: tables.map((t) => ({ name: t.name, accessApplied: false })) };
    return { dialect: 'PostgreSQL', tables, expressions: [], joins: [] };
  });
  const catalog = (await SqlCatalog.load(0))!;
  await catalog.ensureColumns(tables.map((t) => catalog.resolveTable(t.name)));
  return catalog;
}

test('기본 스키마의 Model 과 라벨은 다른 스키마의 동명 테이블에 붙지 않는다', async () => {
  const catalog = await catalogOf([
    { name: 'Orders', physical: 'public.orders', columns: [{ name: 'amount', physical: 'amt', label: '금액' }] },
  ]);
  expect(catalog.labelsOf('orders', 'amt', 'public').map((l) => l.label)).toEqual(['금액']);
  expect(catalog.labelsOf('orders', 'amt').map((l) => l.label)).toEqual(['금액']);
  expect(catalog.labelsOf('orders', 'amt', 'sales')).toEqual([]);
  expect(catalog.resolveTable('orders', 'sales')!.models).toEqual([]);
  expect(catalog.resolveTable('orders')!.models.map((m) => m.name)).toEqual(['Orders']);
});

test('같은 이름의 DB 테이블이 두 스키마에서 Semantic Layer 테이블이 되었으면 라벨이 제 스키마를 실어 올 때만 붙는다', async () => {
  const unscoped = await catalogOf([
    { name: 'Orders', physical: 'orders_t', columns: [{ name: 'amount', physical: 'amt', label: '금액' }] },
    { name: 'SalesOrders', physical: 'orders_t', columns: [{ name: 'amount', physical: 'amt', label: '판매 금액' }] },
  ]);
  expect(unscoped.labelsOf('orders_t', 'amt', 'public')).toEqual([]);
  expect(unscoped.labelsOf('orders_t', 'amt', 'sales')).toEqual([]);
  expect(unscoped.labelsOf('orders_t', 'amt')).toEqual([]);

  const scoped = await catalogOf([
    { name: 'Orders', physical: 'public.orders', columns: [{ name: 'amount', physical: 'amt', label: '금액' }] },
    { name: 'SalesOrders', physical: 'sales.orders', columns: [{ name: 'amount', physical: 'amt', label: '판매 금액' }] },
  ]);
  expect(scoped.labelsOf('orders', 'amt', 'public').map((l) => l.label)).toEqual(['금액']);
  expect(scoped.labelsOf('orders', 'amt', 'SALES').map((l) => l.label)).toEqual(['판매 금액']);
  expect(scoped.resolveTable('orders', 'sales')!.models.map((m) => m.name)).toEqual(['SalesOrders']);
  expect(scoped.tables[0].models.map((m) => m.name)).toEqual(['Orders']);
  // Semantic Layer 이름으로 물으면 그 테이블의 라벨이다.
  expect(scoped.labelsOf('SalesOrders', 'amount').map((l) => l.label)).toEqual(['판매 금액']);
});
