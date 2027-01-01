// Purpose: incident — 2026-11 코드 리뷰(#8469): Agent 'Custom' 탭에서 custom context 가 하나도 없는 Branch 에 첫 Memory 를 만들면
// 왼쪽 목록에는 새 Memory 가 섰는데 판은 '아직 custom context 가 없습니다' 로 남았다. 다시 그릴 때 연 탭이 없으면 처음 열 때처럼 fallback 을 연다.
// web_quvi framed-list-opens-first-after-empty 의 사본 — 틀은 앱의 shared/framed-list.js 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { agentPage } from './agent-page.mjs';

const { doc } = await agentPage({ markup: '<section id="host"></section>' });
const stored = new Map();
globalThis.localStorage = { getItem: k => (stored.has(k) ? stored.get(k) : null), setItem: (k, v) => stored.set(k, String(v)) };

const { framedList } = await import('../admin/shared/framed-list.js');

let rows = [];
const list = framedList({
    host: doc.getElementById('host'),
    key: 'Custom',
    idPrefix: 't',
    storageKey: 't.open',
    navOpenKey: 't.navOpen',
    title: 'Custom',
    searchLabel: 'Filter',
    emptyText: 'EMPTY',
    noMatchText: 'NO MATCH',
    groups: () => [{ label: 'Memory', items: rows.map(r => ({ id: r.id, label: r.title })) }].filter(g => g.items.length),
    exists: id => rows.some(r => r.id === String(id)),
    renderItem: (id, pane) => { pane.innerHTML = `<p data-shown="${id}">${rows.find(r => r.id === String(id)).title}</p>`; },
    labels: { close: name => 'close ' + name, closeDirty: name => 'closeDirty ' + name }
});
const pane = () => doc.getElementById('tCustomPane');
const first = () => (rows[0] ? rows[0].id : null);

test('빈 목록에 첫 항목이 생긴 뒤 다시 그리면 판은 그 항목을 연다', async () => {
    await list.render(first());
    assert.ok(pane().querySelector('.empty-state'), '처음엔 빈 판');

    rows = [{ id: '7', title: 'ui-review' }];
    await list.render(first());
    assert.equal(list.active(), '7');
    assert.ok(pane().querySelector('[data-shown="7"]'), '새 항목이 판에 선다');
    assert.equal(pane().querySelector('.empty-state'), null);
});

test('연 탭의 항목이 지워져 남은 탭이 없으면 남은 첫 항목을 연다', async () => {
    rows = [{ id: '7', title: 'ui-review' }, { id: '8', title: 'second' }];
    await list.render(first());
    assert.equal(list.active(), '7');

    rows = [{ id: '8', title: 'second' }];
    await list.render(first());
    assert.equal(list.active(), '8');
    assert.ok(pane().querySelector('[data-shown="8"]'));
});

test('남은 항목이 없으면 빈 판이다', async () => {
    rows = [];
    await list.render(first());
    assert.equal(list.active(), null);
    assert.ok(pane().querySelector('.empty-state'));
});
