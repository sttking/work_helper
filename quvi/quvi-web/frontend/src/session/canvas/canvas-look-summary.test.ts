/* eslint-disable @typescript-eslint/no-explicit-any -- web_quvi's test, as it was: the summary's shape is read field by field */
// Purpose: refactor-safety — LookAtCanvas 의 요약은 같은 무리·역할이 셋 이상 잇단 요소(표의 줄, 목록의 항목)를 count·first·last 한 항목으로
// 접고 둘까지는 그대로 두며, 글은 공백을 접어 길이에서 '…' 로 자르고, 요소 상한을 넘긴 수와 frame 예산에 들지 못한 그림의 수를 센다.
// Ported from web_quvi canvas-look-summary.test.mjs.
import { assert, test } from 'vitest';
import { LookSummary } from '@vendor/chat-js/chat/report-look.js';

const row = (n: number, group = 'g1') => ({ role: 'row', text: `${n}월 | ${n * 10}`, box: [0, n * 20, 300, 20], group });

test('같은 무리의 줄이 셋 이상 잇달면 처음과 끝만 남긴 한 항목이 된다', () => {
    const entries = [
        { role: 'heading', text: '월별  매출\n', box: [0, 0, 300, 30], group: 'h' },
        row(1), row(2), row(3), row(4),
        { role: 'button', text: '내려받기', box: [0, 200, 80, 24], group: 'b' },
    ];
    assert.deepEqual(LookSummary.fold(entries, 80), [
        { role: 'heading', text: '월별 매출', box: [0, 0, 300, 30] },
        { role: 'row', count: 4, first: { text: '1월 | 10', box: [0, 20, 300, 20] },
            last: { text: '4월 | 40', box: [0, 80, 300, 20] } },
        { role: 'button', text: '내려받기', box: [0, 200, 80, 24] },
    ]);
});

test('둘까지는 접지 않고, 무리가 다르면 따로 센다', () => {
    const folded = LookSummary.fold([row(1), row(2), row(3, 'g2'), row(4, 'g2'), row(5, 'g2')], 80);
    assert.deepEqual(folded.map((e: any) => e.count || 1), [1, 1, 3]);
    assert.equal(folded[0].text, '1월 | 10');
});

test('글은 공백을 접고 길이에서 자르며, 잘렸으면 끝이 말줄임표다', () => {
    assert.equal(LookSummary.cut('  가\n\t나  다 ', 80), '가 나 다');
    assert.equal(LookSummary.cut('abcdefghij', 5), 'abcd…');
    assert.equal(LookSummary.cut('abcde', 5), 'abcde');
    assert.equal(LookSummary.cut(undefined, 5), '');
});

test('요소 상한을 넘은 것은 빼고 그 수를 센다', () => {
    const entries = Array.from({ length: 5 }, (_, i) => ({ role: 'text', text: `t${i}`, box: [0, i, 1, 1], group: `x${i}` }));
    const look = LookSummary.summarize({ entries }, { maxElements: 3, textMaxChars: 80 });
    assert.equal(look.elements.length, 3);
    assert.equal(look.omittedElements, 2);
});

test('런타임 오류는 같은 글을 한 번만, 다섯까지 문제로 싣는다', () => {
    const errors = ['TypeError: x', 'TypeError: x', 'a', 'b', 'c', 'd', 'e'];
    const look = LookSummary.summarize({ errors }, { textMaxChars: 80 });
    assert.deepEqual(look.problems.map((p: any) => p.text), ['TypeError: x', 'a', 'b', 'c', 'd']);
    assert.ok(look.problems.every((p: any) => p.kind === 'runtime-error'));
});

test('그림은 전체가 예산 안에 드는 만큼만 싣고, 못 실은 수를 센다', () => {
    const image = (n: number) => ({ box: [0, 0, 10, 10], dataUrl: 'data:image/png;base64,' + 'A'.repeat(n) });
    const look = LookSummary.summarize({ images: [image(400), image(400), { box: [0, 0, 1, 1], dataUrl: 'javascript:1' }] },
        { maxChars: 1000 });
    assert.equal(look.images.length, 1);
    assert.equal(look.imagesOmitted, 2);
});

test('iframe 이 아무 모양이나 보내도 look 의 목록·이름·숫자는 부모가 정한 상한 안에 든다', () => {
    const long = 'x'.repeat(5000);
    const raw = {
        viewport: { width: 800.4, scrollY: long, evil: long },
        busy: ['data', long, 'fonts', 'data', 'fonts'],
        actions: Array.from({ length: 100 }, () => ({ do: long, ok: true, at: { role: long, text: long, box: [0, 0, 1, 1] } })),
        unstable: Array.from({ length: 100 }, () => ({ role: long, text: long, box: [0, 0, 1, 1], changes: long })),
        problems: Array.from({ length: 500 }, () => ({ kind: long, text: long, by: long, ratio: NaN })),
    };
    const look = LookSummary.summarize(raw, { textMaxChars: 80 });
    assert.deepEqual(look.viewport, { width: 800 });
    assert.ok(look.busy.length <= 2 && look.busy.every((b: any) => b === 'data' || b === 'fonts'));
    assert.equal(look.actions.length, 5);
    assert.ok(look.actions.every((a: any) => a.do.length <= 40 && a.at.role.length <= 40));
    assert.equal(look.unstable.length, 10);
    assert.ok(look.unstable.every((u: any) => u.changes === 0 && u.role.length <= 40));
    assert.equal(look.problems.length, 50);
    assert.ok(look.problems.every((p: any) => p.kind.length <= 40 && p.by === undefined && p.ratio === undefined));
    assert.ok(JSON.stringify(look).length < 20000);
});
