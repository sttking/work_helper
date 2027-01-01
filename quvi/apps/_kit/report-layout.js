// 보고서에서 옮긴 앱이 지금 보이는 화면을 읽는다 — 요소 단위 배치(상자·글·표·차트·그림)로, PPT 내보내기
// (report-actions.js) 의 재료이고 계약은 quvi-data 의 ReportSlideLayout 이다. web_quvi 의 report-layout-collector.js 를 옮긴
// 것이다: 거기서는 보고서 iframe 안에서 부모의 요청을 받아 답했고, 앱은 문서와 그 둘레가 한 창이라 같은 창의
// report-actions.js 가 `window.__qvReportLayout.read()` 로 부른다. 읽는 법은 그대로다. 담은 장의 구역을 줄로 고르는 셈(web_quvi
// pptx-export.js 의 screenRows·selectionRows·placeBlock)도 여기 둔다 — 동작 줄은 화면을 그리고 사람의 손을 받는 일만 한다.
//
// 가려진 화면(상세·모달·다른 페이지)을 여기서 찾아 나서지 않는다 — 사용자가 그 화면을 직접 띄운 뒤 다시 부른다. 그래서
// 한 장의 범위는 <b>부른 순간의 화면</b>이고, 떠 있는 층이 있으면 그 층 하나다. 보고서의 동작 줄은 <body> 밖(<html> 의 마지막
// 자식)에 서므로 읽히지 않는다.
//
// 한 번 읽을 때는 보이는 것만 읽는다 — 가려진 화면은 보이지 않는 동안 display:none 이라 저절로 빠지고,
// 스크롤 영역에 가려진 부분도 같은 이유로 뺀다.
//
// ⛔ 모듈이 아니다 — 앱의 index.html 머리에서 report-actions.js 바로 앞에 선다. 동작 줄이 보고서의 어떤 script 보다 먼저 이
// 전역을 쥐어, 보고서가 같은 이름을 덮어도 줄은 이것을 쓴다.
(function () {
    'use strict';

    var SKIP = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, LINK: 1, META: 1, HEAD: 1, TITLE: 1 };
    var NON_TEXT = { IMG: 1, SVG: 1, CANVAS: 1, TABLE: 1, INPUT: 1, SELECT: 1, TEXTAREA: 1, IFRAME: 1, VIDEO: 1 };
    // 서버(ReportPptxChart)가 기본 차트로 옮길 수 있는 종류. 나머지는 그림으로 싣는다.
    var CHART_TYPES = { bar: 1, line: 1, pie: 1, doughnut: 1, radar: 1, scatter: 1 };
    var SENTINEL = '#010203';
    // 이 대비(WCAG 비) 아래면 글자가 밑색에 묻힌 것으로 본다. 흰색 위 #D1D5DB 가 1.47 이다.
    var MIN_CONTRAST = 1.5;
    // 그라데이션 평균은 화면에 없던 색이라 더 엄하게 본다 — 흰색→파랑 평균 위 흰 글씨가 2.2 다.
    var MIN_GRADIENT_CONTRAST = 3;
    var probe = document.createElement('canvas').getContext('2d');
    var pixel = document.createElement('canvas');
    pixel.width = pixel.height = 1;
    var pixelCtx = pixel.getContext('2d', { willReadFrequently: true });
    var elements = [];
    var pending = [];
    // 이 문서가 @font-face 로 실은 글꼴(배포 글꼴) — PPT 에는 이 이름만 싣는다. 시스템 글꼴·generic 이름까지 실으면
    // 지금까지 맑은 고딕으로 나가던 보고서가 PowerPoint 에 없는 이름(system-ui 등)으로 바뀐다.
    // 읽을 때마다 새로 센다(embeddedFonts) — 이 스크립트는 <head> 맨 앞에 서서, 도는 순간엔 배포 글꼴 <style> 도
    // 보고서의 @font-face 도 아직 읽히기 전이다(#2879: 그때 센 목록이 늘 비어 PPT 글자가 모두 맑은 고딕이었다).
    var embedded = {};

    function embeddedFonts() {
        var found = {};
        if (document.fonts && document.fonts.forEach) {
            document.fonts.forEach(function (face) {
                found[unquote(face.family).toLowerCase()] = 1;
            });
        }
        return found;
    }

    function hex(n) {
        var v = Math.max(0, Math.min(255, Math.round(n)));
        return ('0' + v.toString(16)).slice(-2).toUpperCase();
    }

    // canvas 가 어떤 CSS 색이든 #rrggbb 나 rgba(...) 로 정규화해 준다. 그라데이션 객체·못 읽는 값은 null.
    function color(value) {
        if (typeof value !== 'string' || !value || value === 'transparent') return null;
        probe.fillStyle = SENTINEL;
        probe.fillStyle = value;
        var v = probe.fillStyle;
        if (v === SENTINEL && value.toLowerCase() !== SENTINEL) return null;
        if (v.charAt(0) === '#') return v.toUpperCase();
        var m = /rgba?\(([^)]+)\)/.exec(v);
        var p;
        if (m) {
            p = m[1].split(',').map(function (s) { return parseFloat(s); });
        } else {
            // oklch·lab·color-mix 는 canvas 도 rgb 로 풀어 주지 않는다 — 한 점 칠해 sRGB 로 읽는다.
            pixelCtx.clearRect(0, 0, 1, 1);
            pixelCtx.fillStyle = v;
            pixelCtx.fillRect(0, 0, 1, 1);
            var d = pixelCtx.getImageData(0, 0, 1, 1).data;
            p = [d[0], d[1], d[2], d[3] / 255];
        }
        var a = p.length > 3 ? p[3] : 1;
        if (!(a > 0.01)) return null;
        return '#' + hex(p[0]) + hex(p[1]) + hex(p[2]) + (a < 1 ? hex(a * 255) : '');
    }

    function luminance(c) {
        var ch = [0, 1, 2].map(function (i) {
            var v = parseInt(c.substr(1 + i * 2, 2), 16) / 255;
            return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        });
        return 0.2126 * ch[0] + 0.7152 * ch[1] + 0.0722 * ch[2];
    }

    function contrast(a, b) {
        var la = luminance(a);
        var lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    // 상자 바탕색. 그라데이션은 PPT 상자로 못 옮기므로 색 지점들의 평균 한 색으로 깐다 — 빼 버리면
    // 그 위의 흰 글씨가 흰 슬라이드에서 사라진다. 평균이 글자색과 붙으면(흰색→파랑 위의 흰 글씨) 글자와
    // 가장 갈리는 지점의 색을 쓴다. 글자 모양으로 잘린 배경(background-clip:text)은 상자가 아니다.
    function fillOf(cs) {
        if (cs.backgroundClip === 'text' || cs.webkitBackgroundClip === 'text') return null;
        var solid = color(cs.backgroundColor);
        if (solid || !/gradient\(/.test(cs.backgroundImage || '')) return solid;
        var stops = (cs.backgroundImage.match(/(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\([^()]*\)|#[0-9a-fA-F]{3,8}\b/g) || [])
            .map(color).filter(function (c) { return !!c; });
        if (!stops.length) return null;
        var sum = [0, 0, 0];
        stops.forEach(function (c) {
            for (var i = 0; i < 3; i++) sum[i] += parseInt(c.substr(1 + i * 2, 2), 16);
        });
        var mean = '#' + hex(sum[0] / stops.length) + hex(sum[1] / stops.length) + hex(sum[2] / stops.length);
        var ink = color(cs.color);
        if (!ink || contrast(mean, ink) >= MIN_GRADIENT_CONTRAST) return mean;
        return stops.reduce(function (best, c) { return contrast(c, ink) > contrast(best, ink) ? c : best; });
    }

    // 맨 위 층의 linear-gradient 를 PPT 그라데이션 채우기로 옮길 모양으로 읽는다(quvi ReportSlideLayout.Gradient).
    // radial·conic·repeating 은 PPT 로 같은 모양이 안 나오므로 null — fillOf 의 한 색으로 깐다.
    var SIDE_ANGLE = { top: 0, right: 90, bottom: 180, left: 270 };

    function topLevelArgs(body) {
        var args = [];
        var depth = 0;
        var start = 0;
        for (var i = 0; i < body.length; i++) {
            var ch = body.charAt(i);
            if (ch === '(') depth++;
            else if (ch === ')') depth--;
            else if (ch === ',' && depth === 0) {
                args.push(body.slice(start, i).trim());
                start = i + 1;
            }
        }
        args.push(body.slice(start).trim());
        return args;
    }

    function gradientOf(cs, r) {
        if (cs.backgroundClip === 'text' || cs.webkitBackgroundClip === 'text') return null;
        if (color(cs.backgroundColor)) return null;
        var m = /^linear-gradient\(/.exec(cs.backgroundImage || '');
        if (!m) return null;
        // 여러 층이면 맨 위 층 하나 — 첫 인자의 닫는 괄호까지.
        var src = cs.backgroundImage;
        var depth = 0;
        var end = -1;
        for (var i = m[0].length - 1; i < src.length; i++) {
            if (src.charAt(i) === '(') depth++;
            else if (src.charAt(i) === ')' && --depth === 0) { end = i; break; }
        }
        if (end < 0) return null;
        var args = topLevelArgs(src.slice(m[0].length, end));
        var angle = 180;
        var deg = /^(-?[\d.]+)(deg|turn|rad|grad)$/.exec(args[0]);
        if (deg) {
            var n = parseFloat(deg[1]);
            angle = deg[2] === 'turn' ? n * 360 : deg[2] === 'rad' ? n * 180 / Math.PI : deg[2] === 'grad' ? n * 0.9 : n;
            args.shift();
        } else if (/^to /.test(args[0])) {
            // 모서리 방향(to top right)은 상자 비율에 따라 각이 달라지지만 45° 단위로 어림한다.
            var sides = args.shift().slice(3).split(/\s+/).map(function (w) { return SIDE_ANGLE[w]; });
            if (sides.indexOf(0) >= 0 && sides.indexOf(270) >= 0) sides = [360, 270];
            if (sides.some(function (v) { return v === undefined; })) return null;
            angle = sides.reduce(function (a, b) { return a + b; }, 0) / sides.length;
        }
        // px 자리는 그라데이션 선 길이로 나눈다 — 선은 각도 방향으로 상자를 꼭 덮는 길이다.
        var rad = angle * Math.PI / 180;
        var lineLength = Math.abs(r.w * Math.sin(rad)) + Math.abs(r.h * Math.cos(rad));
        var stops = [];
        for (var k = 0; k < args.length; k++) {
            var cm = /^((?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\([^()]*\)|#[0-9a-fA-F]{3,8}|[a-z]+)\s*(.*)$/.exec(args[k]);
            if (!cm) return null;
            // 다 비친 지점(transparent → 계산값 rgba(0, 0, 0, 0))은 옆 지점의 색이 사라지는 끝이다 — CSS 도
            // 비친 색은 섞지 않는다. 색은 아래에서 이웃에게서 빌린다.
            var clear = cm[1] === 'transparent'
                || /^rgba?\(([^,)]+,){3}\s*0(\.0*)?\s*\)$/.test(cm[1]) || /\/\s*0(\.0*)?\s*\)$/.test(cm[1]);
            var c = clear ? '' : color(cm[1]);
            if (c === null) return null;
            var pos = cm[2] ? /^(-?[\d.]+)(%|px)$/.exec(cm[2]) : null;
            if (cm[2] && !pos) return null;
            var at = !pos ? null : pos[2] === '%' ? parseFloat(pos[1]) / 100 : parseFloat(pos[1]) / Math.max(1, lineLength);
            stops.push({ color: c, position: at });
        }
        if (stops.length < 2) return null;
        stops.forEach(function (st, i) {
            if (st.color) return;
            var near = stops[i - 1] && stops[i - 1].color ? stops[i - 1].color : stops[i + 1] && stops[i + 1].color;
            if (near) st.color = near.slice(0, 7) + '00';
        });
        if (stops.some(function (st) { return !st.color; })) return null;
        // 자리가 빠진 지점은 CSS 처럼 앞뒤 지점 사이에 고르게 놓는다.
        if (stops[0].position === null) stops[0].position = 0;
        if (stops[stops.length - 1].position === null) stops[stops.length - 1].position = 1;
        for (var s = 1; s < stops.length - 1; s++) {
            if (stops[s].position !== null) continue;
            var next = s;
            while (stops[next].position === null) next++;
            var from = stops[s - 1].position;
            var step = (stops[next].position - from) / (next - s + 1);
            for (var t = s; t < next; t++) stops[t].position = from + step * (t - s + 1);
        }
        return { angle: angle, stops: stops };
    }

    // 마지막 안전망. 배경을 못 읽은 상자(의사요소·그림 배경)의 흰 글씨가 PPT 에서 밑에 깔릴 색과 붙으면
    // 사라진다 — 그 글자만 밑색의 반대쪽(검정 계열·흰색)으로 바꾼다. 화면과 색이 달라지는 대신 읽힌다.
    function keepReadable(list, background) {
        list.forEach(function (el, i) {
            if (el.kind !== 'text') return;
            var cx = el.x + el.w / 2;
            var cy = el.y + el.h / 2;
            var under = background;
            for (var j = i - 1; j >= 0; j--) {
                var b = list[j];
                if (b.kind === 'box' && b.fill && cx >= b.x && cx <= b.x + b.w && cy >= b.y && cy <= b.y + b.h) {
                    under = b.fill;
                    break;
                }
            }
            el.runs.forEach(function (run) {
                if (run.color && contrast(run.color, under) < MIN_CONTRAST) {
                    run.color = luminance(under) > 0.4 ? '#263137' : '#FFFFFF';
                }
            });
        });
    }

    // 동작 줄(report-actions.js)이 문서 위에 비워 둔 띠의 높이 — 보고서의 것이 아니라 장의 좌표에서 뺀다. 줄이 없으면 0.
    function actionsBand() {
        var value = parseFloat(document.documentElement.getAttribute('data-qv-actions-band'));
        return value > 0 ? value : 0;
    }

    function pageRect(r) {
        return { x: r.left + window.scrollX, y: r.top + window.scrollY - actionsBand(), w: r.width, h: r.height };
    }

    function intersect(a, b) {
        var x = Math.max(a.x, b.x);
        var y = Math.max(a.y, b.y);
        var w = Math.min(a.x + a.w, b.x + b.w) - x;
        var h = Math.min(a.y + a.h, b.y + b.h) - y;
        return w > 0 && h > 0 ? { x: x, y: y, w: w, h: h } : null;
    }

    function centerInside(r, clip) {
        if (!clip) return true;
        var cx = r.x + r.w / 2;
        var cy = r.y + r.h / 2;
        return cx >= clip.x && cx <= clip.x + clip.w && cy >= clip.y && cy <= clip.y + clip.h;
    }

    function hidden(cs) {
        return cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) === 0;
    }

    function bold(weight) {
        return weight === 'bold' || parseInt(weight, 10) >= 600;
    }

    function px(v) {
        var n = parseFloat(v);
        return isFinite(n) ? n : 0;
    }

    function unquote(name) {
        return String(name || '').trim().replace(/^(["'])(.*)\1$/, '$2').trim();
    }

    // font-family 목록에서 문서가 실은 첫 이름. 없으면 null — 서버가 기본 글꼴을 쓴다.
    function fontName(cs) {
        var names = (cs.fontFamily || '').split(',');
        for (var i = 0; i < names.length; i++) {
            var name = unquote(names[i]);
            if (name && embedded[name.toLowerCase()]) return name;
        }
        return null;
    }

    function align(cs) {
        var a = cs.textAlign;
        var rtl = cs.direction === 'rtl';
        if (a === 'center' || a === '-webkit-center') return 'center';
        if (a === 'justify') return 'justify';
        if (a === 'right' || (a === 'end' && !rtl) || (a === 'start' && rtl)) return 'right';
        return 'left';
    }

    // ── 상자 ────────────────────────────────────────────────────────────────

    function box(cs, r) {
        var fill = fillOf(cs);
        var sides = ['Top', 'Right', 'Bottom', 'Left'].map(function (s) {
            var w = cs['border' + s + 'Style'] === 'none' ? 0 : px(cs['border' + s + 'Width']);
            return { w: w, c: w > 0 ? color(cs['border' + s + 'Color']) : null };
        });
        var uniform = sides.every(function (s) { return s.c && s.c === sides[0].c && s.w === sides[0].w; });
        var stroke = uniform ? sides[0].c : null;
        // 흰 카드를 그림자로만 구분한 화면은 흰 슬라이드에서 경계가 사라진다 — 옅은 테두리로 대신한다.
        if (fill && !stroke && cs.boxShadow && cs.boxShadow !== 'none') stroke = '#E5E7EB';
        if (fill || stroke) {
            var radius = cs.borderTopLeftRadius || '0';
            var rad = radius.indexOf('%') > 0 ? px(radius) / 100 * Math.min(r.w, r.h) : px(radius);
            elements.push({
                kind: 'box', x: r.x, y: r.y, w: r.w, h: r.h, fill: fill, stroke: stroke,
                strokeWidth: stroke ? (uniform ? sides[0].w : 1) : null, radius: rad,
                gradient: fill ? gradientOf(cs, r) : null
            });
        }
        if (uniform) return;
        // 한쪽 변만 있는 테두리(구분선)는 얇은 막대로 옮긴다.
        sides.forEach(function (s, i) {
            if (!s.c || !(s.w > 0)) return;
            var line = i === 0 ? { x: r.x, y: r.y, w: r.w, h: s.w }
                : i === 1 ? { x: r.x + r.w - s.w, y: r.y, w: s.w, h: r.h }
                : i === 2 ? { x: r.x, y: r.y + r.h - s.w, w: r.w, h: s.w }
                : { x: r.x, y: r.y, w: s.w, h: r.h };
            elements.push({ kind: 'box', x: line.x, y: line.y, w: line.w, h: line.h, fill: s.c });
        });
    }

    // ── 글 ──────────────────────────────────────────────────────────────────

    function inlineOnly(el) {
        var hasText = false;
        function check(node) {
            for (var i = 0; i < node.childNodes.length; i++) {
                var child = node.childNodes[i];
                if (child.nodeType === 3) {
                    if (/\S/.test(child.data)) hasText = true;
                } else if (child.nodeType === 1) {
                    var tag = child.tagName.toUpperCase();
                    if (tag === 'BR') continue;
                    if (NON_TEXT[tag]) return false;
                    var cs = getComputedStyle(child);
                    if (cs.display === 'none') continue;
                    if (cs.display !== 'inline') return false;
                    if (!check(child)) return false;
                }
            }
            return true;
        }
        return check(el) && hasText;
    }

    function runStyle(cs) {
        return {
            fontSize: px(cs.fontSize),
            bold: bold(cs.fontWeight),
            italic: cs.fontStyle === 'italic',
            underline: (cs.textDecorationLine || '').indexOf('underline') >= 0,
            color: color(cs.color),
            font: fontName(cs)
        };
    }

    function transform(text, cs) {
        if (cs.textTransform === 'uppercase') return text.toUpperCase();
        if (cs.textTransform === 'lowercase') return text.toLowerCase();
        return text;
    }

    function collectRuns(node, runs) {
        for (var i = 0; i < node.childNodes.length; i++) {
            var child = node.childNodes[i];
            if (child.nodeType === 3) {
                var cs = getComputedStyle(child.parentElement);
                var text = cs.whiteSpace.indexOf('pre') === 0 ? child.data : child.data.replace(/\s+/g, ' ');
                if (!text) continue;
                var run = runStyle(cs);
                run.text = transform(text, cs);
                runs.push(run);
            } else if (child.nodeType === 1) {
                var ccs = getComputedStyle(child);
                if (hidden(ccs)) continue;
                if (child.tagName.toUpperCase() === 'BR') {
                    var br = runStyle(ccs);
                    br.text = '\n';
                    runs.push(br);
                    continue;
                }
                // 글 안의 배지처럼 배경이 깔린 인라인 조각은 글보다 먼저 상자로 깐다.
                if (fillOf(ccs)) {
                    var cr = child.getBoundingClientRect();
                    if (cr.width >= 1 && cr.height >= 1) box(ccs, pageRect(cr));
                }
                collectRuns(child, runs);
            }
        }
    }

    // 같은 모양의 이웃 조각은 합치고, 앞뒤 공백은 화면에서도 안 보이므로 걷어낸다.
    function tidyRuns(runs) {
        var out = [];
        runs.forEach(function (r) {
            var last = out[out.length - 1];
            if (last && last.fontSize === r.fontSize && last.bold === r.bold && last.italic === r.italic
                    && last.underline === r.underline && last.color === r.color && last.font === r.font) {
                last.text += r.text;
            } else {
                out.push(r);
            }
        });
        out.forEach(function (r) { r.text = r.text.replace(/ *\n */g, '\n').replace(/ {2,}/g, ' '); });
        while (out.length && !/\S/.test(out[0].text)) out.shift();
        while (out.length && !/\S/.test(out[out.length - 1].text)) out.pop();
        if (!out.length) return out;
        out[0].text = out[0].text.replace(/^\s+/, '');
        out[out.length - 1].text = out[out.length - 1].text.replace(/\s+$/, '');
        return out;
    }

    // 한 줄은 세로로 겹치는 조각들이다. 위 끝으로 세면 크기가 다른 조각이 섞인 한 줄("1,234" + 작은 "원")이
    // 위 끝이 달라 두 줄로 읽혀, 여러 줄 글로 접히고 한 줄 글의 여유 폭도 받지 못했다.
    function lineCount(range) {
        var spans = [];
        var rects = range.getClientRects();
        for (var i = 0; i < rects.length; i++) {
            if (rects[i].height > 0 && rects[i].width > 0) spans.push([rects[i].top, rects[i].bottom]);
        }
        spans.sort(function (a, b) { return a[0] - b[0]; });
        var lines = 0;
        var bottom = -Infinity;
        spans.forEach(function (sp) {
            // 절반 넘게 겹치면 같은 줄이다 — 줄 간격이 좁은 두 줄은 조금 겹쳐도 다른 줄로 남는다.
            var overlap = Math.min(bottom, sp[1]) - sp[0];
            if (overlap > (sp[1] - sp[0]) / 2) {
                bottom = Math.max(bottom, sp[1]);
            } else {
                lines += 1;
                bottom = sp[1];
            }
        });
        return lines;
    }

    function pushText(runs, textRect, contentBox, cs, multi) {
        runs = tidyRuns(runs);
        if (!runs.length) return;
        var a = align(cs);
        // 여러 줄이거나 가운데·오른쪽 정렬이면 내용 상자 폭에 정렬을 맡긴다. 왼쪽 한 줄은 실제 글자 자리에
        // 둔다 — flex 로 가운데 놓인 글은 text-align 이 start 라서 상자 기준이면 왼쪽으로 쏠린다.
        var useBox = contentBox && (multi || a !== 'left');
        elements.push({
            kind: 'text',
            x: useBox ? contentBox.x : textRect.x,
            y: textRect.y,
            w: useBox ? Math.max(contentBox.w, textRect.w) : textRect.w,
            h: textRect.h,
            runs: runs,
            align: useBox ? a : 'left',
            wrap: multi
        });
    }

    function textBlock(el, cs, r, clip) {
        var range = document.createRange();
        range.selectNodeContents(el);
        var textRect = pageRect(range.getBoundingClientRect());
        if (textRect.w < 1 || textRect.h < 1 || !centerInside(textRect, clip)) return;
        var runs = [];
        collectRuns(el, runs);
        var contentBox = cs.display === 'inline' ? null : {
            x: r.x + px(cs.paddingLeft) + px(cs.borderLeftWidth),
            w: r.w - px(cs.paddingLeft) - px(cs.paddingRight) - px(cs.borderLeftWidth) - px(cs.borderRightWidth)
        };
        pushText(runs, textRect, contentBox, cs, lineCount(range) > 1);
    }

    function textNode(node, cs, clip) {
        if (!/\S/.test(node.data)) return;
        var range = document.createRange();
        range.selectNodeContents(node);
        var textRect = pageRect(range.getBoundingClientRect());
        if (textRect.w < 1 || textRect.h < 1 || !centerInside(textRect, clip)) return;
        var run = runStyle(cs);
        run.text = transform(node.data.replace(/\s+/g, ' '), cs);
        pushText([run], textRect, null, cs, lineCount(range) > 1);
    }

    function fieldValue(el, cs, r) {
        if (/^(checkbox|radio|hidden|range|color|file|image)$/i.test(el.type || '')) return;
        var text = el.tagName.toUpperCase() === 'SELECT'
            ? (el.selectedIndex >= 0 ? el.options[el.selectedIndex].text : '')
            : el.value;
        if (!text) return;
        var run = runStyle(cs);
        run.text = text;
        var inset = px(cs.paddingLeft) + px(cs.borderLeftWidth);
        var lineH = px(cs.fontSize) * 1.3;
        elements.push({
            kind: 'text', x: r.x + inset, y: r.y + Math.max(0, (r.h - lineH) / 2), w: r.w - inset * 2, h: lineH,
            runs: [run], align: align(cs), wrap: false
        });
    }

    // ── 표 ──────────────────────────────────────────────────────────────────

    // 병합 셀이 덮은 자리를 빈 셀로 채우고 다음 열을 돌려준다. 병합이 시작한 행이 잘려 나갔으면 처음 담기는 행이 글을 받는다.
    function covered(held, col, cells, widths, shown) {
        var h = held[col];
        var cell = Object.assign({}, h.cell, { text: h.written ? '' : h.cell.text });
        if (--h.left === 0) {
            cell.borderColor = h.border;
            delete held[col];
        }
        if (shown) h.written = true;
        cells.push(cell);
        widths.push(h.width);
        return col + h.cell.colspan;
    }

    function table(el, r, clip) {
        var rows = [];
        var colWidths = null;
        // 위 행에서 내려온 병합 셀(rowspan) — 시작 열이 자리다. 서버는 한 행의 셀을 첫 열부터 차례로 놓으므로 덮인 열에도 셀을 보낸다.
        var held = [];
        var section = null;
        for (var i = 0; i < el.rows.length; i++) {
            var tr = el.rows[i];
            var trCs = getComputedStyle(tr);
            if (trCs.display === 'none') continue;
            // 병합은 thead·tbody 의 경계를 넘지 않는다.
            if (tr.parentElement !== section) held = [];
            section = tr.parentElement;
            var rr = pageRect(tr.getBoundingClientRect());
            // 담지 않는 행에서 시작한 병합도 아래 행의 열을 덮으므로, 셀을 읽은 뒤에 뺀다.
            var shown = !hidden(trCs) && rr.h >= 1 && centerInside(rr, clip);
            var sectionCs = section ? getComputedStyle(section) : null;
            var cells = [];
            var widths = [];
            var col = 0;
            for (var j = 0; j < tr.cells.length; j++) {
                var td = tr.cells[j];
                var cs = getComputedStyle(td);
                if (cs.display === 'none') continue;
                while (held[col]) col = covered(held, col, cells, widths, shown);
                var span = td.colSpan || 1;
                var down = td.rowSpan === 0 ? Infinity : (td.rowSpan || 1);
                if (!shown && down === 1) {
                    col += span;
                    continue;
                }
                var border = px(cs.borderBottomWidth) > 0 ? color(cs.borderBottomColor)
                    : (px(trCs.borderBottomWidth) > 0 ? color(trCs.borderBottomColor) : null);
                var cell = {
                    text: (td.innerText || '').replace(/[ \t]+/g, ' ').trim(),
                    fontSize: px(cs.fontSize),
                    bold: bold(cs.fontWeight),
                    color: color(cs.color),
                    fill: fillOf(cs) || fillOf(trCs)
                        || (sectionCs && fillOf(sectionCs)),
                    borderColor: down > 1 ? null : border,
                    align: align(cs),
                    colspan: span,
                    font: fontName(cs)
                };
                var width = span === 1 ? td.getBoundingClientRect().width : null;
                cells.push(cell);
                widths.push(width);
                if (down > 1) held[col] = { cell: cell, width: width, border: border, left: down - 1, written: shown || hidden(trCs) };
                col += span;
            }
            while (held.some(function (h, at) { return at >= col; })) {
                if (held[col]) {
                    col = covered(held, col, cells, widths, shown);
                } else {
                    cells.push(null);
                    widths.push(null);
                    col++;
                }
            }
            if (!shown || !cells.length) continue;
            if (widths.indexOf(null) < 0 && (!colWidths || widths.length > colWidths.length)) colWidths = widths;
            rows.push({ y: rr.y, h: rr.h, cells: cells });
        }
        if (!rows.length) return;
        var last = rows[rows.length - 1];
        elements.push({
            kind: 'table', x: r.x, y: rows[0].y, w: r.w, h: last.y + last.h - rows[0].y,
            rows: rows, colWidths: colWidths
        });
    }

    // ── 차트 · 그림 ─────────────────────────────────────────────────────────

    function num(v) {
        var n = typeof v === 'number' ? v : parseFloat(v);
        return isFinite(n) ? n : null;
    }

    function labelText(l) {
        if (Array.isArray(l)) return l.join(' ');
        return l == null ? '' : String(l);
    }

    function optionOf(element, key) {
        return element && element.options ? element.options[key] : undefined;
    }

    // 막대·점 곁에 적힌 값 — 플러그인이 캔버스에 그린 글이라 차트의 설정에는 없다. 한 번 다시 그리며 적히는 글과 자리를 받아,
    // 막대 끝이나 점에 가장 가까운 숫자를 그 값의 글로 본다. 절반도 찾지 못하면 값 글이 아니다.
    var NEAR = 26;

    function writtenTexts(chart) {
        var ctx = chart.ctx;
        var area = chart.chartArea;
        if (!ctx || !area || typeof chart.draw !== 'function' || typeof ctx.getTransform !== 'function') return [];
        var found = [];
        var write = ctx.fillText;
        ctx.fillText = function (text, x, y) {
            var m = ctx.getTransform();
            var ratio = chart.currentDevicePixelRatio || 1;
            var width = ctx.measureText(String(text)).width;
            var lead = { left: 0.5, start: 0.5, right: -0.5, end: -0.5 }[ctx.textAlign] || 0;
            var cx = x + width * lead;
            var at = { text: String(text).trim(), x: (m.a * cx + m.c * y + m.e) / ratio, y: (m.b * cx + m.d * y + m.f) / ratio, w: width };
            // 축의 글은 그림 자리 밖에 선다. 가장 높은 막대의 값은 그 위로 조금 나갈 수 있다.
            if (/\d/.test(at.text) && at.x > area.left && at.x - at.w / 2 < area.right + NEAR && at.y > area.top - NEAR && at.y < area.bottom) found.push(at);
            return write.apply(ctx, arguments);
        };
        try {
            chart.draw();
        } finally {
            delete ctx.fillText;
        }
        return found;
    }

    // 한 계열의 점과 글을 가까운 것부터 짝짓는다. 글 하나는 점 하나의 것이다.
    function matchTexts(set, written) {
        var horizontal = set.horizontal;
        var wanted = 0;
        var pairs = [];
        set.points.forEach(function (p, i) {
            if (i >= set.values.length || set.values[i] === null || !p) return;
            wanted++;
            written.forEach(function (w) {
                var dx = Math.max(0, Math.abs(w.x - p.x) - (horizontal ? w.w / 2 : 0));
                var dy = Math.abs(w.y - p.y);
                if (dx > (horizontal ? NEAR : NEAR / 2) || dy > (horizontal ? NEAR / 2 : NEAR)) return;
                pairs.push({ i: i, w: w, d: dx + dy });
            });
        });
        pairs.sort(function (a, b) { return a.d - b.d; });
        var texts = set.values.map(function () { return null; });
        var used = [];
        var near = Infinity;
        var far = 0;
        pairs.forEach(function (pair) {
            if (texts[pair.i] !== null || used.indexOf(pair.w) >= 0) return;
            texts[pair.i] = pair.w.text;
            used.push(pair.w);
            near = Math.min(near, pair.d);
            far = Math.max(far, pair.d);
        });
        if (!used.length || used.length * 2 < wanted) return null;
        return { set: set, texts: texts, used: used, share: used.length / wanted, spread: far - near };
    }

    // 막대에만 적은 값 곁으로 꺾은선이 지나갈 수 있다. 값은 제 점에서 늘 같은 거리에 적히므로, 짝을 가장 많이 찾고 거리가
    // 가장 고른 계열이 먼저 글을 가져가고 나머지 계열은 남은 글에서 찾는다.
    function giveValueTexts(sets, written) {
        while (sets.length && written.length) {
            var best = null;
            sets.forEach(function (set) {
                var m = matchTexts(set, written);
                if (m && (!best || m.share > best.share || (m.share === best.share && m.spread < best.spread))) best = m;
            });
            if (!best) return;
            best.set.out.valueTexts = best.texts;
            sets = sets.filter(function (set) { return set !== best.set; });
            written = written.filter(function (w) { return best.used.indexOf(w) < 0; });
        }
    }

    function chartSpec(chart) {
        var type = chart.config.type;
        var opts = chart.options || {};
        var plugins = opts.plugins || {};
        var horizontal = opts.indexAxis === 'y';
        var stacked = false;
        Object.keys(chart.scales || {}).forEach(function (id) {
            var s = chart.scales[id];
            if (s && s.options && s.options.stacked) stacked = true;
        });
        var legend = plugins.legend || {};
        var title = plugins.title || {};
        var font = (opts.font && opts.font.size) || (window.Chart.defaults && window.Chart.defaults.font
            && window.Chart.defaults.font.size) || 12;

        var labels = null;
        var datasets = [];
        var written = [];
        var beside = [];
        try {
            if (type === 'bar' || type === 'line') written = writtenTexts(chart);
        } catch (e) {
            // 값 글을 읽지 못해도 차트는 간다.
        }
        chart.data.datasets.forEach(function (ds, i) {
            if (!chart.isDatasetVisible(i)) return;
            var meta = chart.getDatasetMeta(i);
            var dsType = meta.type || ds.type || type;
            var parsed = meta._parsed || [];
            var points = meta.data || [];
            var out = {
                type: dsType, label: ds.label || '', values: [], xs: null, color: null, colors: null,
                fill: false, smooth: false, markers: false, valueTexts: null,
                secondaryAxis: !horizontal && !!(meta.vScale && meta.vScale.position === 'right')
            };

            if (dsType === 'scatter' || dsType === 'bubble') {
                out.xs = [];
                parsed.forEach(function (p) {
                    out.xs.push(p ? num(p.x) : null);
                    out.values.push(p ? num(p.y) : null);
                });
            } else if (dsType === 'pie' || dsType === 'doughnut' || dsType === 'polarArea') {
                out.values = parsed.map(num);
            } else if (dsType === 'radar') {
                out.values = parsed.map(function (p) { return p && typeof p === 'object' ? num(p.r) : num(p); });
            } else {
                // 막대·꺾은선: 파싱된 값은 {범주축: 범주 번호, 값축: 값}. 범주 이름은 범주 축이 쥐고 있다.
                // 범주 축이 시간·숫자 축이면 번호가 아니라 값이라, 점 순서대로 두고 축이 붙인 이름을 쓴다.
                var iScale = meta.iScale;
                var iAxis = iScale ? iScale.axis : 'x';
                var vAxis = meta.vScale ? meta.vScale.axis : 'y';
                var indexed = !!iScale && iScale.type === 'category';
                if (!labels && iScale) {
                    labels = indexed
                        ? iScale.getLabels().map(labelText)
                        : parsed.map(function (p) { return p ? labelText(iScale.getLabelForValue(p[iAxis])) : ''; });
                }
                var count = labels ? labels.length : parsed.length;
                for (var k = 0; k < count; k++) out.values.push(null);
                parsed.forEach(function (p, j) {
                    if (!p) return;
                    var idx = indexed && typeof p[iAxis] === 'number' ? p[iAxis] : j;
                    if (idx >= 0 && idx < count) out.values[idx] = num(p[vAxis]);
                });
                if (points.length === count) beside.push({ out: out, points: points, values: out.values, horizontal: horizontal });
            }

            var line = meta.dataset;
            if (dsType === 'line' || dsType === 'radar') {
                out.color = color(optionOf(line, 'borderColor')) || color(ds.borderColor);
                var fill = optionOf(line, 'fill');
                if (fill === undefined) fill = ds.fill;
                out.fill = fill !== undefined && fill !== null && fill !== false && fill !== 'false';
                out.smooth = (optionOf(line, 'tension') || 0) > 0
                    || optionOf(line, 'cubicInterpolationMode') === 'monotone';
                out.markers = (optionOf(points[0], 'radius') || 0) > 0;
            } else if (dsType === 'scatter' || dsType === 'bubble') {
                out.color = color(optionOf(points[0], 'borderColor')) || color(optionOf(points[0], 'backgroundColor'));
            } else {
                var colors = points.map(function (p) { return color(optionOf(p, 'backgroundColor')); });
                out.color = colors[0] || color(ds.backgroundColor);
                var varied = colors.some(function (c) { return c !== colors[0]; });
                if (varied || dsType === 'pie' || dsType === 'doughnut') out.colors = colors;
            }
            datasets.push(out);
        });

        giveValueTexts(beside, written);

        return {
            type: type,
            horizontal: horizontal,
            stacked: stacked,
            title: title.display ? labelText(title.text) : null,
            legend: legend.display === false ? 'none' : (legend.position === 'chartArea' ? 'top' : legend.position || 'top'),
            fontSize: font,
            labels: labels || (chart.data.labels || []).map(labelText),
            datasets: datasets
        };
    }

    function convertible(spec) {
        if (!CHART_TYPES[spec.type]) return false;
        var sets = spec.datasets.filter(function (d) { return d.values.length > 0; });
        if (!sets.length) return false;
        if (spec.type === 'scatter') {
            return sets.every(function (d) { return d.xs && d.xs.length === d.values.length; });
        }
        return spec.labels.length > 0;
    }

    function snapshot(canvas, r) {
        try {
            var c = document.createElement('canvas');
            c.width = Math.max(1, Math.round(r.w));
            c.height = Math.max(1, Math.round(r.h));
            c.getContext('2d').drawImage(canvas, 0, 0, c.width, c.height);
            return c.toDataURL('image/png');
        } catch (e) {
            return null;
        }
    }

    function canvasElement(el, r) {
        var chart = window.Chart && typeof window.Chart.getChart === 'function' ? window.Chart.getChart(el) : null;
        var spec = null;
        if (chart) {
            try {
                spec = chartSpec(chart);
            } catch (e) {
                spec = null;
            }
        }
        if (spec && convertible(spec)) {
            // 기본 차트로 못 옮기는 경우(서버 변환 실패)의 대비로 화면 크기 그림을 함께 싣는다.
            // 캔버스 원본은 기기 배율(2~3배)이라 그대로 싣으면 요청이 쓸데없이 커진다.
            elements.push({ kind: 'chart', x: r.x, y: r.y, w: r.w, h: r.h, chart: spec, image: snapshot(el, r) });
            return;
        }
        var image = snapshot(el, r);
        if (image) elements.push({ kind: 'image', x: r.x, y: r.y, w: r.w, h: r.h, image: image });
    }

    // 그림은 비동기로 굽는다. 자리를 먼저 잡아 두어야 겹침 순서(문서 순서)가 유지된다.
    // chart 가 있으면 그 차트로 싣고 구운 그림은 대비로만 단다 — 굽지 못해도 차트는 간다.
    function rasterize(src, r, chart) {
        var slot = elements.length;
        elements.push(null);
        pending.push(new Promise(function (resolve) {
            var done = false;
            function finish(dataUrl) {
                if (done) return;
                done = true;
                if (chart) elements[slot] = { kind: 'chart', x: r.x, y: r.y, w: r.w, h: r.h, chart: chart, image: dataUrl };
                else if (dataUrl) elements[slot] = { kind: 'image', x: r.x, y: r.y, w: r.w, h: r.h, image: dataUrl };
                resolve();
            }
            setTimeout(function () { finish(null); }, 3000);
            var img = new Image();
            img.onload = function () {
                try {
                    var ratio = 2;
                    var c = document.createElement('canvas');
                    c.width = Math.max(1, Math.ceil(r.w * ratio));
                    c.height = Math.max(1, Math.ceil(r.h * ratio));
                    c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
                    finish(c.toDataURL('image/png'));
                } catch (e) {
                    finish(null);
                }
            };
            img.onerror = function () { finish(null); };
            img.src = src;
        }));
    }

    // 사내 차트 키트(shared-js/report-kit.js)가 SVG 에 단 값 — Chart.js 에서 읽은 것과 같은 모양으로 옮긴다.
    var KIT_TYPES = { bar: 'bar', line: 'line', area: 'line', donut: 'doughnut' };

    // 키트는 막대(title 을 단 path) 바로 뒤에 그 값을 적는다. 값이 빈 막대는 그리지 않는다.
    function kitValueTexts(svg, values) {
        var bars = Array.prototype.filter.call(svg.querySelectorAll('path'), function (p) {
            return p.firstElementChild && p.firstElementChild.tagName.toUpperCase() === 'TITLE';
        });
        var drawn = (Array.isArray(values) ? values : []).filter(function (v) { return num(v) !== null; });
        if (!bars.length || bars.length !== drawn.length) return null;
        var any = false;
        var at = 0;
        var texts = values.map(function (v) {
            if (num(v) === null) return null;
            var next = bars[at++].nextElementSibling;
            if (!next || next.tagName.toUpperCase() !== 'TEXT') return null;
            any = true;
            return next.textContent;
        });
        return any ? texts : null;
    }

    function kitChartSpec(el) {
        var holder = el.getAttribute && el.getAttribute('data-qv-chart') ? el
            : el.closest ? el.closest('[data-qv-chart]') : null;
        if (!holder) return null;
        var q = JSON.parse(holder.getAttribute('data-qv-chart'));
        var type = KIT_TYPES[q && q.type];
        if (!type || !Array.isArray(q.labels) || !Array.isArray(q.series)) return null;
        var colors = Array.isArray(q.colors) ? q.colors.map(color) : [];
        var pie = type === 'doughnut';
        var texts = q.type === 'bar' && q.series.length === 1 ? kitValueTexts(el, q.series[0].values) : null;
        return {
            type: type,
            horizontal: !!q.horizontal,
            stacked: !!q.stacked,
            title: null,
            legend: pie || q.series.length > 1 ? 'top' : 'none',
            fontSize: 10,
            labels: q.labels.map(labelText),
            datasets: q.series.map(function (s, i) {
                return {
                    type: type, label: s && s.name != null ? String(s.name) : '',
                    values: (s && Array.isArray(s.values) ? s.values : []).map(num), xs: null,
                    color: pie ? colors[0] || null : colors[i] || null, colors: pie ? colors : null,
                    fill: q.type === 'area', smooth: false, markers: q.type === 'line', secondaryAxis: false,
                    valueTexts: i === 0 ? texts : null
                };
            })
        };
    }

    function svgElement(el, r) {
        var chart = null;
        try {
            chart = kitChartSpec(el);
            if (chart && !convertible(chart)) chart = null;
        } catch (e) {
            chart = null;
        }
        try {
            var clone = el.cloneNode(true);
            clone.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
            clone.setAttribute('width', String(r.w));
            clone.setAttribute('height', String(r.h));
            // currentColor 는 문서 밖으로 나가면 검정이 된다 — 지금 색을 박아 보낸다.
            clone.style.color = getComputedStyle(el).color;
            var xml = new XMLSerializer().serializeToString(clone);
            rasterize('data:image/svg+xml;charset=utf-8,' + encodeURIComponent(xml), r, chart);
        } catch (e) {
            // 못 굽는 그림은 빠진다 — 차트는 값만으로 간다.
            if (chart) elements.push({ kind: 'chart', x: r.x, y: r.y, w: r.w, h: r.h, chart: chart, image: null });
        }
    }

    function imgElement(el, r) {
        if (!el.complete || !el.naturalWidth) return;
        var src = el.currentSrc || el.src || '';
        if (/^data:image\/(png|jpe?g);base64,/i.test(src)) {
            elements.push({ kind: 'image', x: r.x, y: r.y, w: r.w, h: r.h, image: src });
            return;
        }
        rasterize(src, r);
    }

    // ── 블록 ────────────────────────────────────────────────────────────────

    // 사람이 골라 빼고 자리를 바꾸는 단위 — <b>카드 하나</b>가 기준이다. 화면은 LLM 이 쓴 자유 HTML 이라
    // "여기가 한 덩어리" 라는 표식이 없어서, 배경·테두리를 가진 것(=카드)을 덩어리로 보고 그 위의
    // 껍데기(배경 없는 묶음 상자)는 갈라 내려간다.
    //
    // 나란히 선 카드를 따로 떼는 것은 <b>좌우 배치가 생긴 뒤</b>라 안전하다 — 화면에서 같은 줄이던
    // 것들은 `row` 로 알려 주고, 고르는 창이 그 줄을 기본값으로 재현한다.
    // 이보다 얇은 조각(구분선·여백용 상자)까지 나누면 목록이 손댈 수 없이 길어진다.
    var MIN_BLOCK_H = 24;
    // 카드 안의 제목·수치까지 내려가면 한 카드가 예닐곱 조각이 된다. 껍데기를 지나는 깊이는 세지 않는다.
    var MAX_BLOCK_DEPTH = 3;

    function visibleChildren(el) {
        var out = [];
        for (var i = 0; i < el.children.length; i++) {
            var child = el.children[i];
            if (SKIP[child.tagName.toUpperCase()]) continue;
            if (hidden(getComputedStyle(child))) continue;
            var r = pageRect(child.getBoundingClientRect());
            if (r.w < 1 || r.h < 1) continue;
            out.push({ el: child, rect: r });
        }
        return out;
    }

    function hasBorder(cs) {
        return ['Top', 'Right', 'Bottom', 'Left'].some(function (s) {
            return cs['border' + s + 'Style'] !== 'none' && px(cs['border' + s + 'Width']) > 0;
        });
    }

    // 차트·표·그림. 하나가 한 덩어리의 핵이라, 둘 이상 든 것은 카드처럼 보여도 한 덩어리가 아니다.
    function heavyCount(el) {
        return el.querySelectorAll('canvas,svg,table,img').length;
    }

    // 더 내려갈지. 자식이 하나뿐인 껍데기(#root > .container > ...)는 통째로 감싼 상자라 그냥 지나가고,
    // 배경·테두리를 가진 것은 그 자체가 한 덩어리(카드)라 멈춘다 — 자식이 하나뿐이어도 그렇다. 그 카드를
    // 지나치면 안쪽이 구역이 되고 카드 상자는 어느 구역에도 온전히 들지 않아 PPT 에서 빠진다.
    // 화면 전체를 감싼 것(whole)만은 배경이 있어도 지나간다 — 서버가 화면 전체 배경으로 살린다.
    // 다만 차트·표가 둘 이상 들었으면 배경이 있어도 쪼갠다 — 나란한 차트를 따로 옮기지 못하면 배치를 고칠
    // 방법이 없다.
    function splittable(el, depth, whole) {
        // 표는 행이 아무리 많아도 한 덩어리다 — 행마다 구역이 되면 표 요소가 어느 구역에도 온전히 들지 않아
        // 통째로 빠지고, 수백 개로 다시 쌓인 행이 슬라이드를 점만 하게 줄인다.
        if (/^(TABLE|THEAD|TBODY|TFOOT|TR)$/.test(el.tagName.toUpperCase())) return false;
        if (inlineOnly(el)) return false;
        var kids = visibleChildren(el);
        if (!kids.length) return false;
        var cs = getComputedStyle(el);
        var boxed = !!fillOf(cs) || hasBorder(cs);
        if (kids.length === 1 && (whole || !boxed)) return true;
        if (heavyCount(el) > 1) {
            // 얇은 조각(구분선)만 아니면 내려간다. 깊이도 세지 않는다 — 차트 하나씩 남을 때까지가 목표다.
            return kids.every(function (k) { return k.rect.h >= 8; });
        }
        if (depth >= MAX_BLOCK_DEPTH) return false;
        if (boxed) return false;
        // 한 조각이라도 너무 얇으면 나누지 않는다 — 구분선·여백 상자가 목록에 줄로 서 버린다.
        return kids.every(function (k) { return k.rect.h >= MIN_BLOCK_H; });
    }

    // whole: el 이 화면 전체를 감쌌다 — 그 외동 자식도 화면 전체를 감싼다.
    function blockNodes(el, depth, out, whole) {
        var siblings = visibleChildren(el);
        var kidWhole = whole && siblings.length === 1;
        siblings.forEach(function (kid) {
            if (!splittable(kid.el, depth, kidWhole)) {
                out.push(kid);
                return;
            }
            // 껍데기(자식 하나)와 차트가 여럿인 묶음은 깊이를 세지 않는다 — 세면 차트 하나씩 남기기 전에
            // 상한에 걸린다.
            var kids = visibleChildren(kid.el);
            var free = kids.length === 1 || heavyCount(kid.el) > 1;
            blockNodes(kid.el, free ? depth : depth + 1, out, kidWhole);
        });
    }

    function blockLabel(el) {
        var head = el.querySelector('h1,h2,h3,h4,h5,h6');
        var text = ((head && head.innerText) || el.innerText || '').replace(/\s+/g, ' ').trim();
        return text.length > 40 ? text.slice(0, 40) + '…' : text;
    }

    function blockKinds(el, into) {
        if (el.querySelector('canvas,svg')) into.chart = 1;
        if (el.querySelector('table')) into.table = 1;
        if (el.querySelector('img')) into.image = 1;
    }

    function blocks(rootEl) {
        var nodes = [];
        blockNodes(rootEl, 0, nodes, true);
        // 모달처럼 카드 하나로 된 화면은 그 카드 자체가 유일한 구역이라 안으로 한 번 더 내려간다.
        if (nodes.length === 1 && rootEl !== document.body && splittable(nodes[0].el, 0, true)) {
            var only = nodes[0].el;
            nodes = [];
            blockNodes(only, 0, nodes, true);
        }

        // 화면에서 같은 줄이던 것끼리 묶어 `row` 를 매긴다 — 조각은 따로지만, 고르는 창이 화면 그대로를
        // 기본값으로 재현하려면 "이것들은 나란히 있었다" 를 알아야 한다.
        nodes.sort(function (a, b) { return a.rect.y - b.rect.y || a.rect.x - b.rect.x; });
        var rows = [];
        nodes.forEach(function (node) {
            var row = rows[rows.length - 1];
            if (row && node.rect.y < row.y + row.h - 1) {
                row.h = Math.max(row.h, node.rect.y + node.rect.h - row.y);
                row.nodes.push(node);
            } else {
                rows.push({ y: node.rect.y, h: node.rect.h, nodes: [node] });
            }
        });

        var out = [];
        var prevBottom = null;
        rows.forEach(function (row, rowIndex) {
            // 줄 위의 빈 공간은 그 줄을 따라간다 — 자리를 바꿔도 붙어 있던 간격이 유지된다.
            var gapBefore = prevBottom === null ? 0 : Math.max(0, row.y - prevBottom);
            prevBottom = row.y + row.h;
            row.nodes.sort(function (a, b) { return a.rect.x - b.rect.x; });
            row.nodes.forEach(function (node, i) {
                var id = 'b' + out.length;
                var kinds = {};
                blockKinds(node.el, kinds);
                var label = blockLabel(node.el);
                out.push({
                    id: id,
                    label: label,
                    kinds: Object.keys(kinds),
                    row: rowIndex,
                    x: node.rect.x, y: node.rect.y, w: node.rect.w, h: node.rect.h,
                    // 줄 안의 둘째부터는 옆에 선 것이라 위 여백을 따로 갖지 않는다.
                    gapBefore: i === 0 ? gapBefore : 0
                });
            });
        });
        return out;
    }

    // 요소가 어느 블록 것인가. <b>온전히</b> 들어가야 그 블록 것이다 — 여러 블록에 걸친 배경은
    // 주인이 없고(서버가 화면 전체 배경으로만 살린다), 블록을 빼도 엉뚱하게 따라 사라지지 않는다.
    function assignBlocks(list, bs) {
        list.forEach(function (e) {
            for (var i = 0; i < bs.length; i++) {
                // 가로도 본다 — 나란히 선 두 카드는 세로 범위가 같아, 세로만 보면 오른쪽 카드의 요소가
                // 먼저 오는 왼쪽 카드 것이 되어 왼쪽을 빼면 오른쪽 내용까지 사라졌다.
                if (e.y >= bs[i].y - 1 && e.y + e.h <= bs[i].y + bs[i].h + 1
                        && e.x >= bs[i].x - 1 && e.x + e.w <= bs[i].x + bs[i].w + 1) {
                    e.blockId = bs[i].id;
                    return;
                }
            }
        });
    }

    // ── 순회 ────────────────────────────────────────────────────────────────

    function walk(el, clip) {
        var tag = el.tagName.toUpperCase();
        if (SKIP[tag]) return;
        var cs = getComputedStyle(el);
        if (hidden(cs)) return;
        var root = el === document.body;
        var r = pageRect(el.getBoundingClientRect());
        var sized = r.w >= 1 && r.h >= 1;
        if (!root && sized) {
            if (clip && !intersect(r, clip)) return;
            if (tag === 'CANVAS') return canvasElement(el, r);
            if (tag === 'SVG') return svgElement(el, r);
            if (tag === 'IMG') return imgElement(el, r);
            box(cs, clip ? intersect(r, clip) : r);
            if (tag === 'TABLE') return table(el, r, clip);
            if (tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA') return fieldValue(el, cs, r);
        }
        var inner = clip;
        if (!root && sized && (cs.overflowX !== 'visible' || cs.overflowY !== 'visible')) {
            inner = clip ? intersect(r, clip) : r;
            if (!inner) return;
        }
        if (!root && sized && inlineOnly(el)) return textBlock(el, cs, r, inner);
        for (var i = 0; i < el.childNodes.length; i++) {
            var child = el.childNodes[i];
            if (child.nodeType === 1) walk(child, inner);
            else if (child.nodeType === 3 && sized) textNode(child, cs, inner);
        }
    }

    function collect(rootEl) {
        rootEl = rootEl || document.body;
        elements = [];
        pending = [];
        embedded = embeddedFonts();
        // 그리던 중인 애니메이션을 끝낸다 — 그림으로 싣는 차트가 반쯤 자란 모습으로 찍힌다.
        if (window.Chart && window.Chart.instances) {
            Object.keys(window.Chart.instances).forEach(function (k) {
                try {
                    window.Chart.instances[k].stop();
                    window.Chart.instances[k].update('none');
                } catch (e) {
                    // 차트 하나가 실패해도 나머지는 읽는다.
                }
            });
        }
        walk(rootEl, null);
        return Promise.all(pending).then(function () {
            var de = document.documentElement;
            var found = blocks(rootEl);
            var list = elements.filter(function (e) { return !!e; });
            assignBlocks(list, found);
            var whole = rootEl === document.body;
            var rr = pageRect(rootEl.getBoundingClientRect());
            var background = fillOf(getComputedStyle(document.body)) || fillOf(getComputedStyle(de)) || '#FFFFFF';
            keepReadable(list, background);
            return {
                width: whole ? Math.max(de.scrollWidth, document.body.scrollWidth) : rr.x + rr.w,
                height: whole ? Math.max(de.scrollHeight - actionsBand(), document.body.scrollHeight) : rr.y + rr.h,
                background: background,
                elements: list,
                blocks: found
            };
        });
    }

    // ── 지금 보이는 화면 ────────────────────────────────────────────────────
    //
    // 무엇을 담을지는 여기서 추정하지 않는다 — 사용자가 담고 싶은 화면을 직접 띄운 뒤 부른다.
    // 한 장의 범위는 <b>부른 순간 보이는 것</b>이고, 떠 있는 층(모달)이 있으면 그 층 하나만이다:
    // 뒤에 깔린 화면까지 담으면 흐려진 배경이 슬라이드의 절반을 차지한다.

    // 이보다 작게 떠 있는 것은 툴팁·드롭다운이고, 화면의 절반을 못 덮은 것은 머리줄·떠 있는 단추다.
    var MIN_LAYER_W = 200;
    var MIN_LAYER_H = 120;
    var LAYER_AREA_RATIO = 0.5;

    function shown(el) {
        if (!el || !document.body.contains(el)) return false;
        if (!el.getClientRects().length) return false;
        return !hidden(getComputedStyle(el));
    }

    function ownText(el) {
        return (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
    }

    // 이름표. 제목 태그가 먼저고, 없으면 짧은 title·header 글 — 긴 것은 필터·단추까지 딸린 머리줄이다.
    function headingOf(el) {
        var heads = el.querySelectorAll('h1,h2,h3,h4,h5,h6,[class*="title"],[class*="header"]');
        var fallback = '';
        for (var i = 0; i < heads.length; i++) {
            if (!shown(heads[i])) continue;
            var text = ownText(heads[i]);
            if (!text) continue;
            if (/^H[1-6]$/.test(heads[i].tagName.toUpperCase())) return text.length > 30 ? text.slice(0, 30) + '…' : text;
            if (!fallback && text.length <= 30) fallback = text;
        }
        return fallback;
    }

    // 화면을 덮는 반투명 막 위의 대화상자 — 막까지 읽으면 슬라이드 전체가 회색 상자가 된다.
    function dialogOf(el) {
        var vw = window.innerWidth;
        var vh = window.innerHeight;
        var node = el;
        for (var guard = 0; guard < 6; guard++) {
            var r = node.getBoundingClientRect();
            if (r.width < vw * 0.9 || r.height < vh * 0.9) break;
            var kids = visibleChildren(node);
            if (!kids.length) break;
            kids.sort(function (a, b) { return b.rect.w * b.rect.h - a.rect.w * a.rect.h; });
            node = kids[0].el;
        }
        return node;
    }

    // 긴 페이지의 한 토막 안에 놓인 것은 그 토막의 그림이지 떠 있는 층이 아니다 — 층은 페이지 전체를 두고 선다.
    function partOfPage(el) {
        var host = el.offsetParent;
        return !!host && host !== document.body
            && host.getBoundingClientRect().height < document.documentElement.scrollHeight * 0.9;
    }

    // 떠 있는 층 하나. 막과 그 위의 대화상자가 함께 잡히므로 바깥 것만 남기고(막을 걷는 일은 dialogOf),
    // 겹쳐 뜬 것이 여럿이면 문서에 나중에 선 것을 위로 본다.
    function topLayer() {
        var vw = window.innerWidth;
        var vh = window.innerHeight;
        var found = [];
        var nodes = document.body.querySelectorAll('*');
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            if (SKIP[el.tagName.toUpperCase()]) continue;
            if (!shown(el)) continue;
            var cs = getComputedStyle(el);
            if (cs.position !== 'fixed' && cs.position !== 'absolute') continue;
            if (cs.position === 'absolute' && partOfPage(el)) continue;
            var r = el.getBoundingClientRect();
            if (r.width < MIN_LAYER_W || r.height < MIN_LAYER_H) continue;
            if (r.width * r.height < vw * vh * LAYER_AREA_RATIO) continue;
            found.push(el);
        }
        var outer = found.filter(function (el) {
            return !found.some(function (other) { return other !== el && other.contains(el); });
        });
        return outer.length ? outer[outer.length - 1] : null;
    }

    // 한 장이 되는 부분 — {root, kind, label}. kind 는 떠 있는 층이면 'modal', 아니면 'screen'.
    function shownPart() {
        var layer = topLayer();
        var root = layer ? dialogOf(layer) : document.body;
        return { root: root, kind: layer ? 'modal' : 'screen', label: headingOf(root) };
    }

    // → Promise<{layout, kind, label}>
    function read() {
        var part = shownPart();
        return collect(part.root).then(function (layout) {
            return { layout: layout, kind: part.kind, label: part.label };
        });
    }

    // ── 한 장의 줄 ──────────────────────────────────────────────────────────
    //
    // 담은 장(slide)의 구역을 어떤 줄로 실을지 — {order: 구역 id 순서, inline: 앞 구역 옆에 서는 id, picked: 담을 id}. 줄을 다시
    // 쌓는 일(좌표)은 서버가 한다. 여기는 사람이 고르고 옮긴 것을 서버에 보낼 줄의 목록으로 바꾸는 것뿐이다.

    /** 화면에서 같은 줄이던 것들 — 줄의 둘째부터가 "앞 구역 옆" 이다. 손대기 전 기본 배치가 된다. */
    function screenRows(blocks) {
        var inline = new Set();
        blocks.forEach(function (b, i) {
            if (i > 0 && b.row === blocks[i - 1].row) inline.add(b.id);
        });
        return inline;
    }

    /**
     * 서버에 보낼 <b>줄의 목록</b>. 뺀 구역은 줄을 만들지 않으므로, 옆에 붙어 있던 구역은 그 앞의 <i>남아 있는</i> 구역 옆에
     * 선다 — 앞을 빼면 그것이 그 줄의 첫 구역이 된다.
     */
    function selectionRows(slide) {
        var rows = [];
        slide.order.forEach(function (id, i) {
            if (!slide.picked.has(id)) return;
            if (rows.length && i > 0 && slide.inline.has(id)) rows[rows.length - 1].push(id);
            else rows.push([id]);
        });
        return rows;
    }

    /**
     * 끌어온 블록을 <b>대상 블록</b>의 옆·위·아래에 놓는다 — 기준은 언제나 블록 하나이고 줄이 아니다. 줄은 {@code order} 와
     * {@code inline} 이 함께 나타내므로(줄 머리 = inline 아님), 자리를 옮길 때 그 둘을 같이 손본다.
     */
    function placeBlock(slide, id, targetId, mode) {
        if (id === targetId) return;
        detach(slide, id);
        var order = slide.order;
        var at = targetId ? order.indexOf(targetId) : -1;
        if (at < 0) {
            // 빈 곳에 놓았다 — 맨 아래 새 줄.
            order.push(id);
            slide.inline.delete(id);
            return;
        }
        if (mode === 'right') {
            order.splice(at + 1, 0, id);
            slide.inline.add(id);
            return;
        }
        if (mode === 'left') {
            var targetWasInline = slide.inline.has(targetId);
            order.splice(at, 0, id);
            // 줄 머리 앞에 끼면 끌어온 쪽이 줄 머리가 되고, 대상이 그 옆에 선다.
            if (targetWasInline) {
                slide.inline.add(id);
            } else {
                slide.inline.delete(id);
                slide.inline.add(targetId);
            }
            return;
        }
        // 위·아래도 대상 블록 하나를 기준으로 한다 — 줄 가운데 블록에 놓으면 그 자리에서 줄이 끊기고, 끌어온 블록이 그 사이에
        // 자기 줄로 선다(뒤에 남은 블록이 새 줄의 머리가 된다).
        var edge = mode === 'above' ? at : at + 1;
        order.splice(edge, 0, id);
        slide.inline.delete(id);
        var after = order[edge + 1];
        if (after) slide.inline.delete(after);
    }

    function detach(slide, id) {
        var i = slide.order.indexOf(id);
        if (i < 0) return;
        var next = slide.order[i + 1];
        // 줄 머리를 들어내면 뒤따르던 것이 줄 머리가 된다 — 안 그러면 없는 앞 구역 옆에 서게 된다.
        if (next && !slide.inline.has(id) && slide.inline.has(next)) slide.inline.delete(next);
        slide.order.splice(i, 1);
        slide.inline.delete(id);
    }

    window.__qvReportLayout = { read: read, shownPart: shownPart, screenRows: screenRows, selectionRows: selectionRows, placeBlock: placeBlock };
})();
