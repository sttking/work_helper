// Purpose: boundary — in an app made from a report, the chart kit's values on its SVG (data-qv-chart) are read for the PPT
// as a chart of the same shape a Chart.js chart becomes (kind 'chart'): a bar as bar, an area as a filled line, a donut as a
// doughnut with a colour per slice. An SVG with no values is a picture. The value written beside a bar is read as it is written, from
// the kit's SVG and from what a plugin writes on a Chart.js canvas.
// 옮겨 온 것: web_quvi report-kit-chart-to-pptx.test.mjs.
//
// Rule: CR-C31
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const LAYOUT = fs.readFileSync(new URL('../_kit/report-layout.js', import.meta.url), 'utf8');
const KIT = fs.readFileSync(new URL('../_kit/report-kit.js', import.meta.url), 'utf8');
// The kit's words as report-compat.js hands them in Korean.
const KIT_WORDS_KO = { empty: '데이터 없음', truncated: '앞 {0}행만 표시', truncatedOf: '앞 {0}행만 표시 · 전체 {1}행',
    noTotal: '잘린 데이터라 합계를 내지 않았습니다', total: '합계', units: '조:1e12,억:1e8,만:1e4' };

const BASE_STYLE = {
    display: 'block', visibility: 'visible', opacity: '1', position: 'static',
    backgroundColor: 'rgba(0, 0, 0, 0)', backgroundImage: 'none', boxShadow: 'none', borderTopLeftRadius: '0px',
    overflowX: 'visible', overflowY: 'visible', color: '#111111', fontFamily: 'sans-serif',
    borderTopStyle: 'none', borderRightStyle: 'none', borderBottomStyle: 'none', borderLeftStyle: 'none',
    borderTopWidth: '0px', borderRightWidth: '0px', borderBottomWidth: '0px', borderLeftWidth: '0px'
};

function node(tag, [x, y, w, h], attrs = {}, kids = []) {
    const el = {
        nodeType: 1, tagName: tag, children: kids, childNodes: kids, innerText: '', textContent: '',
        style: { ...BASE_STYLE },
        getAttribute: (name) => (name in attrs ? attrs[name] : null),
        closest: () => null,
        cloneNode: () => ({ setAttribute() {}, style: {} }),
        getBoundingClientRect: () => ({ left: x, top: y, width: w, height: h }),
        getClientRects: () => [{}],
        contains: (other) => other === el || kids.some((k) => k.contains(other)),
        querySelectorAll() { return []; },
        querySelector() { return null; }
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

// 키트가 그린 SVG 의 data-qv-chart — 속성 글자 그대로를 브라우저처럼 풀어 준다.
function kitAttr(draw) {
    const window = {};
    window.__qvKitWords = KIT_WORDS_KO;
    new Function('window', 'document', KIT)(window, { documentElement: { lang: 'ko' } });
    const el = { clientWidth: 600, innerHTML: '' };
    draw(window.quvi.chart, el);
    const m = el.innerHTML.match(/data-qv-chart="([^"]*)"/);
    assert.ok(m, el.innerHTML.slice(0, 200));
    return m[1].replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>')
        .replace(/&amp;/g, '&');
}

// 앱의 창에서 도는 그대로 돌려, 동작 줄이 받는 배치의 요소를 받는다. 그림 굽기는 실패한다(img.onerror).
function collect(svg, Chart) {
    globalThis.XMLSerializer = class { serializeToString() { return '<svg/>'; } };
    globalThis.Image = class { set src(_) { setTimeout(() => this.onerror && this.onerror(), 0); } };
    const body = node('BODY', [0, 0, 800, 600], {}, [svg]);
    const html = node('HTML', [0, 0, 800, 600], {}, [body]);
    const window = { innerWidth: 800, innerHeight: 600, scrollX: 0, scrollY: 0, Chart };
    const document = { body, documentElement: html, createElement: () => ({ getContext: () => probe() }) };
    new Function('window', 'document', 'getComputedStyle', LAYOUT)(window, document, (el) => el.style);
    return window.__qvReportLayout.read().then((read) => read.layout.elements);
}

const rows = [{ m: '1월', a: 10, b: 4 }, { m: '2월', a: 20, b: null }];

test('키트의 막대 차트는 값을 든 bar 차트로 읽힌다', async () => {
    const attr = kitAttr((chart, el) => chart.bar(el, { rows, x: 'm', y: ['a', 'b'], names: { a: '올해', b: '작년' } }));
    const [el] = await collect(node('SVG', [10, 20, 600, 280], { 'data-qv-chart': attr }));

    assert.equal(el.kind, 'chart');
    assert.deepEqual([el.x, el.y, el.w, el.h], [10, 20, 600, 280]);
    assert.equal(el.chart.type, 'bar');
    assert.equal(el.chart.horizontal, false);
    assert.deepEqual(el.chart.labels, ['1월', '2월']);
    assert.deepEqual(el.chart.datasets.map((d) => [d.label, d.values, d.color]),
        [['올해', [10, 20], '#1785FF'], ['작년', [4, null], '#E5E7EB']]);
    assert.equal(el.chart.legend, 'top');
});

test('키트의 영역 차트는 채운 line 으로, 도넛은 조각마다 색을 든 doughnut 으로 읽힌다', async () => {
    const area = kitAttr((chart, el) => chart.area(el, { rows, x: 'm', y: 'a' }));
    const [a] = await collect(node('SVG', [0, 0, 600, 280], { 'data-qv-chart': area }));
    assert.equal(a.chart.type, 'line');
    assert.equal(a.chart.datasets[0].fill, true);

    const donut = kitAttr((chart, el) => chart.donut(el, { rows, x: 'm', y: 'a' }));
    const [d] = await collect(node('SVG', [0, 0, 600, 240], { 'data-qv-chart': donut }));
    assert.equal(d.chart.type, 'doughnut');
    assert.deepEqual(d.chart.datasets[0].values, [10, 20]);
    assert.deepEqual(d.chart.datasets[0].colors, ['#1785FF', '#5DAAFF']);
});

test('키트가 막대 곁에 적은 값은 적힌 글 그대로 읽히고, 값이 빈 막대는 건너뛴다', async () => {
    const attr = kitAttr((chart, el) => chart.bar(el, { rows: [{ m: '1월', a: 12000 }, { m: '2월', a: null }, { m: '3월', a: 7 }], x: 'm', y: 'a' }));
    const text = (textContent) => ({ tagName: 'text', textContent });
    const bar = (next) => ({ firstElementChild: { tagName: 'title' }, nextElementSibling: next });
    const svg = node('SVG', [0, 0, 600, 280], { 'data-qv-chart': attr });
    svg.querySelectorAll = (sel) => (sel === 'path' ? [bar(text('1.2만')), bar(text('7'))] : []);
    const [el] = await collect(svg);

    assert.deepEqual(el.chart.datasets[0].valueTexts, ['1.2만', null, '7']);
});

test('Chart.js 의 막대 끝에 플러그인이 적은 값은 읽히고, 축의 글과 적지 않은 차트의 값은 아니다', async () => {
    const chartOf = (writes) => {
        const ctx = {
            textAlign: 'center', fillText() {}, measureText: () => ({ width: 30 }), getTransform: () => ({ a: 1, b: 0, c: 0, d: 1, e: 0, f: 0 }),
        };
        const iScale = { axis: 'x', type: 'category', getLabels: () => ['1월', '2월'] };
        return {
            ctx, chartArea: { left: 50, right: 450, top: 20, bottom: 250 }, config: { type: 'bar' }, options: {}, scales: {},
            data: { labels: ['1월', '2월'], datasets: [{ label: '매출' }] }, isDatasetVisible: () => true,
            draw() { writes.forEach(([t, x, y]) => ctx.fillText(t, x, y)); },
            getDatasetMeta: () => ({ type: 'bar', iScale, vScale: { axis: 'y', position: 'left' },
                _parsed: [{ x: 0, y: 1200 }, { x: 1, y: 900 }], data: [{ x: 150, y: 60, options: {} }, { x: 350, y: 120, options: {} }] }),
        };
    };
    const read = async (writes) => {
        const chart = chartOf(writes);
        const canvas = node('CANVAS', [0, 0, 500, 280]);
        const [el] = await collect(canvas, { getChart: () => chart });
        assert.equal(Object.hasOwn(chart.ctx, 'fillText'), false);
        return el.chart.datasets[0].valueTexts;
    };
    const axis = [['1,000', 30, 60], ['1월', 150, 262]];

    assert.deepEqual(await read([...axis, ['1,200원', 150, 52], ['900원', 350, 112]]), ['1,200원', '900원']);
    assert.equal(await read(axis), null);
});

test('막대에만 적은 값은 곁을 지나는 꺾은선의 값이 되지 않고, 둘 다 적으면 저마다 제 값을 받는다', async () => {
    const labels = ['1월', '2월', '3월', '4월'];
    const at = (ys) => ys.map((y, i) => ({ x: 100 + 100 * i, y, options: {} }));
    const bars = [100, 140, 70, 160];
    const barTexts = ['1,200', '900', '1,500', '700'];
    const read = async (line, writes) => {
        const ctx = {
            textAlign: 'center', fillText() {}, measureText: () => ({ width: 30 }), getTransform: () => ({ a: 1, b: 0, c: 0, d: 1, e: 0, f: 0 }),
        };
        const metas = [['line', [12.1, 10.2, 14.4, 9], line], ['bar', [1200, 900, 1500, 700], bars]].map(([type, values, ys]) => ({
            type, iScale: { axis: 'x', type: 'category', getLabels: () => labels }, vScale: { axis: 'y', position: 'left' },
            _parsed: values.map((y, x) => ({ x, y })), data: at(ys),
        }));
        const chart = {
            ctx, chartArea: { left: 50, right: 450, top: 20, bottom: 250 }, config: { type: 'bar' }, options: {}, scales: {},
            data: { labels, datasets: [{ label: '이익률' }, { label: '매출' }] }, isDatasetVisible: () => true,
            draw() { writes.forEach(([t, x, y]) => ctx.fillText(t, x, y)); }, getDatasetMeta: (i) => metas[i],
        };
        const [el] = await collect(node('CANVAS', [0, 0, 500, 280]), { getChart: () => chart });
        return el.chart.datasets.map((d) => d.valueTexts);
    };
    const above = (texts, ys) => texts.map((t, i) => [t, 100 + 100 * i, ys[i] - 8]);

    // The line passes nearer to some of the bars' values than the bars do.
    assert.deepEqual(await read([95, 135, 85, 40], above(barTexts, bars)), [null, barTexts]);
    assert.deepEqual(await read([95, 135, 75, 150], above(barTexts, bars)), [null, barTexts]);

    const line = [60, 80, 120, 110];
    const lineTexts = ['12.1%', '10.2%', '14.4%', '9%'];
    assert.deepEqual(await read(line, [...above(barTexts, bars), ...above(lineTexts, line)]), [lineTexts, barTexts]);
});

test('긴 페이지의 한 토막 안에 놓인 큰 그림은 팝업이 아니다', async () => {
    const picture = node('DIV', [0, 0, 700, 500]);
    picture.style.position = 'absolute';
    const part = node('SECTION', [0, 0, 800, 600], {}, [picture]);
    picture.offsetParent = part;
    const body = node('BODY', [0, 0, 800, 6000], {}, [part]);
    body.querySelectorAll = (sel) => (sel === '*' ? [part, picture] : []);
    const html = node('HTML', [0, 0, 800, 6000], {}, [body]);
    html.scrollHeight = body.scrollHeight = 6000;
    const window = { innerWidth: 800, innerHeight: 600, scrollX: 0, scrollY: 0 };
    const document = { body, documentElement: html, createElement: () => ({ getContext: () => probe() }) };
    new Function('window', 'document', 'getComputedStyle', LAYOUT)(window, document, (el) => el.style);

    assert.equal((await window.__qvReportLayout.read()).kind, 'screen');
    // The same picture placed on the whole page stands over it.
    picture.offsetParent = body;
    assert.equal((await window.__qvReportLayout.read()).kind, 'modal');
});

test('값을 달지 않은 SVG 는 차트가 아니다', async () => {
    const elements = await collect(node('SVG', [0, 0, 100, 100]));

    assert.ok(elements.every((e) => e.kind !== 'chart'));
});
