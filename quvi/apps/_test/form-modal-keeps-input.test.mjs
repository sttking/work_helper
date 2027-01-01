// Purpose: invariant — 편집 모달은 사람이 뜻한 때만 닫힌다: 고친 값을 든 채 Esc 를 누르면 버리겠다고 답하기 전까지 닫히지 않고,
// 손대지 않았으면 곧바로 닫히며, 저장이 거절되면 친 값과 사유를 든 채 열려 있고, 안에서 누른 끌기를 배경에서 떼도 닫히지 않는다.
// web_quvi src/test/js/form-modal-keeps-input.test.mjs 에서 옮김(경로와 전역만 — 앱의 formModal 은 shared/ops-common.js).
// 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.CSS = { escape: s => String(s) };
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
globalThis.InfoTip = { html: () => '' };

let pendingAnswer = null;
let asked = 0;
globalThis.ConfirmDialog = {
    discard() {
        asked++;
        return new Promise(resolve => { pendingAnswer = resolve; });
    }
};
await import('../admin/shared/escape.js');
await import('../admin/shared/dom-utils.js');
await import('../admin/shared/loading.js');

const { formModal } = await import('../admin/shared/ops-common.js');

const FIELDS = [{ key: 'name', label: 'Name', type: 'text' }, { key: 'body', label: 'Body', type: 'textarea' }];
const tick = () => new Promise(r => setTimeout(r, 0));

function open(extra = {}) {
    let settled = false;
    let value;
    const done = formModal({ title: 'Edit', fields: FIELDS, values: { name: 'orders', body: 'x' }, ...extra })
        .then(v => { settled = true; value = v; });
    const overlay = doc.body.children[doc.body.children.length - 1];
    return {
        overlay,
        input: overlay.querySelector('[data-field="name"]'),
        settled: () => settled,
        value: () => value,
        done,
        isOpen: () => doc.contains(overlay)
    };
}

// 기다리지 않는다 — 고친 모달의 Esc 는 확인의 답을 기다리는 동안 끝나지 않는다.
const esc = overlay => { doc.dispatch('keydown', overlay.querySelector('[data-field="name"]'), { key: 'Escape' }); return tick(); };

test('고친 값을 든 채 Esc 를 누르면 버리겠다고 답하기 전까지 닫히지 않는다', async () => {
    asked = 0;
    const m = open();
    m.input.value = 'orders_v2';
    await esc(m.overlay);
    await tick();
    assert.equal(asked, 1);
    assert.ok(m.isOpen(), 'answered nothing yet — still open');

    pendingAnswer(false);
    await tick();
    assert.ok(m.isOpen(), 'kept editing — still open');
    assert.equal(m.input.value, 'orders_v2');

    await esc(m.overlay);
    pendingAnswer(true);
    await m.done;
    assert.ok(!m.isOpen());
    assert.equal(m.value(), null);
});

test('손대지 않은 모달은 Esc 에 묻지 않고 닫힌다', async () => {
    asked = 0;
    const m = open();
    await esc(m.overlay);
    await m.done;
    assert.equal(asked, 0);
    assert.ok(!m.isOpen());
    assert.equal(m.value(), null);
});

test('다른 창이 먼저 먹은 Esc 로는 닫히지 않는다', async () => {
    const m = open();
    await doc.dispatch('keydown', m.input, { key: 'Escape', defaultPrevented: true });
    await tick();
    assert.ok(m.isOpen());
    await doc.dispatch('click', m.overlay.querySelector('[data-act="cancel"]'));
    await m.done;
});

test('저장이 거절되면 친 값과 사유를 든 채 열려 있고, 다시 저장해 성공해야 닫힌다', async () => {
    let calls = 0;
    const m = open({
        save: async values => {
            calls++;
            if (calls === 1) throw new Error('name taken');
            return { id: 7, ...values };
        }
    });
    m.input.value = 'orders_v2';
    await doc.dispatch('click', m.overlay.querySelector('[data-act="submit"]'));
    await tick();
    assert.ok(m.isOpen(), 'refused save — still open');
    assert.equal(m.input.value, 'orders_v2');
    const message = m.overlay.querySelector('[data-test-result]');
    assert.ok(!message.hidden);
    assert.match(message.textContent, /name taken/);
    assert.ok(!m.overlay.querySelector('[data-act="submit"]').disabled, 'save is pressable again');

    await doc.dispatch('click', m.overlay.querySelector('[data-act="submit"]'));
    await m.done;
    assert.ok(!m.isOpen());
    assert.deepEqual(m.value(), { name: 'orders_v2', body: 'x' });
});

test('Branch 대화상자를 닫은 저장은 사유 없이 열려 있다', async () => {
    const m = open({ save: async () => { throw Object.assign(new Error('cancelled'), { notified: true }); } });
    m.input.value = 'orders_v2';
    await doc.dispatch('click', m.overlay.querySelector('[data-act="submit"]'));
    await tick();
    assert.ok(m.isOpen());
    assert.ok(m.overlay.querySelector('[data-test-result]').hidden);
    assert.equal(m.input.value, 'orders_v2');
    m.input.value = 'orders';
    await esc(m.overlay);
    await m.done;
});

test('안에서 누른 끌기를 배경에서 떼면 닫히지 않고, 배경을 누르고 떼야 닫힌다', async () => {
    const m = open();
    await doc.dispatch('mousedown', m.input);
    await doc.dispatch('click', m.overlay);
    await tick();
    assert.ok(m.isOpen(), 'selection drag released on the backdrop — still open');

    await doc.dispatch('mousedown', m.overlay);
    await doc.dispatch('click', m.overlay);
    await m.done;
    assert.ok(!m.isOpen());
});
