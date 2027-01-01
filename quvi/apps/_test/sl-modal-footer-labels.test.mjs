// Purpose: invariant — 폼 창의 바닥 단추는 아이콘만이 아니라 글자를 단다.
// web_quvi src/test/js/sl-modal-footer-labels.test.mjs 에서 옮김(경로만) — 'DB에서 가져오기' 창의 줄은 뺐다(가져오기는 채팅으로 가 앱에
// 없다).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };
globalThis.ICONS = new Proxy({}, { get: () => '<svg></svg>' });
globalThis.SemanticUtils = { showAlert() {} };
globalThis.InfoTip = { html: () => '', htmlRaw: () => '' };
globalThis.DOMUtils = { escapeHtml: s => String(s ?? '') };
const ElementProto = Object.getPrototypeOf(doc.createElement('div'));
Object.defineProperty(ElementProto, 'style', { get() { return (this._style ||= {}); }, configurable: true });

const { SlModal } = await import('../admin/core/sl-modal.js');

const topModal = () => doc.body.children[doc.body.children.length - 1];

test('폼 창의 저장·취소 단추는 글자를 단다', () => {
    SlModal.show({ title: 't', fields: [{ name: 'a', label: 'A' }], onSave: async () => {} });
    const footer = topModal().querySelector('.modal__footer');
    assert.match(footer.querySelector('.gm-save-btn').textContent, /semantic_layer\.common\.save/);
    assert.match(footer.querySelector('.gm-cancel-btn').textContent, /semantic_layer\.common\.cancel/);
});
