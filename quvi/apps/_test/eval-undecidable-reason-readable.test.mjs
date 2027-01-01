// Purpose: incident — web_quvi eval-undecidable-reason-readable 이식. 2026-12 (#8770) Eval Case 결과 칸의 Undecidable 판정 줄에
// "[BASE_ROWSET]" 같은 내부 종류 글자가 설명 없이 그대로 나와 무엇을 고치라는 것인지 읽히지 않았다. 판정 줄은 종류 글자를 걷고, 종류마다
// 사람이 고칠 곳을 한 번씩 말로 푼다.
// incident — 2026-12 (#10367) 같은 칸의 이유 상자가 판정 줄과 같은 "판정할 수 없음" 을 되풀이하고, 묶음 키 사유는 식 전문이 몇 줄씩
// 그대로 늘어섰다. 이유 상자는 판정 줄이 이미 말한 끝 구절을 걷고, 사유 산문의 식 전문은 앞 문장 한 줄만 두고 접는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { evalPage } from './eval-page.mjs';

const ID = 7;

const { doc } = await evalPage({ address: '/admin/eval/cases', markup: '<div></div>' });
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');

const preview = { totalRows: 1, columns: ['n'], head: [[1]], tail: [] };

function verdictText(verdictDetail) {
    doc.body.innerHTML = `<div id="eval-eval-slot-${ID}"></div><div id="eval-answer-slot-${ID}"></div>`;
    Renderer.renderEvalArea(ID, {
        isPass: false, overallPassed: false, resultPassed: false,
        goldResultPreview: preview, predResultPreview: preview,
        evalResult: { goldRowCount: 1, predRowCount: 1, verdict: 'UNDECIDABLE', verdictDetail },
    });
    return doc.getElementById(`eval-eval-slot-${ID}`).querySelector('.eval__eval-reason--undecidable').textContent;
}

test('Undecidable 판정 줄에는 대괄호 종류 글자가 없고 사유 글과 종류마다 한 줄의 고칠 곳이 선다', () => {
    const text = verdictText('[BASE_ROWSET] WHERE 가 다름 — 기반 행 집합이 같은지 확인할 수 없음 / [BASE_ROWSET] JOIN 이 다름 / [KEYS] 묶음 키가 포함 관계가 아님');
    assert.doesNotMatch(text, /\[[A-Z_]+\]/);
    assert.match(text, /WHERE 가 다름/);
    assert.match(text, /묶음 키가 포함 관계가 아님/);
    assert.equal(text.split('verdict.undecidable.todo.BASE_ROWSET').length - 1, 1, '같은 종류의 고칠 곳은 한 번');
    assert.match(text, /verdict\.undecidable\.todo\.KEYS/);
});

test('지금은 없는 종류를 단 옛 사유도 종류 글자만 걷고 산문은 남긴다', () => {
    const text = verdictText('[ERROR] 비교기 오류');
    assert.doesNotMatch(text, /\[ERROR\]/);
    assert.match(text, /비교기 오류/);
    assert.doesNotMatch(text, /todo/);
});

test('묶음 키 사유의 식 전문은 접히고 앞 문장 한 줄만 펼치기 전에 보인다', () => {
    const exprs = 'CASE WHEN a > 1 THEN\n  x\nELSE y END, region';
    const text = verdictText(`[KEYS] 묶음 키가 포함 관계가 아님: gold[${exprs}] vs pred[month, ${exprs}]`);
    assert.match(text, /묶음 키가 포함 관계가 아님/);
    assert.match(text, /verdict\.undecidable\.expand\.keys/);
    const box = doc.getElementById(`eval-eval-slot-${ID}`).querySelector('.eval__eval-fold');
    assert.ok(box, '접는 칸이 선다');
    assert.doesNotMatch(box.parentNode.textContent.split('verdict.undecidable.expand')[0], /CASE WHEN/, '펼치기 전 줄에는 식이 없다');
});

test('짧은 사유는 접지 않는다', () => {
    verdictText('[KEYS] 묶음 키가 포함 관계가 아님: gold[a] vs pred[b]');
    assert.equal(doc.getElementById(`eval-eval-slot-${ID}`).querySelector('.eval__eval-fold'), null);
});

test('이유 상자는 판정 줄이 이미 말한 끝 구절을 걷고 행 수 문장만 남긴다', () => {
    doc.body.innerHTML = `<div id="eval-eval-slot-${ID}"></div><div id="eval-answer-slot-${ID}"></div>`;
    Renderer.renderEvalArea(ID, {
        isPass: false, overallPassed: false, resultPassed: false,
        goldResultPreview: preview, predResultPreview: preview,
        evalResult: { goldRowCount: 3, predRowCount: 5, verdict: 'UNDECIDABLE', verdictDetail: '[KEYS] 묶음 키가 포함 관계가 아님',
            reason: '행 수가 다릅니다 (gold 3 / pred 5) — roll-up 이 성립하지 않아 판정할 수 없음' },
    });
    const boxes = Array.from(doc.getElementById(`eval-eval-slot-${ID}`).querySelectorAll('.eval__eval-reason'));
    const reason = boxes.find(b => /reason\.label/.test(b.textContent)).textContent;
    assert.match(reason, /행 수가 다릅니다 \(gold 3 \/ pred 5\)/);
    assert.doesNotMatch(reason, /판정할 수 없음/);
});
