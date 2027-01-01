/* eslint-disable @typescript-eslint/no-explicit-any -- web_quvi's test, as it was: the summary's shape is read field by field */
// Purpose: invariant — ControlCanvas 가 다음 호출에 부를 수 있게 하는 qid 는 실제로 보낸 요소의 것뿐이다: 접은 줄은 처음과 끝만, 상한에 잘린
// 요소는 없다. 눌러 고르는 요소(탭·버튼·입력)는 접지 않아 qid 가 모두 남고, 표의 줄·목록 항목만 접는다.
// Ported from web_quvi canvas-control-summary.test.mjs.
import { assert, test } from 'vitest';
import { ControlSummary } from '@vendor/chat-js/chat/report-control.js';

const e = (qid: string, role: string, name: string, group = qid, extra: Record<string, unknown> = {}) => ({ qid, role, name, value: '', state: [], box: [0, 0, 10, 10], group, ...extra });

test('같은 무리의 줄은 접어 처음과 끝의 qid 만 부를 수 있다', () => {
    const entries = [1, 2, 3, 4].map((n: any) => e('q' + n, 'row', n + '월', 'rows'));
    const { control, qids } = ControlSummary.summarize({ entries }, { textMaxChars: 80 });
    assert.equal(control.elements.length, 1);
    assert.equal(control.elements[0].count, 4);
    assert.deepEqual([...qids].sort(), ['q1', 'q4']);
});

test('탭·버튼은 같은 무리여도 접지 않아 모두 부를 수 있다', () => {
    const entries = ['a', 'b', 'c', 'd'].map((n, i) => e('r' + i, 'button', n, 'tabs'));
    const { control, qids } = ControlSummary.summarize({ entries }, { textMaxChars: 80 });
    assert.equal(control.elements.length, 4);
    assert.equal(qids.size, 4);
});

test('요소 상한을 넘은 것은 빼고 그 qid 는 부를 수 없다', () => {
    const entries = Array.from({ length: 5 }, (_, i) => e('r' + i, 'button', 'b' + i));
    const { control, qids } = ControlSummary.summarize({ entries }, { maxElements: 3, textMaxChars: 80 });
    assert.equal(control.elements.length, 3);
    assert.equal(control.omittedElements, 2);
    assert.ok(!qids.has('r3') && !qids.has('r4'));
});

test('이름·값은 공백을 접고 길이에서 자르며, 모르는 상태 이름은 버린다', () => {
    const entry = e('q1', 'field', '  기간\n입력 ', 'g', { value: 'x'.repeat(100), state: ['disabled', 'owned', 'checked'] });
    const { control } = ControlSummary.summarize({ entries: [entry] }, { textMaxChars: 10 });
    assert.equal(control.elements[0].name, '기간 입력');
    assert.equal(control.elements[0].value.length, 10);
    assert.deepEqual(control.elements[0].state, ['disabled', 'checked']);
});

test('qid 가 없는 요소는 싣지 않는다', () => {
    const { control, qids } = ControlSummary.summarize({ entries: [{ role: 'text', name: 'x', box: [0, 0, 1, 1] }] }, {});
    assert.deepEqual(control.elements, []);
    assert.equal(qids.size, 0);
});

test('iframe 이 아무 모양이나 보내도 답의 목록·이름·숫자는 부모가 정한 상한 안에 든다', () => {
    const long = 'x'.repeat(5000);
    const raw = {
        viewport: { width: 800.4, height: 600, scrollX: long, evil: long },
        busy: ['data', long, 'fonts', 'data', 'fonts'],
        actions: Array.from({ length: 100 }, () => ({ action: long, ok: false, qid: long, reason: long })),
        entries: [{ ...e('q1', long, 'a'), qid: 'q1' }, { ...e(long, 'button', 'b') }],
    };
    const { control, qids } = ControlSummary.summarize(raw, { textMaxChars: 80 });
    assert.deepEqual(control.viewport, { width: 800, height: 600 });
    assert.ok(control.busy.every((b: any) => b === 'data' || b === 'fonts') && control.busy.length <= 2);
    assert.equal(control.actions.length, 20);
    assert.ok(control.actions.every((a: any) => a.action.length <= 40 && a.qid.length <= 64 && a.reason.length <= 40));
    assert.equal(control.elements.length, 1);
    assert.equal(control.elements[0].role.length, 40);
    assert.deepEqual([...qids], ['q1']);
    assert.ok(JSON.stringify(control).length < 5000);
});

test('요소 말고 나머지 목록이 쓴 글자도 같은 글자 상한에 센다', () => {
    const actions = Array.from({ length: 20 }, () => ({ action: 'click', ok: true }));
    const entries = Array.from({ length: 5 }, (_, i) => e('r' + i, 'button', 'b' + i));
    const alone = ControlSummary.summarize({ entries }, { maxChars: 100000 }).control.elements.length;
    const { control } = ControlSummary.summarize({ entries, actions }, { maxChars: 900 });
    assert.equal(alone, 5);
    assert.ok(control.elements.length < alone);
    assert.ok(JSON.stringify(control).length <= 900);
});
