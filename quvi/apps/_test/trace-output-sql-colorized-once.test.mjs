// web_quvi src/test/js/trace-output-sql-colorized-once.test.mjs 의 사본 — 앱의 trace/generation-fields.js 를 본다.
// Purpose: incident — 2026-12-14, Trace 발화 상세에서 ExecuteSql 호출의 출력 탭을 열고 Node 상태 탭을 갔다 돌아오면 SQL 의 줄바꿈이
// 사라져 'cntFROM' 처럼 낱말이 붙었다(#10367). 출력 판이 칠한 SQL 칸을 판의 SQL 칠하기(trace-viewers.js)가 또 훑으면 칠한 칸의
// textContent 로 다시 칠한다. 출력 판이 칠한 SQL 칸은 칠했다는 표지(data-colorized)를 단다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.DOMUtils = { escapeHtml: (t) => String(t ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;') };
globalThis.I18n = { t: (key) => key };
// 칠하기는 토크나이저가 없으면 글자 그대로 둔다 — 빈 window 만 둔다.
globalThis.window = { addEventListener() {} };

const { renderOutput } = await import('../admin/trace/generation-fields.js');

test('출력 판이 칠하는 SQL 칸은 칠했다는 표지를 단다', () => {
    const sqlBlock = {
        attrs: {},
        textContent: 'SELECT 1 AS cnt\nFROM t',
        classList: { remove() {}, add() {} },
        setAttribute(k, v) { this.attrs[k] = v; },
    };
    const stub = { querySelectorAll: (sel) => (sel === '.hd-sql-block' ? [sqlBlock] : []), querySelector: () => ({}), addEventListener: () => {}, nextElementSibling: {} };
    const viewer = { dataset: {}, insertAdjacentHTML() {}, previousElementSibling: stub };
    const output = { finishReason: 'TOOL_CALLS', toolCalls: [{ name: 'ExecuteSql', arguments: { sql: sqlBlock.textContent } }] };

    renderOutput(viewer, JSON.stringify(output));

    assert.equal(sqlBlock.attrs['data-colorized'], 'true');
});
