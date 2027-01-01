// Purpose: invariant — 암호화 미리보기 창은 닫으려는 손짓에만 닫힌다: 위 층이 먼저 먹은 Esc 와 안에서 누른 끌기를 배경에서 뗀 click 은
// 창을 그대로 두고, X · 닫기 · Esc · 배경을 누르고 뗀 click 은 창을 떼며 Esc 손잡이도 남기지 않는다.
// Rule: UX-I25
// web_quvi src/test/js/enc-preview-dismiss.test.mjs 에서 옮김 — 흉내만 REST(previewEnc) → 호스트의 tools/call(PreviewEncryption).
// SQL 편집기를 떼는지 세던 줄은 뺐다 — 앱의 SQL 칸은 편집기를 싣지 않는 글 칸이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { versionsPage } from './versions-page.mjs';

const doc = await versionsPage({ markup: '', t: (key, ...args) => [key, ...args].join(' ') });
Object.getPrototypeOf(doc.createElement('div')).scrollIntoView ||= function () {};

const { EncPreview } = await import('../admin/sections/enc-preview.js');

host.reads.PreviewEncryption = () => ({ proxy: true, columns: [], cases: [] });

const tick = async (n = 5) => { for (let i = 0; i < n; i++) await new Promise(r => setTimeout(r, 0)); };

async function open() {
    host.calls.length = 0;
    EncPreview.show({ tableId: 9, name: 'orders' });
    const modal = doc.body.children[doc.body.children.length - 1];
    await tick();
    return { modal, isOpen: () => doc.contains(modal) };
}

function assertClosed(m) {
    assert.ok(!m.isOpen(), 'closed');
    assert.equal((doc.listeners.keydown || []).length, 0, 'no Esc handler left on the document');
}

test('열자마자 Gold SQL 표본으로 PreviewEncryption 을 한 번 부른다', async () => {
    const m = await open();
    assert.deepEqual(host.readCalls.filter(c => c.name === 'PreviewEncryption').map(c => c.arguments), [{ tableId: 9 }]);
    await doc.dispatch('click', m.modal.querySelector('.modal__close'));
});

test('위 층이 먼저 먹은 Esc 와 안에서 누른 끌기를 배경에서 뗀 click 은 창을 닫지 않는다', async () => {
    const m = await open();
    const sql = m.modal.querySelector('#encSqlInput');

    await doc.dispatch('keydown', sql, { key: 'Escape', defaultPrevented: true });
    assert.ok(m.isOpen(), 'Esc taken by a layer above — still open');

    await doc.dispatch('mousedown', sql);
    await doc.dispatch('click', m.modal);
    assert.ok(m.isOpen(), 'selection drag released on the backdrop — still open');

    await doc.dispatch('keydown', sql, { key: 'Escape' });
    assertClosed(m);
});

for (const [name, gesture] of [
    ['X', m => doc.dispatch('click', m.modal.querySelector('.modal__close'))],
    ['닫기', m => doc.dispatch('click', m.modal.querySelector('.modal__footer-left .access-rule-close-btn'))],
    ['배경', async m => { await doc.dispatch('mousedown', m.modal); await doc.dispatch('click', m.modal); }]
]) {
    test(`${name}: 창을 떼고 Esc 손잡이를 남기지 않는다`, async () => {
        const m = await open();
        await gesture(m);
        assertClosed(m);
    });
}
