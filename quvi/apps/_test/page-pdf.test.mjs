// Purpose: invariant — the pages of a drawn PDF: a long page is never cut through a line of text, a table's row or a picture as long as
// that fits a page, every part of it is on exactly one page, a break the page asks for is kept, the paper is the one its @page names, and a page
// is taken as slides only when nothing it shows is left out of them.
//
// Rule: CR-C31, CR-C43
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const frame = vm.createContext({ navigator: { vendor: '' }, URL });
frame.window = frame;
vm.runInContext(`(function () { var quviPageFiles = {}; window.kit = quviPageFiles;\n${fs.readFileSync(new URL('../_kit/page-pdf.js', import.meta.url), 'utf8')}\n})();`, frame);
const { cuts, paperOf, slides } = frame.kit.pdf;
const plain = (value) => JSON.parse(JSON.stringify(value));
const seen = (hard, soft = [], forced = []) => ({ hard, soft, forced });
const lines = (from, to, step = 20, high = 16) => Array.from({ length: Math.floor((to - from) / step) }, (_, i) => [from + i * step, from + i * step + high]);

function holds(total, page, spans) {
    const pages = plain(cuts(total, page, spans));
    assert.equal(pages[0][0], 0);
    assert.equal(pages.at(-1)[1], total);
    pages.forEach(([from, to], i) => {
        assert.ok(to > from && to - from <= page + 0.5, `page ${i + 1} is ${to - from} tall`);
        if (i) assert.equal(from, pages[i - 1][1]);
    });
    for (const [, cut] of pages.slice(0, -1)) {
        for (const [top, bottom] of spans.hard) {
            if (bottom - top <= page) assert.ok(cut <= top + 0.5 || cut >= bottom - 0.5, `${cut} cuts ${top}-${bottom}`);
        }
    }
    return pages;
}

test('nothing that fits a page is cut, and nothing is left out or repeated', () => {
    let seed = 7;
    const random = (n) => { seed = (seed * 48271) % 2147483647; return seed % n; };
    for (let round = 0; round < 200; round++) {
        const hard = [];
        let y = 0;
        while (y < 5000) {
            const high = [16, 24, 40, 180, 420, 900][random(6)];
            hard.push([y, y + high]);
            // Columns side by side do not share their lines.
            if (random(3) === 0) hard.push([y + 7, y + 7 + 30]);
            y += high + random(30);
        }
        holds(y, 600 + random(300), seen(hard));
    }
});

test('a card or a heading moves whole when the page stays more than half full, and is cut between its lines when not', () => {
    assert.deepEqual(holds(1600, 1000, seen(lines(0, 1600), [[800, 1100]])).map((p) => p[1]), [800, 1600]);
    const [first] = holds(2000, 1000, seen(lines(0, 2000), [[200, 1190]]));
    assert.ok(first[1] > 900, `the page ends at ${first[1]}`);
});

test('a picture taller than the page does not stop the pages after it', () => {
    const pages = holds(3000, 1000, seen([[100, 2600], ...lines(2620, 3000)]));
    assert.equal(pages.length, 3);
});

test('a break the page asks for is kept, and what fits stays one page', () => {
    assert.deepEqual(plain(cuts(900, 1000, seen(lines(0, 900), [], [300]))), [[0, 300], [300, 900]]);
    assert.deepEqual(plain(cuts(900, 1000, seen(lines(0, 900)))), [[0, 900]]);
});

test('the paper is the one of @page, in its unit and direction, and none where it names none', () => {
    const near = (paper, w, h) => assert.ok(Math.abs(paper.w - w) < 0.1 && Math.abs(paper.h - h) < 0.1, JSON.stringify(paper));
    near(paperOf('@page { size: 960px 540px; margin: 0 }'), 720, 405);
    near(paperOf('@page{margin:1cm;size:A4 landscape}'), 841.89, 595.28);
    near(paperOf('@page { size: 210mm 297mm; }'), 595.28, 841.89);
    near(paperOf('@page { size: letter }'), 612, 792);
    assert.deepEqual(plain(paperOf('@page { size: 960px 540px; margin: 0 }').margin), [0, 0, 0, 0]);
    assert.deepEqual(plain(paperOf('@page :first { size: A5 } @page { margin: 72pt 36pt }')), { w: null, h: null, margin: [72, 36, 72, 36] });
});

const STYLE = { display: 'block', visibility: 'visible', opacity: '1', position: 'static', overflowX: 'visible', overflowY: 'visible', textTransform: 'none',
    backgroundColor: 'rgba(0, 0, 0, 0)', backgroundImage: 'none', boxShadow: 'none', breakBefore: 'auto', breakAfter: 'auto', breakInside: 'auto' };

// An element at [x, y, w, h] of the page; a string in it is one word that fills it.
function box(tag, [x, y, w, h], kids = [], style = {}) {
    const rect = { left: x, top: y, width: w, height: h, right: x + w, bottom: y + h };
    const childNodes = kids.map((kid) => (typeof kid === 'string' ? { nodeType: 3, data: kid, rect } : kid));
    const children = childNodes.filter((kid) => kid.nodeType === 1);
    const el = { nodeType: 1, tagName: tag, childNodes, children, style: { ...STYLE, ...style },
        getBoundingClientRect: () => rect, getClientRects: () => [rect],
        contains: (other) => other === el || children.some((kid) => kid.contains(other)) };
    return el;
}

/** How many slides the page is taken as; 0 when it is laid out over pages. */
function slidesOf(...kids) {
    const body = box('BODY', [0, 0, 1280, 3000], kids);
    frame.scrollX = frame.scrollY = 0;
    frame.getComputedStyle = (el) => el.style;
    frame.document = { body, documentElement: { scrollWidth: 1280, getAttribute: () => null },
        createRange: () => ({ setStart(node) { this.node = node; }, setEnd() {}, getClientRects() { return [this.node.rect]; } }) };
    const found = slides(body, { w: null, h: null, margin: null });
    return found ? found.length : 0;
}

const card = (y) => box('DIV', [240, y, 800, 450], [box('P', [260, y + 20, 200, 20], ['card'])]);
const run = () => box('MAIN', [0, 100, 1280, 920], [card(100), card(570)], { backgroundImage: 'url("data:,")' });

test('a page that is a run of equal slides is taken as those slides', () => {
    assert.equal(slidesOf(run()), 2);
    // What lies over a slide is drawn with it, and what is hidden or put away off the screen is not of the view.
    assert.equal(slidesOf(run(), box('DIV', [960, 500, 60, 20], ['1/2'], { position: 'fixed' })), 2);
    assert.equal(slidesOf(run(), box('DIV', [0, 0, 300, 40], ['menu'], { display: 'none' }), box('DIV', [1280, 0, 300, 40], ['drawer'], { position: 'fixed' })), 2);
});

test('equal boxes with anything else beside them are not slides, so nothing of the page is left out', () => {
    const heading = box('HEADER', [0, 0, 1280, 80], [box('H1', [240, 20, 300, 40], ['Sales'])]);
    const table = box('TABLE', [240, 1040, 800, 24], [box('TR', [240, 1040, 800, 24], [box('TD', [240, 1040, 400, 24], ['total'])])]);
    assert.equal(slidesOf(heading, run(), table), 0);
    assert.equal(slidesOf(heading, run()), 0);
    assert.equal(slidesOf(run(), box('CANVAS', [240, 1040, 800, 300])), 0);
    assert.equal(slidesOf(run(), box('DIV', [20, 200, 100, 20], ['filter'])), 0);
});
