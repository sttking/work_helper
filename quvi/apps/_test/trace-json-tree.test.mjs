// web_quvi src/test/js/trace-json-tree.test.mjs 의 사본 — 앱의 trace/json-tree.js 를 본다.
// Purpose: incident — 2026-11-12 운영 Trace 발화 상세에서 36만 자짜리 node state JSON 을 펼치면 페이지가 몇 초씩 멈췄다
// (통째로 칠해 그린 token span 1만 5천여 개의 레이아웃). JSON 은 펼친 곳만 DOM 에 서는 나무로 그린다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' ') };

const { renderJsonTree } = await import('../admin/trace/json-tree.js');

function render(value) {
    const el = doc.createElement('div');
    doc.body.appendChild(el);
    renderJsonTree(el, value);
    return el;
}

const shownText = (el) => {
    const out = [];
    const walk = (n) => {
        if (n.nodeType === 3) { out.push(n.data); return; }
        if (n.hidden) return;
        n.childNodes.forEach(walk);
    };
    walk(el);
    return out.join('');
};

test('수십만 자짜리 JSON 도 처음엔 위쪽 한 덩어리만 DOM 에 서고, [더 보기] 로 다음 덩어리가 선다', async () => {
    const value = { messages: Array.from({ length: 8000 }, (_, i) => `줄 ${i}\n다음 줄 ${'가'.repeat(30)}`) };
    assert.ok(JSON.stringify(value, null, 2).length > 300_000);
    const el = render(value);

    assert.ok(el.querySelectorAll('*').length < 1000, `DOM 요소 ${el.querySelectorAll('*').length}개`);
    assert.ok(shownText(el).includes('"줄 0\n다음 줄'), '문자열 값의 \\n 이 실제 줄바꿈으로 펼쳐져야 한다');
    assert.ok(!shownText(el).includes('"줄 100\n'));

    await el.querySelector('.hd-jt__more').click();
    assert.ok(shownText(el).includes('"줄 100\n'));
    assert.ok(!shownText(el).includes('"줄 200\n'));
});

test('작은 JSON 은 전부 펼친 채로 그려진다', () => {
    const el = render({ a: 1, b: { c: [true, null, 'x'] }, d: 'y' });

    assert.equal(el.querySelectorAll('.hd-jt__toggle[aria-expanded="false"]').length, 0);
    assert.equal(el.querySelectorAll('.hd-jt__more').length, 0);
    assert.equal(shownText(el).replace(/[▸\s]/g, ''), '{"a":1,"b":{"c":[true,null,"x"]},"d":"y"}');
});

test('처음에 접힌 곳은 개수만 보이다가 누르면 그 아래가 선다', async () => {
    const value = { big: Array.from({ length: 30 }, (_, i) => ({ id: i, rows: Array.from({ length: 100 }, (_, j) => j) })) };
    const el = render(value);

    const closed = el.querySelector('.hd-jt__toggle[aria-expanded="false"]');
    assert.ok(closed, '예산을 넘는 곳은 접혀 있어야 한다');
    const node = closed.parentNode.parentNode; // 펼침 단추 → 머리 줄 → 그 container 의 마디
    assert.ok(shownText(node).includes('trace.detail.json.items 100'));
    assert.equal(node.querySelectorAll('.hd-jt__body > .hd-jt__line').length, 0);

    await closed.click();
    assert.equal(closed.getAttribute('aria-expanded'), 'true');
    assert.ok(node.querySelectorAll('.hd-jt__line').length > 100);

    await closed.click();
    assert.equal(closed.getAttribute('aria-expanded'), 'false');
    assert.ok(!shownText(node).includes('99'));
});

test('아주 긴 문자열 값은 앞부분만 보이다가 [나머지 보기] 로 전부 보인다', async () => {
    const long = 'x'.repeat(25_000) + 'END';
    const el = render({ prompt: long });

    assert.ok(!shownText(el).includes('END'));
    await el.querySelector('.hd-jt__more').click();
    assert.ok(shownText(el).includes('xEND"'));
    assert.equal(el.querySelectorAll('.hd-jt__more').length, 0);
});
