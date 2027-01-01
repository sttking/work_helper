// web_quvi src/test/js/trace-answer-markdown.test.mjs 의 사본 — 앱의 trace/trace-answer.js 를 본다.
// Purpose: refactor-safety — 발화 상세의 답 칸은 사용자가 받은 답을 채팅처럼 markdown 으로 그린다(input → output): 답 속 표는
// 세로줄·'---' 원문이 아니라 표로 서고, [원문] 을 누르면 받은 글자가 그대로 보인다. 글뿐인 답에는 [원문] 이 없다. 앱이 marked 와 공용
// 안전 설정을 화면보다 먼저 싣지 않으면 답은 말없이 글자로 남으므로 그것도 본다. 앱은 한 문서라 이 화면의 설정(줄바꿈 유지·취소선
// 끔)이 공용 marked(Semantic Context 본문)로 번지지 않는지도 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
Object.assign(globalThis, { document: doc, I18n: { t: (key) => key } });
globalThis.window = globalThis;
await import('../admin/shared/escape.js');
await import('../admin/shared/vendor/marked.min.js');
await import('../admin/shared/markdown.js');
const { TraceAnswer } = await import('../admin/trace/trace-answer.js');

function mountAnswer(answer) {
    doc.body.innerHTML = '<div class="hd-answer__row"><span class="hd-answer__label">A</span>'
        + '<span class="hd-answer__body" data-trace-answer></span></div>';
    const source = doc.querySelector('[data-trace-answer]');
    source.textContent = answer;
    TraceAnswer.init(doc.body);
    const row = doc.querySelector('.hd-answer__row');
    return { row, source, drawn: row.querySelector('.hd-answer__md'), toggle: row.querySelector('.hd-answer__source-toggle') };
}

const TABLE_ANSWER = '지역별 매출입니다.\n\n| 지역 | 매출 |\n|---|---|\n| 서울 | 120 |\n| 부산 | 80 |';

test('답 속 markdown 표는 표로 그려지고 원문은 감춰진다', () => {
    const { source, drawn, toggle } = mountAnswer(TABLE_ANSWER);
    assert.ok(drawn, '그린 답이 없다');
    assert.equal(drawn.querySelectorAll('tr').length, 3);
    assert.ok(!drawn.textContent.includes('---') && !drawn.textContent.includes('|'), drawn.innerHTML);
    assert.ok(source.hidden);
    assert.ok(!drawn.hidden);
    assert.ok(toggle && !toggle.hidden);
});

test('[원문] 을 누르면 받은 글자가 보이고, 다시 누르면 그린 답으로 돌아온다', async () => {
    const { source, drawn, toggle } = mountAnswer(TABLE_ANSWER);
    await toggle.click();
    assert.equal(toggle.getAttribute('aria-pressed'), 'true');
    assert.ok(!source.hidden && drawn.hidden);
    assert.equal(source.textContent, TABLE_ANSWER);
    await toggle.click();
    assert.equal(toggle.getAttribute('aria-pressed'), 'false');
    assert.ok(source.hidden && !drawn.hidden);
});

test('글뿐인 답은 그린 모양이 원문과 같아 [원문] 없이 글자 그대로 둔다', () => {
    const { source, drawn, toggle } = mountAnswer('첫 줄\n둘째 줄');
    assert.equal(drawn, null);
    assert.equal(toggle, null);
    assert.ok(!source.hidden);
});

test('답 속 raw HTML 은 실행되지 않고 글자로 보인다', () => {
    const { drawn } = mountAnswer('**합계** <img src=x onerror=alert(1)>');
    assert.ok(drawn);
    assert.ok(!drawn.querySelector('img'), drawn.innerHTML);
    assert.ok(drawn.innerHTML.includes('&lt;img'), drawn.innerHTML);
});

test('이 화면의 줄바꿈·취소선 설정은 공용 marked 로 번지지 않는다', () => {
    mountAnswer(TABLE_ANSWER);
    assert.equal(window.marked.parse('a\nb').includes('<br>'), false);
    assert.match(window.marked.parse('~~x~~'), /<del>x<\/del>/);
});

test('앱은 marked 와 공용 안전 설정을 화면 모듈보다 먼저 싣는다', () => {
    const app = fs.readFileSync(new URL('../admin/app.js', import.meta.url), 'utf8');
    const marked = app.indexOf("import './shared/vendor/marked.min.js'");
    const secure = app.indexOf("import './shared/markdown.js'");
    const screens = app.indexOf("from './registry.js'");
    assert.ok(marked >= 0 && secure > marked && screens > secure);
});
