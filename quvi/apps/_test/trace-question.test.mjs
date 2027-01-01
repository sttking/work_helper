// Purpose: incident — web_quvi TraceQuestionTest, moved with the screen. 2026-10-01 the detail of a report edit sent with picked
// elements showed only the picked elements' HTML and not what the person typed (the record kept the first 200 characters and the
// screen drew the raw text). The claim it locks: a turn in the shape chat sends ([대상 요소 N] blocks + an [지시] line) splits into
// the picked elements' source and the words the person typed; a turn of any other shape stays as it was. The list's question
// cell shows the typed words.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { TraceQuestion } from '../admin/trace/trace-dto.js';

test('요소를 골라 보낸 지시는 원문과 친 말로 갈린다', () => {
    const raw = 'REPORT_REFINE: [대상 요소 1]\n<canvas id="c"></canvas>\n\n'
        + '[대상 요소 2]\n<table><tr><td>매출</td></tr></table>\n\n[지시]\n1번 색을 파랑으로\n2번은 지워줘';
    const q = TraceQuestion.parse(raw);
    assert.equal(q.text, 'REPORT_REFINE: 1번 색을 파랑으로\n2번은 지워줘');
    assert.deepEqual(q.targets.map(t => t.snippet), ['<canvas id="c"></canvas>', '<table><tr><td>매출</td></tr></table>']);
    assert.equal(TraceQuestion.line(raw), 'REPORT_REFINE: 1번 색을 파랑으로\n2번은 지워줘');
});

test('요소가 하나면 번호 없는 머리다', () => {
    const q = TraceQuestion.parse('REPORT_REFINE: [대상 요소]\n<h2>제목</h2>\n\n[지시]\n제목 키워줘');
    assert.equal(q.text, 'REPORT_REFINE: 제목 키워줘');
    assert.deepEqual(q.targets.map(t => t.snippet), ['<h2>제목</h2>']);
});

test('표식 블록은 표식을 남긴다', () => {
    const q = TraceQuestion.parse('REPORT_REFINE: [대상 요소 1]\ndata-qid="q30"\n\n[대상 요소 2]\ndata-qid="q8"\n\n[지시]\n바꿔');
    assert.deepEqual(q.targets.map(t => t.qid), ['q30', 'q8']);
    assert.deepEqual(q.targets.map(t => t.snippet), ['data-qid="q30"', 'data-qid="q8"']);
});

test('모양이 맞지 않으면 원문 그대로다', () => {
    // 요소 없이 친 지시 · 앞 200자만 남은 옛 기록(경계가 잘려 나갔다) · 다른 종류의 발화
    for (const raw of ['REPORT_REFINE: 차트 색 바꿔줘', 'REPORT_REFINE: [대상 요소]\n<div class="card">잘린', '지난달 매출 알려줘']) {
        const q = TraceQuestion.parse(raw);
        assert.equal(q.text, raw);
        assert.deepEqual(q.targets, []);
    }
    assert.deepEqual(TraceQuestion.parse(null), { text: null, targets: [] });
});
