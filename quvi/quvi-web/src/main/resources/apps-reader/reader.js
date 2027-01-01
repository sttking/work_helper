// Reads, for the console, the words a person sees in an app. quring-web puts it ahead of every app's own scripts when it serves the
// app, so an app needs no line for it and is not asked. It only reads: it presses nothing, writes nothing, and answers nobody but the
// page of the console that framed the app.
//
// The question is a window message {type: 'quring-read-page', seen: {left, top, right, bottom}} with a port; `seen` is the part of this
// document that is on the person's screen. The answer on the port is {lines: [[words, 1 when in view, else 0], ...], cut}.
//
// Classic script and old syntax: it stands in whatever page an app is.
(function () {
    'use strict';

    var host = new URLSearchParams(String(location.hash || '').replace(/^#/, '')).get('host');
    if (!host || window.parent === window) return;

    var SKIP = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, LINK: 1, META: 1, HEAD: 1, OPTION: 1, DATALIST: 1, TITLE: 1, DESC: 1, DEFS: 1 };
    var MAX_CHARS = 200000;
    // The app stands still while it is read.
    var MAX_MS = 1000;

    function flat(text) {
        return String(text || '').replace(/\s+/g, ' ').trim();
    }

    // A label may hold the field it names, and the text of a textarea or of a place to write in is what the person typed.
    function nameIn(node) {
        if (node.nodeType === 3) return node.nodeValue;
        if (node.nodeType !== 1 || node.isContentEditable || /^(INPUT|SELECT|TEXTAREA|SCRIPT|STYLE)$/.test(node.tagName.toUpperCase())) return '';
        var text = '';
        for (var i = 0; i < node.childNodes.length; i++) text += nameIn(node.childNodes[i]);
        return text;
    }

    function labelOf(el) {
        var by = el.getAttribute('aria-labelledby');
        var named = by && document.getElementById(by.split(/\s+/)[0]);
        return flat(el.getAttribute('aria-label') || (named && nameIn(named)) || (el.labels && el.labels[0] && nameIn(el.labels[0]))
            || el.getAttribute('placeholder') || el.getAttribute('title'));
    }

    // Of an input what it is and whether something is in it. What the person typed is theirs, a password above all.
    function inputWords(el, tag) {
        var type = String(el.type || '').toLowerCase();
        var label = labelOf(el);
        if (type === 'hidden') return '';
        if (/^(button|submit|reset)$/.test(type)) return '[' + (flat(el.value) || label || type) + ']';
        if (type === 'checkbox' || type === 'radio') return el.checked ? '(on)' : '(off)';
        if (tag === 'SELECT') {
            var picked = el.selectedIndex >= 0 && el.options[el.selectedIndex];
            return '[' + (label ? label + ': ' : '') + (picked ? flat(picked.text) : '') + ']';
        }
        return '[' + (label || 'field') + (el.value ? ', filled in' : ', empty') + ']';
    }

    function read(seen) {
        var lines = [];
        var chars = 0;
        var until = Date.now() + MAX_MS;
        var cut = false;
        var words = '';
        var at = null;

        function inView(el) {
            var r = el.getBoundingClientRect();
            var left = Math.max(seen.left, r.left);
            var top = Math.max(seen.top, r.top);
            var right = Math.min(seen.right, r.right);
            var bottom = Math.min(seen.bottom, r.bottom);
            if (right <= left || bottom <= top) return false;
            // What a list scrolls away keeps its place in the page, outside the list.
            for (var up = el.parentElement; up && up !== document.body && right > left && bottom > top; up = up.parentElement) {
                if (getComputedStyle(up).overflow === 'visible') continue;
                var box = up.getBoundingClientRect();
                left = Math.max(left, box.left);
                top = Math.max(top, box.top);
                right = Math.min(right, box.right);
                bottom = Math.min(bottom, box.bottom);
            }
            if (right <= left || bottom <= top) return false;
            // A point outside this document's own window has nothing to hit.
            var hit = document.elementFromPoint((left + right) / 2, (top + bottom) / 2);
            while (hit && hit.shadowRoot && hit.shadowRoot.elementFromPoint) {
                var inner = hit.shadowRoot.elementFromPoint((left + right) / 2, (top + bottom) / 2);
                if (!inner || inner === hit) break;
                hit = inner;
            }
            return !!hit && (hit === el || el.contains(hit) || hit.contains(el));
        }

        function end() {
            var line = flat(words).replace(/^(\| )+|( \|)+$/g, '');
            if (line && at) {
                chars += line.length;
                if (chars > MAX_CHARS || Date.now() > until) cut = true;
                else lines.push([line, inView(at) ? 1 : 0]);
            }
            words = '';
            at = null;
        }

        function add(text, el) {
            if (!/\S/.test(text)) {
                words += ' ';
                return;
            }
            if (!at) at = el;
            words += text;
        }

        function visit(node, parent) {
            if (cut) return;
            if (node.nodeType === 3) {
                add(node.nodeValue, parent);
                return;
            }
            if (node.nodeType !== 1) return;
            var el = node;
            var tag = el.tagName.toUpperCase();
            if (SKIP[tag] || el.getAttribute('aria-hidden') === 'true') return;
            var cs = getComputedStyle(el);
            if (cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse' || cs.opacity === '0') return;
            if (tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA') {
                add(' ' + inputWords(el, tag) + ' ', el);
                return;
            }
            // What somebody writes in place is typed too.
            if (el.isContentEditable) {
                add(' [' + (labelOf(el) || 'field') + (flat(el.textContent) ? ', filled in' : ', empty') + '] ', el);
                return;
            }
            if (tag === 'BR') {
                end();
                return;
            }
            if (tag === 'IMG' || tag === 'CANVAS') {
                var name = flat(el.getAttribute('alt') || el.getAttribute('aria-label'));
                if (name || tag === 'CANVAS') add(' (' + (tag === 'IMG' ? 'picture' : 'drawing') + (name ? ': ' + name : ', its words cannot be read') + ') ', el);
                return;
            }
            var isCell = cs.display === 'table-cell';
            var isBlock = !isCell && !/^(inline|contents|ruby)/.test(cs.display);
            if (isBlock) end();
            if (isCell) words += ' | ';
            if (/^H[1-6]$/.test(tag)) add('# ', el);
            var isPicked = el.getAttribute('aria-selected') === 'true' || el.getAttribute('aria-pressed') === 'true'
                || (el.getAttribute('aria-current') && el.getAttribute('aria-current') !== 'false') || el.getAttribute('aria-checked') === 'true';
            var isButton = tag === 'BUTTON' || el.getAttribute('role') === 'button' || el.getAttribute('role') === 'tab';
            if (isButton) add(' [', el);
            var before = words;
            var children = (el.shadowRoot || el).childNodes;
            for (var i = 0; i < children.length; i++) visit(children[i], el);
            if (isButton && words === before) add(labelOf(el), el);
            // The name of a link does not tell where it leads.
            if (tag === 'A' && /^https?:/.test(el.href) && el.href.length < 500 && words.indexOf(el.href) < 0) add(' <' + el.href + '>', el);
            if (isPicked) add(' (picked)', el);
            if (isButton) words += '] ';
            if (tag === 'TEXT' || cs.display.indexOf('inline-') === 0) words += ' ';
            if (isBlock) end();
        }

        if (document.body) visit(document.body, document.body);
        end();
        return { lines: lines, cut: cut };
    }

    window.addEventListener('message', function (e) {
        var ask = e.data;
        if (e.source !== window.parent || e.origin !== host || !ask || ask.type !== 'quring-read-page' || !e.ports[0]) return;
        // The app's own listener never learns of it.
        e.stopImmediatePropagation();
        var s = ask.seen || {};
        try {
            e.ports[0].postMessage(read({
                left: Math.max(0, s.left || 0), top: Math.max(0, s.top || 0),
                right: Math.min(window.innerWidth, s.right || 0), bottom: Math.min(window.innerHeight, s.bottom || 0)
            }));
        } catch (_) {
            e.ports[0].postMessage(null);
        }
    }, true);
})();
