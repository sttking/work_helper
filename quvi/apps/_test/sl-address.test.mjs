// Purpose: invariant — Semantic Layer 화면의 탭·연 것·navigator 검색어와 거르기, Drift 목록의 상태·종류 거르기는 주소에 산다. 기본값은 적히지 않고,
// 한 주소는 하나만 연다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseSlAddress, slAddress, openedKind, openAddress } from '../admin/explorer/sl-address.js';

test('주소 ↔ 상태가 왕복하고 기본값은 주소에 적히지 않는다', () => {
    assert.equal(slAddress(parseSlAddress('')), '');
    for (const a of ['?table=orders', '?table=orders&column=order_status', '?table=orders&vis=EXCLUDED', '?expression=paid_order&q=paid',
        '?join=orders_store&kind=join', '?tab=context&item=%EB%B9%84%EC%A0%95%EC%83%81+%EC%9E%AC%EA%B3%A0', '?tab=context&sort=cites%2Cdesc&q=wip',
        '?tab=document', '?tab=drift', '?tab=drift&status=RESOLVED&kind=COLUMN_GONE', '?tab=drift&kind=TABLE_GONE']) {
        assert.equal(slAddress(parseSlAddress(a)), a, a);
    }
});

test('한 주소는 하나만 연다 — Semantic Table 이 이기고, Semantic Column 은 Semantic Table 과 함께만 선다', () => {
    const s = parseSlAddress('?table=orders&expression=x&join=y');
    assert.equal(openedKind(s), 'table');
    assert.equal(s.expression, '');
    assert.equal(openedKind(parseSlAddress('?column=order_status')), 'overview');
    assert.equal(openedKind(parseSlAddress('?table=orders&column=order_status')), 'column');
});

test('탭에 맞지 않는 값과 모르는 값은 기본값으로 떨어진다', () => {
    assert.equal(parseSlAddress('?tab=nope').tab, 'semantic');
    assert.equal(parseSlAddress('?tab=context&table=orders').table, '', 'Semantic Context 탭은 Model 을 열지 않는다');
    assert.equal(parseSlAddress('?tab=analytic').tab, 'semantic', '은퇴한 탭의 주소는 첫 탭으로 떨어진다');
    assert.equal(parseSlAddress('?tab=context&kind=table').kind, 'all', 'Semantic Context 탭에는 종류 거르기가 없다');
    assert.equal(parseSlAddress('?tab=context&item=x&sort=cites,desc').sort, '', '항목을 열면 목록의 정렬은 없다');
    assert.equal(openedKind(parseSlAddress('?tab=context&item=x')), 'context');
    assert.equal(parseSlAddress('?table=orders&column=x&vis=EXCLUDED').vis, 'all', 'Element 를 열면 Model 의 거르기는 없다');
    assert.equal(parseSlAddress('?tab=retrieval').tab, 'semantic', '걷어낸 Retrieval 탭의 옛 주소는 첫 탭으로 떨어진다');
    const doc = parseSlAddress('?tab=document&q=x&kind=table&table=orders');
    assert.equal(doc.tab, 'document');
    assert.equal(doc.q, '', 'Document 탭에는 검색어가 없다');
    assert.equal(doc.kind, 'all', 'Document 탭에는 종류 거르기가 없다');
    assert.equal(doc.table, '', 'Document 탭은 Model 을 열지 않는다');
    assert.equal(slAddress(doc), '?tab=document');
    assert.equal(openedKind(doc), 'overview');
    assert.equal(slAddress(parseSlAddress('?tab=drift&status=OPEN&kind=all')), '?tab=drift', '열린 Drift·전체 종류는 기본값이다');
    const drift = parseSlAddress('?tab=drift&status=nope&kind=table&q=x');
    assert.equal(drift.status, 'OPEN');
    assert.equal(drift.kind, 'all', 'Drift 탭의 종류는 Drift 의 종류다');
    assert.equal(drift.q, '', 'Drift 탭에는 검색어가 없다');
    assert.equal(parseSlAddress('?status=RESOLVED').status, 'OPEN', '상태 거르기는 Drift 탭의 것이다');
    assert.equal(parseSlAddress('?tab=drift&status=IGNORED').status, 'OPEN', '걷어낸 무시의 옛 주소는 열린 Drift 로 떨어진다');
    assert.equal(parseSlAddress('?kind=COLUMN_GONE').kind, 'all');
});

test('다른 것을 열 때 같은 탭의 검색어·거르기는 들고 가고, 탭을 옮기면 버린다', () => {
    const here = parseSlAddress('?table=orders&q=ord&kind=table&vis=EXCLUDED');
    assert.equal(openAddress(here, { tab: 'semantic', expression: 'paid_order' }), '?expression=paid_order&kind=table&q=ord');
    assert.equal(openAddress(here, { tab: 'context', item: '비정상 재고' }), '?tab=context&item=%EB%B9%84%EC%A0%95%EC%83%81+%EC%9E%AC%EA%B3%A0');
});
