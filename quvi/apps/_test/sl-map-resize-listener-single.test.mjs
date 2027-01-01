// Purpose: property — Semantic Table Map 을 몇 번 다시 그려도(칸 옮기기·Expression 켜기) 창 resize handler 는 하나만
// 남는다. 다시 그릴 때마다 하나씩 붙으면 창 크기가 바뀔 때까지 떨어져 나간 판이 handler 마다 메모리에 남는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';

const doc = new MiniDocument();
globalThis.document = doc;
globalThis.window = globalThis;
const resize = [];
window.addEventListener = (type, fn) => { if (type === 'resize') resize.push(fn); };
window.removeEventListener = (type, fn) => {
    if (type === 'resize' && resize.includes(fn)) resize.splice(resize.indexOf(fn), 1);
};

const { wireMap } = await import('../admin/explorer/sl-graph-svg.js');

function draw() {
    doc.body.innerHTML = '<div class="sl-map"><div class="sl-map__zoom"></div>'
        + '<svg class="sl-graph--map" data-w="400" data-h="300" data-bw="120" data-base-h="40" data-cells=\'{"colLeft":[0],"rowTop":[0]}\'>'
        + '<g class="sl-map__camera"></g><g class="sl-map__overlay"></g></svg></div>';
    const wrap = doc.body.querySelector('.sl-map');
    wireMap(wrap, { k: 1, tx: 0, ty: 0 }, () => {});
    return wrap;
}

test('판을 여러 번 다시 그려도 창 resize handler 는 지금 붙은 판의 것 하나다', () => {
    for (let i = 0; i < 5; i++) draw();
    const wrap = draw();
    assert.equal(resize.length, 1);
    wrap.querySelector('.sl-map__camera').setAttribute('transform', '');
    resize[0]();
    assert.match(wrap.querySelector('.sl-map__camera').getAttribute('transform'), /scale\(1\)/, '남은 handler 는 지금 판을 다시 맞춘다');
});

test('판이 화면에서 떨어지면 다음 resize 에서 handler 를 뗀다', () => {
    draw();
    doc.body.innerHTML = '';
    resize[0]();
    assert.equal(resize.length, 0);
});
