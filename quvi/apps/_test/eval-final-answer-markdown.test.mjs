// Purpose: refactor-safety — web_quvi eval-final-answer-markdown 이식. 결과 칸의 '최종 답변' 은 채팅처럼 markdown 으로 그린다
// (input → output): 굵게·백틱이 글자로 남지 않고, 답 속 raw HTML 은 공용 안전 설정대로 글자로 보인다. 앱이 공용 설정(shared/markdown.js)을
// 싣지 않으면 렌더러는 말없이 글자로 물러나므로, 앱이 그것을 싣는지도 함께 본다 — web_quvi 는 화면 bundle(scripts.html)을, 앱은 app.js 의
// import 를 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { evalPage } from './eval-page.mjs';

const ID = 7;

const { doc } = await evalPage({ address: '/admin/eval/cases', markup: '<div></div>' });
await import('../admin/shared/vendor/marked.min.js');
await import('../admin/shared/markdown.js');
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');

function answerHtml(finalAnswer) {
    doc.body.innerHTML =
        `<div id="eval-detail-${ID}" class="hidden">` +
            `<textarea id="eval-gold-sql-data-${ID}" class="hidden">g</textarea>` +
            `<div id="eval-status-slot-${ID}"></div><div id="eval-time-slot-${ID}"></div>` +
            `<div id="eval-pred-slot-${ID}"></div><div id="eval-pred-error-${ID}"></div>` +
            `<div id="eval-eval-slot-${ID}"></div>` +
        `</div>`;
    Renderer.renderRow(ID, { overallPassed: true, predSql: 'select 1', finalAnswer });
    const body = doc.getElementById(`eval-eval-slot-${ID}`).querySelector('.eval__final-answer-body');
    assert.ok(body, '최종 답변 칸이 없다');
    return body.innerHTML;
}

test('굵게와 백틱은 표시로 그려지고 글자로 남지 않는다', () => {
    const html = answerHtml('**합계**는 `SALES_TBL` 과 `CUST_TBL` 을 이어 구했습니다.');
    assert.match(html, /<strong>합계<\/strong>/);
    assert.match(html, /<code>SALES_TBL<\/code>/);
    assert.match(html, /<code>CUST_TBL<\/code>/);
    assert.ok(!html.includes('**') && !html.includes('`'), html);
});

test('한 줄 바꿈은 채팅처럼 줄바꿈으로 남는다', () => {
    assert.match(answerHtml('첫 줄\n둘째 줄'), /첫 줄<br\s*\/?>\s*둘째 줄/);
});

test('답 속 raw HTML 은 실행되지 않고 글자로 보인다', () => {
    const html = answerHtml('앞 <img src=x onerror=alert(1)> 뒤');
    assert.ok(!/<img/i.test(html), html);
    assert.ok(html.includes('&lt;img'), html);
});

test('앱은 marked 와 공용 안전 설정을 함께 싣는다', () => {
    const app = fs.readFileSync(new URL('../admin/app.js', import.meta.url), 'utf8');
    assert.match(app, /^import '\.\/shared\/vendor\/marked\.min\.js';$/m);
    assert.match(app, /^import '\.\/shared\/markdown\.js';$/m);
});
