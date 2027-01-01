// Purpose: invariant — Version 화면의 diff 항목 이름은 그 항목의 Semantic Layer 탐색기 page 로 간다. Model·Element 는
// diff 가 물리 table 로 짚어도 변경 뒤 version 의 Model 이름으로 열린다.
// 지워진 항목과 하나로 못 짚는 항목은 주소가 없다(엉뚱한 것을 열지 않는다).
// web_quvi src/test/js/version-diff-links.test.mjs 에서 그대로 옮김(경로만).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { explorerHref, needsTargetIndex } from '../admin/version/diff-links.js';
import { parseSlAddress } from '../admin/explorer/sl-address.js';

const target = {
    models: [
        { name: 'Customer', tableName: 'TB_CUST', universeSourceId: 1, schemaName: 'dw' },
        { name: 'Account', tableName: 'tb_acct', universeSourceId: 1 },
        { name: 'Account (mart)', tableName: 'tb_acct', universeSourceId: 2 },
        { name: 'Txn A', tableName: 'tb_txn', universeSourceId: 1, schemaName: 'a' },
        { name: 'Txn B', tableName: 'tb_txn', universeSourceId: 1, schemaName: 'b' },
    ],
};

function opened(href) {
    assert.ok(href && href.startsWith('/admin/semantic-layer?'), href);
    return parseSlAddress(href.slice('/admin/semantic-layer'.length));
}

test('Expression·Join 은 이름 그대로 열린다 — 목록 없이도', () => {
    assert.equal(opened(explorerHref({ category: 'expression', name: 'net_sales', status: 'MODIFIED' }, null)).expression, 'net_sales');
    assert.equal(opened(explorerHref({ category: 'join', name: 'cust_acct', status: 'ADDED' }, null)).join, 'cust_acct');
});

test('Model·Element 는 diff 의 table 을 변경 뒤 version 의 Model 이름으로 바꿔 연다', () => {
    const m = opened(explorerHref({ category: 'table', name: 'tb_cust', status: 'MODIFIED', sourceId: 1 }, target));
    assert.equal(m.table, 'Customer');
    const e = opened(explorerHref({ category: 'column', name: 'tb_acct.acct_no', status: 'ADDED', sourceId: 2 }, target));
    assert.deepEqual([e.table, e.column], ['Account (mart)', 'acct_no']);
    assert.equal(opened(explorerHref({ category: 'table', name: 'tb_txn', status: 'MODIFIED', sourceId: 1, schemaName: 'b' }, target)).table, 'Txn B');
});

test('지워진 항목·못 짚는 항목·목록 없는 Model 은 주소가 없다', () => {
    assert.equal(explorerHref({ category: 'expression', name: 'old', status: 'DELETED' }, target), null);
    assert.equal(explorerHref({ category: 'table', name: 'tb_cust', status: 'DELETED', sourceId: 1 }, target), null);
    assert.equal(explorerHref({ category: 'table', name: 'tb_txn', status: 'MODIFIED', sourceId: 1 }, target), null);
    assert.equal(explorerHref({ category: 'table', name: 'tb_gone', status: 'ADDED', sourceId: 1 }, target), null);
    assert.equal(explorerHref({ category: 'table', name: 'tb_cust', status: 'ADDED', sourceId: 1 }, null), null);
    assert.equal(explorerHref({ category: 'column', name: 'nodot', status: 'ADDED' }, target), null);
    assert.equal(explorerHref({ category: 'prompt', name: 'seed', status: 'MODIFIED' }, target), null);
});

test('목록은 지워지지 않은 Model·Element 가 있을 때만 읽는다', () => {
    assert.equal(needsTargetIndex({ category: 'table', status: 'MODIFIED' }), true);
    assert.equal(needsTargetIndex({ category: 'column', status: 'DELETED' }), false);
    assert.equal(needsTargetIndex({ category: 'expression', status: 'ADDED' }), false);
});
