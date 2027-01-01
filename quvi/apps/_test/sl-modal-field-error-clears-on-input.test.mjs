// Purpose: incident — 2026-12 [+ 새 Branch] 창에서 이름을 비워 저장해 '이름을 적어 주세요' 가 선 뒤 이름을 적어도 그 오류 줄이 저장을 다시 누를
// 때까지 남아, 이미 고친 칸 아래에서 아직 막힌 줄로 읽혔다(칸에는 테두리도 없었다). 저장이 칸을 짚어 거절하면 그 칸에 표시가 서고,
// 그 칸에 글이 들어오면 표시와 오류 줄이 함께 걷힌다. 칸을 짚지 않은 거절은 칸을 고쳐도 남는다.
// 오류 줄이 본문 끝에 서면 저장 단추가 37px 내려갔다 걷히며 올라가, 보이던 자리를 눌러도 빈 곳이었다 — 줄은 바닥 줄에 선다.
// web_quvi src/test/js/sl-modal-field-error-clears-on-input.test.mjs 에서 옮김(경로만). 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };
globalThis.DOMUtils = { escapeHtml: s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;') };
globalThis.ICONS = new Proxy({}, { get: () => '' });
globalThis.ConfirmDialog = { discard: async () => true };

const { SlModal } = await import('../admin/core/sl-modal.js');
const tick = () => new Promise(r => setTimeout(r, 0));

function open(onSave) {
    return SlModal.show({
        title: 'New',
        fields: [{ name: 'branchName', label: 'Name', value: '' }, { name: 'message', label: 'Message', value: '' }],
        onSave
    });
}

const save = async modal => { await doc.dispatch('click', modal.querySelector('.gm-save-btn')); await tick(); };
const fieldOf = (modal, name) => modal.querySelector(`[name="${name}"]`);

function refuseWith(field) {
    return async () => {
        const err = new Error('name required');
        if (field) err.field = field;
        throw err;
    };
}

test('칸을 짚은 거절은 그 칸에 표시를 세우고 오류 줄을 띄운다', async () => {
    const modal = open(refuseWith('branchName'));
    await save(modal);

    assert.ok(!modal.querySelector('.gm-save-error').hidden);
    assert.ok(fieldOf(modal, 'branchName').closest('.modal__field').classList.contains('modal__field--error'));
    assert.equal(fieldOf(modal, 'branchName').getAttribute('aria-invalid'), 'true');
    assert.equal(fieldOf(modal, 'message').getAttribute('aria-invalid'), null);
});

test('짚은 칸에 글이 들어오면 표시와 오류 줄이 함께 걷힌다', async () => {
    const modal = open(refuseWith('branchName'));
    await save(modal);

    const input = fieldOf(modal, 'branchName');
    input.value = 'user1/fix';
    await doc.dispatch('input', input);

    assert.ok(modal.querySelector('.gm-save-error').hidden);
    assert.ok(!input.closest('.modal__field').classList.contains('modal__field--error'));
    assert.equal(input.getAttribute('aria-invalid'), null);
});

test('다른 칸을 고치는 것은 짚은 칸의 오류를 걷지 않는다', async () => {
    const modal = open(refuseWith('branchName'));
    await save(modal);

    const other = fieldOf(modal, 'message');
    other.value = 'note';
    await doc.dispatch('input', other);

    assert.ok(!modal.querySelector('.gm-save-error').hidden);
    assert.equal(fieldOf(modal, 'branchName').getAttribute('aria-invalid'), 'true');
});

test('칸을 짚지 않은 거절은 칸을 고쳐도 남는다', async () => {
    const modal = open(refuseWith(null));
    await save(modal);

    const input = fieldOf(modal, 'branchName');
    input.value = 'user1/fix';
    await doc.dispatch('input', input);

    assert.ok(!modal.querySelector('.gm-save-error').hidden);
});

test('거절 줄은 저장 단추와 같은 바닥 줄에 서서 줄이 서고 걷혀도 단추가 움직이지 않는다', async () => {
    const modal = open(refuseWith('branchName'));
    await save(modal);

    const footer = modal.querySelector('.modal__footer');
    assert.ok(footer.contains(modal.querySelector('.gm-save-error')));
    assert.ok(!modal.querySelector('.modal__body').contains(modal.querySelector('.gm-save-error')));
});
