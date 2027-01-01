// Purpose: refactor-safety — Semantic Layer 화면은 컬럼의 물리 타입 뒤에 Display Type 이 있으면 "물리 → 표시" 로 보이고,
// 없으면 물리 타입만 보인다. 컬럼 목록 칸과 컬럼 상세 머리가 이 한 함수를 쓴다.
// Rule: SL-IDT1
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
doc.readyState = 'complete';
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.location = { search: '', pathname: '/semantic-layer' };
globalThis.I18n = { t: key => key };
globalThis.DOMUtils = { escapeHtml: s => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;') };

const { typeWithDisplay } = await import('../admin/explorer/sl-explorer.js');

test('Display Type 이 있으면 물리 타입 뒤에 화살표로 잇는다', () => {
    assert.equal(typeWithDisplay({ type: 'NUMBER', displayType: 'varchar' }), 'NUMBER → varchar');
});

test('Display Type 이 없으면 물리 타입만 보인다', () => {
    assert.equal(typeWithDisplay({ type: 'NUMBER', displayType: null }), 'NUMBER');
    assert.equal(typeWithDisplay({ type: 'NUMBER', displayType: '' }), 'NUMBER');
});

test('값은 이스케이프해서 낸다', () => {
    assert.equal(typeWithDisplay({ type: 'A<b>', displayType: 'x&y' }), 'A&lt;b&gt; → x&amp;y');
});
