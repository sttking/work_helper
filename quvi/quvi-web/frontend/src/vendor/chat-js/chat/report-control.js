// ControlCanvas 의 두 쪽.
//
// 1) reportControl — 보고서 iframe 안에서 돈다. 부모가 다리 포트로 'report-control' 을 보내면 주어진 입력(누르기·값 넣기·고르기·스크롤·키)을
//    차례로 하고, 데이터가 가라앉기를 기다린 뒤, 지금 보이는 요소의 접근성 정보(역할·이름·값·상태·상자)를 'report-control-response' 로
//    같은 포트에 답한다. 보고서를 고치지 않아도 되도록 부모가 모든 보고서에 심는다. 서버로 직접 가지 않는다.
// 2) ControlSummary — 부모 쪽. iframe 이 보낸 날것을 반복 줄 접기·글 자르기·상한으로 줄이고, 이 답에 실린 qid 를 모은다. iframe 의 답은
//    보고서 JS 가 만질 수 있는 값이라 부모가 모양과 크기를 다시 세운다(서버도 한 번 더 세운다).
//
// qid 는 서버가 index.html 에 붙인 data-qid 다. 붙지 않은 요소(JS 가 그린 것, <a>·<span> 같은 글자 태그)와 겹친 값은 이 스크립트가
// 'r' 로 시작하는 임시 번호를 준다 — 문서를 고치지 않고 다음 스냅샷까지만 쓰인다.
//
// ⛔ reportControl 은 함수 본문을 문자열로 떼어 srcdoc 에 심는다(report-look.js 와 같다). 바깥 식별자를 참조하지 말고, 화살표 함수·
// let/const·optional chaining 도 쓰지 않는다.
function reportControl() {
    var bridge = window.__qvBridge;
    if (!bridge) return;
    var SKIP = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, LINK: 1, META: 1, HEAD: 1, TITLE: 1, OPTION: 1, OPTGROUP: 1 };
    var RAW_MAX = 1500;
    var CHART_MIN = 40;
    var SETTLE_STEP_MS = 250;
    var pendingFetch = 0;
    var lastNet = Date.now();
    var refSeq = 0;
    // 마지막 스냅샷의 qid → 요소. 스냅샷마다 새로 쓴다.
    var refs = {};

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

    // 데이터 요청이 모두 돌아오고 잠잠해질 때까지 — 입력이 데이터를 다시 부르면 그 응답까지 기다려야 바뀐 화면을 읽는다.
    function quiet(deadline) {
        return new Promise(function (resolve) {
            (function poll() {
                if (Date.now() >= deadline || (pendingFetch === 0 && Date.now() - lastNet >= 300)) return resolve();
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

    function textBlock(el, cs) {
        var L = layout();
        if (L) return L.inlineOnly(el);
        return cs.display !== 'inline' && el.children.length === 0 && /\S/.test(el.textContent || '');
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

    var ACTIVE_CLASS = /(^|[-_ ])(active|selected|current)($|[-_ ])/i;

    function roleOf(el, tag, cs, parentCs) {
        var aria = el.getAttribute('role');
        if (/^H[1-6]$/.test(tag) || aria === 'heading') return 'heading';
        if (aria === 'tab') return 'tab';
        if (tag === 'INPUT') {
            var type = String(el.type || '').toLowerCase();
            if (/^(button|submit|reset|image)$/.test(type)) return 'button';
            if (type === 'checkbox') return 'checkbox';
            if (type === 'radio') return 'radio';
            if (type === 'hidden') return null;
            return 'field';
        }
        if (aria === 'checkbox' || aria === 'switch') return 'checkbox';
        if (aria === 'radio') return 'radio';
        if (tag === 'SELECT') return 'select';
        if (tag === 'TEXTAREA') return 'field';
        if (tag === 'BUTTON' || aria === 'button' || aria === 'menuitem' || aria === 'option') return 'button';
        if ((tag === 'A' && el.hasAttribute('href')) || aria === 'link') return 'link';
        if (tag === 'IMG') return 'image';
        if (tag === 'CANVAS' || tag === 'svg' || tag === 'SVG') {
            var r = el.getBoundingClientRect();
            return r.width >= CHART_MIN && r.height >= CHART_MIN ? 'chart' : null;
        }
        // 눌러 쓰는 것으로 꾸민 요소 — 커서가 손가락이고 부모는 아닌 것(커서는 안쪽으로 물려 내려간다).
        if (cs.cursor === 'pointer' && (!parentCs || parentCs.cursor !== 'pointer')) return 'button';
        if (tag === 'TR') return 'row';
        if (tag === 'LI') return 'item';
        return null;
    }

    function labelOf(el) {
        var aria = el.getAttribute('aria-label');
        if (aria) return aria;
        if (el.labels && el.labels.length) return flat(el.labels[0].innerText || el.labels[0].textContent);
        var by = el.getAttribute('aria-labelledby');
        if (by) {
            var target = document.getElementById(by.split(/\s+/)[0]);
            if (target) return flat(target.innerText || target.textContent);
        }
        return el.getAttribute('placeholder') || el.getAttribute('title') || el.getAttribute('name') || '';
    }

    function nameOf(el, tag, role) {
        if (role === 'field' || role === 'select' || role === 'checkbox' || role === 'radio') {
            if (tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA') return labelOf(el);
        }
        if (role === 'image') return el.getAttribute('alt') || '';
        if (role === 'chart') return el.getAttribute('aria-label') || '';
        if (role === 'row') {
            var cells = [];
            for (var i = 0; el.cells && i < el.cells.length; i++) cells.push(flat(el.cells[i].innerText));
            return cells.join(' | ');
        }
        return el.getAttribute('aria-label') || flat(el.innerText || el.textContent);
    }

    function valueOf(el, tag, role) {
        if (role === 'select') {
            return el.selectedIndex >= 0 && el.options[el.selectedIndex] ? el.options[el.selectedIndex].text : '';
        }
        // 비밀번호·파일은 값을 읽지 않는다.
        if (role === 'field' && (tag === 'INPUT' || tag === 'TEXTAREA')) {
            var type = String(el.type || '').toLowerCase();
            return type === 'password' || type === 'file' ? '' : el.value || '';
        }
        return '';
    }

    function statesOf(el, tag, role) {
        var out = [];
        if (el.disabled === true || el.getAttribute('aria-disabled') === 'true') out.push('disabled');
        if ((role === 'checkbox' || role === 'radio') && (el.checked === true || el.getAttribute('aria-checked') === 'true')) out.push('checked');
        if (el.getAttribute('aria-selected') === 'true' || el.getAttribute('aria-current') || el.getAttribute('aria-pressed') === 'true'
            || (role !== 'field' && role !== 'select' && typeof el.className === 'string' && ACTIVE_CLASS.test(el.className))) {
            out.push('selected');
        }
        var expanded = el.getAttribute('aria-expanded');
        if (expanded === 'true') out.push('expanded');
        else if (expanded === 'false') out.push('collapsed');
        if (document.activeElement === el) out.push('focused');
        if (el.readOnly === true) out.push('readonly');
        if (el.required === true) out.push('required');
        if (el.getAttribute('aria-invalid') === 'true' || (typeof el.validity === 'object' && el.validity && el.validity.valid === false && role === 'field')) {
            out.push('invalid');
        }
        return out;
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

    function qidOf(el, used) {
        var own = el.getAttribute('data-qid');
        if (own && /^[A-Za-z0-9_-]{1,24}$/.test(own) && !used[own]) {
            used[own] = 1;
            return own;
        }
        refSeq += 1;
        return 'r' + refSeq;
    }

    // 역할이 있어도 안에 누르거나 채울 것을 품을 수 없는 태그. 나머지(줄·항목·제목·글줄·커서로만 버튼인 것)는 안을 더 읽는다.
    var LEAF = { INPUT: 1, SELECT: 1, TEXTAREA: 1, BUTTON: 1, A: 1, IMG: 1, CANVAS: 1, SVG: 1 };
    var OPERABLE = { tab: 1, button: 1, checkbox: 1, radio: 1, field: 1, select: 1, link: 1 };

    // inside — 이미 실은 요소의 안쪽. 글은 바깥 요소의 이름에 들어 있으므로 조작할 수 있는 것만 싣는다.
    function walk(el, out, used, parentCs, inside) {
        if (out.length >= RAW_MAX) return;
        var tag = el.tagName;
        if (SKIP[tag.toUpperCase()]) return;
        var cs = getComputedStyle(el);
        if (hidden(cs)) return;
        var role = roleOf(el, tag.toUpperCase(), cs, parentCs);
        if (inside && !OPERABLE[role]) role = null;
        if (!role && !inside && el !== document.body && textBlock(el, cs)) role = 'text';
        if (role) {
            var r = el.getBoundingClientRect();
            var v = visiblePart(r);
            if (v && uncovered(el, v)) {
                var upper = tag.toUpperCase();
                var qid = qidOf(el, used);
                refs[qid] = el;
                out.push({
                    qid: qid, role: role, name: nameOf(el, upper, role), value: valueOf(el, upper, role),
                    state: statesOf(el, upper, role), box: boxOf(r), group: groupOf(el, upper)
                });
            }
            if (LEAF[tag.toUpperCase()]) return;
            inside = true;
        }
        for (var i = 0; i < el.children.length; i++) walk(el.children[i], out, used, cs, inside);
    }

    function snapshot() {
        refs = {};
        var entries = [];
        walk(document.body, entries, {}, null, false);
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
            entries: entries,
            truncated: entries.length >= RAW_MAX
        };
    }

    // ── 입력 ────────────────────────────────────────────────────────────────

    // 마지막 스냅샷의 요소 — data-qid 요소가 다시 그려져 떨어졌으면 같은 표식의 보이는 요소 하나로 잇는다.
    function find(qid) {
        var el = refs[qid];
        if (el && el.isConnected) return el;
        if (/^[A-Za-z0-9_-]+$/.test(qid) && qid.charAt(0) !== 'r') {
            var found = document.querySelectorAll('[data-qid="' + qid + '"]');
            if (found.length === 1 && found[0].isConnected) {
                refs[qid] = found[0];
                return found[0];
            }
        }
        return null;
    }

    function fire(el, type, x, y) {
        var init = { bubbles: true, cancelable: true, view: window, clientX: x, clientY: y, button: 0 };
        var Ctor = /^pointer/.test(type) && typeof PointerEvent === 'function' ? PointerEvent : MouseEvent;
        el.dispatchEvent(new Ctor(type, init));
    }

    function reachable(el) {
        if (typeof el.scrollIntoView === 'function') el.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        var r = el.getBoundingClientRect();
        var v = visiblePart(r);
        return v ? { x: v.x + v.w / 2, y: v.y + v.h / 2 } : null;
    }

    // 누르면 다른 문서를 여는 링크인가 — 이 문서 안의 자리(#…)와 javascript: 주소는 아니다.
    function leaves(a) {
        var to;
        try {
            to = new URL(a.getAttribute('href'), document.baseURI);
        } catch (e) {
            return true;
        }
        if (to.protocol === 'javascript:') return false;
        return to.href.indexOf('#') < 0 || to.href.split('#')[0] !== document.URL.split('#')[0];
    }

    function click(el) {
        if (el.disabled === true || el.getAttribute('aria-disabled') === 'true') return { ok: false, reason: 'disabled' };
        var at = reachable(el);
        if (!at) return { ok: false, reason: 'not-visible' };
        // 밖으로 가는 링크는 이 화면을 떠나게 하지 않는다 — 사람이 누른 것이 아니다. 페이지가 스스로 막은 링크는 페이지가 처리한 것이라,
        // 페이지의 처리기가 다 돈 뒤에 가른다.
        var left = false;
        var watched = [];
        function guard(e) {
            var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
            if (!a) return;
            var cancel = e.preventDefault;
            var stop = e.stopImmediatePropagation;
            function settle() {
                if (e.defaultPrevented || !leaves(a)) return;
                cancel.call(e);
                left = true;
            }
            // 새 탭 링크는 페이지보다 먼저 심은 호스트 script 가 막고 가져간다 — 그것을 페이지가 처리한 것으로 읽지 않는다.
            if (!e.bubbles || a.target === '_blank') {
                settle();
                return;
            }
            // 전파가 어디서 멈출지 모르므로 길목마다 맨 뒤에 선다.
            function last(ev) {
                if (ev === e && (e.cancelBubble || (e.currentTarget === window && e.eventPhase === 3))) settle();
            }
            e.composedPath().forEach(function (node) {
                node.addEventListener('click', last, true);
                node.addEventListener('click', last);
                watched.push([node, last]);
            });
            // 이 뒤로는 last 도 불리지 않는다. 같은 처리기가 이어서 막으면 페이지가 처리한 것이다.
            e.stopImmediatePropagation = function () {
                stop.call(e);
                if (e.defaultPrevented) return;
                settle();
                e.preventDefault = function () { left = false; };
            };
        }
        window.addEventListener('click', guard, true);
        try {
            fire(el, 'pointerdown', at.x, at.y);
            fire(el, 'mousedown', at.x, at.y);
            if (typeof el.focus === 'function') el.focus({ preventScroll: true });
            fire(el, 'pointerup', at.x, at.y);
            fire(el, 'mouseup', at.x, at.y);
            fire(el, 'click', at.x, at.y);
        } finally {
            window.removeEventListener('click', guard, true);
            watched.forEach(function (w) {
                w[0].removeEventListener('click', w[1], true);
                w[0].removeEventListener('click', w[1]);
            });
        }
        return left ? { ok: false, reason: 'would-navigate' } : { ok: true };
    }

    function fieldProto(el) {
        if (el.tagName === 'TEXTAREA') return window.HTMLTextAreaElement.prototype;
        if (el.tagName === 'SELECT') return window.HTMLSelectElement.prototype;
        return window.HTMLInputElement.prototype;
    }

    function setValue(el, value) {
        var tag = el.tagName;
        var type = String(el.type || '').toLowerCase();
        if ((tag !== 'INPUT' && tag !== 'TEXTAREA') || /^(checkbox|radio|file|password|button|submit|reset|image|hidden)$/.test(type)) {
            return { ok: false, reason: 'not-a-field' };
        }
        if (el.disabled === true || el.readOnly === true) return { ok: false, reason: 'disabled' };
        if (!reachable(el)) return { ok: false, reason: 'not-visible' };
        if (typeof el.focus === 'function') el.focus({ preventScroll: true });
        // 프레임워크가 값을 가로채는 입력도 바뀌도록 본래의 setter 로 쓴다.
        var setter = Object.getOwnPropertyDescriptor(fieldProto(el), 'value');
        if (setter && setter.set) setter.set.call(el, value);
        else el.value = value;
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
        return { ok: true };
    }

    function choose(el, value) {
        if (el.tagName !== 'SELECT') return { ok: false, reason: 'not-a-select' };
        if (el.disabled === true) return { ok: false, reason: 'disabled' };
        if (!reachable(el)) return { ok: false, reason: 'not-visible' };
        var want = flat(value).toLowerCase();
        var hit = -1;
        for (var i = 0; i < el.options.length && hit < 0; i++) {
            if (el.options[i].value === value || flat(el.options[i].text) === flat(value)) hit = i;
        }
        for (var j = 0; j < el.options.length && hit < 0; j++) {
            if (flat(el.options[j].text).toLowerCase() === want || String(el.options[j].value).toLowerCase() === want) hit = j;
        }
        if (hit < 0) return { ok: false, reason: 'no-such-option' };
        if (el.options[hit].disabled) return { ok: false, reason: 'disabled' };
        var setter = Object.getOwnPropertyDescriptor(fieldProto(el), 'value');
        if (setter && setter.set) setter.set.call(el, el.options[hit].value);
        else el.value = el.options[hit].value;
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
        return { ok: true };
    }

    function scrollsY(el) {
        if (el.scrollHeight <= el.clientHeight + 1) return false;
        var oy = getComputedStyle(el).overflowY;
        return oy === 'auto' || oy === 'scroll' || el === document.scrollingElement || el === document.documentElement;
    }

    // 주어진 요소의 가장 가까운 스크롤 칸, 없으면 쪽 전체, 그것도 안 움직이면 가장 넓은 스크롤 칸.
    function scroller(from) {
        for (var node = from; node && node !== document.body; node = node.parentElement) {
            if (scrollsY(node)) return node;
        }
        var page = document.scrollingElement || document.documentElement;
        if (page.scrollHeight > page.clientHeight + 1) return page;
        var best = null;
        var bestArea = 0;
        // body 도 센다 — html 이 넘침을 막은 페이지에서는 body 가 쪽을 굴린다.
        var all = [document.body].concat(Array.prototype.slice.call(document.body.querySelectorAll('*')));
        for (var i = 0; i < all.length; i++) {
            if (!scrollsY(all[i])) continue;
            var v = visiblePart(all[i].getBoundingClientRect());
            if (v && v.w * v.h > bestArea) {
                best = all[i];
                bestArea = v.w * v.h;
            }
        }
        return best;
    }

    // to — up·down 은 보이는 칸의 대부분만큼, top·bottom 은 끝까지. 없으면 dy 만큼이다.
    function scroll(from, dy, to) {
        var el = scroller(from);
        if (!el) return { ok: false, reason: 'no-scroll-area' };
        var before = el.scrollTop;
        var top = to === 'top' ? 0 : to === 'bottom' ? el.scrollHeight
            : before + (to === 'up' ? -0.85 * el.clientHeight : to === 'down' ? 0.85 * el.clientHeight : dy);
        // 페이지의 scroll-behavior: smooth 를 따르면 아직 움직이기 전의 자리를 읽어 움직이지 않았다고 답한다.
        if (typeof el.scrollTo === 'function') el.scrollTo({ top: top, behavior: 'instant' });
        else el.scrollTop = top;
        return el.scrollTop !== before ? { ok: true } : { ok: false, reason: 'not-done' };
    }

    function key(name) {
        var el = document.activeElement && document.activeElement !== document.documentElement ? document.activeElement : document.body;
        var init = { key: name, bubbles: true, cancelable: true };
        el.dispatchEvent(new KeyboardEvent('keydown', init));
        el.dispatchEvent(new KeyboardEvent('keyup', init));
        return { ok: true };
    }

    function act(step) {
        var kind = step.action;
        var out = { action: kind };
        if (step.qid) out.qid = String(step.qid);
        var el = null;
        if (step.qid) {
            el = find(String(step.qid));
            if (!el) {
                out.ok = false;
                out.reason = 'unknown-qid';
                return out;
            }
        }
        var done;
        try {
            if (kind === 'click') done = click(el);
            else if (kind === 'set_value') done = setValue(el, String(step.value == null ? '' : step.value));
            else if (kind === 'select') done = choose(el, String(step.value == null ? '' : step.value));
            else if (kind === 'scroll') done = scroll(el, Number(step.dy), step.to);
            else if (kind === 'key') {
                if (el && typeof el.focus === 'function') el.focus({ preventScroll: true });
                done = key(String(step.key));
            } else done = { ok: false, reason: 'failed' };
        } catch (e) {
            done = { ok: false, reason: 'failed' };
        }
        out.ok = done.ok === true;
        if (!out.ok) out.reason = done.reason || 'failed';
        return out;
    }

    // more — 이 묶음 뒤에 할 단계가 남았다. 다 해냈으면 스냅샷을 뜨지 않는다: 뜨면 남은 단계가 부르는 임시 qid 가 사라진다.
    function control(steps, limits, more) {
        var settle = Math.max(1000, Number(limits.settleMs) || 6000);
        var deadline = Date.now() + settle;
        // 이 뒤로는 부른 쪽이 답을 기다리지 않는다 — 남은 단계를 하면 아무도 모르게 사람의 화면이 움직인다.
        var giveUpAt = Number(limits.replyMs) > 0 ? Date.now() + Number(limits.replyMs) : Infinity;
        var done = [];
        var stopped = false;
        return within(loaded(), settle)
            .then(function () { return quiet(deadline); })
            .then(function () {
                var chain = Promise.resolve();
                (steps || []).forEach(function (step) {
                    chain = chain.then(function () {
                        if (Date.now() >= giveUpAt) stopped = true;
                        if (stopped) return null;
                        var result = act(step || {});
                        done.push(result);
                        if (!result.ok) {
                            stopped = true;
                            return null;
                        }
                        return sleep(SETTLE_STEP_MS).then(function () { return quiet(deadline); });
                    });
                });
                return chain;
            })
            .then(function () {
                if (more && !stopped) return { actions: done };
                return read(done);
            });
    }

    function read(done) {
        return (done.length ? sleep(SETTLE_STEP_MS) : Promise.resolve())
            .then(function () { return document.fonts ? within(document.fonts.ready, 500) : null; })
            .then(function () {
                var snap = snapshot();
                snap.actions = done;
                return snap;
            });
    }

    bridge.on(function (d) {
        if (d && d.type === 'report-fetch-dataset-response') {
            pendingFetch = Math.max(0, pendingFetch - 1);
            lastNet = Date.now();
            return;
        }
        if (!d || d.type !== 'report-control') return;
        var requestId = d.requestId;
        control(d.steps, d.limits || {}, d.more === true).then(function (raw) {
            bridge.send({ type: 'report-control-response', requestId: requestId, control: raw });
        }, function (err) {
            bridge.send({ type: 'report-control-response', requestId: requestId, error: String((err && err.message) || err) });
        });
    });
}

export const REPORT_CONTROL_SCRIPT = '<script>(' + reportControl.toString() + ')();</script>';

// 접어도 되는 역할 — 눌러 고르는 것(탭·버튼·입력)은 접지 않는다. 접으면 가운데 것의 qid 가 사라져 누를 수 없다.
// 그런 것을 품은 줄은 제 뒤에 그것이 실려 무리가 끊기므로 접히지 않는다 — 어느 줄의 것인지가 그 순서로 읽힌다.
const FOLDABLE = new Set(['row', 'item', 'text', 'image']);
const FOLD_MIN = 3;
const STATE_NAMES = new Set(['disabled', 'checked', 'selected', 'expanded', 'collapsed', 'focused', 'readonly', 'required', 'invalid']);
const BUSY_NAMES = new Set(['data', 'fonts']);
const VIEWPORT_KEYS = ['width', 'height', 'scrollX', 'scrollY', 'scrollWidth', 'scrollHeight'];
const ACTIONS_MAX = 20;
const NAME_MAX = 40;
const QID_MAX = 64;

function clean(text) {
    return String(text ?? '').replace(/\s+/g, ' ').trim();
}

function boxOf(v) {
    return Array.isArray(v) && v.length === 4 && v.every(n => typeof n === 'number' && Number.isFinite(n))
        ? v.map(n => Math.round(n)) : null;
}

function cut(text, max) {
    const flat = clean(text);
    return flat.length <= max ? flat : flat.slice(0, Math.max(0, max - 1)) + '…';
}

function viewportOf(v) {
    const out = {};
    for (const k of VIEWPORT_KEYS) {
        if (typeof v?.[k] === 'number' && Number.isFinite(v[k])) out[k] = Math.round(v[k]);
    }
    return out;
}

function one(e, textMax) {
    const out = { qid: String(e.qid || ''), role: cut(e.role, NAME_MAX), box: boxOf(e.box) };
    const name = cut(e.name, textMax);
    if (name) out.name = name;
    const value = cut(e.value, textMax);
    if (value) out.value = value;
    const state = (Array.isArray(e.state) ? e.state : []).filter(s => STATE_NAMES.has(s));
    if (state.length) out.state = state;
    return out;
}

export const ControlSummary = {
    /**
     * iframe 의 날것 → 채팅 연결로 보낼 control 과, 이 답에 실려 다음 호출이 부를 수 있는 qid 의 집합 {control, qids}.
     * 계약: qids 는 실제로 보낸 요소(접은 줄은 first·last)의 것만이다 — 상한에 잘린 요소의 qid 는 부를 수 없다.
     */
    summarize(raw, limits) {
        const textMax = Number(limits?.textMaxChars) || 80;
        const maxElements = Number(limits?.maxElements) || 150;
        const maxChars = Number(limits?.maxChars) || 900000;
        const entries = (Array.isArray(raw?.entries) ? raw.entries : []).filter(e => e && typeof e.qid === 'string' && e.qid && e.qid.length <= QID_MAX);
        const folded = [];
        let i = 0;
        while (i < entries.length) {
            const e = entries[i];
            let j = i + 1;
            while (FOLDABLE.has(e.role) && j < entries.length && entries[j].group === e.group && entries[j].role === e.role && e.group) j++;
            const run = j - i;
            if (run >= FOLD_MIN) {
                folded.push({ ...one(e, textMax), count: run, first: one(e, textMax), last: one(entries[j - 1], textMax) });
            } else {
                for (let k = i; k < j; k++) folded.push(one(entries[k], textMax));
            }
            i = j;
        }
        const control = {
            viewport: viewportOf(raw?.viewport),
            busy: (Array.isArray(raw?.busy) ? raw.busy : []).filter(b => BUSY_NAMES.has(b)).slice(0, BUSY_NAMES.size),
            actions: (Array.isArray(raw?.actions) ? raw.actions : []).slice(0, ACTIONS_MAX).map(a => ({
                action: cut(a?.action, NAME_MAX), ok: a?.ok === true, ...(a?.qid ? { qid: cut(a.qid, QID_MAX) } : {}),
                ...(a?.ok === true ? {} : { reason: cut(a?.reason, NAME_MAX) }),
            })),
            elements: [],
        };
        // 요소 말고 나머지가 쓴 글자도 같은 상한에 센다 — 요소가 쓸 수 있는 몫은 그 나머지를 뺀 것이다.
        const qids = new Set();
        let used = JSON.stringify(control).length;
        let dropped = raw?.truncated ? 1 : 0;
        for (const e of folded) {
            const size = JSON.stringify(e).length;
            if (control.elements.length >= maxElements || used + size > maxChars) {
                dropped++;
                continue;
            }
            control.elements.push(e);
            used += size;
            qids.add(e.qid);
            if (e.first) qids.add(e.first.qid);
            if (e.last) qids.add(e.last.qid);
        }
        if (dropped > 0) control.omittedElements = dropped;
        return { control, qids };
    },
};
