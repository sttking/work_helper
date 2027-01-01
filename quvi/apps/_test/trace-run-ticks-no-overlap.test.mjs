// web_quvi src/test/js/trace-run-ticks-no-overlap.test.mjs 의 사본 — 앱의 trace/run-record.js 를 본다.
// Purpose: incident — 2026-11-29 (#8469): Trace 발화 상세에서 Node 하나를 골라 오른쪽 상세 판이 서면 1280 폭에서 시간축 칸이
// 80px 남짓으로 좁아져, 0 부터 5초까지의 눈금 글자가 포개져 막대가 몇 초쯤에 시작했는지 축으로 읽을 수 없었다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import './trace-detail-page.mjs';

const { fitTicks } = await import('../admin/trace/run-record.js');

// 눈금 글자 하나 — 칸 폭에 대한 비율 자리에 서고, 0 이 아닌 글자는 제 가운데를 그 자리에 맞춘다(trace.css).
function axis(width, ticks, labelWidth = 22) {
    const children = ticks.map((pct, i) => ({
        style: { visibility: '' },
        getBoundingClientRect() {
            const at = width * pct / 100;
            const left = i === 0 ? at : at - labelWidth / 2;
            return { left, right: left + labelWidth };
        },
    }));
    return { children };
}

const visible = (a) => a.children.filter(l => l.style.visibility !== 'hidden');

function assertNoOverlap(a) {
    const boxes = visible(a).map(l => l.getBoundingClientRect());
    for (let i = 1; i < boxes.length; i++) {
        assert.ok(boxes[i].left >= boxes[i - 1].right, `눈금 ${i} 가 앞 글자와 포개진다`);
    }
}

const FIVE_SECONDS = [0, 20, 40, 60, 80, 100];

test('좁은 칸에서는 앞 글자와 포개지는 눈금 글자를 감추고 0 은 남긴다', () => {
    const a = axis(80, FIVE_SECONDS);
    fitTicks(a);

    assertNoOverlap(a);
    assert.equal(a.children[0].style.visibility, '', '0 은 늘 보여야 한다');
    assert.ok(visible(a).length < FIVE_SECONDS.length, '80px 칸에 여섯 글자가 다 서면 포개진다');
});

test('칸이 다시 넓어지면 감췄던 눈금 글자가 되살아난다', () => {
    const a = axis(80, FIVE_SECONDS);
    fitTicks(a);
    const wide = axis(600, FIVE_SECONDS);
    a.children.forEach((l, i) => { l.getBoundingClientRect = wide.children[i].getBoundingClientRect; });

    fitTicks(a);

    assert.equal(visible(a).length, FIVE_SECONDS.length);
});
