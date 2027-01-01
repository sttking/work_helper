// Purpose: invariant — an app made from a report reads a view for its PPT the way the report screen did: a card (a box with
// a background or border) is one section even with one child, and the card's own box belongs to it, while a box around the
// whole screen is passed through to the cards inside it. And the rows the person arranges in the preview become the rows sent
// to the server as the report screen made them: a section placed beside another shares its row, one placed above or below
// starts a row there, a section left out makes no row and the next becomes its row's head. The strip the action bar keeps
// above the document is not the report's, so a captured view's coordinates leave it out. A row under a merged cell (rowspan)
// is read with an empty cell where the merged one covers it, so every value stays under its own column on the slide.
// 옮겨 온 것: web_quvi report-layout-card-one-section.test.mjs · pptx-block-placement-rows.test.mjs.
//
// Rule: CR-C33
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const LAYOUT = fs.readFileSync(new URL('../_kit/report-layout.js', import.meta.url), 'utf8');

const BASE_STYLE = {
    display: 'block', visibility: 'visible', opacity: '1', position: 'static',
    backgroundColor: 'rgba(0, 0, 0, 0)', backgroundImage: 'none', boxShadow: 'none', borderTopLeftRadius: '0px',
    overflowX: 'visible', overflowY: 'visible', color: '#111111', fontFamily: 'sans-serif',
    borderTopStyle: 'none', borderRightStyle: 'none', borderBottomStyle: 'none', borderLeftStyle: 'none',
    borderTopWidth: '0px', borderRightWidth: '0px', borderBottomWidth: '0px', borderLeftWidth: '0px'
};

const CARD = {
    backgroundColor: '#ffffff',
    borderTopStyle: 'solid', borderRightStyle: 'solid', borderBottomStyle: 'solid', borderLeftStyle: 'solid',
    borderTopWidth: '1px', borderRightWidth: '1px', borderBottomWidth: '1px', borderLeftWidth: '1px',
    borderTopColor: '#e5e7eb', borderRightColor: '#e5e7eb', borderBottomColor: '#e5e7eb', borderLeftColor: '#e5e7eb'
};

function node(tag, [x, y, w, h], style, kids = []) {
    const el = {
        nodeType: 1, tagName: tag, children: kids, childNodes: kids, innerText: '', textContent: '',
        style: { ...BASE_STYLE, ...style },
        getBoundingClientRect: () => ({ left: x, top: y, width: w, height: h }),
        getClientRects: () => [{}],
        attributes: {},
        getAttribute(name) { return name in this.attributes ? this.attributes[name] : null; },
        contains: (other) => other === el || kids.some((k) => k.contains(other)),
        querySelectorAll(sel) {
            const tags = sel.split(',').map((s) => s.trim().toUpperCase());
            const out = [];
            (function visit(n) {
                n.children.forEach((k) => {
                    if (tags.includes('*') || tags.includes(k.tagName)) out.push(k);
                    visit(k);
                });
            })(el);
            return out;
        },
        querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
    };
    return el;
}

function probe() {
    let v = '#000000';
    return {
        get fillStyle() { return v; },
        set fillStyle(next) { if (/^#[0-9a-f]{6}$/i.test(next)) v = next.toLowerCase(); }
    };
}

// 앱의 창에서 도는 그대로 돌려, 동작 줄이 받는 배치를 받는다.
function collect(body, band) {
    const html = node('HTML', [0, 0, 800, 600], {}, [body]);
    if (band) html.attributes['data-qv-actions-band'] = String(band);
    const window = { innerWidth: 800, innerHeight: 600, scrollX: 0, scrollY: 0 };
    const document = {
        body, documentElement: html,
        createElement: () => ({ getContext: () => probe() })
    };
    new Function('window', 'document', 'getComputedStyle', LAYOUT)(window, document, (el) => el.style);
    return window.__qvReportLayout.read();
}

const rect = (b) => [b.x, b.y, b.w, b.h];

test('배경·테두리를 가진 카드는 자식이 하나뿐이어도 한 구역이고, 카드 상자도 그 구역에 든다', async () => {
    const inner = node('DIV', [16, 96, 768, 268], {}, [
        node('DIV', [16, 96, 768, 40], {}),
        node('DIV', [16, 150, 768, 200], {})
    ]);
    const card = node('DIV', [0, 80, 800, 300], CARD, [inner]);
    const page = node('DIV', [0, 0, 800, 600], {}, [node('HEADER', [0, 0, 800, 60], {}), card]);
    const body = node('BODY', [0, 0, 800, 600], {}, [page]);

    const { layout } = await collect(body);

    assert.deepEqual(layout.blocks.map(rect), [[0, 0, 800, 60], [0, 80, 800, 300]]);
    const cardBox = layout.elements.find((e) => e.kind === 'box' && e.y === 80 && e.h === 300);
    assert.equal(cardBox.blockId, layout.blocks[1].id);
});

test('화면 전체를 감싼 상자는 배경이 있어도 지나 내려가 안의 카드가 구역이 된다', async () => {
    const grid = node('DIV', [16, 16, 768, 300], {}, [
        node('DIV', [16, 16, 376, 300], CARD),
        node('DIV', [408, 16, 376, 300], CARD)
    ]);
    const frame = node('DIV', [0, 0, 800, 600], { backgroundColor: '#f3f4f6' }, [grid]);
    const body = node('BODY', [0, 0, 800, 600], {}, [frame]);

    const { layout } = await collect(body);

    assert.deepEqual(layout.blocks.map(rect), [[16, 16, 376, 300], [408, 16, 376, 300]]);
    const frameBox = layout.elements.find((e) => e.kind === 'box' && e.fill === '#F3F4F6');
    assert.equal(frameBox.blockId, undefined);
});

test('동작 줄의 띠는 보고서의 것이 아니라 장의 좌표에서 빠진다 — 띠 아래의 머리줄이 장의 맨 위에 선다', async () => {
    const card = node('DIV', [0, 128, 800, 300], CARD, [
        node('DIV', [16, 144, 768, 40], {}),
        node('DIV', [16, 198, 768, 200], {})
    ]);
    const page = node('DIV', [0, 48, 800, 600], {}, [node('HEADER', [0, 48, 800, 60], {}), card]);
    const body = node('BODY', [0, 48, 800, 600], {}, [page]);

    const { layout } = await collect(body, 48);

    assert.deepEqual(layout.blocks.map(rect), [[0, 0, 800, 60], [0, 80, 800, 300]]);
});

/** 행마다 [글, {rowSpan, colSpan}] 의 목록. 행의 높이는 30 이고 첫 행의 위가 y 다. sections 는 행 수로 나눈 구역. */
function tableOf(rows, sections = [rows.length], y = 0) {
    const trs = rows.map((cells, i) => {
        const tds = cells.map(([text, spans]) => Object.assign(
            node('TD', [0, y + i * 30, 100, 30], { textAlign: 'left', fontSize: '12px', fontWeight: '400' }),
            { innerText: text, rowSpan: 1, colSpan: 1 }, spans));
        return Object.assign(node('TR', [0, y + i * 30, 300, 30], {}, tds), { cells: tds });
    });
    let from = 0;
    const kids = sections.map((count) => {
        const own = trs.slice(from, from += count);
        const section = node('TBODY', [0, y, 300, rows.length * 30], {}, own);
        own.forEach((tr) => { tr.parentElement = section; });
        return section;
    });
    return Object.assign(node('TABLE', [0, y, 300, rows.length * 30], {}, kids), { rows: trs });
}

async function tableTexts(table, wrap = (t) => t) {
    const body = node('BODY', [0, 0, 800, 600], {}, [wrap(table)]);
    const { layout } = await collect(body);
    const read = layout.elements.find((e) => e.kind === 'table');
    return { read, texts: read.rows.map((row) => row.cells.map((c) => c && c.text)) };
}

test('병합된 첫 열 아래의 행은 덮인 자리에 빈 셀을 두어 값이 제 열에 남는다', async () => {
    const { read, texts } = await tableTexts(tableOf([
        [['지역'], ['월'], ['금액']],
        [['서울', { rowSpan: 2 }], ['1월'], ['100']],
        [['2월'], ['200']],
        [['부산'], ['1월'], ['300']]
    ]));

    assert.deepEqual(texts, [['지역', '월', '금액'], ['서울', '1월', '100'], ['', '2월', '200'], ['부산', '1월', '300']]);
    assert.deepEqual(read.colWidths, [100, 100, 100]);
});

test('가운데·마지막 열의 병합과 가로세로로 함께 병합한 셀도 덮은 열만큼 자리를 지킨다', async () => {
    const { read, texts } = await tableTexts(tableOf([
        [['a'], ['b', { rowSpan: 2 }], ['c', { rowSpan: 3 }]],
        [['d']],
        [['e', { rowSpan: 2, colSpan: 2 }]],
        [['f']]
    ]));

    assert.deepEqual(texts, [['a', 'b', 'c'], ['d', '', ''], ['e', ''], ['', 'f']]);
    assert.equal(read.rows[3].cells[0].colspan, 2);
});

test('구역 끝까지의 병합(rowspan=0)은 다음 구역의 행을 덮지 않는다', async () => {
    const { texts } = await tableTexts(tableOf([
        [['서울', { rowSpan: 0 }], ['1월']],
        [['2월']],
        [['합계'], ['300']]
    ], [2, 1]));

    assert.deepEqual(texts, [['서울', '1월'], ['', '2월'], ['합계', '300']]);
});

test('병합이 시작한 행이 스크롤에 잘려 나가면 처음 담기는 행이 그 글을 받는다', async () => {
    const { texts } = await tableTexts(tableOf([
        [['서울', { rowSpan: 3 }], ['1월']],
        [['2월']],
        [['3월']]
    ], [3], 70), (t) => node('DIV', [0, 100, 300, 200], { overflowY: 'auto', overflowX: 'auto' }, [t]));

    assert.deepEqual(texts, [['서울', '2월'], ['', '3월']]);
});

// 장의 줄 셈은 화면 없이 돈다 — 화면 읽기가 처음에 그릴 판(canvas)만 하나 둔다.
const rowsWindow = {};
new Function('window', 'document', 'getComputedStyle', LAYOUT)(rowsWindow,
    { createElement: () => ({ getContext: () => probe() }) }, () => ({}));
const { placeBlock, selectionRows, screenRows } = rowsWindow.__qvReportLayout;

/** 줄의 목록으로 장을 세운다 — 줄의 둘째부터가 inline 이다. 모두 고른 상태. */
function slideOf(rows) {
    const order = rows.flat();
    const inline = new Set(rows.flatMap(row => row.slice(1)));
    return { order, inline, picked: new Set(order) };
}

/** [a b c] / [d e] 에서 id 를 target 의 mode 쪽에 놓은 뒤의 줄. */
function drop(id, targetId, mode, rows = [['a', 'b', 'c'], ['d', 'e']]) {
    const slide = slideOf(rows);
    placeBlock(slide, id, targetId, mode);
    return selectionRows(slide);
}

test('화면에서 같은 row 이던 구역이 한 줄이 된다', () => {
    const blocks = [
        { id: 'a', row: 0 }, { id: 'b', row: 0 },
        { id: 'c', row: 1 }, { id: 'd', row: 1 }, { id: 'e', row: 1 },
    ];
    const inline = screenRows(blocks);
    assert.deepEqual([...inline].sort(), ['b', 'd', 'e']);
    assert.deepEqual(selectionRows({ order: blocks.map(b => b.id), inline, picked: new Set(['a', 'b', 'c', 'd', 'e']) }),
        [['a', 'b'], ['c', 'd', 'e']]);
});

test('뺀 구역은 줄을 만들지 않고, 줄 머리를 빼면 다음 구역이 그 줄의 머리가 된다', () => {
    const slide = slideOf([['a', 'b', 'c'], ['d', 'e']]);
    slide.picked.delete('a');
    assert.deepEqual(selectionRows(slide), [['b', 'c'], ['d', 'e']]);
    slide.picked.delete('d');
    slide.picked.delete('e');
    assert.deepEqual(selectionRows(slide), [['b', 'c']]);
});

test('오른쪽에 놓으면 대상 바로 뒤에 같은 줄로 선다 — 줄 머리를 끌어오면 뒤따르던 구역이 머리가 된다', () => {
    assert.deepEqual(drop('d', 'a', 'right'), [['a', 'd', 'b', 'c'], ['e']]);
    assert.deepEqual(drop('a', 'c', 'right'), [['b', 'c', 'a'], ['d', 'e']]);
});

test('줄 머리 왼쪽에 놓으면 끌어온 구역이 줄 머리가 되고 대상이 그 옆에 선다', () => {
    assert.deepEqual(drop('e', 'a', 'left'), [['e', 'a', 'b', 'c'], ['d']]);
    assert.deepEqual(drop('a', 'd', 'left'), [['b', 'c'], ['a', 'd', 'e']]);
});

test('줄 가운데 구역 왼쪽에 놓으면 그 앞에 같은 줄로 선다', () => {
    assert.deepEqual(drop('d', 'c', 'left'), [['a', 'b', 'd', 'c'], ['e']]);
    assert.deepEqual(drop('c', 'b', 'left'), [['a', 'c', 'b'], ['d', 'e']]);
});

test('줄 가운데 구역의 위·아래에 놓으면 그 자리에서 줄이 끊기고 끌어온 구역이 자기 줄로 선다', () => {
    assert.deepEqual(drop('e', 'b', 'above'), [['a'], ['e'], ['b', 'c'], ['d']]);
    assert.deepEqual(drop('e', 'b', 'below'), [['a', 'b'], ['e'], ['c'], ['d']]);
});

test('줄 머리의 위에 놓으면 그 줄 앞에, 아래에 놓으면 머리 뒤에서 줄이 끊긴다', () => {
    assert.deepEqual(drop('d', 'a', 'above'), [['d'], ['a', 'b', 'c'], ['e']]);
    assert.deepEqual(drop('e', 'a', 'below'), [['a'], ['e'], ['b', 'c'], ['d']]);
    assert.deepEqual(drop('a', 'd', 'below'), [['b', 'c'], ['d'], ['a'], ['e']]);
});

test('빈 곳에 놓으면 맨 아래 새 줄이 된다 — 줄 머리를 옮겨도 남은 줄은 그대로 선다', () => {
    assert.deepEqual(drop('a', null, 'end'), [['b', 'c'], ['d', 'e'], ['a']]);
    assert.deepEqual(drop('b', null, 'end'), [['a', 'c'], ['d', 'e'], ['b']]);
    assert.deepEqual(drop('e', null, 'end'), [['a', 'b', 'c'], ['d'], ['e']]);
});

test('자기 자신에 놓으면 아무것도 바뀌지 않는다', () => {
    assert.deepEqual(drop('b', 'b', 'left'), [['a', 'b', 'c'], ['d', 'e']]);
});

test('줄 마지막 구역을 들어내도 다음 줄의 머리는 머리로 남는다', () => {
    assert.deepEqual(drop('c', 'e', 'right'), [['a', 'b'], ['d', 'e', 'c']]);
});
