// Purpose: refactor-safety — Semantic Layer navigator 검색은 이름·라벨로 걸린 Model 을 먼저 내고, Element 설명으로만
// 걸린 Model 은 빼지 않되 그 뒤에 흐린 것(weak)으로 낸다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { searchModels } from '../admin/explorer/sl-graph.js';

const models = [
    { tableId: 1, name: 'ledger', tableName: 'LEDGER' },
    { tableId: 2, name: 'orders', tableName: 'ORDERS' },
    { tableId: 3, name: 'store', tableName: 'STORE' },
    { tableId: 4, name: 'amount_daily', tableName: 'AMT_DAILY' }
];
const elements = {
    1: [{ name: 'memo', column: 'MEMO', description: '거래 금액 메모' }],
    2: [{ name: 'paid_amt', column: 'PAID_AMT', label: '결제 금액' }, { name: 'note', column: 'NOTE', description: '금액 비고' }],
    3: [{ name: 'code', column: 'CODE', description: '점포 코드' }]
};
const of = m => elements[m.tableId] || null;

test('이름·라벨로 걸린 Model 이 설명으로만 걸린 Model 보다 앞이다', () => {
    const got = searchModels(models, of, '금액').map(f => f.model.name + (f.weak ? '~' : ''));
    assert.deepEqual(got, ['orders', 'ledger~']);
});

test('강하게 걸린 Model 안에서도 이름으로 걸린 Element 가 설명으로 걸린 Element 보다 앞이다', () => {
    const orders = searchModels(models, of, '금액').find(f => f.model.name === 'orders');
    assert.deepEqual(orders.elHits.map(e => e.name), ['paid_amt', 'note']);
});

test('Model 이름·물리 이름으로 걸리면 Element 없이도 강하다', () => {
    assert.deepEqual(searchModels(models, of, 'amt').map(f => f.model.name + (f.weak ? '~' : '')), ['orders', 'amount_daily']);
});

test('검색어가 없으면 받은 순서 그대로 전부다', () => {
    assert.deepEqual(searchModels(models, of, '').map(f => f.model.name), ['ledger', 'orders', 'store', 'amount_daily']);
});
