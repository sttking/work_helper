// Purpose: invariant — Statistics 에서 Workflow 목록으로 넘어가도 같은 것을 센다. 비워 둔 channel 은 사용자 질문(QUESTIONS)으로
// 실어 넘기고, 계정을 고르면 정확히 그 id 하나로 걸며, `q:` 로 시작하는 묶음 키는 묶음이 아니라 문장으로 찾는다.
// 이 화면이 세지 않는 Workflow 목록 조건(질문·상태·표식·묶음)은 숫자를 누를 때 실리지 않는다.
// Rule: SLR-C39
// web_quvi 의 같은 시험 — 앱은 같은 모듈의 사본을 쓴다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { traceHref, groupHref, percent } from '../admin/trace/trace-statistics-links.js';

const NO_PERIOD = { from: '', to: '' };
const query = href => new URL(href, 'http://x').searchParams;

test('비워 둔 channel 은 QUESTIONS 로 실리고 고른 channel 은 그대로다', () => {
    assert.equal(query(traceHref('', NO_PERIOD, {})).get('channel'), 'QUESTIONS');
    assert.equal(query(traceHref('?channel=', NO_PERIOD, {})).get('channel'), 'QUESTIONS');
    assert.equal(query(traceHref('?channel=TEST', NO_PERIOD, {})).get('channel'), 'TEST');
});

test('계정을 고르면 exactUser 가 걸리고 안 고르면 걸리지 않는다', () => {
    assert.equal(query(traceHref('?userId=user1', NO_PERIOD, {})).get('exactUser'), 'true');
    assert.equal(query(traceHref('', NO_PERIOD, {})).has('exactUser'), false);
});

test('Workflow 탭으로 가며 page·statsTab 은 버리고 나머지 조건은 싣는다', () => {
    const q = query(traceHref('?page=3&statsTab=types&universeId=7', NO_PERIOD, {}));
    assert.equal(q.get('view'), 'workflow');
    assert.equal(q.has('page'), false);
    assert.equal(q.has('statsTab'), false);
    assert.equal(q.get('universeId'), '7');
});

test('이 화면이 세지 않는 목록 조건은 싣지 않고, 묶음은 누른 행의 것만 싣는다', () => {
    const search = '?universeId=7&question=%EB%A7%A4%EC%B6%9C&status=error&hasSignal=true&workflowType=X'
        + '&group=old&groupLabel=%EC%9D%B4%EC%A0%84';
    const all = query(traceHref(search, NO_PERIOD, {}));
    for (const k of ['question', 'status', 'hasSignal', 'workflowType', 'group', 'groupLabel']) {
        assert.equal(all.has(k), false, k);
    }
    assert.equal(all.get('universeId'), '7');
    const byGroup = query(groupHref(search, NO_PERIOD, { key: 'g1', question: '비용?' }));
    assert.equal(byGroup.get('group'), 'g1');
    assert.equal(byGroup.get('groupLabel'), '비용?');
    assert.equal(byGroup.has('question'), false);
    const bySentence = query(groupHref(search, NO_PERIOD, { key: 'q:abc', question: '비용?' }));
    assert.equal(bySentence.get('question'), '비용?');
    assert.equal(bySentence.has('group'), false);
});

test('시각이 든 직접 기간은 센 날짜의 처음과 끝으로 맞추고 시각이 없으면 건드리지 않는다', () => {
    const period = { from: '2026-11-01', to: '2026-11-03' };
    const q = query(traceHref('?startFrom=2026-11-01T10:30&startTo=2026-11-03T08:00', period, {}));
    assert.equal(q.get('startFrom'), '2026-11-01T00:00');
    assert.equal(q.get('startTo'), '2026-11-03T23:59');
    assert.equal(query(traceHref('', period, {})).has('startFrom'), false);
});

test('묶음 키가 있으면 group 으로, q: 키·키 없음은 question 으로 찾는다', () => {
    const byGroup = query(groupHref('', NO_PERIOD, { key: 'g1', question: '매출?' }));
    assert.equal(byGroup.get('group'), 'g1');
    assert.equal(byGroup.get('groupLabel'), '매출?');
    assert.equal(byGroup.has('question'), false);
    for (const key of ['q:abc', '', undefined]) {
        const byQuestion = query(groupHref('', NO_PERIOD, { key, question: '매출?' }));
        assert.equal(byQuestion.get('question'), '매출?');
        assert.equal(byQuestion.has('group'), false);
    }
});

test('비율은 분모가 0 이면 0% 이고 아니면 자릿수대로 적는다', () => {
    assert.equal(percent(1, 0, 1), '0%');
    assert.equal(percent(1, 3, 1), '33.3%');
    assert.equal(percent(1, 3, 0), '33%');
});
