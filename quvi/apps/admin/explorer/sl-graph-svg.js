/**
 * Semantic Layer 그래프를 SVG 문자열로 — Semantic Table Map(Semantic Table·Join), 한 노드의 1-hop 이웃.
 * 노드는 `<a>` 라 주소로 간다(새 탭·가운데 클릭이 산다). 색은 CSS(`sl-graph__*`)가 정한다.
 */
import { mapGeometry } from './sl-graph.js';

var STRIPE_CLASS = ['sl-graph__stripe', 'sl-graph__stripe sl-graph__stripe--1', 'sl-graph__stripe sl-graph__stripe--2',
    'sl-graph__stripe sl-graph__stripe--3', 'sl-graph__stripe sl-graph__stripe--4', 'sl-graph__stripe sl-graph__stripe--5'];
var STRIPES = STRIPE_CLASS.length;

function esc(s) {
    return DOMUtils.escapeHtml(s);
}

/** 같은 이름은 어느 그림에서나 같은 띠 색이다. */
export function stripeOf(name) {
    var h = 0, s = String(name || '');
    for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0;
    return Math.abs(h) % STRIPES;
}

var NODE_CLASS = { table: 'sl-graph__node', column: 'sl-graph__node', expression: 'sl-graph__node sl-graph__node--expression',
    join: 'sl-graph__node sl-graph__node--join', context: 'sl-graph__node sl-graph__node--context' };

function textWidth(label, px) { return Math.min(Math.max(String(label).length * px, 40), 240); }

/**
 * node: { key, kind, x, y, label, meta, href, focus, hub, small, side('right'|'left'|'below') }
 * key 는 hover 가 이웃을 밝힐 때 쓰는 것이라 화면 안에서만 유일하면 된다.
 */
export function nodeSvg(node) {
    var g = '<a class="' + NODE_CLASS[node.kind] + (node.focus ? ' sl-graph__node--focus' : '') + '" data-key="' + esc(node.key) + '"'
        + (node.href ? ' href="' + esc(node.href) + '"' : '') + ' transform="translate(' + Math.round(node.x) + ',' + Math.round(node.y) + ')">'
        + '<title>' + esc(node.title || node.label) + '</title>';
    var side = node.side || 'right';
    if (node.kind === 'table') {
        var w = Math.max(textWidth(node.label, node.small ? 7.2 : 7.8) + 26, node.meta ? textWidth(node.meta, 7) + 26 : 0, node.small ? 96 : 120);
        var h = node.small ? 30 : (node.meta ? 44 : 32);
        if (node.hub) g += '<rect class="sl-graph__hub" x="' + (-w / 2 - 6) + '" y="' + (-h / 2 - 6) + '" width="' + (w + 12) + '" height="' + (h + 12) + '" rx="10"/>';
        g += '<rect class="sl-graph__box" x="' + (-w / 2) + '" y="' + (-h / 2) + '" width="' + w + '" height="' + h + '" rx="6"/>';
        g += '<rect class="' + STRIPE_CLASS[stripeOf(node.label)] + '" x="' + (-w / 2) + '" y="' + (-h / 2) + '" width="4" height="' + h + '" rx="2"/>';
        g += '<text class="sl-graph__label" x="' + (-w / 2 + 12) + '" y="' + (node.meta ? -3 : 4) + '">' + esc(node.label) + '</text>';
        if (node.meta) g += '<text class="sl-graph__meta" x="' + (-w / 2 + 12) + '" y="12">' + esc(node.meta) + '</text>';
        node.width = w;
        return g + '</a>';
    }
    if (node.kind === 'expression') g += '<path class="sl-graph__mark" d="M0,-8 L8,0 L0,8 L-8,0 Z"/>';
    else if (node.kind === 'column') g += '<circle class="sl-graph__mark" r="6"/>';
    else if (node.kind === 'join') g += '<circle class="sl-graph__mark" r="7"/>';
    else g += '<rect class="sl-graph__mark" x="-7" y="-7" width="14" height="14" rx="3"/>';
    if (side === 'below') g += '<text class="sl-graph__label sl-graph__label--strong" x="0" y="22" text-anchor="middle">' + esc(node.label) + '</text>';
    else if (side === 'left') g += '<text class="sl-graph__label" x="-13" y="4" text-anchor="end">' + esc(node.label) + '</text>';
    else g += '<text class="sl-graph__label" x="13" y="4">' + esc(node.label) + '</text>';
    return g + '</a>';
}

var EDGE_CLASS = { join: 'sl-graph__edge', ref: 'sl-graph__edge sl-graph__edge--ref', cite: 'sl-graph__edge sl-graph__edge--cite' };

/**
 * edge: { a, b, kind('join'|'ref'|'cite'), x1,y1,x2,y2, label, curve, route, href, title }
 * href 가 있으면 선이 링크다 — 눈에 보이는 선은 얇아 누르기 어려워, 투명한 굵은 선을 함께 깔아 그것이 click 을 받는다.
 */
export function edgeSvg(e) {
    var ends = ' data-a="' + esc(e.a) + '" data-b="' + esc(e.b) + '"' + (e.route ? ' data-route="' + esc(e.route) + '"' : '');
    var shape = function (cls) {
        var attrs = ' class="' + cls + '"' + ends;
        return e.curve ? '<path' + attrs + ' d="' + e.curve + '"/>'
            : '<line' + attrs + ' x1="' + Math.round(e.x1) + '" y1="' + Math.round(e.y1) + '" x2="' + Math.round(e.x2) + '" y2="' + Math.round(e.y2) + '"/>';
    };
    var s = e.href
        ? '<a class="sl-graph__edge-link" href="' + esc(e.href) + '"' + ' data-a="' + esc(e.a) + '" data-b="' + esc(e.b) + '">'
            + (e.title ? '<title>' + esc(e.title) + '</title>' : '') + shape('sl-graph__edge-hit') + shape(EDGE_CLASS[e.kind]) + '</a>'
        : shape(EDGE_CLASS[e.kind]);
    if (e.label) {
        s += '<text class="sl-graph__edge-label" data-a="' + esc(e.a) + '" data-b="' + esc(e.b) + '" x="' + Math.round((e.x1 + e.x2) / 2)
            + '" y="' + Math.round((e.y1 + e.y2) / 2 - 5) + '" text-anchor="middle">' + esc(e.label) + '</text>';
    }
    return s;
}

function svgOpen(w, h, label, cls) {
    // 폭은 그린 판의 크기다 — 칸이 넓어도 키우지 않고 좁으면 줄인다(CSS max-width).
    return '<svg class="' + (cls || 'sl-graph') + '" width="' + w + '" height="' + h + '" viewBox="0 0 ' + w + ' ' + h + '" role="img" aria-label="' + esc(label) + '">';
}

var measureCtx = null;
/** 지도의 글자 폭(px) — 화면 글꼴로 잰다. 글자 수로 어림하면 한글 이름이 상자 밖으로 넘친다. */
function mapMeasure() {
    if (!measureCtx) measureCtx = document.createElement('canvas').getContext('2d');
    var root = getComputedStyle(document.documentElement), raw = root.getPropertyValue('--font-size-xs').trim();
    var px = /rem$/.test(raw) ? parseFloat(raw) * parseFloat(root.fontSize) : (parseFloat(raw) || 12);
    var family = getComputedStyle(document.body).fontFamily;
    return function (text, kind) {
        measureCtx.font = (kind === 'head' || kind === 'edge' ? '600 ' : '400 ') + px + 'px ' + family;
        return measureCtx.measureText(String(text)).width;
    };
}

/**
 * Semantic Table Map — Join 이 있는 Semantic Table 만 그린다(없는 것은 따로 센다). Semantic Table 은 칸에 선 table 상자, Join 은 상자 옆구리의
 * 포트를 잇는 꺾은 선이고, 다른 선을 넘는 자리는 ⌒ 로 넘긴다. `extras`(Expression)는 처음 딛는 Semantic Table 상자 안의 칩이다.
 * 그림은 판(.sl-map) 안의 카메라(.sl-map__camera)에 그린다 — 확대·이동은 wireMap 이 그 transform 으로 한다.
 * models: [{ key, label, sub, meta, href, hub, title }], joins: [{ key, label, href, modelKeys }], extras: [{ key, label, href, modelKeys }],
 * cells: 사람이 옮긴 칸({ key: { col, row } }), text: { more(names), models(names) } — 칩 tooltip 문구.
 * 돌려주는 것은 { html, width, height } — 판 크기는 부르는 쪽이 html 에서 긁지 않고 이 값으로 받는다.
 */
export function joinGraphSvg(models, joins, extras, label, cells, text) {
    extras = extras || [];
    var geo = mapGeometry(models, joins, extras, mapMeasure(), cells);
    var byKey = {}, exprByKey = {};
    models.forEach(function (m) { byKey[m.key] = m; });
    extras.forEach(function (x) { exprByKey[x.key] = x; });
    var s = '<svg class="sl-graph sl-graph--map" role="img" aria-label="' + esc(label) + '" data-w="' + geo.W + '" data-h="' + geo.H + '" data-bw="' + geo.bw
        + '" data-base-h="' + geo.baseH + '" data-cells="' + esc(JSON.stringify(geo.cells)) + '"><g class="sl-map__camera"><g id="sl-map-content">'
        + '<rect class="sl-map__floor" width="' + geo.W + '" height="' + geo.H + '" rx="6"/>';
    geo.routes.forEach(function (r, i) { s += mapEdgeSvg(r, i, geo.hop); });
    models.forEach(function (m) { s += tableBoxSvg(geo.boxes[m.key], m) + chipsSvg(geo, geo.boxes[m.key], byKey, exprByKey, text); });
    // 이름표는 모든 선 위 한 겹에 — 뒤에 그린 선이 앞 이름표를 덮지 않게.
    geo.routes.forEach(function (r, i) {
        var L = r.label, ends = ' data-a="' + esc(r.a) + '" data-b="' + esc(r.b) + '"';
        s += '<g class="sl-graph__join-tag" data-j="' + i + '"' + ends + '>'
            + (L.leader ? '<line class="sl-graph__join-leader" x1="' + Math.round(L.leader[0]) + '" y1="' + Math.round(L.leader[1]) + '" x2="' + L.x + '" y2="' + L.y + '"/>' : '')
            + '<rect x="' + (L.x - L.w / 2) + '" y="' + (L.y - L.h / 2) + '" width="' + L.w + '" height="' + L.h + '" rx="' + (L.h / 2) + '"/>'
            + '<text x="' + L.x + '" y="' + (L.y + 4) + '" text-anchor="middle">' + esc(r.join.label) + '</text></g>';
    });
    return { html: s + '<g class="sl-map__overlay"></g></g></g></svg>', width: geo.W, height: geo.H };
}

/** 꺾은 선의 path — 가로 토막은 교차하는 자리(hops)에서 반원으로 넘어간다. */
function hopPath(r, R) {
    var d = 'M' + r.pts[0][0] + ',' + r.pts[0][1];
    for (var i = 0; i < r.pts.length - 1; i++) {
        var p = r.pts[i], q = r.pts[i + 1], dir = q[0] > p[0] ? 1 : -1, seg = i;
        r.hops.filter(function (h) { return h[0] === seg; }).map(function (h) { return h[1]; })
            .sort(function (u, v) { return dir * (u - v); })
            .forEach(function (hx) {
                d += ' L' + (hx - dir * R) + ',' + p[1] + ' A' + R + ',' + R + ' 0 0 ' + (dir > 0 ? 1 : 0) + ' ' + (hx + dir * R) + ',' + p[1];
            });
        d += ' L' + q[0] + ',' + q[1];
    }
    return d;
}

function mapEdgeSvg(r, i, hop) {
    var d = hopPath(r, hop), ends = ' data-a="' + esc(r.a) + '" data-b="' + esc(r.b) + '"', tag = r.join.href ? 'a' : 'g';
    var first = r.pts[0], last = r.pts[r.pts.length - 1];
    // 보이는 선은 얇아 누르기 어렵다 — 투명한 굵은 선(hit)이 click 을 받는다. 흰 테(halo)가 넘어가는 자리를 또렷하게 한다.
    return '<' + tag + ' class="sl-graph__edge-link" data-j="' + i + '"' + ends + (r.join.href ? ' href="' + esc(r.join.href) + '"' : '') + '>'
        + '<title>' + esc(r.join.label) + '</title>'
        + '<path class="sl-graph__edge-halo" d="' + d + '"/><path class="sl-graph__edge-hit" d="' + d + '"/>'
        + '<path class="sl-graph__edge"' + ends + ' d="' + d + '"/>'
        + '<circle class="sl-graph__port"' + ends + ' cx="' + first[0] + '" cy="' + first[1] + '" r="3"/>'
        + '<circle class="sl-graph__port"' + ends + ' cx="' + last[0] + '" cy="' + last[1] + '" r="3"/></' + tag + '>';
}

/** Semantic Table Map 의 table 상자 — 머리에 Semantic Table 이름, 몸에 물리 table 과 Join 수. 넘치는 이름은 줄이고 tooltip 이 전체를 보인다. */
function tableBoxSvg(b, m) {
    var head = 24, title = b.labelCut ? m.label + (m.title ? '\n' + m.title : '') : (m.title || m.label);
    var g = '<a class="sl-graph__node" data-key="' + esc(b.key) + '" data-col="' + b.col + '" data-row="' + b.row + '"' + (m.href ? ' href="' + esc(m.href) + '"' : '')
        + ' transform="translate(' + b.x + ',' + b.y + ')"><title>' + esc(title) + '</title>';
    if (m.hub) g += '<rect class="sl-graph__hub" x="-5" y="-5" width="' + (b.w + 10) + '" height="' + (b.h + 10) + '" rx="8"/>';
    g += '<rect class="sl-graph__box" x="0" y="0" width="' + b.w + '" height="' + b.h + '" rx="4"/>';
    g += '<path class="sl-graph__head ' + STRIPE_CLASS[stripeOf(m.label)] + '" d="M0,4 a4,4 0 0 1 4,-4 h' + (b.w - 8)
        + ' a4,4 0 0 1 4,4 v' + (head - 4) + ' h' + (-b.w) + ' Z"/>';
    g += '<text class="sl-graph__label sl-graph__label--head" x="10" y="16">' + esc(b.label) + '</text>';
    g += '<line class="sl-graph__rule" x1="0" y1="' + head + '" x2="' + b.w + '" y2="' + head + '"/>';
    if (b.sub) g += '<text class="sl-graph__meta" x="10" y="' + (head + 15) + '">' + esc(b.sub) + '</text>';
    if (b.meta) g += '<text class="sl-graph__meta" x="10" y="' + (head + (b.sub ? 31 : 16)) + '">' + esc(b.meta) + '</text>';
    if (b.chips.length) g += '<line class="sl-graph__rule" x1="0" y1="62" x2="' + b.w + '" y2="62"/>';
    return g + '</a>';
}

/** 상자 안 Expression 칩 — 상자(<a>) 안에 링크를 둘 수 없어 같은 자리에 겹쳐 그린다. 끌어 옮길 때 상자와 함께 움직인다. */
function chipsSvg(geo, b, byKey, exprByKey, text) {
    if (!b.chips.length) return '';
    var s = '<g class="sl-graph__chips" data-key="' + esc(b.key) + '" transform="translate(' + b.x + ',' + b.y + ')">';
    b.chips.forEach(function (c) {
        var cx = 8 + c.dx, cy = geo.baseH + 6 + c.line * (geo.chipH + geo.chipGap), rect = '<rect x="' + cx + '" y="' + cy + '" width="' + c.w + '" height="' + geo.chipH + '" rx="4"/>';
        if (c.more) {
            s += '<g class="sl-graph__chip sl-graph__chip--more"><title>' + esc(text.more(c.more)) + '</title>' + rect
                + '<text x="' + (cx + c.w / 2) + '" y="' + (cy + 13) + '" text-anchor="middle">+' + c.more.length + '</text></g>';
            return;
        }
        var x = exprByKey[c.key] || {}, tip = c.label + (c.others.length ? '\n' + text.models([b.key].concat(c.others).map(function (k) { return byKey[k].label; })) : '');
        s += '<a class="sl-graph__chip"' + (x.href ? ' href="' + esc(x.href) + '"' : '') + ' data-others="' + esc(c.others.join('\n')) + '" data-cx="' + Math.round(b.x + cx + c.w / 2)
            + '" data-cy="' + Math.round(b.y + cy + geo.chipH / 2) + '"><title>' + esc(tip) + '</title>' + rect
            + '<path class="sl-graph__chip-mark" d="M' + (cx + 9) + ',' + (cy + 5) + ' l4,4 l-4,4 l-4,-4 Z"/>'
            + '<text class="sl-graph__chip-text" x="' + (cx + 17) + '" y="' + (cy + 13) + '">' + esc(c.text) + '</text>'
            + (c.others.length ? '<text class="sl-graph__chip-multi" x="' + (cx + c.w - 5) + '" y="' + (cy + 13) + '" text-anchor="end">⇄' + (c.others.length + 1) + '</text>' : '')
            + '</a>';
    });
    return s + '</g>';
}

function translateOf(n) {
    var m = /translate\(([-\d.]+),([-\d.]+)\)/.exec(n.getAttribute('transform') || '');
    return m ? { x: Number(m[1]), y: Number(m[2]) } : { x: 0, y: 0 };
}

var mapResize = null;
/**
 * Semantic Table Map 의 판 — 확대·축소(버튼·판을 누른 뒤 휠·Ctrl/⌘+휠·+ − 0 키), 빈 곳을 끌어 옮기기, 미니맵, 상자를 다른 칸으로 끌어 옮기기,
 * 선에 올리면 그 Join 이름표, Expression 칩에 올리면 딛는 다른 Semantic Table 로 점선. 그린 뒤 한 번 부른다.
 * view({ k, tx, ty, engaged }) 는 부르는 쪽이 들고 있다 — 다시 그려도(칸 옮기기·Expression 켜기) 보던 자리에 선다. 비어 있으면 처음 자리를 정한다.
 * onMoved(cells) 는 상자를 다른 칸에 놓을 때 — 모든 상자의 칸({ key: { col, row } }, 그 칸에 있던 Semantic Table 과 자리를 바꾼 뒤)이다.
 * 부르는 쪽이 기억해 다시 그린다.
 */
export function wireMap(wrap, view, onMoved) {
    var svg = wrap && wrap.querySelector('svg.sl-graph--map');
    if (!svg) return;
    var cam = svg.querySelector('.sl-map__camera'), overlay = svg.querySelector('.sl-map__overlay');
    var W = Number(svg.getAttribute('data-w')), H = Number(svg.getAttribute('data-h'));
    var bw = Number(svg.getAttribute('data-bw')), baseH = Number(svg.getAttribute('data-base-h'));
    var cells = JSON.parse(svg.getAttribute('data-cells'));
    var mini = wrap.querySelector('.sl-map__mini'), miniView = mini && mini.querySelector('.sl-map__mini-view');
    var pct = wrap.querySelector('[data-zoom="reset"]');
    var MIN = 0.25, MAX = 2.5;

    function apply() {
        cam.setAttribute('transform', 'translate(' + Math.round(view.tx) + ',' + Math.round(view.ty) + ') scale(' + view.k + ')');
        if (pct) pct.textContent = Math.round(view.k * 100) + '%';
        if (!mini) return;
        var w = wrap.clientWidth, h = wrap.clientHeight;
        mini.hidden = W * view.k <= w + 1 && H * view.k <= h + 1;
        miniView.setAttribute('x', -view.tx / view.k);
        miniView.setAttribute('y', -view.ty / view.k);
        miniView.setAttribute('width', w / view.k);
        miniView.setAttribute('height', h / view.k);
    }
    function zoomAt(k, mx, my) {
        k = Math.max(MIN, Math.min(MAX, k));
        view.tx = mx - (mx - view.tx) * k / view.k;
        view.ty = my - (my - view.ty) * k / view.k;
        view.k = k;
        apply();
    }
    function fit(floor) {
        var w = wrap.clientWidth, h = wrap.clientHeight, k = Math.max(floor, Math.min(1, w / W, h / H));
        view.k = k;
        view.tx = (w - W * k) / 2;
        view.ty = H * k > h ? 0 : (h - H * k) / 2;
        apply();
    }
    // 처음에는 100% 를 넘기지 않고 다 들어가게 — 50% 밑으로 줄여야 들어가면 글자를 못 읽으니 50% 에서 가운데(Join 이 가장
    // 많은 Model 의 열)를 보인다. '맞춤' 버튼은 이 바닥 없이 다 보인다.
    if (view.k == null) fit(0.5); else apply();
    function center() { return [wrap.clientWidth / 2, wrap.clientHeight / 2]; }

    wrap.querySelector('.sl-map__zoom').addEventListener('click', function (ev) {
        var b = ev.target.closest('[data-zoom]'), c = center();
        if (!b) return;
        var z = b.getAttribute('data-zoom');
        if (z === 'in') zoomAt(view.k * 1.25, c[0], c[1]);
        else if (z === 'out') zoomAt(view.k / 1.25, c[0], c[1]);
        else if (z === 'reset') zoomAt(1, c[0], c[1]);
        else fit(MIN);
    });
    // 판을 누르기 전의 휠은 페이지 몫이다 — 지나가던 휠을 지도가 가로채면 그 아래 Model 목록으로 못 간다. 판을 한 번 누르면
    // 휠이 확대·축소가 되고, 포인터가 판을 벗어나면 다시 페이지 몫이다. 다시 그려도(상자 옮기기) 판 위에 있으면 이어 간다.
    // 핀치는 브라우저가 ctrlKey 로 보내 누르지 않아도 확대·축소다.
    function engage(on) {
        view.engaged = on;
        wrap.classList.toggle('sl-map--engaged', on);
    }
    engage(!!view.engaged && wrap.matches(':hover'));
    wrap.addEventListener('pointerdown', function () { engage(true); });
    wrap.addEventListener('pointerleave', function () { engage(false); });
    wrap.addEventListener('wheel', function (ev) {
        if (!view.engaged && !ev.ctrlKey && !ev.metaKey) return;
        ev.preventDefault();
        var r = wrap.getBoundingClientRect();
        zoomAt(view.k * Math.exp(-ev.deltaY * 0.004), ev.clientX - r.left, ev.clientY - r.top);
    }, { passive: false });
    wrap.addEventListener('keydown', function (ev) {
        if (ev.ctrlKey || ev.metaKey || ev.altKey) return;
        var c = center();
        if (ev.key === '+' || ev.key === '=') zoomAt(view.k * 1.25, c[0], c[1]);
        else if (ev.key === '-') zoomAt(view.k / 1.25, c[0], c[1]);
        else if (ev.key === '0') fit(MIN);
        else return;
        ev.preventDefault();
    });

    // 빈 곳을 끌면 판이 움직인다 — 상자·선·칩·버튼 위에서 누른 것은 그쪽 몫이다.
    var pan = null;
    wrap.addEventListener('pointerdown', function (ev) {
        if (ev.button !== 0 || ev.target.closest('.sl-graph__node, .sl-graph__edge-link, .sl-graph__chip, .sl-map__zoom, .sl-map__mini')) return;
        pan = { sx: ev.clientX, sy: ev.clientY, tx: view.tx, ty: view.ty, id: ev.pointerId };
        try { wrap.setPointerCapture(ev.pointerId); } catch (e) { /* 이미 놓았다 */ }
        wrap.classList.add('sl-map--panning');
    });
    wrap.addEventListener('pointermove', function (ev) {
        if (!pan) return;
        // 버튼을 놓은 채 지나가는 움직임이면(놓는 것을 못 받았다) 끝낸다 — 누르지 않았는데 판이 따라오면 안 된다.
        if (!(ev.buttons & 1)) { endPan(); return; }
        view.tx = pan.tx + ev.clientX - pan.sx;
        view.ty = pan.ty + ev.clientY - pan.sy;
        apply();
    });
    function endPan() {
        if (!pan) return;
        try { wrap.releasePointerCapture(pan.id); } catch (e) { /* 이미 놓았다 */ }
        pan = null;
        wrap.classList.remove('sl-map--panning');
    }
    ['pointerup', 'pointercancel', 'lostpointercapture'].forEach(function (t) { wrap.addEventListener(t, endPan); });

    if (mini) {
        var miniDrag = false;
        var jump = function (ev) {
            var r = mini.getBoundingClientRect(), s = Math.min(r.width / W, r.height / H);
            var wx = (ev.clientX - r.left - (r.width - W * s) / 2) / s, wy = (ev.clientY - r.top - (r.height - H * s) / 2) / s;
            view.tx = wrap.clientWidth / 2 - wx * view.k;
            view.ty = wrap.clientHeight / 2 - wy * view.k;
            apply();
        };
        mini.addEventListener('pointerdown', function (ev) { miniDrag = true; mini.setPointerCapture(ev.pointerId); jump(ev); });
        mini.addEventListener('pointermove', function (ev) { if (miniDrag) jump(ev); });
        ['pointerup', 'pointercancel'].forEach(function (t) { mini.addEventListener(t, function () { miniDrag = false; }); });
    }

    // 상자를 끌어 다른 칸에 놓는다. 선은 놓은 뒤 다시 그린다 — 차선·교차는 칸 배치 전체로 정해져 한 상자만 따라오게 할 수 없다.
    // 4px 안의 움직임은 click 이고(상자는 Model 페이지로 가는 링크다), 그보다 끌었으면 이어지는 click 을 먹는다.
    var drag = null, swallow = false;
    function cellAt(x, y) {
        var col = 0, row = 0;
        cells.colLeft.forEach(function (l, i) { if (Math.abs(l + bw / 2 - x) < Math.abs(cells.colLeft[col] + bw / 2 - x)) col = i; });
        cells.rowTop.forEach(function (t, i) { if (Math.abs(t + baseH / 2 - y) < Math.abs(cells.rowTop[row] + baseH / 2 - y)) row = i; });
        return { col: col, row: row };
    }
    svg.addEventListener('pointerdown', function (ev) {
        if (ev.button !== 0) return;
        var n = ev.target.closest('.sl-graph__node');
        if (!n) return;
        var key = n.getAttribute('data-key');
        drag = { node: n, key: key, sx: ev.clientX, sy: ev.clientY, from: translateOf(n), id: ev.pointerId, moved: false,
            chips: Array.prototype.filter.call(svg.querySelectorAll('.sl-graph__chips'), function (c) { return c.getAttribute('data-key') === key; })[0] };
    });
    svg.addEventListener('pointermove', function (ev) {
        if (!drag) return;
        var dx = (ev.clientX - drag.sx) / view.k, dy = (ev.clientY - drag.sy) / view.k;
        if (!drag.moved) {
            if (Math.abs(ev.clientX - drag.sx) + Math.abs(ev.clientY - drag.sy) < 4) return;
            drag.moved = true;
            svg.classList.add('sl-graph--dragging');
            try { svg.setPointerCapture(drag.id); } catch (e) { /* 이미 놓았다 */ }
        }
        var x = drag.from.x + dx, y = drag.from.y + dy, t = 'translate(' + Math.round(x) + ',' + Math.round(y) + ')';
        drag.node.setAttribute('transform', t);
        if (drag.chips) drag.chips.setAttribute('transform', t);
        drag.cell = cellAt(x + bw / 2, y + baseH / 2);
        overlay.innerHTML = '<rect class="sl-map__drop" x="' + cells.colLeft[drag.cell.col] + '" y="' + cells.rowTop[drag.cell.row] + '" width="' + bw + '" height="' + baseH + '" rx="4"/>';
    });
    function endDrag() {
        if (!drag) return;
        var d = drag;
        drag = null;
        if (!d.moved) return;
        swallow = true;
        // click 이 오지 않는 브라우저도 있다(capture 뒤 다른 요소 위에서 놓음) — 남은 막음을 거둔다.
        setTimeout(function () { swallow = false; }, 400);
        svg.classList.remove('sl-graph--dragging');
        overlay.innerHTML = '';
        var same = d.cell && String(d.cell.col) === d.node.getAttribute('data-col') && String(d.cell.row) === d.node.getAttribute('data-row');
        if (d.cell && !same && onMoved) {
            var all = {}, from = { col: Number(d.node.getAttribute('data-col')), row: Number(d.node.getAttribute('data-row')) };
            Object.keys(nodeOf).forEach(function (k) {
                var c = { col: Number(nodeOf[k].getAttribute('data-col')), row: Number(nodeOf[k].getAttribute('data-row')) };
                all[k] = c.col === d.cell.col && c.row === d.cell.row ? from : c;
            });
            all[d.key] = { col: d.cell.col, row: d.cell.row };
            onMoved(all);
            return;
        }
        var back = 'translate(' + d.from.x + ',' + d.from.y + ')';
        d.node.setAttribute('transform', back);
        if (d.chips) d.chips.setAttribute('transform', back);
    }
    svg.addEventListener('pointerup', endDrag);
    svg.addEventListener('pointercancel', endDrag);
    svg.addEventListener('click', function (ev) {
        if (!swallow) return;
        swallow = false;
        ev.preventDefault();
        ev.stopPropagation();
    }, true);

    // 선에 올리거나 키보드로 닿으면 그 선의 이름표만 켠다.
    svg.querySelectorAll('.sl-graph__edge-link').forEach(function (e) {
        var tag = svg.querySelector('.sl-graph__join-tag[data-j="' + e.getAttribute('data-j') + '"]');
        var on = function () { tag.classList.add('sl-graph__join-tag--on'); }, off = function () { tag.classList.remove('sl-graph__join-tag--on'); };
        e.addEventListener('mouseenter', on);
        e.addEventListener('mouseleave', off);
        e.addEventListener('focus', on);
        e.addEventListener('blur', off);
    });
    // 여러 Model 을 딛는 Expression 칩 — 올리면 딛는 다른 Model 상자로 점선을 긋는다. 늘 그어 두면 선 사이를 가로지르는 실뭉치가 된다.
    var nodeOf = {};
    svg.querySelectorAll('.sl-graph__node').forEach(function (n) { nodeOf[n.getAttribute('data-key')] = n; });
    svg.querySelectorAll('.sl-graph__chip[data-others]').forEach(function (c) {
        var others = c.getAttribute('data-others').split('\n').filter(Boolean);
        if (!others.length) return;
        var show = function () {
            if (drag && drag.moved) return;
            var sx = c.getAttribute('data-cx'), sy = c.getAttribute('data-cy'), h = '';
            others.forEach(function (k) {
                var n = nodeOf[k];
                if (!n) return;
                var p = translateOf(n), tx = Math.round(p.x + bw / 2), ty = Math.round(p.y + baseH / 2);
                h += '<path class="sl-graph__edge--ref sl-map__x-ref" d="M' + sx + ',' + sy + ' L' + tx + ',' + ty + '"/><circle class="sl-map__x-dot" cx="' + tx + '" cy="' + ty + '" r="4"/>';
                n.classList.add('sl-graph__node--x-target');
            });
            overlay.innerHTML = h;
        };
        var hide = function () {
            overlay.innerHTML = '';
            svg.querySelectorAll('.sl-graph__node--x-target').forEach(function (n) { n.classList.remove('sl-graph__node--x-target'); });
        };
        c.addEventListener('mouseenter', show);
        c.addEventListener('mouseleave', hide);
        c.addEventListener('focus', show);
        c.addEventListener('blur', hide);
    });
    // 다시 그릴 때마다(칸 옮기기·Expression 켜기) 판이 새로 생긴다 — 앞 판의 handler 를 떼지 않으면 창 크기가 바뀔 때까지
    // 떨어져 나간 판이 handler 마다 메모리에 남는다.
    if (mapResize) window.removeEventListener('resize', mapResize);
    mapResize = function () {
        if (!document.body.contains(wrap)) { window.removeEventListener('resize', mapResize); mapResize = null; return; }
        apply();
    };
    window.addEventListener('resize', mapResize);
}

/**
 * 한 노드와 그 1-hop 이웃 — 가운데 노드를 둘러 타원으로 놓는다. 이웃이 `max` 를 넘으면 앞의 것만 그린다
 * (부르는 쪽이 나머지 수를 적는다). neighbors: [{ key, kind, label, href, edge('join'|'ref'|'cite') }] — kind 'context' 는
 * Semantic Context 항목이다.
 */
export function neighborhoodSvg(center, neighbors, label) {
    var W = 520, H = neighbors.length > 8 ? 380 : 320, cx = W / 2, cy = H / 2, RX = 150, RY = H / 2 - 40;
    var s = svgOpen(W, H, label);
    var pts = neighbors.map(function (n, i) {
        var a = -Math.PI / 2 + (2 * Math.PI * i) / Math.max(neighbors.length, 1);
        return { x: cx + RX * Math.cos(a), y: cy + RY * Math.sin(a) };
    });
    neighbors.forEach(function (n, i) {
        s += edgeSvg({ a: center.key, b: n.key, kind: n.edge, x1: cx, y1: cy, x2: pts[i].x, y2: pts[i].y });
    });
    neighbors.forEach(function (n, i) {
        s += nodeSvg({ key: n.key, kind: n.kind, x: pts[i].x, y: pts[i].y, label: n.label, href: n.href, small: true,
            side: pts[i].x < cx - 1 ? 'left' : 'right', title: n.title });
    });
    s += nodeSvg({ key: center.key, kind: center.kind, x: cx, y: cy, label: center.label, small: true, focus: true, side: 'below' });
    return s + '</svg>';
}

/** hover 한 노드와 그 간선의 끝만 밝힌다. 그린 뒤 한 번 부른다. */
export function wireGraphHover(svg) {
    if (!svg) return;
    svg.querySelectorAll('.sl-graph__node').forEach(function (n) {
        // 키보드로 상자에 닿아도 같은 일 — Semantic Table Map 의 Join 이름은 밝힌 선에만 보이므로 hover 만 받으면 키보드로는 못 읽는다
        n.addEventListener('focus', function () { n.dispatchEvent(new Event('mouseenter')); });
        n.addEventListener('blur', function () { n.dispatchEvent(new Event('mouseleave')); });
        n.addEventListener('mouseenter', function () {
            var key = n.getAttribute('data-key'), lit = {};
            lit[key] = true;
            svg.querySelectorAll('[data-a]').forEach(function (e) {
                var a = e.getAttribute('data-a'), b = e.getAttribute('data-b');
                if (a === key || b === key) { e.classList.add('sl-graph--lit'); lit[a] = lit[b] = true; }
            });
            // Semantic Table Map 의 Expression 칩은 상자 밖 형제라 같은 key 로 함께 밝힌다
            svg.querySelectorAll('.sl-graph__node, .sl-graph__chips').forEach(function (m) {
                if (lit[m.getAttribute('data-key')]) m.classList.add('sl-graph--lit');
            });
            svg.classList.add('sl-graph--hovering');
        });
        n.addEventListener('mouseleave', function () {
            svg.classList.remove('sl-graph--hovering');
            svg.querySelectorAll('.sl-graph--lit').forEach(function (e) { e.classList.remove('sl-graph--lit'); });
        });
    });
}
