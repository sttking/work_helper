// web_quvi src/test/js/trace-output-empty-stop.test.mjs 의 사본 — 앱의 trace/generation-fields.js 를 본다.
// Purpose: incident — 2026-12-10, Trace 발화 상세에서 응답 오류로 다시 부른 node 의 시도 탭을 하나씩 눌러도 출력 판이 모두
// 초록 '응답 완료' 였다(#9860). 말 없이 멈춘 응답(빈 STOP)이 끝난 까닭만으로 성공처럼 그려졌다. 빈 STOP 은 '빈 응답' 이고,
// 오류가 함께 적힌 호출은 그 오류가 판정이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.DOMUtils = { escapeHtml: (t) => String(t ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;') };
globalThis.I18n = { t: (key) => key };

const { renderOutput } = await import('../admin/trace/generation-fields.js');

// renderOutput 이 viewer 앞에 세운 머리글(판정 줄) — DOM 없이 넣은 HTML 만 받아 둔다.
function verdictOf(output, failure) {
    const stub = { querySelectorAll: () => [], querySelector: () => ({}), addEventListener: () => {}, nextElementSibling: {} };
    const viewer = { dataset: {}, html: '', insertAdjacentHTML(_, html) { this.html += html; }, previousElementSibling: stub };
    renderOutput(viewer, JSON.stringify(output), failure);
    const m = viewer.html.match(/<span class="hd-po__verdict"[^>]*>(.*?)<\/span><div class="segmented/);
    return m ? m[1] : viewer.html;
}

test('말 없이 멈춘 응답은 응답 완료가 아니라 빈 응답이다', () => {
    for (const content of [undefined, '', '   ']) {
        const v = verdictOf({ finishReason: 'STOP', content, thinking: 'only thinking' });
        assert.match(v, /status-badge--warning[^>]*>trace\.detail\.output\.verdict\.empty</);
        assert.doesNotMatch(v, /verdict\.stop/);
    }
});

test('글을 낸 STOP 은 응답 완료다', () => {
    assert.match(verdictOf({ finishReason: 'STOP', content: '답' }),
        /status-badge--success[^>]*>trace\.detail\.output\.verdict\.stop</);
});

test('오류가 적힌 호출은 빈 STOP 이어도 응답 오류가 판정이다', () => {
    const v = verdictOf({ finishReason: 'STOP', content: '' }, 'Error: LLM이 tool 없이 STOP으로 종료했지만 content가 비어 있음');
    assert.match(v, /status-badge--error[^>]*>trace\.detail\.output\.verdict\.failed</);
});
