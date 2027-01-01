// Purpose: incident — 참조 그래프를 못 받으면 편집 화면의 참조 칸이 끝없이 "SQL 참조를 읽는 중…" 으로 남았고
// console 에도 아무것도 없었다(#2551). 못 받은 것은 읽는 중과 다르게, 까닭과 함께 말한다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 읽기는 REST 대신 호스트의 tools/call 로 흉내 낸다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { explorerPage } from './explorer-page.mjs';

const warned = [];
console.warn = (...args) => { warned.push(args); };

const doc = await explorerPage();
const { SlExplorer, go } = await import('../admin/explorer/sl-explorer.js');

host.reads.ListSemanticTables = () => ({ tables: [{ tableId: 3, name: 'orders', visibility: 'INCLUDED' }] });
host.reads.ListSemanticColumns = () => ({ columns: [] });
host.reads.ListExpressions = () => ({ expressions: [] });
host.reads.ListJoins = () => ({ joins: [] });

SlExplorer.mount();
const tick = () => host.settle();
// 참조 그래프가 서는 칸 — 개요는 지도 카드, Semantic Table 페이지는 Join 카드다.
const graphSpot = () => (doc.querySelector('.sl-card--graph')
    || doc.querySelectorAll('.sl-card').find(c => c.querySelector('.card__title').textContent === 'semantic_layer.explorer.kind.joins')).innerHTML;

test('그래프가 아직 오지 않았으면 읽는 중이라고 말한다', async () => {
    host.reads.GetReferenceGraph = () => host.pending();
    await SlExplorer.load(1);
    go('?table=orders', true);
    await tick();
    assert.match(graphSpot(), /common\.loading/);
    assert.doesNotMatch(graphSpot(), /common\.loadFailed/);
});

test('그래프를 못 받으면 읽는 중이 아니라 못 받았다고 까닭과 함께 말하고 console 에 남긴다', async () => {
    warned.length = 0;
    host.reads.GetReferenceGraph = () => host.toolError('boom');
    await SlExplorer.load(1);
    await tick();
    for (const address of ['?', '?table=orders']) {
        go(address, true);
        await tick();
        assert.match(graphSpot(), /common\.loadFailed: boom/, address);
        assert.doesNotMatch(graphSpot(), /common\.loading/, address);
    }
    assert.equal(warned.length, 1);
});

test('다시 읽으면 지난 실패를 지우고 읽는 중으로 돌아간다', async () => {
    host.reads.GetReferenceGraph = () => host.pending();
    await SlExplorer.load(1);
    go('?table=orders', true);
    await tick();
    assert.match(graphSpot(), /common\.loading/);
    assert.doesNotMatch(graphSpot(), /common\.loadFailed/);
});
