// web_quvi src/test/js/trace-fields-viewer-kept.test.mjs 의 사본 — 앱의 trace/generation-fields.js 를 본다.
// Purpose: incident — 2026-11-05, Trace 발화 상세의 프롬프트 '필드별' 보기에서 System prompt·Tools·Response format 을 펼치면
// 본문 대신 '-' 만 보였다. 필드별 보기가 채운 .hd-prompt-viewer 를 renderViewers 의 prompt viewer 패스가 data-text 없이 다시 그려
// 덮었다. 필드별 보기가 그리는 본문 상자는 모두 이미 그려졌다는 표지(data-rendered)를 단다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.DOMUtils = { escapeHtml: (t) => String(t ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;') };
globalThis.I18n = { t: (key) => key };

const { renderGenerationFields } = await import('../admin/trace/generation-fields.js');

test('필드별 보기가 그린 prompt viewer 는 모두 data-rendered 를 달고 본문을 담는다', () => {
    const el = { innerHTML: '', closest: () => null, querySelector: () => null };
    renderGenerationFields(el, {
        systemPrompt: 'SYSTEM BODY',
        messages: [],
        tools: [{ name: 'ExecuteSql', description: 'TOOL BODY', parameters: { type: 'object' } }],
        responseFormat: { name: 'answer', schema: { type: 'object', title: 'RF BODY' } },
    }, 'structured');

    const viewers = el.innerHTML.match(/<div class="hd-prompt-viewer[^"]*"[^>]*>/g) || [];
    assert.equal(viewers.length, 3);
    viewers.forEach(tag => assert.match(tag, /data-rendered="true"/));
    for (const body of ['SYSTEM BODY', 'TOOL BODY', 'RF BODY']) assert.ok(el.innerHTML.includes(body), body);
});
