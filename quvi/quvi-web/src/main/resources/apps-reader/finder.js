// Finds words in the page it stands in, marks them and brings one into view, for the console. It stands in three places: behind the
// reader in every app (PageReader.java), in every page the Canvas draws, and in the console itself. It marks with the browser's own
// highlights, so nothing of the page is changed; and it answers nobody but the page of the console that framed this one.
//
// In a frame the question is a window message {type: 'quring-find', words, at, colors} with a port; in the console it is an event of the
// window of that name whose detail is {ask, root, answer}. No words: the marks are taken away. `at` is which one to stand on, from 0, or
// 'near' for the first from what is in view on. With a `kind` (KINDS below) whole tables, pictures and such are found instead of words, those
// that hold the words when there are any, and 'near' is the last one before what is in view. The answer: {count, at, line, top, more, drawn}; `at` is -1 when nothing was found, `line`
// the words around it, `top` how far down this document it stands, `more` when there are more than are counted, `drawn` when the page
// has drawings, whose words nobody can find.
//
// Classic script and old syntax: it stands in whatever page an app is.
(function () {
    'use strict';

    var inFrame = window.parent !== window;
    var host = new URLSearchParams(String(location.hash || '').replace(/^#/, '')).get('host');
    if (inFrame && !host) return;

    var SKIP = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, HEAD: 1, TITLE: 1, DESC: 1, DEFS: 1, TEXTAREA: 1, INPUT: 1, SELECT: 1, IFRAME: 1, OBJECT: 1 };
    // Words that go on over these are one; every other element ends a line.
    var INLINE = { A: 1, ABBR: 1, B: 1, BDI: 1, BDO: 1, CITE: 1, CODE: 1, DEL: 1, DFN: 1, EM: 1, FONT: 1, I: 1, INS: 1, KBD: 1, LABEL: 1, MARK: 1, Q: 1, S: 1, SAMP: 1,
        SMALL: 1, SPAN: 1, STRONG: 1, SUB: 1, SUP: 1, TIME: 1, TSPAN: 1, U: 1, VAR: 1, WBR: 1 };
    var KINDS = {
        table: 'table, [role="table"], [role="grid"]',
        picture: 'img, canvas, svg, video, [data-find-kind="picture"]',
        code: 'pre',
        file: '[data-find-kind="file"]',
        question: '[data-find-kind="question"]'
    };
    // Smaller ones are icons.
    var PICTURE_PX = 80;
    var POINT_MS = 4000;
    var MAX_FOUND = 2000;
    var MAX_MS = 1000;
    var AROUND = 60;
    var ALL = 'quring-found';
    var NOW = 'quring-found-now';
    // A letter with what is written onto it: a syllable of Hangul may come in its parts.
    var LETTER = /[\s\S][\u0300-\u036f\u1160-\u11ff\u3099\u309a]*/g;

    var sheet = null;
    var dressed = [];

    function plain(text) {
        return String(text || '').normalize('NFC').toLowerCase().replace(/\s+/g, '');
    }

    function drawnOn(el) {
        return el.checkVisibility ? el.checkVisibility({ opacityProperty: true, visibilityProperty: true }) : el.getClientRects().length > 0;
    }

    /** The lines under `root`: their letters without spaces, and where each stands. */
    function linesOf(root, until) {
        var lines = [];
        var line = null;
        var drawn = false;
        var cut = false;
        var roots = [document];
        function end() {
            if (line && line.text) lines.push(line);
            line = { text: '', nodes: [], starts: [], ends: [] };
        }
        function visit(node) {
            if (cut) return;
            if (node.nodeType === 3) {
                var letters = node.nodeValue.match(LETTER) || [];
                for (var i = 0, at = 0; i < letters.length; at += letters[i].length, i++) {
                    var letter = plain(letters[i]);
                    for (var k = 0; k < letter.length; k++) {
                        line.text += letter.charAt(k);
                        line.nodes.push(node);
                        line.starts.push(at);
                        line.ends.push(at + letters[i].length);
                    }
                }
                return;
            }
            if (node.nodeType !== 1) return;
            var tag = node.tagName.toUpperCase();
            if (tag === 'CANVAS' && node.getClientRects().length > 0) drawn = true;
            // What the person types stays theirs.
            if (SKIP[tag] || node.isContentEditable || node.getAttribute('data-find') === 'off') return;
            if (Date.now() > until) {
                cut = true;
                return;
            }
            if (!INLINE[tag]) end();
            if (node.shadowRoot) roots.push(node.shadowRoot);
            var children = (node.shadowRoot || node).childNodes;
            for (var c = 0; c < children.length; c++) visit(children[c]);
            if (!INLINE[tag]) end();
        }
        end();
        if (root) visit(root);
        end();
        return { lines: lines, drawn: drawn, cut: cut, roots: roots };
    }

    function rangesOf(words, root) {
        var until = Date.now() + MAX_MS;
        var read = linesOf(root, until);
        var found = [];
        var more = read.cut;
        for (var i = 0; i < read.lines.length && !more; i++) {
            var line = read.lines[i];
            for (var at = line.text.indexOf(words); at >= 0; at = line.text.indexOf(words, at + words.length)) {
                var last = at + words.length - 1;
                if (!drawnOn(line.nodes[at].parentElement || line.nodes[at].parentNode.host)) continue;
                var range = document.createRange();
                range.setStart(line.nodes[at], line.starts[at]);
                range.setEnd(line.nodes[last], line.ends[last]);
                if (range.getClientRects().length === 0) continue;
                if (found.length === MAX_FOUND) {
                    more = true;
                    break;
                }
                found.push(range);
            }
        }
        return { found: found, more: more, drawn: read.drawn, roots: read.roots };
    }

    function placesOf(kind, words, root) {
        var found = [];
        var roots = [root];
        for (var i = 0; i < roots.length; i++) {
            var all = roots[i] ? roots[i].querySelectorAll('*') : [];
            for (var k = 0; k < all.length; k++) {
                var el = all[k];
                if (el.shadowRoot) roots.push(el.shadowRoot);
                if (!el.matches(KINDS[kind]) || el.closest('[data-find="off"], [contenteditable]') || !drawnOn(el)) continue;
                var box = el.getBoundingClientRect();
                if (box.width === 0 || (kind === 'picture' && (box.width < PICTURE_PX || box.height < PICTURE_PX))) continue;
                // A part of the one before is no other place.
                if (found.length > 0 && found[found.length - 1].element.contains(el)) continue;
                if (words && plain(el.textContent + (el.getAttribute('alt') || '') + (el.getAttribute('aria-label') || '')).indexOf(words) < 0) continue;
                var range = document.createRange();
                range.selectNode(el);
                found.push({ range: range, element: el });
                if (found.length === MAX_FOUND) return { found: found, more: true };
            }
        }
        return { found: found, more: false };
    }

    function lastBefore(found) {
        var inView = -1;
        for (var i = found.length - 1; i >= 0; i--) {
            var where = against(found[i]);
            if (where < 0) return i;
            if (where === 0) inView = i;
        }
        return Math.max(0, inView);
    }

    /** An outline for a moment, which leaves nothing on the page. Inside its edge: what holds it may cut off what is outside. */
    function point(el, color) {
        if (!el.animate) return;
        var on = { outline: '3px solid ' + (/^[#\w(),.%\s-]{1,80}$/.test(String(color || '')) ? color : 'Highlight'), outlineOffset: '-3px' };
        el.animate([on, on], { duration: POINT_MS });
    }

    function goTo(ask, root) {
        var got = placesOf(ask.kind, plain(ask.words), root);
        var ranges = got.found.map(function (one) { return one.range; });
        var at = ranges.length === 0 ? -1 : ask.at === 'near' ? lastBefore(ranges) : Math.max(-1, Math.min(ranges.length - 1, Number(ask.at)));
        var told = { count: ranges.length, at: at, more: got.more, drawn: false };
        if (at < 0) return told;
        var el = got.found[at].element;
        show(ranges[at]);
        point(el, ask.colors && ask.colors.now);
        told.top = ranges[at].getBoundingClientRect().top;
        told.height = Math.min(window.innerHeight / 2, ranges[at].getBoundingClientRect().height);
        // Its first words tell one from another, but not when something typed or kept out stands in it.
        if (!el.querySelector('input, textarea, [contenteditable], [data-find="off"]')) {
            told.line = (el.getAttribute('alt') || el.getAttribute('aria-label') || el.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 2 * AROUND);
        }
        return told;
    }

    function scrolls(el) {
        if (el.scrollHeight <= el.clientHeight + 1) return false;
        return el === document.scrollingElement || /auto|scroll|overlay/.test(getComputedStyle(el).overflowY);
    }

    function boxOf(el) {
        if (el === document.scrollingElement) return { top: 0, bottom: window.innerHeight, left: 0, right: window.innerWidth };
        return el.getBoundingClientRect();
    }

    function upFrom(node) {
        return node.parentElement || (node.parentNode && node.parentNode.host) || null;
    }

    /** Where it stands against what is in view: before it, in it (0) or after it. */
    function against(range) {
        var r = range.getBoundingClientRect();
        for (var up = upFrom(range.startContainer); up; up = upFrom(up)) {
            if (!scrolls(up)) continue;
            var box = boxOf(up);
            if (r.bottom <= box.top) return -1;
            if (r.top >= box.bottom) return 1;
        }
        return r.bottom <= 0 ? -1 : r.top >= window.innerHeight ? 1 : 0;
    }

    function near(found) {
        for (var i = 0; i < found.length; i++) if (against(found[i]) >= 0) return i;
        return found.length - 1;
    }

    function show(range) {
        for (var up = upFrom(range.startContainer); up; up = upFrom(up)) {
            var r = range.getBoundingClientRect();
            var box = boxOf(up);
            if (scrolls(up)) {
                // What stands over the top and the bottom of a list must not cover it.
                var edge = Math.min(120, (box.bottom - box.top) / 4);
                var tall = r.bottom - r.top > (box.bottom - box.top) - 2 * edge;
                if (tall) up.scrollTo({ top: up.scrollTop + r.top - box.top - edge, behavior: 'instant' });
                else if (r.top < box.top + edge || r.bottom > box.bottom - edge) up.scrollTo({ top: up.scrollTop + (r.top + r.bottom) / 2 - (box.top + box.bottom) / 2, behavior: 'instant' });
            }
            if (up.scrollWidth > up.clientWidth + 1 && (r.left < box.left || r.right > box.right) && /auto|scroll|overlay/.test(getComputedStyle(up).overflowX)) {
                up.scrollTo({ left: up.scrollLeft + r.left - box.left - (box.right - box.left) / 3, behavior: 'instant' });
            }
        }
    }

    function dress(roots, colors) {
        if (!sheet) sheet = new CSSStyleSheet();
        var c = colors || {};
        var ok = /^[#\w(),.%\s-]{1,80}$/;
        var of = function (color, other) { return ok.test(String(color || '')) ? color : other; };
        sheet.replaceSync('::highlight(' + ALL + '){background-color:' + of(c.all, 'Mark') + '}'
            + '::highlight(' + NOW + '){background-color:' + of(c.now, 'Highlight') + ';color:' + of(c.nowText, 'HighlightText') + '}');
        for (var i = 0; i < roots.length; i++) {
            if (dressed.indexOf(roots[i]) >= 0) continue;
            roots[i].adoptedStyleSheets = Array.prototype.concat.call([], Array.prototype.slice.call(roots[i].adoptedStyleSheets), sheet);
            dressed.push(roots[i]);
        }
    }

    function lineAt(range) {
        var el = upFrom(range.startContainer);
        while (el && INLINE[el.tagName.toUpperCase()] && upFrom(el)) el = upFrom(el);
        if (el && /^T[DH]$/.test(el.tagName) && el.parentElement) el = el.parentElement;
        if (!el) return '';
        var before = document.createRange();
        before.setStart(el, 0);
        before.setEnd(range.startContainer, range.startOffset);
        var after = document.createRange();
        after.setStart(range.endContainer, range.endOffset);
        after.setEnd(el, el.childNodes.length);
        // What is typed or kept out of the finding is no part of the words around it either.
        if (el.querySelector('input, textarea, [contenteditable], [data-find="off"]')) return String(range).replace(/\s+/g, ' ');
        var text = function (part) { return String(part).replace(/\s+/g, ' '); };
        return (text(before).slice(-AROUND) + text(range) + text(after).slice(0, AROUND)).trim();
    }

    function find(ask, root) {
        var marks = window.CSS && CSS.highlights;
        if (marks) {
            marks.delete(ALL);
            marks.delete(NOW);
        }
        if (ask.kind && Object.prototype.hasOwnProperty.call(KINDS, ask.kind)) return goTo(ask, root);
        var words = plain(ask.words);
        if (!words) return { count: 0, at: -1 };
        var got = rangesOf(words, root);
        var found = got.found;
        var at = found.length === 0 ? -1 : ask.at === 'near' ? near(found) : Math.max(-1, Math.min(found.length - 1, Number(ask.at)));
        var told = { count: found.length, at: at, more: got.more, drawn: got.drawn };
        if (marks && found.length > 0) {
            dress(got.roots, ask.colors);
            var all = new window.Highlight();
            for (var i = 0; i < found.length; i++) if (i !== at) all.add(found[i]);
            marks.set(ALL, all);
            if (at >= 0) {
                var now = new window.Highlight(found[at]);
                now.priority = 1;
                marks.set(NOW, now);
            }
        }
        if (at >= 0) {
            show(found[at]);
            var r = found[at].getBoundingClientRect();
            told.top = r.top;
            told.height = r.height;
            told.line = lineAt(found[at]);
        }
        return told;
    }

    if (!inFrame) {
        window.addEventListener('quring-find', function (e) {
            if (e.detail && typeof e.detail.answer === 'function') e.detail.answer(find(e.detail.ask, e.detail.root));
        });
        return;
    }
    window.addEventListener('message', function (e) {
        var ask = e.data;
        if (e.source !== window.parent || e.origin !== host || !ask || ask.type !== 'quring-find' || !e.ports[0]) return;
        // The page's own listener never learns of it.
        e.stopImmediatePropagation();
        try {
            e.ports[0].postMessage(find(ask, document.body));
        } catch (_) {
            e.ports[0].postMessage(null);
        }
    });
})();
