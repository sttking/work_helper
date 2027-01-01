// Purpose: incident — Semantic Column 읽기가 실패하면 Column 페이지는 읽는 중에서 멈췄고 rejection 은 처리되지 않았으며,
// navigator 는 그릴 때마다 같은 요청을 되풀이했다(#7279). 실패는 까닭과 함께 말하고 자동으로 다시 요청하지 않는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call 로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const doc = await explorerPage();
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

let columnCalls = 0;
host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, name: 'orders', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => { columnCalls++; return host.toolError('boom'); };
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });
host.reads.GetReferenceGraph = () => host.pending();

SlExplorer.mount();
const tick = () => host.settle();
const detail = () => doc.querySelector('#slDetailInner').innerHTML;

test('Column 페이지는 읽기에 실패하면 읽는 중이 아니라 까닭과 함께 못 받았다고 말한다', async () => {
    await SlExplorer.load(1);
    go('?table=orders&column=id', true);
    await tick();
    assert.match(detail(), /common\.loadFailed: boom/);
    assert.doesNotMatch(detail(), /common\.loading/);
});

test('실패한 Model 의 Element 는 navigator 가 다시 그려도 되풀이해 요청하지 않는다', async () => {
    columnCalls = 0;
    await SlExplorer.load(1);
    go('?table=orders', true);
    await tick();
    const after = columnCalls;
    assert.ok(after >= 1);
    // 검색 입력은 navigator 만 다시 그린다.
    const search = doc.querySelector('#slNavSearch');
    for (let i = 0; i < 3; i++) {
        search.dispatchEvent({ type: 'input' });
        await new Promise(r => setTimeout(r, 250));
        await tick();
    }
    assert.equal(columnCalls, after);
});
