// LookAtCanvas 의 두 쪽.
//
// 1) reportLook — 보고서 iframe 안에서 돈다. 부모가 다리 포트로 'report-look' 을 보내면 데이터와 글꼴이 다 오기를 기다리고, 주어진
//    입력(누르기·스크롤·키)을 차례로 한 뒤, 잠깐 지켜보고, 사람이 보는 것을 재어 'report-look-response' 로 같은 포트에 답한다.
//    서버로 직접 가지 않는다 — 답은 부모가 받아 채팅 연결로 보낸다.
// 2) LookSummary — 부모 쪽. iframe 이 보낸 날것을 반복 줄 접기·글 자르기·상한으로 줄인다. iframe 의 답은 보고서 JS 가 만질 수 있는
//    값이라 부모가 모양과 크기를 다시 세운다(서버도 한 번 더 세운다).
//
// ⛔ reportLook 은 함수 본문을 문자열로 떼어 srcdoc 에 심는다(report-layout-collector.js 와 같다). 바깥 식별자를 참조하지 말고,
// 화살표 함수·let/const·optional chaining 도 쓰지 않는다.
function reportLook() {
    var bridge = window.__qvBridge;
    if (!bridge) return;
    var SKIP = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, LINK: 1, META: 1, HEAD: 1, TITLE: 1 };
    var SHAPES = 'path,rect,circle,ellipse,line,polyline,polygon,text,image,use';
    var RAW_MAX = 2000;
    var WATCH_NODES_MAX = 600;
    var CHART_MIN = 40;
    var errors = [];
    var pendingFetch = 0;
    var lastNet = Date.now();

    function noteError(message) {
        if (errors.length < 20) errors.push(String(message || 'error'));
    }
    window.addEventListener('error', function (e) {
        if (typeof ErrorEvent !== 'undefined' && e instanceof ErrorEvent) noteError(e.message);
    }, true);
    window.addEventListener('unhandledrejection', function (e) {
        var r = e.reason;
        noteError('Unhandled rejection: ' + ((r && r.message) || String(r)));
    });
    document.addEventListener('securitypolicyviolation', function (e) {
        noteError('CSP blocked: ' + e.violatedDirective + ' ' + e.blockedURI);
    });

    // 데이터는 서버가 심은 fetch 덮개가 이 다리로 부른다 — 오가는 것을 세어 "다 왔다" 를 안다. 덮개보다 먼저 서야 해서 head 앞쪽에 심는다.
    var send = bridge.send;
    bridge.send = function (m) {
        if (m && m.type === 'report-fetch-dataset') {
            pendingFetch += 1;
            lastNet = Date.now();
        }
        return send.apply(bridge, arguments);
    };

    function sleep(ms) {
        return new Promise(function (resolve) { setTimeout(resolve, ms); });
    }

    function within(promise, ms) {
        return Promise.race([promise, sleep(ms)]);
    }

    function loaded() {
        if (document.readyState === 'complete') return Promise.resolve();
        return new Promise(function (resolve) { window.addEventListener('load', function () { resolve(); }); });
    }

    // 데이터 요청이 모두 돌아오고 잠잠해질 때까지 — 오류 묶음(100ms)도 이 사이에 온다.
    function quiet(cap) {
        var end = Date.now() + cap;
        return new Promise(function (resolve) {
            (function poll() {
                if (Date.now() >= end || (pendingFetch === 0 && Date.now() - lastNet >= 400)) return resolve();
                setTimeout(poll, 100);
            })();
        });
    }

    function layout() {
        return bridge.layout || null;
    }

    function hidden(cs) {
        var L = layout();
        if (L) return L.hidden(cs);
        return cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) === 0;
    }

    function vw() { return document.documentElement.clientWidth || window.innerWidth; }
    function vh() { return document.documentElement.clientHeight || window.innerHeight; }

    function boxOf(r) {
        return [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)];
    }

    function visiblePart(r) {
        var x = Math.max(0, r.left);
        var y = Math.max(0, r.top);
        var w = Math.min(vw(), r.right) - x;
        var h = Math.min(vh(), r.bottom) - y;
        return w > 0 && h > 0 ? { x: x, y: y, w: w, h: h } : null;
    }

    // 가려지지 않았는가 — 보이는 부분의 몇 점에서 맨 위가 그 요소(또는 그 안·그 조상)인가. 조상이 맨 위면 그 요소가 누르기를 통과시킬
    // 뿐 덮은 것은 없다.
    function uncovered(el, v) {
        var pts = [[v.x + v.w / 2, v.y + v.h / 2], [v.x + 1, v.y + 1], [v.x + v.w - 1, v.y + v.h - 1]];
        for (var i = 0; i < pts.length; i++) {
            var hit = document.elementFromPoint(pts[i][0], pts[i][1]);
            if (hit && (hit === el || el.contains(hit) || hit.contains(el))) return true;
        }
        return false;
    }

    function flat(text) {
        return String(text || '').replace(/\s+/g, ' ').trim();
    }

    function roleOf(el, tag) {
        var aria = el.getAttribute ? el.getAttribute('role') : null;
        if (/^H[1-6]$/.test(tag) || aria === 'heading') return 'heading';
        if (aria === 'tab') return 'tab';
        if (tag === 'BUTTON' || aria === 'button'
            || (tag === 'INPUT' && /^(button|submit|reset)$/i.test(el.type || ''))) return 'button';
        if (tag === 'A' && el.hasAttribute('href')) return 'link';
        if (tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA') return 'field';
        if (tag === 'IMG') return 'image';
        if (tag === 'CANVAS' || tag === 'SVG') {
            var r = el.getBoundingClientRect();
            return r.width >= CHART_MIN && r.height >= CHART_MIN ? 'chart' : null;
        }
        if (tag === 'TR') return 'row';
        if (tag === 'LI') return 'item';
        return null;
    }

    function textOf(el, tag, role) {
        if (role === 'field') {
            if (tag === 'SELECT') return el.selectedIndex >= 0 && el.options[el.selectedIndex] ? el.options[el.selectedIndex].text : '';
            return el.value || el.getAttribute('placeholder') || '';
        }
        if (role === 'image') return el.getAttribute('alt') || '';
        if (role === 'chart') return el.getAttribute('aria-label') || '';
        if (role === 'row') {
            var cells = [];
            for (var i = 0; i < el.cells.length; i++) cells.push(flat(el.cells[i].innerText));
            return cells.join(' | ');
        }
        return flat(el.innerText || el.textContent);
    }

    // 접을 무리 — 같은 부모 아래 같은 태그·class 의 형제.
    var parentIds = typeof WeakMap === 'function' ? new WeakMap() : null;
    var nextParentId = 1;
    function groupOf(el, tag) {
        var parent = el.parentElement;
        var id = 0;
        if (parent && parentIds) {
            id = parentIds.get(parent);
            if (!id) {
                id = nextParentId++;
                parentIds.set(parent, id);
            }
        }
        return id + '|' + tag + '.' + (typeof el.className === 'string' ? el.className : '');
    }

    function textBlock(el, cs) {
        var L = layout();
        if (L) return L.inlineOnly(el);
        return cs.display !== 'inline' && el.children.length === 0 && /\S/.test(el.textContent || '');
    }

    function walk(el, out) {
        if (out.length >= RAW_MAX) return;
        var tag = el.tagName.toUpperCase();
        if (SKIP[tag]) return;
        var cs = getComputedStyle(el);
        if (hidden(cs)) return;
        var role = roleOf(el, tag);
        if (!role && el !== document.body && textBlock(el, cs)) role = 'text';
        if (role) {
            var r = el.getBoundingClientRect();
            var v = visiblePart(r);
            if (v && uncovered(el, v)) {
                out.push({ role: role, text: textOf(el, tag, role), box: boxOf(r), group: groupOf(el, tag), el: el });
            }
            return;
        }
        for (var i = 0; i < el.children.length; i++) walk(el.children[i], out);
    }

    // ── 문제 ────────────────────────────────────────────────────────────────

    function textRect(el) {
        try {
            var range = document.createRange();
            range.selectNodeContents(el);
            var r = range.getBoundingClientRect();
            return r.width > 0 && r.height > 0 ? r : null;
        } catch (e) {
            return null;
        }
    }

    function area(a) {
        return Math.max(0, a.right - a.left) * Math.max(0, a.bottom - a.top);
    }

    function overlapArea(a, b) {
        var w = Math.min(a.right, b.right) - Math.max(a.left, b.left);
        var h = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        return w > 0 && h > 0 ? w * h : 0;
    }

    var TEXT_ROLES = { text: 1, heading: 1, button: 1, link: 1, tab: 1, item: 1 };

    function overlaps(entries, problems) {
        var texts = [];
        for (var i = 0; i < entries.length && texts.length < 400; i++) {
            var e = entries[i];
            if (!TEXT_ROLES[e.role] || !e.text) continue;
            var r = textRect(e.el);
            if (r) texts.push({ e: e, r: r });
        }
        var found = 0;
        for (var a = 0; a < texts.length && found < 10; a++) {
            for (var b = a + 1; b < texts.length && found < 10; b++) {
                var x = texts[a];
                var y = texts[b];
                if (x.e.el.contains(y.e.el) || y.e.el.contains(x.e.el)) continue;
                var shared = overlapArea(x.r, y.r);
                if (shared > 0.3 * Math.min(area(x.r), area(y.r))) {
                    problems.push({ kind: 'overlap', boxes: [boxOf(x.r), boxOf(y.r)], text: x.e.text + ' / ' + y.e.text });
                    found++;
                }
            }
        }
    }

    function clips(cs) {
        return cs.overflowX === 'hidden' || cs.overflowX === 'clip' || cs.overflowY === 'hidden' || cs.overflowY === 'clip';
    }

    // 글이 자기 상자나 잘라 내는 조상 밖으로 나갔다. 스크롤되는 상자 안은 잘린 것이 아니라 굴려 볼 수 있는 것이다.
    function clipped(entries, problems) {
        var found = 0;
        for (var i = 0; i < entries.length && found < 10; i++) {
            var e = entries[i];
            if (!TEXT_ROLES[e.role] || !e.text) continue;
            var tr = textRect(e.el);
            if (!tr) continue;
            var node = e.el;
            for (var depth = 0; node && node !== document.body && depth < 6; depth++, node = node.parentElement) {
                var cs = getComputedStyle(node);
                if (cs.overflowX === 'auto' || cs.overflowX === 'scroll' || cs.overflowY === 'auto' || cs.overflowY === 'scroll') break;
                if (!clips(cs)) continue;
                var r = node.getBoundingClientRect();
                if (tr.right > r.right + 1 || tr.bottom > r.bottom + 1 || tr.left < r.left - 1 || tr.top < r.top - 1
                    || node.scrollWidth > node.clientWidth + 1) {
                    problems.push({ kind: 'clipped', box: boxOf(e.el.getBoundingClientRect()), text: e.text });
                    found++;
                }
                break;
            }
        }
    }

    function overflowX(problems) {
        var de = document.documentElement;
        var width = Math.max(de.scrollWidth, document.body ? document.body.scrollWidth : 0);
        var by = width - de.clientWidth;
        if (by <= 1 || getComputedStyle(de).overflowX === 'hidden' || getComputedStyle(document.body).overflowX === 'hidden') return;
        var nodes = document.body.querySelectorAll('*');
        var found = 0;
        for (var i = 0; i < nodes.length && found < 3; i++) {
            var el = nodes[i];
            if (SKIP[el.tagName.toUpperCase()]) continue;
            var r = el.getBoundingClientRect();
            if (r.right <= de.clientWidth + 1 || r.width === 0) continue;
            var p = el.parentElement;
            // 넘친 가장 바깥 것만 — 그 안의 것은 같이 넘친 것이다.
            if (p && p !== document.body && p.getBoundingClientRect().right > de.clientWidth + 1) continue;
            problems.push({ kind: 'overflow-x', by: Math.round(r.right - de.clientWidth), box: boxOf(r) });
            found++;
        }
        if (!found) problems.push({ kind: 'overflow-x', by: Math.round(by) });
    }

    function canvasBlank(el) {
        try {
            var probe = document.createElement('canvas');
            probe.width = 32;
            probe.height = 32;
            var ctx = probe.getContext('2d');
            ctx.drawImage(el, 0, 0, 32, 32);
            var px = ctx.getImageData(0, 0, 32, 32).data;
            for (var i = 3; i < px.length; i += 4) if (px[i] !== 0) return false;
            return true;
        } catch (e) {
            return false;
        }
    }

    function svgBlank(el) {
        var shapes = el.querySelectorAll(SHAPES);
        for (var i = 0; i < shapes.length; i++) {
            try {
                var b = shapes[i].getBBox();
                if (b.width > 0 || b.height > 0) return false;
            } catch (e) {
                return false;
            }
        }
        return true;
    }

    function emptyCharts(entries, problems) {
        for (var i = 0; i < entries.length; i++) {
            var e = entries[i];
            if (e.role !== 'chart') continue;
            var blank = e.el.tagName.toUpperCase() === 'CANVAS' ? canvasBlank(e.el) : svgBlank(e.el);
            if (blank) problems.push({ kind: 'empty-chart', box: e.box });
        }
    }

    function backgroundOf(el) {
        var L = layout();
        for (var node = el; node; node = node.parentElement) {
            var cs = getComputedStyle(node);
            if (/url\(/.test(cs.backgroundImage || '')) return null;
            var fill = L.fillOf(cs);
            if (fill && (fill.length === 7 || parseInt(fill.substr(7, 2), 16) > 200)) return fill.substr(0, 7);
        }
        return '#FFFFFF';
    }

    function lowContrast(entries, problems) {
        var L = layout();
        if (!L) return;
        var found = 0;
        for (var i = 0; i < entries.length && found < 10; i++) {
            var e = entries[i];
            if (!TEXT_ROLES[e.role] || !e.text) continue;
            var ink = L.color(getComputedStyle(e.el).color);
            var bg = backgroundOf(e.el);
            if (!ink || !bg) continue;
            var ratio = L.contrast(ink.substr(0, 7), bg);
            if (ratio < L.minContrast) {
                problems.push({ kind: 'low-contrast', box: e.box, text: e.text, ratio: Math.round(ratio * 100) / 100 });
                found++;
            }
        }
    }

    // ── 흔들림 ──────────────────────────────────────────────────────────────

    function signature(el) {
        var r = el.getBoundingClientRect();
        return Math.round(r.left) + ',' + Math.round(r.top) + ',' + Math.round(r.width) + ',' + Math.round(r.height)
            + '|' + (typeof el.className === 'string' ? el.className : '') + '|' + (el.getAttribute('style') || '');
    }

    // 입력 없이 상자·class·style 이 오간 요소 — 한 번 바뀌고 선 것(애니메이션이 끝난 것)이 아니라 전에 본 모양으로 되돌아간 것.
    function watch(ms) {
        var nodes = [];
        var all = document.body.querySelectorAll('*');
        for (var i = 0; i < all.length && nodes.length < WATCH_NODES_MAX; i++) {
            var el = all[i];
            if (SKIP[el.tagName.toUpperCase()]) continue;
            if (!visiblePart(el.getBoundingClientRect())) continue;
            nodes.push({ el: el, seen: [signature(el)], last: null, changes: 0, back: false });
        }
        nodes.forEach(function (n) { n.last = n.seen[0]; });
        var end = Date.now() + ms;
        return new Promise(function (resolve) {
            (function tick() {
                nodes.forEach(function (n) {
                    var s = signature(n.el);
                    if (s === n.last) return;
                    n.changes += 1;
                    if (n.seen.indexOf(s) >= 0) n.back = true;
                    else if (n.seen.length < 20) n.seen.push(s);
                    n.last = s;
                });
                if (Date.now() >= end) return resolve(nodes.filter(function (n) { return n.back && n.changes >= 2; }));
                setTimeout(tick, 100);
            })();
        });
    }

    function unstableOf(moved) {
        // 안쪽 것만 — 흔들리는 요소의 조상은 그 때문에 같이 흔들린다.
        var inner = moved.filter(function (n) {
            return !moved.some(function (o) { return o !== n && n.el.contains(o.el); });
        });
        inner.sort(function (a, b) { return b.changes - a.changes; });
        return inner.slice(0, 10).map(function (n) {
            var tag = n.el.tagName.toUpperCase();
            var role = roleOf(n.el, tag) || 'element';
            return { role: role, text: role === 'element' ? '' : textOf(n.el, tag, role),
                box: boxOf(n.el.getBoundingClientRect()), changes: n.changes };
        });
    }

    // ── 그림 ────────────────────────────────────────────────────────────────

    // 한 장이 limit 글자를 넘으면 jpeg 로, 그래도 넘으면 줄여 다시 굽는다. 끝내 넘으면 null.
    function capture(el, limit) {
        try {
            var url = el.toDataURL('image/png');
            if (url.length <= limit) return url;
            var w = el.width;
            var h = el.height;
            for (var i = 0; i < 5; i++) {
                var c = document.createElement('canvas');
                c.width = Math.max(1, Math.round(w));
                c.height = Math.max(1, Math.round(h));
                var ctx = c.getContext('2d');
                ctx.fillStyle = '#FFFFFF';
                ctx.fillRect(0, 0, c.width, c.height);
                ctx.drawImage(el, 0, 0, c.width, c.height);
                url = c.toDataURL('image/jpeg', 0.8);
                if (url.length <= limit) return url;
                w *= 0.7;
                h *= 0.7;
            }
        } catch (e) {
            // 그릴 수 없는 canvas(다른 출처 그림을 그린 것)는 빠진다.
        }
        return null;
    }

    function images(entries, limits) {
        var max = limits.maxImages || 0;
        var out = [];
        if (max <= 0) return out;
        var limit = Math.min(Math.floor((limits.imageMaxBytes || 0) * 4 / 3),
            Math.floor((limits.maxChars || 0) / (max + 1)));
        for (var i = 0; i < entries.length && out.length < max; i++) {
            var e = entries[i];
            if (e.role !== 'chart' || e.el.tagName.toUpperCase() !== 'CANVAS') continue;
            var url = capture(e.el, limit);
            if (url) out.push({ box: e.box, dataUrl: url });
        }
        return out;
    }

    // ── 입력 ────────────────────────────────────────────────────────────────

    function describe(el) {
        for (var node = el; node && node !== document.body; node = node.parentElement) {
            var tag = node.tagName.toUpperCase();
            var role = roleOf(node, tag);
            if (role) return { role: role, text: textOf(node, tag, role), box: boxOf(node.getBoundingClientRect()) };
        }
        return { role: 'element', text: '', box: boxOf(el.getBoundingClientRect()) };
    }

    function fire(el, type, x, y) {
        var init = { bubbles: true, cancelable: true, view: window, clientX: x, clientY: y, button: 0 };
        var Ctor = /^pointer/.test(type) && typeof PointerEvent === 'function' ? PointerEvent : MouseEvent;
        el.dispatchEvent(new Ctor(type, init));
    }

    function click(x, y) {
        var el = document.elementFromPoint(x, y);
        if (!el) return { do: 'click', ok: false };
        fire(el, 'pointerdown', x, y);
        fire(el, 'mousedown', x, y);
        if (typeof el.focus === 'function') el.focus();
        fire(el, 'pointerup', x, y);
        fire(el, 'mouseup', x, y);
        fire(el, 'click', x, y);
        return { do: 'click', ok: true, at: describe(el) };
    }

    function scroller() {
        var page = document.scrollingElement || document.documentElement;
        if (page.scrollHeight > page.clientHeight + 1) return page;
        var best = null;
        var bestArea = 0;
        var all = document.body.querySelectorAll('*');
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            if (el.scrollHeight <= el.clientHeight + 1) continue;
            var oy = getComputedStyle(el).overflowY;
            if (oy !== 'auto' && oy !== 'scroll') continue;
            var v = visiblePart(el.getBoundingClientRect());
            if (v && v.w * v.h > bestArea) {
                best = el;
                bestArea = v.w * v.h;
            }
        }
        return best;
    }

    function scroll(dy) {
        var el = scroller();
        if (!el) return { do: 'scroll', ok: false };
        var before = el.scrollTop;
        el.scrollTop = before + dy;
        return { do: 'scroll', ok: el.scrollTop !== before };
    }

    function key(name) {
        var el = document.activeElement && document.activeElement !== document.documentElement ? document.activeElement : document.body;
        var init = { key: name, bubbles: true, cancelable: true };
        el.dispatchEvent(new KeyboardEvent('keydown', init));
        el.dispatchEvent(new KeyboardEvent('keyup', init));
        return { do: 'key', ok: true };
    }

    function act(step) {
        if (step.click) return click(Number(step.click.x), Number(step.click.y));
        if (step.scroll) return scroll(Number(step.scroll.dy));
        if (step.key) return key(String(step.key.key));
        return { do: 'unknown', ok: false };
    }

    // ── 한 번 보기 ──────────────────────────────────────────────────────────

    function look(actions, limits) {
        var settle = Math.max(1000, Number(limits.settleMs) || 10000);
        var started = Date.now();
        var done = [];
        return within(loaded(), settle)
            .then(function () { return quiet(Math.max(500, settle - (Date.now() - started))); })
            .then(function () { return document.fonts ? within(document.fonts.ready, 1000) : null; })
            .then(function () {
                var chain = Promise.resolve();
                (actions || []).forEach(function (step) {
                    chain = chain.then(function () {
                        done.push(act(step || {}));
                        return sleep(250);
                    });
                });
                return chain;
            })
            .then(function () { return watch(Number(limits.watchMs) || 1500); })
            .then(function (moved) {
                var entries = [];
                walk(document.body, entries);
                var problems = [];
                overflowX(problems);
                overlaps(entries, problems);
                clipped(entries, problems);
                emptyCharts(entries, problems);
                lowContrast(entries, problems);
                var busy = [];
                if (pendingFetch > 0) busy.push('data');
                if (document.fonts && document.fonts.status === 'loading') busy.push('fonts');
                var de = document.documentElement;
                return {
                    viewport: {
                        width: vw(), height: vh(), scrollX: Math.round(window.scrollX), scrollY: Math.round(window.scrollY),
                        scrollWidth: de.scrollWidth, scrollHeight: de.scrollHeight
                    },
                    busy: busy,
                    actions: done,
                    entries: entries.map(function (e) { return { role: e.role, text: e.text, box: e.box, group: e.group }; }),
                    truncated: entries.length >= RAW_MAX,
                    problems: problems,
                    errors: errors.slice(),
                    unstable: unstableOf(moved),
                    images: images(entries, limits)
                };
            });
    }

    bridge.on(function (d) {
        if (d && d.type === 'report-fetch-dataset-response') {
            pendingFetch = Math.max(0, pendingFetch - 1);
            lastNet = Date.now();
            return;
        }
        if (!d || d.type !== 'report-look') return;
        var requestId = d.requestId;
        look(d.actions, d.limits || {}).then(function (raw) {
            bridge.send({ type: 'report-look-response', requestId: requestId, look: raw });
        }, function (err) {
            bridge.send({ type: 'report-look-response', requestId: requestId, error: String((err && err.message) || err) });
        });
    });
}

export const REPORT_LOOK_SCRIPT = '<script>(' + reportLook.toString() + ')();</script>';

const RUNTIME_ERRORS_MAX = 5;
const BUSY_NAMES = new Set(['data', 'fonts']);
const VIEWPORT_KEYS = ['width', 'height', 'scrollX', 'scrollY', 'scrollWidth', 'scrollHeight'];
const ACTIONS_MAX = 5;
const UNSTABLE_MAX = 10;
const PROBLEMS_MAX = 50;
const NAME_MAX = 40;
const FOLD_MIN = 3;

function clean(text) {
    return String(text ?? '').replace(/\s+/g, ' ').trim();
}

function boxOf(v) {
    return Array.isArray(v) && v.length === 4 && v.every(n => typeof n === 'number' && Number.isFinite(n))
        ? v.map(n => Math.round(n)) : null;
}

function viewportOf(v) {
    const out = {};
    for (const k of VIEWPORT_KEYS) {
        if (typeof v?.[k] === 'number' && Number.isFinite(v[k])) out[k] = Math.round(v[k]);
    }
    return out;
}

export const LookSummary = {
    /** 공백을 접고 max 글자로 자른다 — 잘렸으면 끝이 '…' 다. */
    cut(text, max) {
        const flat = clean(text);
        return flat.length <= max ? flat : flat.slice(0, Math.max(0, max - 1)) + '…';
    },

    /**
     * 같은 무리(group)·역할이 셋 이상 잇달면 한 항목 {role, count, first, last} 로 접는다 — 표의 줄, 목록의 항목. 둘까지는 그대로 둔다.
     * group 은 결과에 싣지 않는다.
     */
    fold(entries, textMax) {
        const out = [];
        let i = 0;
        while (i < entries.length) {
            const e = entries[i];
            let j = i + 1;
            while (j < entries.length && entries[j].group === e.group && entries[j].role === e.role && e.group) j++;
            const run = j - i;
            const one = (x) => ({ text: this.cut(x.text, textMax), box: boxOf(x.box) });
            if (run >= FOLD_MIN) {
                out.push({ role: this.cut(e.role, NAME_MAX), count: run, first: one(e), last: one(entries[j - 1]) });
            } else {
                for (let k = i; k < j; k++) out.push({ role: this.cut(entries[k].role, NAME_MAX), ...one(entries[k]) });
            }
            i = j;
        }
        return out;
    },

    /**
     * iframe 의 날것 → 채팅 연결로 보낼 look. 요소는 접은 뒤 maxElements 까지, 글은 textMaxChars 로 자르고, 그림은 전체가 maxChars
     * 안에 드는 만큼만 싣는다(넘친 그림은 imagesOmitted 로 센다).
     */
    summarize(raw, limits) {
        const textMax = Number(limits?.textMaxChars) || 80;
        const maxElements = Number(limits?.maxElements) || 150;
        const maxChars = Number(limits?.maxChars) || 900000;
        const entries = Array.isArray(raw?.entries) ? raw.entries : [];
        const folded = this.fold(entries, textMax);
        const elements = folded.slice(0, maxElements);
        const look = {
            viewport: viewportOf(raw?.viewport),
            busy: (Array.isArray(raw?.busy) ? raw.busy : []).filter(b => BUSY_NAMES.has(b)).slice(0, BUSY_NAMES.size),
            actions: (Array.isArray(raw?.actions) ? raw.actions : []).slice(0, ACTIONS_MAX).map(a => ({
                do: this.cut(a?.do, NAME_MAX), ok: a?.ok === true,
                ...(a?.at ? { at: { role: this.cut(a.at.role, NAME_MAX), text: this.cut(a.at.text, textMax), box: boxOf(a.at.box) } } : {}),
            })),
            elements,
            problems: [],
            unstable: (Array.isArray(raw?.unstable) ? raw.unstable : []).slice(0, UNSTABLE_MAX).map(u => ({
                role: this.cut(u?.role, NAME_MAX), text: this.cut(u?.text, textMax), box: boxOf(u?.box),
                changes: Number.isFinite(u?.changes) ? Math.round(u.changes) : 0,
            })),
        };
        const omitted = folded.length - elements.length + (raw?.truncated ? 1 : 0);
        if (omitted > 0) look.omittedElements = omitted;
        for (const p of (Array.isArray(raw?.problems) ? raw.problems : []).slice(0, PROBLEMS_MAX)) {
            const one = { kind: this.cut(p?.kind, NAME_MAX) };
            if (boxOf(p?.box)) one.box = boxOf(p.box);
            if (Array.isArray(p?.boxes)) one.boxes = p.boxes.map(boxOf).filter(Boolean).slice(0, 2);
            if (Number.isFinite(p?.by)) one.by = p.by;
            if (Number.isFinite(p?.ratio)) one.ratio = p.ratio;
            if (p?.text) one.text = this.cut(p.text, textMax);
            look.problems.push(one);
        }
        const errors = Array.isArray(raw?.errors) ? raw.errors : [];
        const seen = new Set();
        for (const message of errors) {
            const text = this.cut(message, textMax);
            if (!text || seen.has(text) || seen.size >= RUNTIME_ERRORS_MAX) continue;
            seen.add(text);
            look.problems.push({ kind: 'runtime-error', text });
        }
        const images = Array.isArray(raw?.images) ? raw.images : [];
        let used = JSON.stringify(look).length;
        const kept = [];
        let dropped = 0;
        for (const image of images) {
            const url = typeof image?.dataUrl === 'string' ? image.dataUrl : '';
            const size = url.length + 64;
            if (!/^data:image\/(png|jpeg);base64,/.test(url) || used + size > maxChars) {
                dropped++;
                continue;
            }
            kept.push({ box: boxOf(image.box), dataUrl: url });
            used += size;
        }
        if (kept.length) look.images = kept;
        if (dropped) look.imagesOmitted = dropped;
        return look;
    },
};
