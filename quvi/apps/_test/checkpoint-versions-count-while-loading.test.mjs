// Purpose: incident — 2026-12-03 Resources Version 변경 이력을 연 직후 1~2초 동안 건수가 「0 건」 이고 표는 머리줄만 서서 기록이
// 없는 것으로 읽혔다(#8895 UX-1203-03). 읽는 동안 건수 자리는 0 도 앞 조건의 건수도 아닌 원이고, 다 읽으면 건수로 바뀐다.
// web_quvi src/test/js/checkpoint-versions-count-while-loading.test.mjs 에서 옮김 — 흉내만 REST → 호스트의 tools/call(ReadResources area resourcesVersions).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, rv, resourcesVersionsPage } from './resources-versions-page.mjs';

// 목록 읽기를 붙잡아 두었다가 푼다 — 그 사이가 "읽는 동안" 이다.
const held = [];
rv.list = () => new Promise(resolve => held.push(() => resolve({ total: 3, items: [] })));

const { doc, screen } = await resourcesVersionsPage();
screen.open();
const tick = async () => { for (let i = 0; i < 5; i++) await new Promise(r => setTimeout(r, 0)); };
await tick();

const total = () => doc.querySelector('[data-cv="total"]');
const release = async () => { while (held.length) { held.splice(0).forEach(f => f()); await host.settle(); } };

test('처음 읽는 동안 건수 자리는 0 이 아니라 원이고, 다 읽으면 건수가 선다', async () => {
    assert.ok(total().querySelector('.loading-status--inline'), total().outerHTML);
    assert.notEqual(total().textContent.trim(), '0');
    await release();
    assert.equal(total().textContent.trim(), '3');
});

test('조건을 바꿔 다시 읽는 동안 앞 조건의 건수를 남기지 않는다', async () => {
    doc.querySelector('[data-cv="group"]').dispatchEvent({ type: 'change' });
    await tick();
    assert.ok(total().querySelector('.loading-status--inline'), total().outerHTML);
    await release();
    assert.equal(total().textContent.trim(), '3');
});
