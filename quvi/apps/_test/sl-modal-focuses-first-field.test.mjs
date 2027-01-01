// Purpose: incident — 2026-12 [+ 새 Branch] 창이 열려도 이름 칸에 초점이 가지 않아 열자마자 친 글자가 뒤의 연 단추로 가 사라졌다.
// 폼 창은 열리면 첫 칸에 초점을 두되, 고칠 수 없는 칸이나 칸이 아닌 것(여러 칸 고르기)에는 두지 않는다.
// web_quvi src/test/js/sl-modal-focuses-first-field.test.mjs 에서 옮김(경로만). 브라우저 없이 돈다: `node --test apps/_test/*.test.mjs`.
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

// 초점을 받은 칸의 name 을 모은다.
const focused = [];
const ElementProto = Object.getPrototypeOf(doc.createElement('div'));
ElementProto.focus = function () { focused.push(this.getAttribute('name')); };

function open(fields) {
    focused.length = 0;
    return SlModal.show({ title: 'New', fields, onSave: async () => {} });
}

test('열리면 첫 칸에 초점이 간다', () => {
    open([{ name: 'branchName', label: 'Name', value: '' }, { name: 'message', label: 'Message', type: 'textarea', value: '' }]);
    assert.deepEqual(focused, ['branchName']);
});

test('첫 칸이 읽기 전용이거나 못 쓰면 초점을 두지 않는다', () => {
    open([{ name: 'a', label: 'A', value: 'x', readonly: true }, { name: 'b', label: 'B', value: '' }]);
    assert.deepEqual(focused, []);
    open([{ name: 'a', label: 'A', value: 'x', disabled: true }, { name: 'b', label: 'B', value: '' }]);
    assert.deepEqual(focused, []);
});

test('여러 칸 고르기가 첫 칸이면 이름 붙은 칸이 없어 초점을 두지 않는다', () => {
    open([{ name: 'cols', label: 'Cols', type: 'selectlist', options: ['a'], value: '' }, { name: 'b', label: 'B', value: '' }]);
    assert.deepEqual(focused, []);
});
