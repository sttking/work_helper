// 보이는 화면을 PDF 로 — 보고 있는 브라우저가 그 화면을 그대로 그리고, 여기서 쪽으로 나눠 파일로 묶는다. 서버도 변환기도 쓰지 않는다.
//
// 담을 때(`take`) 화면을 밖의 것 하나 없이 홀로 그려지는 사본으로 뜬다: 지금의 스타일·글꼴·그림·차트·입력한 값이 그 안에 들어, 사람이 다음
// 화면으로 옮겨 가도 담은 것은 그대로다. 쪽을 그림으로 그리는 일은 오래 걸려 나중에 한 쪽씩 한다(`draw`). 그림에는 글자가 없으므로
// 같은 자리에 보이지 않는 글자를 겹쳐 고르고 찾고 복사하게 한다(`file`).
//
// 이 파일은 page-files.js·report-layout.js·report-actions.js 와 한 함수 안에 이어 붙고, 함께 보는 것은 `quviPageFiles.pdf` 하나다.
//
// ⛔ 모듈이 아니다. 어떤 페이지에든 서므로 옛 문법으로 쓴다.
(function () {
    'use strict';

    var shell = quviPageFiles;
    var PT = 0.75;
    var A4 = { w: 595.28, h: 841.89 };
    // 쪽 크기를 정하지 않은 문서의 여백 — 10mm.
    var MARGIN = 28.35;
    // 인쇄한 작은 글자가 흐리지 않은 촘촘함.
    var DPI = 220;
    // 브라우저가 한 번에 그릴 수 있는 그림의 크기는 정해져 있다 — 가장 작은 것이 Safari 다.
    var MAX_PIXELS = 16000000;
    var JPEG = 0.9;
    var MAX_BYTES = 18 * 1024 * 1024;
    // 이보다 넓게 펼쳐진 화면은 세운 종이에 담으면 글자가 너무 작아져 누인 종이에 담는다.
    var WIDE = 900;
    var XHTML = 'http://www.w3.org/1999/xhtml';
    var apple = /^Apple/.test((window.navigator && navigator.vendor) || '');
    var chromium = /^Google/.test((window.navigator && navigator.vendor) || '');

    function px(v) {
        var n = parseFloat(v);
        return isFinite(n) ? n : 0;
    }

    function each(list, fn) {
        Array.prototype.forEach.call(list, fn);
    }

    function wait(ms) {
        return new Promise(function (resolve) { setTimeout(resolve, ms); });
    }

    // ── 스타일 ──────────────────────────────────────────────────────────────
    //
    // 사본이 그려지는 자리는 화면과 크기가 다르다 — 화면 크기에 매인 말(@media, vw·vh)은 지금 화면에서의 값으로 풀어 놓는다.

    var KEPT = /url\(\s*(?:"[^"]*"|'[^']*'|[^)]*)\)|"(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'/g;

    // 주소와 따옴표 안은 그대로 두고 나머지만 바꾼다.
    function outside(text, change) {
        var out = '';
        var from = 0;
        text.replace(KEPT, function (kept) {
            var at = arguments[arguments.length - 2];
            out += change(text.slice(from, at)) + kept;
            from = at + kept.length;
            return kept;
        });
        return out + change(text.slice(from));
    }

    function settledUnits(text) {
        var vw = window.innerWidth / 100;
        var vh = window.innerHeight / 100;
        return outside(text, function (part) {
            return part.replace(/(^|[^\w.#-])([-+]?(?:\d*\.)?\d+)(?:[sld]?(vw|vh|vi|vb|vmin|vmax))\b/gi, function (all, lead, n, unit) {
                var one = { vw: vw, vi: vw, vh: vh, vb: vh, vmin: Math.min(vw, vh), vmax: Math.max(vw, vh) }[unit.toLowerCase()];
                return lead + (Math.round(parseFloat(n) * one * 1000) / 1000) + 'px';
            });
        });
    }

    function settledStyle(text) {
        return settledUnits(outside(text, function (part) {
            return part.replace(/@media\s+([^{;]+)\{/gi, function (all, query) {
                return window.matchMedia(query).matches ? '@media all{' : '@media not all{';
            // 사본에서 문서의 뿌리는 그림(svg)이다. 특이도는 :root 와 같다.
            }).replace(/:root\b/g, ':is(html,._qvroot)');
        }));
    }

    function absolute(url, base) {
        try {
            return new URL(url, base).href;
        } catch (e) {
            return url;
        }
    }

    // 주소 → data: 주소. 페이지는 밖에서 아무것도 받지 못하므로, 앱의 파일은 콘솔이 읽어 준다.
    var files = {};

    function fileAt(url) {
        if (/^data:/i.test(url)) return Promise.resolve(url);
        var desk = shell.desk;
        if (!desk || !desk.read || !/^https?:/i.test(url)) return Promise.resolve(null);
        if (!files[url]) {
            files[url] = desk.read(url).then(function (read) { return typeof read === 'string' ? read : null; }, function () { return null; });
        }
        return files[url];
    }

    function textAt(url) {
        return fileAt(url).then(function (read) {
            if (!read) return '';
            var body = read.slice(read.indexOf(',') + 1);
            if (!/;base64,/.test(read.slice(0, read.indexOf(',') + 1))) return decodeURIComponent(body);
            var raw = atob(body);
            var bytes = new Uint8Array(raw.length);
            for (var i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
            return new TextDecoder().decode(bytes);
        });
    }

    function withFiles(text, base) {
        var found = [];
        text.replace(/url\(\s*("[^"]*"|'[^']*'|[^)]*)\)/g, function (all, given) {
            var url = given.trim().replace(/^(["'])(.*)\1$/, '$2');
            if (url && !/^(data:|#)/i.test(url)) found.push([all, absolute(url, base)]);
            return all;
        });
        return Promise.all(found.map(function (one) { return fileAt(one[1]); })).then(function (read) {
            found.forEach(function (one, i) {
                text = text.split(one[0]).join(read[i] ? 'url("' + read[i] + '")' : 'url("data:,")');
            });
            return text;
        });
    }

    function familyOf(value) {
        return String(value || '').trim().replace(/^(["'])(.*)\1$/, '$2').toLowerCase();
    }

    // 이 화면이 실제로 쓰는 글꼴만 — 글꼴 하나가 몇 MB 다.
    function fontsInUse() {
        var used = {};
        if (document.fonts && document.fonts.forEach) {
            document.fonts.forEach(function (face) { if (face.status === 'loaded') used[familyOf(face.family) + '|' + face.unicodeRange] = true; });
        }
        return used;
    }

    function unusedFont(rule, used) {
        if (!rule.style || !/^@font-face/i.test(rule.cssText)) return false;
        var family = familyOf(rule.style.getPropertyValue('font-family'));
        var range = rule.style.getPropertyValue('unicode-range');
        return !Object.keys(used).some(function (key) {
            return key.indexOf(family + '|') === 0 && (!range || key.slice(family.length + 1).replace(/\s/g, '').toLowerCase() === range.replace(/\s/g, '').toLowerCase());
        });
    }

    function rulesOf(sheet) {
        try {
            return sheet.cssRules;
        } catch (e) {
            return null;
        }
    }

    // → Promise<{css, pages}> — pages 는 @page 의 글.
    function sheetText(sheet, base, used) {
        if (sheet.disabled) return Promise.resolve({ css: '', pages: '' });
        if (sheet.media && sheet.media.mediaText && !window.matchMedia(sheet.media.mediaText).matches) return Promise.resolve({ css: '', pages: '' });
        var at = sheet.href || base;
        var rules = rulesOf(sheet);
        if (rules) return rulesText(rules, at, used);
        // 갇힌 페이지는 곁의 파일에 적힌 스타일을 쓰면서도 그 글은 읽지 못한다.
        return textAt(at).then(function (text) {
            var made = new CSSStyleSheet();
            made.replaceSync(text.replace(/@import[^;]+;/gi, ''));
            var imports = [];
            text.replace(/@import\s+(?:url\(\s*)?["']?([^"')\s;]+)/gi, function (all, url) { imports.push(absolute(url, at)); return all; });
            return Promise.all(imports.map(function (url) { return sheetText({ href: url, get cssRules() { throw new Error(); } }, url, used); })).then(function (before) {
                return rulesText(made.cssRules, at, used).then(function (own) { return joined(before.concat(own)); });
            });
        });
    }

    function joined(parts) {
        return { css: parts.map(function (p) { return p.css; }).join('\n'), pages: parts.map(function (p) { return p.pages; }).join('\n') };
    }

    function rulesText(rules, base, used) {
        return Promise.all(Array.prototype.map.call(rules, function (rule) {
            var text = rule.cssText;
            if (/^@import/i.test(text)) return rule.styleSheet ? sheetText(rule.styleSheet, base, used) : { css: '', pages: '' };
            if (/^@page/i.test(text)) return { css: '', pages: text };
            if (/^@charset/i.test(text) || unusedFont(rule, used)) return { css: '', pages: '' };
            var pages = (text.match(/@page[^{]*\{[^}]*\}/gi) || []).join('\n');
            return withFiles(text, base).then(function (whole) { return { css: settledStyle(whole), pages: pages }; });
        })).then(joined);
    }

    function styles() {
        var used = fontsInUse();
        var sheets = Array.prototype.slice.call(document.styleSheets).concat(Array.prototype.slice.call(document.adoptedStyleSheets || []));
        return Promise.all(sheets.map(function (sheet) { return sheetText(sheet, document.baseURI, used); })).then(function (parts) {
            var all = joined(parts);
            // 어떤 브라우저는 읽은 규칙에서 @page 의 size 를 뺀다.
            each(document.querySelectorAll('style'), function (one) {
                all.pages += '\n' + (one.textContent.match(/@page[^{]*\{[^}]*\}/gi) || []).join('\n');
            });
            return all;
        });
    }

    // ── 종이 ────────────────────────────────────────────────────────────────

    var PAPERS = { a3: [841.89, 1190.55], a4: [A4.w, A4.h], a5: [419.53, 595.28], b4: [708.66, 1000.63], b5: [498.9, 708.66],
        letter: [612, 792], legal: [612, 1008], ledger: [792, 1224] };
    var UNITS = { px: PT, pt: 1, pc: 12, 'in': 72, cm: 72 / 2.54, mm: 72 / 25.4, q: 72 / 101.6 };

    function length(text) {
        var m = /^([\d.]+)([a-z]*)$/i.exec(text);
        if (!m) return null;
        return m[2] ? parseFloat(m[1]) * (UNITS[m[2].toLowerCase()] || PT) : (parseFloat(m[1]) === 0 ? 0 : null);
    }

    /** @page 의 글이 정한 종이 — {w, h, margin: [위, 오른쪽, 아래, 왼쪽]} (pt). 정하지 않은 것은 null. */
    function paperOf(text) {
        var size = null;
        var margin = null;
        String(text || '').replace(/@page([^{]*)\{([^}]*)\}/gi, function (all, selector, body) {
            if (selector.trim()) return all;
            var s = /(?:^|[;{\s])size\s*:\s*([^;}!]+)/i.exec(body);
            if (s) {
                var words = s[1].trim().toLowerCase().split(/\s+/);
                var named = words.filter(function (w) { return PAPERS[w]; })[0];
                var lengths = words.map(length).filter(function (n) { return n > 0; });
                var turned = words.indexOf('landscape') >= 0;
                if (named || turned || words.indexOf('portrait') >= 0) {
                    var p = PAPERS[named || 'a4'];
                    size = turned ? { w: p[1], h: p[0] } : { w: p[0], h: p[1] };
                } else if (lengths.length) {
                    size = { w: lengths[0], h: lengths.length > 1 ? lengths[1] : lengths[0] };
                }
            }
            var m = /(?:^|[;{\s])margin\s*:\s*([^;}!]+)/i.exec(body);
            if (m) {
                var sides = m[1].trim().split(/\s+/).map(length);
                if (sides.every(function (n) { return n !== null; })) {
                    margin = [sides[0], sides.length > 1 ? sides[1] : sides[0], sides.length > 2 ? sides[2] : sides[0],
                        sides.length > 3 ? sides[3] : sides.length > 1 ? sides[1] : sides[0]];
                }
            }
            return all;
        });
        return { w: size && size.w, h: size && size.h, margin: margin };
    }

    // ── 화면 재기 ───────────────────────────────────────────────────────────

    // 가운데에서 갈라지면 안 되는 것.
    var WHOLE = { IMG: 1, SVG: 1, CANVAS: 1, VIDEO: 1, INPUT: 1, SELECT: 1, TEXTAREA: 1, BUTTON: 1, TR: 1, IFRAME: 1 };
    var UNSEEN = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, LINK: 1, META: 1, HEAD: 1, TITLE: 1 };

    function band() {
        var value = parseFloat(document.documentElement.getAttribute('data-qv-actions-band'));
        return value > 0 ? value : 0;
    }

    function painted(cs) {
        return (cs.backgroundImage && cs.backgroundImage !== 'none') || !/^(transparent|rgba\([^)]*,\s*0\))$/.test(cs.backgroundColor)
            || ['Top', 'Right', 'Bottom', 'Left'].some(function (s) { return cs['border' + s + 'Style'] !== 'none' && px(cs['border' + s + 'Width']) > 0; })
            || (cs.boxShadow && cs.boxShadow !== 'none');
    }

    function clipped(r, clip) {
        if (!clip) return r;
        var x = Math.max(r.x, clip.x);
        var y = Math.max(r.y, clip.y);
        return { x: x, y: y, w: Math.min(r.x + r.w, clip.x + clip.w) - x, h: Math.min(r.y + r.h, clip.y + clip.h) - y };
    }

    function breaks(value) {
        return /^(page|always|left|right|recto|verso)$/.test(value || '');
    }

    /** 화면의 글자와 덩어리의 자리 — root 의 왼쪽 위에서 잰 CSS px. but 을 주면 그 안은 재지 않는다. */
    function measure(root, but) {
        var whole = root === document.body;
        var home = whole ? { left: -window.scrollX, top: band() - window.scrollY } : root.getBoundingClientRect();
        var seen = { home: home, words: [], pictures: [], hard: [], soft: [], forced: [], left: Infinity, right: 0, bottom: 0 };
        var range = document.createRange();

        function at(r) {
            return { x: r.left - home.left, y: r.top - home.top, w: r.width, h: r.height };
        }

        function reach(r) {
            seen.left = Math.min(seen.left, r.x);
            seen.right = Math.max(seen.right, r.x + r.w);
            seen.bottom = Math.max(seen.bottom, r.y + r.h);
        }

        function word(text, r, clip, gap) {
            var part = clipped(r, clip);
            if (r.w <= 0 || r.h <= 0 || part.w < r.w / 2 || part.h < r.h / 2) return;
            seen.words.push({ text: text, x: r.x, y: r.y, w: r.w, h: r.h, gap: gap });
            seen.hard.push([part.y, part.y + part.h]);
            reach(part);
        }

        // 낱말 안에서도 줄이 바뀐다(한글은 어디서나) — 줄마다 나눈다.
        function split(node, from, to, cs, clip, gap) {
            var text = '';
            var box = null;
            function end() {
                if (text) word(text, box, clip, false);
                text = '';
                box = null;
            }
            for (var i = from; i < to; i++) {
                var size = /[\ud800-\udbff]/.test(node.data.charAt(i)) && i + 1 < to ? 2 : 1;
                range.setStart(node, i);
                range.setEnd(node, i + size);
                var r = at(range.getBoundingClientRect());
                if (box && Math.abs(r.y - box.y) > box.h / 2) end();
                text += cased(node.data.substr(i, size), cs);
                box = box ? { x: Math.min(box.x, r.x), y: Math.min(box.y, r.y), w: Math.max(box.x + box.w, r.x + r.w) - Math.min(box.x, r.x),
                    h: Math.max(box.y + box.h, r.y + r.h) - Math.min(box.y, r.y) } : r;
                i += size - 1;
            }
            if (text) word(text, box, clip, gap);
        }

        function cased(text, cs) {
            return cs.textTransform === 'uppercase' ? text.toUpperCase() : cs.textTransform === 'lowercase' ? text.toLowerCase() : text;
        }

        function words(node, cs, clip) {
            var find = /\S+/g;
            var m;
            while ((m = find.exec(node.data))) {
                var end = m.index + m[0].length;
                range.setStart(node, m.index);
                range.setEnd(node, end);
                var rects = range.getClientRects();
                var gap = end < node.data.length;
                if (rects.length === 1) word(cased(m[0], cs), at(rects[0]), clip, gap);
                else if (rects.length > 1) split(node, m.index, end, cs, clip, gap);
            }
        }

        function field(el, r, cs, clip) {
            if (/^(checkbox|radio|hidden|range|color|file|image|password)$/i.test(el.type || '')) return;
            var text = el.tagName === 'SELECT' ? (el.selectedIndex >= 0 ? el.options[el.selectedIndex].text : '') : el.value || '';
            var size = px(cs.fontSize);
            var inset = px(cs.paddingLeft) + px(cs.borderLeftWidth);
            var lines = String(text).split('\n');
            lines.forEach(function (line, i) {
                if (!line.trim()) return;
                var high = size * 1.3;
                var top = lines.length > 1 ? px(cs.paddingTop) + i * (px(cs.lineHeight) || high) : Math.max(0, (r.h - high) / 2);
                var wide = Math.min(r.w - inset, size * 0.6 * line.length);
                if (top + high <= r.h + 1) word(line, { x: r.x + inset, y: r.y + top, w: wide, h: high }, clip, false);
            });
        }

        function walk(el, clip) {
            var tag = el.tagName.toUpperCase();
            if (UNSEEN[tag] || but && but.indexOf(el) >= 0) return;
            var cs = getComputedStyle(el);
            if (cs.display === 'none' || parseFloat(cs.opacity) === 0) return;
            var r = at(el.getBoundingClientRect());
            var top = el === root;
            var visible = cs.visibility !== 'hidden';
            var part = clipped(r, clip);
            if (!top && r.w > 0 && r.h > 0 && visible) {
                if (part.w <= 0 || part.h <= 0) return;
                if (breaks(cs.breakBefore) || breaks(cs.pageBreakBefore)) seen.forced.push(part.y);
                if (breaks(cs.breakAfter) || breaks(cs.pageBreakAfter)) seen.forced.push(part.y + part.h);
                if (WHOLE[tag] || /^avoid/.test(cs.breakInside)) seen.hard.push([part.y, part.y + part.h]);
                if (WHOLE[tag] || painted(cs)) {
                    if (!WHOLE[tag]) seen.soft.push([part.y, part.y + part.h]);
                    reach(part);
                }
                if ((WHOLE[tag] || /url\(/.test(cs.backgroundImage)) && !(but && el.contains(but[0]))) seen.pictures.push(part);
                if (tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA') return field(el, r, cs, clip);
                // 제목은 뒤따르는 글과 함께 둔다.
                if (/^H[1-6]$/.test(tag)) seen.soft.push([part.y, part.y + part.h + px(cs.marginBottom) + 40]);
            }
            var inner = clip;
            if (!top && cs.display !== 'inline' && cs.display !== 'contents' && (cs.overflowX !== 'visible' || cs.overflowY !== 'visible')) inner = part;
            for (var i = 0; i < el.childNodes.length; i++) {
                var child = el.childNodes[i];
                if (child.nodeType === 1) walk(child, inner);
                else if (child.nodeType === 3 && visible && /\S/.test(child.data)) words(child, cs, inner);
            }
        }

        walk(root, null);
        return seen;
    }

    // ── 쪽 나누기 ───────────────────────────────────────────────────────────

    // cut 을 가로지르는 것이 없는, cut 보다 위의 가장 낮은 자리.
    function clear(cut, spans, limit) {
        for (var moved = true; moved;) {
            moved = false;
            for (var i = 0; i < spans.length; i++) {
                if (spans[i][0] < cut - 0.5 && spans[i][1] > cut + 0.5 && spans[i][1] - spans[i][0] <= limit) {
                    cut = spans[i][0];
                    moved = true;
                }
            }
        }
        return cut;
    }

    /**
     * 긴 화면을 쪽마다의 [위, 아래] 로 — 글줄·표의 행·그림(hard)은 가르지 않고, 카드와 제목(soft)은 쪽이 반 넘게 찰 때만 지킨다.
     * 한 쪽보다 큰 것은 지킬 수 없다.
     */
    function cuts(total, page, seen) {
        var forced = seen.forced.filter(function (y) { return y > 1 && y < total - 1; }).sort(function (a, b) { return a - b; });
        var out = [];
        var from = 0;
        while (from < total - 0.5) {
            var next = forced.filter(function (y) { return y > from + 1; })[0];
            var end = Math.min(from + page, total);
            if (next !== undefined && next <= end + 0.5) {
                end = next;
            } else if (end < total) {
                var hard = clear(end, seen.hard, page);
                var soft = clear(hard, seen.hard.concat(seen.soft), page);
                if (soft >= from + page / 2) end = soft;
                else if (hard > from + 1) end = hard;
            }
            out.push([from, end]);
            from = end;
        }
        return out.length ? out : [[0, total]];
    }

    function near(a, b, by) {
        return Math.abs(a - b) <= by;
    }

    // 토막들의 자리 밖에 보이는 글이나 그림이 있는가 — 토막만 담으면 말없이 빠진다. 토막 위에 겹쳐 선 것은 그 쪽에 함께 그려진다.
    function beside(root, kids) {
        var seen = measure(root, kids);
        // 화면 밖으로 치워 둔 것(닫힌 서랍)은 보이는 것이 아니다.
        var end = (root === document.body ? document.documentElement : root).scrollWidth;
        var boxes = kids.map(function (kid) { return kid.getBoundingClientRect(); });
        return seen.words.concat(seen.pictures).some(function (one) {
            if (one.x + one.w <= 0 || one.y + one.h <= 0 || one.x >= end) return false;
            var x = one.x + one.w / 2 + seen.home.left;
            var y = one.y + one.h / 2 + seen.home.top;
            return !boxes.some(function (b) { return x >= b.left && x <= b.right && y >= b.top && y <= b.bottom; });
        });
    }

    /** 문서가 스스로 쪽으로 나뉘어 있으면 그 쪽들 — 같은 크기로 아래로 이어진 토막이고, 보이는 것이 그뿐이다. 아니면 null. */
    function slides(root, paper) {
        var queue = [root];
        for (var depth = 0; depth < 200 && queue.length; depth++) {
            var el = queue.shift();
            var kids = Array.prototype.filter.call(el.children, function (kid) {
                return !UNSEEN[kid.tagName.toUpperCase()] && kid.getClientRects().length > 0 && kid.getBoundingClientRect().height > 1;
            });
            var boxes = kids.map(function (kid) { return kid.getBoundingClientRect(); });
            var first = boxes[0];
            if (first && kids.length > 1 && first.height >= 240 && boxes.every(function (b, i) {
                return near(b.width, first.width, 2) && near(b.height, first.height, 2) && (!i || b.top >= boxes[i - 1].bottom - 2);
            })) {
                var ratio = first.width / first.height;
                var known = paper.w ? near(ratio, paper.w / paper.h, 0.02)
                    : [16 / 9, 4 / 3, 16 / 10, A4.w / A4.h, A4.h / A4.w].some(function (r) { return near(ratio, r, 0.02); });
                if (known) return beside(root, kids) ? null : kids;
            }
            if (first) queue = queue.concat(kids);
        }
        return null;
    }

    // ── 사본 ────────────────────────────────────────────────────────────────

    var INHERITED = ['color', 'font-family', 'font-size', 'font-weight', 'font-style', 'font-variant', 'font-feature-settings', 'font-variation-settings',
        'font-stretch', 'font-kerning', 'line-height', 'letter-spacing', 'word-spacing', 'text-align', 'text-transform', 'text-indent', 'direction',
        'word-break', 'overflow-wrap', 'line-break', 'white-space', 'text-rendering', 'hyphens', 'list-style-type', 'tab-size', '-webkit-font-smoothing'];

    function pin(el, props) {
        Object.keys(props).forEach(function (name) { el.style.setProperty(name, props[name], 'important'); });
    }

    // 끝난 움직임이 남긴 모습도 움직임이 준 것이다 — 움직임을 끄면 나타나던 것이 사라지므로 지금 값을 박아 둔다.
    function frozen(pairs) {
        var rules = '';
        if (!document.getAnimations) return rules;
        document.getAnimations().forEach(function (move, n) {
            var effect = move.effect;
            var el = effect && effect.target;
            if (!el || !pairs.has(el) || !effect.getKeyframes) return;
            var cs = getComputedStyle(el, effect.pseudoElement || null);
            var props = {};
            effect.getKeyframes().forEach(function (frame) {
                Object.keys(frame).forEach(function (key) {
                    if (/^(offset|computedOffset|easing|composite)$/.test(key)) return;
                    var name = key === 'cssOffset' ? 'offset' : key.indexOf('--') === 0 ? key : key.replace(/[A-Z]/g, function (c) { return '-' + c.toLowerCase(); });
                    props[name] = cs.getPropertyValue(name);
                });
            });
            if (!effect.pseudoElement) {
                pin(pairs.get(el), props);
                return;
            }
            pairs.get(el).setAttribute('data-qvmove' + n, '');
            rules += '[data-qvmove' + n + ']' + effect.pseudoElement + '{' + Object.keys(props).map(function (name) { return name + ':' + props[name] + '!important'; }).join(';') + '}';
        });
        return rules;
    }

    function pictureOf(canvas) {
        try {
            return canvas.width && canvas.height ? canvas.toDataURL('image/png') : null;
        } catch (e) {
            return null;
        }
    }

    // 화면에서 가려진 만큼 말아 올린 상자 — 사본에는 말아 올린 자리가 없다.
    function scrolled(el, copy) {
        if (!el.scrollTop && !el.scrollLeft) return;
        each(copy.children, function (kid) {
            pin(kid, { translate: -el.scrollLeft + 'px ' + -el.scrollTop + 'px' });
        });
        copy.style.setProperty('overflow', 'hidden', 'important');
    }

    // Safari 는 줄 높이를 정수로 맞춰 배율을 주면 줄마다 조금씩 어긋나고, 긴 글에서는 그것이 쌓인다 — 화면에서의 높이를 박아 둔다.
    var SKIN = ['background-color', 'background-image', 'background-size', 'background-position', 'background-repeat', 'background-origin', 'background-clip',
        'border-width', 'border-style', 'border-color', 'border-image', 'border-radius', 'box-shadow'];

    // Chromium 은 그림 안에서 뒤를 흐리는(backdrop-filter) 상자를 네모로 잘라 그림자와 둥근 모서리를 잃는다 — 흐림은 ::before 로, 상자의
    // 배경·테두리·그림자는 흐려지지 않게 그 위의 ::after 로 옮긴다. 둘 중 하나라도 쓰이고 있거나 배경이
    // 파일이면 흐림만 뺀다. → 그 둘의 규칙
    function blurBehind(el, copy, cs, n) {
        var blur = cs.backdropFilter;
        if (!blur || blur === 'none' || cs.boxShadow === 'none' && !(px(cs.borderTopLeftRadius) > 0)) return '';
        pin(copy, { 'backdrop-filter': 'none', isolation: 'isolate', position: cs.position === 'static' ? 'relative' : cs.position });
        if (getComputedStyle(el, '::before').content !== 'none' || getComputedStyle(el, '::after').content !== 'none' || /text/.test(cs.backgroundClip)
            || /url\((?!["']?data:)/.test(cs.backgroundImage + cs.borderImageSource)) return '';
        pin(copy, { background: 'none', 'border-color': 'transparent', 'border-image': 'none', 'box-shadow': 'none' });
        copy.setAttribute('data-qvblur', n);
        var at = '[data-qvblur="' + n + '"]';
        var edge = ['Top', 'Right', 'Bottom', 'Left'].map(function (side) { return -px(cs['border' + side + 'Width']) + 'px'; }).join(' ');
        var common = '{all:initial!important;content:""!important;position:absolute!important;z-index:-1!important;box-sizing:border-box!important;inset:' + edge + '!important;';
        // 아무것도 칠하지 않은 것은 뒤도 흐리지 않는다.
        return at + '::before' + common + 'clip-path:inset(0 round ' + cs.borderRadius + ')!important;background:rgba(128,128,128,.004)!important;backdrop-filter:' + blur + '!important}'
            + at + '::after' + common + SKIN.map(function (name) { return name + ':' + cs.getPropertyValue(name) + '!important'; }).join(';') + '}';
    }

    function sameHeight(el, copy) {
        if (el.namespaceURI !== XHTML) return;
        var cs = getComputedStyle(el);
        var high = parseFloat(cs.height);
        if (!(high > 0) || /^inline$|^contents$/.test(cs.display)) return;
        copy.style.setProperty('height', cs.height, 'important');
        if (!Array.prototype.some.call(el.childNodes, function (n) { return n.nodeType === 3 && /\S/.test(n.data); })) return;
        var range = document.createRange();
        range.selectNodeContents(el);
        var tops = [];
        each(range.getClientRects(), function (r) {
            if (r.height && !tops.some(function (y) { return Math.abs(y - r.top) < px(cs.fontSize) * 0.6; })) tops.push(r.top);
        });
        if (cs.boxSizing === 'border-box') high -= px(cs.paddingTop) + px(cs.paddingBottom) + px(cs.borderTopWidth) + px(cs.borderBottomWidth);
        var pitch = high / tops.length;
        var given = parseFloat(cs.lineHeight) || px(cs.fontSize) * 1.3;
        if (Math.abs(pitch - given) < given * 0.25) copy.style.setProperty('line-height', pitch + 'px', 'important');
    }

    /** 뿌리째 뜬 사본 — root 가 body 가 아니면 그것만 보이고 왼쪽 위에 선다. → Promise<{body, css, pairs: 화면의 것 → 사본의 것}> */
    function copyOf(root) {
        var inert = document.implementation.createHTMLDocument('');
        var body = inert.importNode(document.body, true);
        var pairs = new Map();
        (function pair(el, copy) {
            pairs.set(el, copy);
            for (var i = 0; i < el.children.length; i++) pair(el.children[i], copy.children[i]);
        })(document.body, body);
        var css = frozen(pairs);
        var blurred = 0;
        var home = root === document.body ? null : root.getBoundingClientRect();
        var work = [];

        pairs.forEach(function (copy, el) {
            var tag = el.tagName.toUpperCase();
            each(Array.prototype.slice.call(copy.attributes), function (one) {
                // 화면에서만 뜻이 있거나 그림의 글(XML)에 적을 수 없는 이름.
                if (/^on/i.test(one.name) || !/^[A-Za-z_][\w.-]*(:[A-Za-z_][\w.-]*)?$/.test(one.name)) copy.removeAttribute(one.name);
            });
            if (UNSEEN[tag] || tag === 'IFRAME' || tag === 'OBJECT' || tag === 'EMBED') {
                // 자리를 세는 규칙(:last-child)이 어긋나지 않게 빈 것으로 남긴다.
                copy.textContent = '';
                ['src', 'srcdoc', 'href', 'data'].forEach(function (name) { copy.removeAttribute(name); });
                return;
            }
            if (copy.hasAttribute('style')) {
                var written = settledUnits(copy.getAttribute('style'));
                if (/url\(/.test(written)) work.push(withFiles(written, document.baseURI).then(function (text) { copy.setAttribute('style', text); }));
                else copy.setAttribute('style', written);
            }
            if (tag === 'IMG') {
                ['srcset', 'sizes', 'loading', 'decoding'].forEach(function (name) { copy.removeAttribute(name); });
                var shown = el.currentSrc || el.src;
                copy.removeAttribute('src');
                if (shown) work.push(fileAt(shown).then(function (read) { if (read) copy.setAttribute('src', read); }));
            } else if (tag === 'SOURCE') {
                copy.removeAttribute('srcset');
            } else if (tag === 'IMAGE') {
                var href = el.getAttribute('href') || el.getAttribute('xlink:href');
                if (href) work.push(fileAt(absolute(href, document.baseURI)).then(function (read) { if (read) copy.setAttribute('href', read); }));
            } else if (tag === 'CANVAS') {
                var picture = pictureOf(el);
                var stands = getComputedStyle(el);
                // script 가 돌지 않는 곳의 canvas 는 제 크기를 갖지 않는다.
                pin(copy, { display: stands.display === 'inline' ? 'inline-block' : stands.display, width: stands.width, height: stands.height });
                if (picture) {
                    pin(copy, { 'background-image': 'url("' + picture + '")', 'background-size': '100% 100%', 'background-repeat': 'no-repeat',
                        'background-origin': 'content-box', 'background-clip': 'content-box' });
                }
            } else if (tag === 'INPUT') {
                copy.setAttribute('value', el.type === 'password' ? '' : el.value);
                if (el.checked) copy.setAttribute('checked', '');
                else copy.removeAttribute('checked');
            } else if (tag === 'TEXTAREA') {
                copy.textContent = el.value;
            } else if (tag === 'OPTION') {
                if (el.selected) copy.setAttribute('selected', '');
                else copy.removeAttribute('selected');
            }
            scrolled(el, copy);
            if (apple) sameHeight(el, copy);
            var cs = getComputedStyle(el);
            if (chromium) css += blurBehind(el, copy, cs, blurred++);
            // 창에 붙은 것은 지금 선 자리에 둔다.
            if (cs.position === 'fixed' && !home) {
                var r = el.getBoundingClientRect();
                pin(copy, { top: r.top - band() + 'px', left: r.left + 'px', right: 'auto', bottom: 'auto', width: r.width + 'px', height: r.height + 'px',
                    margin: '0', 'box-sizing': 'border-box', transform: 'none', translate: 'none' });
            } else if (cs.position === 'sticky') {
                pin(copy, { position: 'relative', top: 'auto', bottom: 'auto', left: 'auto', right: 'auto' });
            }
        });

        if (home) {
            alone(root, pairs);
            pin(pairs.get(root), { position: 'absolute', left: '0', top: '0', right: 'auto', bottom: 'auto', margin: '0', transform: 'none', translate: 'none',
                'box-sizing': 'border-box', width: home.width + 'px', height: home.height + 'px', 'max-width': 'none', 'max-height': 'none' });
        }
        return Promise.all(work).then(function () { return { body: body, css: css, pairs: pairs }; });
    }

    // root 까지의 줄기만 남긴다 — 곁의 것은 자리를 세는 규칙을 위해 감추어 두고, 그림이 가리키는 것(symbol·gradient)은 살려 둔다.
    function alone(root, pairs) {
        for (var el = root; el !== document.body; el = el.parentElement) {
            var above = el.parentElement;
            each(above.children, function (kid) {
                if (kid === el || UNSEEN[kid.tagName.toUpperCase()]) return;
                var copy = pairs.get(kid);
                var defs = kid.querySelector('symbol[id],defs [id]') || /^svg$/i.test(kid.tagName) && kid.querySelector('[id]');
                if (!defs) copy.textContent = '';
                pin(copy, defs ? { position: 'absolute', width: '0', height: '0', 'min-width': '0', 'min-height': '0', padding: '0', border: '0', overflow: 'hidden' } : { display: 'none' });
            });
            pin(pairs.get(above), { display: 'block', position: 'static', transform: 'none', filter: 'none', opacity: '1', overflow: 'visible', padding: '0',
                margin: '0', border: '0', 'clip-path': 'none', mask: 'none', contain: 'none', perspective: 'none' });
        }
    }

    // XML 에 적을 수 없는 글자를 뺀다 — 하나라도 있으면 그림 전체가 그려지지 않는다.
    function clean(text) {
        return text.replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\ufffe\uffff]/g, '')
            .replace(/[\ud800-\udbff](?![\udc00-\udfff])/g, '').replace(/(^|[^\ud800-\udbff])[\udc00-\udfff]/g, '$1');
    }

    // → 문서의 뿌리에 body 를 담은 것.
    function documentOf(copy, width) {
        var html = document.implementation.createHTMLDocument('').documentElement;
        html.textContent = '';
        each(document.documentElement.attributes, function (one) {
            if (/^[A-Za-z_][\w.-]*$/.test(one.name) && !/^on/i.test(one.name)) html.setAttribute(one.name, one.value);
        });
        var cs = getComputedStyle(document.documentElement);
        var inherited = {};
        INHERITED.forEach(function (name) { inherited[name] = cs.getPropertyValue(name); });
        pin(html, inherited);
        pin(html, { display: 'block', width: width + 'px', height: window.innerHeight + 'px', margin: '0', overflow: 'visible', 'padding-top': px(cs.paddingTop) - band() + 'px',
            'box-sizing': 'border-box', background: 'none', transform: 'none' });
        html.appendChild(copy.body);
        return html;
    }

    function written(html) {
        return clean(new XMLSerializer().serializeToString(html));
    }

    // 슬라이드 하나만 속이 있는 글 — 나머지는 크기만 남기되, 그 슬라이드가 가리키는 것(gradient·symbol)이 든 것은 비우지 않는다.
    function onlySlide(html, pairs, roots, kept) {
        var own = pairs.get(kept).outerHTML;
        var back = roots.filter(function (root) {
            return root !== kept && !Array.prototype.some.call(root.querySelectorAll('svg [id]'), function (one) { return own.indexOf('#' + one.id) >= 0; });
        }).map(function (root) {
            var copy = pairs.get(root);
            var style = copy.getAttribute('style');
            var inside = Array.prototype.slice.call(copy.childNodes);
            copy.textContent = '';
            pin(copy, { 'box-sizing': 'border-box', width: root.offsetWidth + 'px', height: root.offsetHeight + 'px', 'min-height': root.offsetHeight + 'px' });
            return function () {
                if (style === null) copy.removeAttribute('style');
                else copy.setAttribute('style', style);
                inside.forEach(function (node) { copy.appendChild(node); });
            };
        });
        var text = written(html);
        back.forEach(function (one) { one(); });
        return text;
    }

    function schemeOf() {
        var given = getComputedStyle(document.documentElement).colorScheme || '';
        var dark = /dark/.test(given) && (!/light/.test(given) || window.matchMedia('(prefers-color-scheme: dark)').matches);
        return dark ? 'dark' : 'light';
    }

    function ground() {
        var found = [document.body, document.documentElement].map(function (el) { return getComputedStyle(el).backgroundColor; }).filter(function (c) {
            return !/^(transparent|rgba\([^)]*,\s*0\))$/.test(c);
        })[0];
        return found || (schemeOf() === 'dark' ? '#121212' : '#ffffff');
    }

    // ── 담기 ────────────────────────────────────────────────────────────────

    // 아래로 내려가야 나타나는 것(그림의 늦은 싣기, 보일 때 켜지는 움직임)을 다 나타나게 한다.
    function reveal() {
        var high = document.documentElement.scrollHeight;
        var step = window.innerHeight;
        var stops = [];
        if (high > step * 1.2) for (var y = step; y < high && stops.length < 60; y += step * 0.8) stops.push(y);
        return stops.reduce(function (chain, stop) {
            return chain.then(function () {
                window.scrollTo({ left: 0, top: stop, behavior: 'instant' });
                return wait(30);
            });
        }, Promise.resolve()).then(function () {
            window.scrollTo({ left: 0, top: 0, behavior: 'instant' });
            return wait(30);
        }).then(function () {
            var ends = document.getAnimations ? document.getAnimations().filter(function (move) {
                var timing = move.effect && move.effect.getComputedTiming ? move.effect.getComputedTiming() : null;
                return move.playState === 'running' && timing && isFinite(timing.endTime);
            }).map(function (move) { return move.finished.catch(function () { return null; }); }) : [];
            return Promise.race([Promise.all(ends), wait(1500)]);
        });
    }

    // 차트는 화면의 촘촘함으로 그려져 있다 — 담는 동안만 종이의 촘촘함으로 다시 그린다.
    function sharpCharts() {
        var all = window.Chart && window.Chart.instances;
        var back = [];
        Object.keys(all || {}).forEach(function (key) {
            var chart = all[key];
            try {
                var given = chart.options.devicePixelRatio;
                chart.stop();
                chart.options.devicePixelRatio = Math.max(3, window.devicePixelRatio || 1);
                chart.resize();
                chart.update('none');
                back.push(function () {
                    chart.options.devicePixelRatio = given;
                    chart.resize();
                    chart.update('none');
                });
            } catch (e) {
                // 차트 하나가 안 되어도 화면의 것 그대로 간다.
            }
        });
        return function () {
            back.forEach(function (one) {
                try {
                    one();
                } catch (e) {
                    // 다음에 그릴 때 돌아온다.
                }
            });
        };
    }

    function hash(text) {
        var h = 5381;
        for (var i = 0; i < text.length; i++) h = ((h * 33) ^ text.charCodeAt(i)) >>> 0;
        return text.length + ':' + h;
    }

    /**
     * 지금 화면을 담는다. target 은 떠 있는 층이 있으면 그것, 없으면 body.
     *
     * → Promise<{signature, pages}> — 쪽은 {w, h (pt), box: 화면에서 보이는 네모, scale, at: 종이 위의 자리, words, doc}
     */
    function take(target) {
        var x = window.scrollX;
        var y = window.scrollY;
        var restore = function () { return null; };
        return reveal().then(function () {
            restore = sharpCharts();
            return styles();
        }).then(function (sheet) {
            var paper = paperOf(sheet.pages);
            var roots = slides(target, paper);
            return (roots ? slidePages(target, roots, paper, sheet) : flowPages(target, paper, sheet));
        }).then(function (pages) {
            restore();
            window.scrollTo({ left: x, top: y, behavior: 'instant' });
            return { signature: hash(pages.length ? pages[0].doc.body + JSON.stringify(pages.map(function (p) { return p.box; })) : ''), pages: pages };
        }, function (error) {
            restore();
            window.scrollTo({ left: x, top: y, behavior: 'instant' });
            throw error;
        });
    }

    // slides 를 주면 쪽마다의 글도 함께 — 쪽마다 따로 그리는 브라우저가 보이지 않는 슬라이드까지 그리느라 느려지지 않게.
    function docOf(root, sheet, slides) {
        var width = document.documentElement.clientWidth;
        return copyOf(root).then(function (copy) {
            var html = documentOf(copy, width);
            return { css: sheet.css + '\n' + copy.css, body: written(html), bodies: apple && slides ? slides.map(function (one) { return onlySlide(html, copy.pairs, slides, one); }) : null, rem: getComputedStyle(document.documentElement).fontSize,
                ground: ground(), scheme: schemeOf(), width: width,
                height: Math.ceil(root === document.body ? Math.max(document.documentElement.scrollHeight - band(), document.body.scrollHeight) : root.getBoundingClientRect().height) };
        });
    }

    function slidePages(target, roots, paper, sheet) {
        var home = target === document.body ? { left: -window.scrollX, top: band() - window.scrollY } : target.getBoundingClientRect();
        return docOf(target, sheet, roots).then(function (doc) {
            return roots.map(function (root, i) {
                var r = root.getBoundingClientRect();
                var w = paper.w || r.width * PT;
                var h = paper.h || r.height * PT;
                var box = { x: r.left - home.left, y: r.top - home.top, w: r.width, h: r.height };
                return { w: w, h: h, box: box, scale: Math.min(w / r.width, h / r.height), at: { x: 0, y: 0 }, doc: doc, body: doc.bodies ? doc.bodies[i] : null,
                    words: measure(root).words.map(function (word) { return Object.assign({}, word, { x: word.x + box.x, y: word.y + box.y }); }) };
            });
        });
    }

    function flowPages(root, paper, sheet) {
        var seen = measure(root);
        if (!(seen.right > 0)) return Promise.resolve([]);
        var r = root.getBoundingClientRect();
        var whole = root === document.body;
        // 가운데 좁게 선 글은 둘레의 빈자리를 빼고 담는다.
        var from = whole ? Math.max(0, seen.left - 8) : 0;
        var wide = whole ? Math.max(seen.right + 8 - from, 1) : r.width;
        var high = whole ? seen.bottom + 1 : r.height;
        var w = paper.w || (wide > WIDE ? A4.h : A4.w);
        var h = paper.h || (wide > WIDE ? A4.w : A4.h);
        var margin = paper.margin || [MARGIN, MARGIN, MARGIN, MARGIN];
        var inner = { w: w - margin[1] - margin[3], h: h - margin[0] - margin[2] };
        // 좁은 화면을 종이 폭까지 키우지는 않는다.
        var scale = Math.min(inner.w / wide, PT * 1.1);
        // 조금 넘치는 화면은 다음 쪽에 꼬리만 남기지 않고 한 쪽에 맞춘다.
        if (high * scale > inner.h && high * scale * 0.85 <= inner.h && !seen.forced.length) scale = inner.h / high;
        // 한 쪽보다 긴 그림은 갈라지지 않게 전체를 줄이되, 읽을 수 없게까지 줄이지는 않는다.
        var tallest = seen.hard.reduce(function (most, one) { return Math.max(most, one[1] - one[0]); }, 0);
        if (tallest * scale > inner.h) scale = Math.max(scale * 0.6, inner.h / tallest);
        var left = margin[3] + (inner.w - wide * scale) / 2;
        return docOf(root, sheet).then(function (doc) {
            return cuts(high, inner.h / scale, seen).map(function (one) {
                // 자른 자리 위가 비어 있으면 조금 덜 그린다 — 다음 쪽의 첫 줄이 한 줄기 비치지 않게.
                var spare = !seen.hard.some(function (span) { return span[1] > one[1] - 3 && span[1] <= one[1] + 0.5; });
                return { w: w, h: h, box: { x: from, y: one[0], w: wide, h: one[1] - one[0] - (spare && one[1] < high ? 2 : 0) }, scale: scale, at: { x: left, y: margin[0] }, doc: doc,
                    words: seen.words.filter(function (word) {
                        var middle = word.y + word.h / 2;
                        return middle >= one[0] && middle < one[1];
                    }) };
            });
        });
    }

    // ── 그리기 ──────────────────────────────────────────────────────────────

    // 화면 한 벌의 그림. Safari 는 늘려 그려도 안의 화면을 작은 채로 두고, 변형(transform)하면 그림자가 어긋난다 — 쪽마다 배율(zoom)을 준
    // 그림을 따로 싣는다. 다른 브라우저는 배율을 바꾸면 글자 폭이 달라져 줄이 바뀔 수 있어, 한 번 실은 그림에서 쪽의 자리만 늘려 그린다.
    function pictureText(doc, box, z, body) {
        var W = Math.ceil(box.w * z);
        var H = Math.ceil(box.h * z);
        return '<svg xmlns="http://www.w3.org/2000/svg" width="' + W + '" height="' + H + '"'
            + ' style="all:initial;display:block!important;width:' + W + 'px!important;height:' + H + 'px!important;margin:0!important;padding:0!important;border:0!important;transform:none!important;'
            + 'overflow:hidden!important;font-size:' + doc.rem + '!important;color-scheme:' + doc.scheme + '!important">'
            + '<style>' + doc.css.replace(/&/g, '&amp;').replace(/</g, '&lt;')
            + '\n*,*::before,*::after{animation:none!important;transition:none!important;caret-color:transparent!important}</style>'
            + '<foreignObject x="' + -box.x * z + '" y="' + -box.y * z + '" width="' + Math.max(doc.width, box.x + box.w) * z + '" height="' + (box.y + box.h) * z + '" style="overflow:hidden">'
            + '<div xmlns="' + XHTML + '" style="all:initial;display:block;position:relative;font-size:' + doc.rem + ';color-scheme:' + doc.scheme
            + (z === 1 ? '' : ';zoom:' + z) + '">' + (body || doc.body) + '</div></foreignObject></svg>';
    }

    function loaded(text) {
        return new Promise(function (resolve, reject) {
            var img = new Image();
            img.onload = function () { resolve(img); };
            img.onerror = function () { reject(new Error('the page could not be drawn')); };
            // blob: 주소로 그린 그림은 다시 읽을 수 없는 브라우저가 있다.
            img.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(text);
        });
    }

    function sample(ctx, canvas) {
        var small = document.createElement('canvas');
        small.width = small.height = 96;
        var at = small.getContext('2d');
        at.drawImage(canvas, 0, 0, 96, 96);
        return hash(String.fromCharCode.apply(null, at.getImageData(0, 0, 96, 96).data));
    }

    // Safari 는 안의 그림과 글꼴을 다 풀기 전에 다 실었다고 알린다 — 두 번 이어 같은 모습일 때까지 다시 그린다.
    function settled(paint, look, tries, last) {
        paint();
        if (!apple) return Promise.resolve();
        var now = look();
        if (now === last || tries <= 0) return Promise.resolve();
        return wait(120).then(function () { return settled(paint, look, tries - 1, now); });
    }

    /** 한 쪽의 그림. → Promise<{jpeg: data 주소, w, h}> */
    function draw(page) {
        var k = page.scale / PT * DPI / 96;
        k = Math.min(k, Math.sqrt(MAX_PIXELS / (page.box.w * page.box.h)));
        var box = page.box;
        var doc = page.doc;
        if (!apple && !doc.picture) doc.picture = loaded(pictureText(doc, { x: 0, y: 0, w: Math.max(doc.width, box.x + box.w), h: doc.height }, 1));
        return (apple ? loaded(pictureText(doc, box, k, page.body)) : doc.picture).then(function (img) {
            var canvas = document.createElement('canvas');
            canvas.width = Math.ceil(box.w * k);
            canvas.height = Math.ceil(box.h * k);
            var ctx = canvas.getContext('2d');
            return settled(function () {
                ctx.fillStyle = doc.ground;
                ctx.fillRect(0, 0, canvas.width, canvas.height);
                if (apple) ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
                else ctx.drawImage(img, box.x, box.y, box.w, box.h, 0, 0, canvas.width, canvas.height);
            }, function () { return sample(ctx, canvas); }, 12, null).then(function () {
                var made = { jpeg: canvas.toDataURL('image/jpeg', JPEG), w: canvas.width, h: canvas.height };
                canvas.width = canvas.height = 0;
                return made;
            });
        });
    }

    // ── 파일 ────────────────────────────────────────────────────────────────

    // 모양이 없는 글꼴 — 글자 하나를 고르고 찾는 데에는 폭과 뜻만 있으면 되고, 글꼴이 없으면 어떤 보기 프로그램은 다른 글꼴로 바꾸려 든다.
    var BLANK_FONT = 'AAEAAAAHAEAAAgAwZ2x5ZgAAAAAAAAB8AAAABGhlYWRi/0M9AAAAgAAAADZoaGVhAyIDIgAAALgAAAAkaG10eAPoAAAAAADcAAAABmxvY2EAAAAAAAAA5AAAAAZtYXhwAAMAAQAAAOwAAAAgcG9zdAADAAAAAAEMAAAAIAAAAAAAAQAAAAEAAPKgGIxfDzz1AAMD6AAAAAAAAAAAAAAAAAAAAAAAAP84A+gDIAAAAAgAAgAAAAAAAAABAAADIP84AAAD6AAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAQPoAAAAAAAAAAAAAAAAAAAAAQAAAAIAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAADAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA';

    function fixed(n) {
        return String(Math.round(n * 1000) / 1000);
    }

    function hex4(n) {
        return ('000' + n.toString(16)).slice(-4);
    }

    function hexText(text) {
        var out = '';
        for (var i = 0; i < text.length; i++) out += hex4(text.charCodeAt(i));
        return out;
    }

    // 글자의 번호가 곧 그 글자(UTF-16)다.
    function meanings() {
        var rows = [];
        for (var i = 0; i < 256; i++) {
            var lead = hex4(i * 256).slice(0, 2);
            rows.push('<' + lead + '00><' + lead + 'ff><' + lead + '00>');
        }
        var blocks = '';
        for (var at = 0; at < rows.length; at += 100) {
            var some = rows.slice(at, at + 100);
            blocks += some.length + ' beginbfrange\n' + some.join('\n') + '\nendbfrange\n';
        }
        return '/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CIDSystemInfo <</Registry (Adobe) /Ordering (UCS) /Supplement 0>> def\n'
            + '/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n1 begincodespacerange\n<0000><ffff>\nendcodespacerange\n' + blocks
            + 'endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend';
    }

    function widthOf(text) {
        var w = 0;
        for (var i = 0; i < text.length; i++) w += text.charCodeAt(i) < 0x250 ? 0.5 : 1;
        return w;
    }

    function wordsText(page) {
        var out = 'BT 3 Tr\n';
        page.words.forEach(function (word) {
            var size = word.h * page.scale;
            var x = page.at.x + (word.x - page.box.x) * page.scale;
            var y = page.h - page.at.y - (word.y - page.box.y + word.h * 0.8) * page.scale;
            var stretch = word.w * page.scale / (widthOf(word.text) * size) * 100;
            if (!(size > 0) || !isFinite(stretch) || stretch <= 0) return;
            out += '/T ' + fixed(size) + ' Tf ' + fixed(stretch) + ' Tz 1 0 0 1 ' + fixed(x) + ' ' + fixed(y) + ' Tm <' + hexText(word.text + (word.gap ? ' ' : '')) + '> Tj\n';
        });
        return out + 'ET';
    }

    function colorOf(css) {
        var ctx = document.createElement('canvas').getContext('2d');
        ctx.fillStyle = css;
        ctx.fillRect(0, 0, 1, 1);
        return Array.prototype.slice.call(ctx.getImageData(0, 0, 1, 1).data, 0, 3).map(function (n) { return fixed(n / 255); }).join(' ');
    }

    // 콘솔이 저장하는 파일의 크기에는 끝이 있다 — 쪽이 많으면 덜 촘촘하게 다시 담는다.
    function fitted(pictures) {
        var total = pictures.reduce(function (sum, one) { return sum + one.jpeg.length * 0.75; }, 0);
        if (total <= MAX_BYTES) return Promise.resolve(pictures);
        var k = Math.max(0.4, Math.sqrt(MAX_BYTES / total) * 0.95);
        return pictures.reduce(function (chain, one) {
            return chain.then(function (done) {
                return new Promise(function (resolve, reject) {
                    var img = new Image();
                    img.onload = function () { resolve(img); };
                    img.onerror = reject;
                    img.src = one.jpeg;
                }).then(function (img) {
                    var canvas = document.createElement('canvas');
                    canvas.width = Math.round(one.w * k);
                    canvas.height = Math.round(one.h * k);
                    canvas.getContext('2d').drawImage(img, 0, 0, canvas.width, canvas.height);
                    done.push({ jpeg: canvas.toDataURL('image/jpeg', JPEG), w: canvas.width, h: canvas.height });
                    return done;
                });
            });
        }, Promise.resolve([]));
    }

    /** 그린 쪽들을 PDF 한 벌로. → Promise<base64> */
    function bound(pages, pictures, title) {
        return fitted(pictures).then(function (fit) { return file(pages, fit, title); });
    }

    // 한 벌의 글. pictures 는 쪽마다의 {jpeg, w, h}.
    function file(pages, pictures, title) {
        var parts = [];
        var size = 0;
        var offsets = [];

        function add(text) {
            parts.push(text);
            size += text.length;
        }

        function object(n, body, stream) {
            offsets[n] = size;
            add(n + ' 0 obj\n' + (stream === undefined ? body : '<<' + body + '/Length ' + stream.length + '>>\nstream\n'));
            if (stream !== undefined) add(stream + '\nendstream');
            add('\nendobj\n');
        }

        var FIRST = 10;
        var font = atob(BLANK_FONT);
        add('%PDF-1.5\n%\xe2\xe3\xcf\xd3\n');
        object(1, '<</Type/Catalog/Pages 2 0 R/ViewerPreferences<</DisplayDocTitle true>>/Lang(' + (document.documentElement.lang || 'ko').replace(/[^\w-]/g, '') + ')>>');
        object(2, '<</Type/Pages/Count ' + pages.length + '/Kids[' + pages.map(function (p, i) { return FIRST + i * 3 + ' 0 R'; }).join(' ') + ']>>');
        object(3, '<</Title<feff' + hexText(title) + '>>>');
        object(4, '<</Type/Font/Subtype/Type0/BaseFont/QuviBlank/Encoding/Identity-H/DescendantFonts[5 0 R]/ToUnicode 7 0 R>>');
        object(5, '<</Type/Font/Subtype/CIDFontType2/BaseFont/QuviBlank/CIDSystemInfo<</Registry(Adobe)/Ordering(Identity)/Supplement 0>>/FontDescriptor 6 0 R'
            + '/DW 1000/W[0 591 500]/CIDToGIDMap 9 0 R>>');
        object(6, '<</Type/FontDescriptor/FontName/QuviBlank/Flags 4/FontBBox[0 -200 1000 800]/ItalicAngle 0/Ascent 800/Descent -200/CapHeight 700/StemV 80/FontFile2 8 0 R>>');
        object(7, '', meanings());
        object(8, '/Length1 ' + font.length, font);
        object(9, '/Filter/FlateDecode', atob(ONE_GLYPH));
        pages.forEach(function (page, i) {
            var n = FIRST + i * 3;
            var picture = pictures[i];
            var jpeg = atob(picture.jpeg.slice(picture.jpeg.indexOf(',') + 1));
            var w = page.box.w * page.scale;
            var h = page.box.h * page.scale;
            object(n, '<</Type/Page/Parent 2 0 R/MediaBox[0 0 ' + fixed(page.w) + ' ' + fixed(page.h) + ']/Resources<</XObject<</I ' + (n + 1) + ' 0 R>>/Font<</T 4 0 R>>>>/Contents '
                + (n + 2) + ' 0 R>>');
            object(n + 1, '/Type/XObject/Subtype/Image/Width ' + picture.w + '/Height ' + picture.h + '/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode', jpeg);
            object(n + 2, '', 'q ' + colorOf(page.doc.ground) + ' rg 0 0 ' + fixed(page.w) + ' ' + fixed(page.h) + ' re f Q\nq ' + fixed(w) + ' 0 0 ' + fixed(h) + ' ' + fixed(page.at.x) + ' '
                + fixed(page.h - page.at.y - h) + ' cm /I Do Q\n' + wordsText(page));
        });
        var start = size;
        add('xref\n0 ' + offsets.length + '\n0000000000 65535 f \n' + offsets.slice(1).map(function (o) { return ('000000000' + o).slice(-10) + ' 00000 n \n'; }).join('')
            + 'trailer\n<</Size ' + offsets.length + '/Root 1 0 R/Info 3 0 R>>\nstartxref\n' + start + '\n%%EOF\n');
        return btoa(parts.join(''));
    }

    // 모든 글자를 빈 글자 하나로 잇는 표(65,536칸)를 누른 것.
    var ONE_GLYPH = 'eNrtwgEJAAAAAqD6fzpoh2gaAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgBsA/wAQ';

    shell.pdf = { take: take, draw: draw, file: bound, cuts: cuts, paperOf: paperOf, slides: slides };
})();
