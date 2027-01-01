// 보고서의 흔한 차트를 그리는 사내 키트(window.quvi.chart·format). 화면의 보고서 iframe 과 내려받는 HTML 이 Chart.js 옆에 싣는다.
// 잘린 데이터(truncated)는 잘렸다고 적고 그 행으로 합계를 내지 않는다 — 앞부분의 합은 전체의 합이 아니다. 행을 더하지도 않는다
// (한 점 = 한 행). 차트 SVG 는 값을 data-qv-chart 로 들어 PPT 내보내기가 편집 가능한 차트로 옮긴다(report-layout-collector.js).
// ⛔ 모듈이 아니다 — 글 그대로 <script> 로 심긴다. 닫는 script 태그·HTML 주석 표시를 글에 쓰지 않는다.
(function () {
    'use strict';

    var BLUE = '#1785FF', BG = '#F3F4F6', LINE = '#E5E7EB', DOWN = '#EF4444';
    var INK = '#111827', TEXT = '#374151', SUB = '#6B7280', REST = '#9CA3AF';
    // 계열이 셋 이상일 때만 파랑의 명도 변주, 그다음은 회색.
    var SHADES = [BLUE, '#5DAAFF', '#A3CFFF', '#0B5CC2'];
    var FONT = 10;

    // 화면 문구는 부모가 화면 언어의 i18n 에서 꺼내 window.__qvKitWords 로 넘긴다(chat_report.kit.*). 없으면 영어.
    var GIVEN = (typeof window !== 'undefined' && window.__qvKitWords) || {};
    function said(key, fallback) { return typeof GIVEN[key] === 'string' && GIVEN[key] ? GIVEN[key] : fallback; }
    function fill(text, args) {
        return text.replace(/''/g, "'").replace(/\{(\d+)\}/g, function (m, i) { return args[i] == null ? m : args[i]; });
    }
    var W = {
        empty: said('empty', 'No data'),
        truncated: function (n, total) {
            return total > n ? fill(said('truncatedOf', 'Showing the first {0} of {1} rows'), [group(n, 0), group(total, 0)])
                : fill(said('truncated', 'Showing the first {0} rows'), [group(n, 0)]);
        },
        noTotal: said('noTotal', 'Not totalled: the data is truncated'),
        total: said('total', 'Total')
    };
    function words() { return W; }

    // ── 숫자 ──────────────────────────────────────────────────────────────

    // [이름, 배수] 큰 것부터 — 화면 언어의 단위(chat_report.kit.units). K·M·B 는 언어와 무관하게 받는다.
    var UNITS = said('units', 'B:1e9,M:1e6,K:1e3').split(',').map(function (p) {
        var kv = p.split(':'); return [kv[0].trim(), Number(kv[1])];
    }).filter(function (u) { return u[0] && u[1] > 0; });
    var SCALE = { B: 1e9, M: 1e6, K: 1e3 };
    UNITS.forEach(function (u) { SCALE[u[0]] = u[1]; });

    // DB 의 소수·큰 수는 문자열로 온다. 못 읽으면 0 이 아니라 null.
    function toNumber(v) {
        if (typeof v === 'number') return isFinite(v) ? v : null;
        if (typeof v === 'bigint') return Number(v);
        if (typeof v !== 'string') return null;
        var s = v.replace(/,/g, '').trim();
        if (!s || !/^[+-]?(\d+\.?\d*|\.\d+)(e[+-]?\d+)?$/i.test(s)) return null;
        return Number(s);
    }

    function group(x, digits, keepZeros) {
        var neg = x < 0;
        var s = Math.abs(x).toFixed(digits);
        if (!keepZeros && s.indexOf('.') >= 0) s = s.replace(/0+$/, '').replace(/\.$/, '');
        var parts = s.split('.');
        parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ',');
        s = parts.join('.');
        return neg && /[1-9]/.test(s) ? '-' + s : s;
    }

    function formatOptions(opts) {
        return typeof opts === 'string' ? { unit: opts } : opts || {};
    }

    function fmtOf(opts) {
        var f = formatOptions(opts.format);
        return opts.lang && !f.lang ? Object.assign({ lang: opts.lang }, f) : f;
    }

    // [단위, 배수]. 'auto' 는 |n| 이 넘는 가장 큰 단위, 모르는 말은 배수 1 로 그대로 붙는다.
    function unitOf(n, opts) {
        // 모르는 단위는 배수 1 로 붙이지 않는다 — 숫자가 틀려 보인다. auto 로 읽는다.
        if (opts.unit !== 'auto' && (!opts.unit || SCALE[opts.unit])) return [opts.unit || '', SCALE[opts.unit] || 1];
        var ladder = UNITS;
        for (var i = 0; i < ladder.length; i++) if (Math.abs(n) >= ladder[i][1]) return ladder[i];
        return ['', 1];
    }

    // unit: 'auto'(만·억·조 / K·M·B) · '만'·'억'·'조'·'천'·'K'·'M'·'B' · 그 밖의 말. digits: 소수 자리 최대.
    function number(v, opts) {
        opts = formatOptions(opts);
        var n = toNumber(v);
        if (n === null) return opts.empty != null ? String(opts.empty) : '-';
        var u = unitOf(n, opts);
        var digits = opts.digits != null ? opts.digits : u[1] > 1 ? 1 : n % 1 === 0 ? 0 : 2;
        var rounded = Number((n / u[1]).toFixed(digits));
        // 9,999.96만 이 반올림으로 10,000만 이 되면 한 단위 올린다.
        var up = unitOf(rounded * u[1], opts);
        if (up[1] > u[1]) {
            u = up;
            rounded = Number((n / u[1]).toFixed(digits));
        }
        return group(rounded, digits, opts.fixed) + u[0] + (opts.suffix || '');
    }

    // ── 공통 ──────────────────────────────────────────────────────────────

    function esc(s) {
        return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function r1(v) {
        return Math.round(v * 10) / 10;
    }

    function target(el) {
        if (typeof el === 'string') el = document.querySelector(el);
        if (!el) throw new Error('quvi.chart: no element');
        return el;
    }

    // rows 는 행 배열이거나 quvi.endpoint(id) 의 결과 — 결과면 truncated·rowCount 도 따른다.
    function source(opts) {
        var given = opts.rows != null ? opts.rows : opts.data;
        var res = given && !Array.isArray(given) ? given : {};
        var rows = Array.isArray(given) ? given : Array.isArray(res.rows) ? res.rows : [];
        return {
            rows: rows,
            truncated: !!(opts.truncated != null ? opts.truncated : res.truncated),
            total: Number(opts.rowCount != null ? opts.rowCount : res.rowCount) || rows.length,
            columns: opts.columns || (Array.isArray(res.columns) ? res.columns : null)
        };
    }

    function textWidth(s, size) {
        var w = 0;
        s = String(s);
        for (var i = 0; i < s.length; i++) w += s.charCodeAt(i) > 0x2e80 ? size : size * 0.6;
        return w;
    }

    function clip(s, max) {
        s = String(s);
        return s.length > max ? s.slice(0, max - 1) + '…' : s;
    }

    function titleHtml(opts) {
        return opts.title ? '<div style="margin:0 0 8px;font-size:13px;font-weight:700;color:' + INK + '">'
            + esc(opts.title) + '</div>' : '';
    }

    function noticeHtml(text) {
        return '<div data-qv="notice" style="margin-top:6px;font-size:11px;color:' + SUB + '">' + esc(text) + '</div>';
    }

    function truncNotice(src, w) {
        return src.truncated ? noticeHtml(w.truncated(src.rows.length, src.total)) : '';
    }

    function empty(el, opts, w, height) {
        el.innerHTML = titleHtml(opts) + '<div data-qv="empty" style="display:flex;align-items:center;'
            + 'justify-content:center;height:' + height + 'px;background:' + BG + ';border-radius:8px;font-size:12px;color:'
            + SUB + '">' + esc(w.empty) + '</div>';
        return el;
    }

    function palette(count, opts, compare) {
        if (opts.colors && opts.colors.length) return opts.colors;
        if (count <= 1) return [BLUE];
        // 계열 둘은 주인공과 비교 대상 — 비교는 테두리 회색(선은 그 색이 안 보여 한 단계 진하게).
        if (count === 2) return [BLUE, compare];
        var out = [];
        for (var i = 0; i < count; i++) out.push(SHADES[i] || REST);
        return out;
    }

    // 1·2·2.5·5 × 10^k 눈금. 반환: {lo, hi, step}.
    function niceScale(lo, hi, count) {
        if (lo === hi) {
            if (hi === 0) hi = 1;
            else if (hi > 0) lo = 0;
            else hi = 0;
        }
        var raw = (hi - lo) / (count || 4);
        var mag = Math.pow(10, Math.floor(Math.log(raw) / Math.LN10));
        var f = raw / mag;
        var step = (f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10) * mag;
        return { lo: Math.floor(lo / step + 1e-9) * step, hi: Math.ceil(hi / step - 1e-9) * step, step: step };
    }

    // 눈금은 가장 큰 눈금이 정한 한 단위를 함께 쓴다.
    function tickFormatter(scale, fmt) {
        var u = unitOf(Math.max(Math.abs(scale.lo), Math.abs(scale.hi)), fmt);
        // 눈금은 모두 간격의 배수라 간격의 소수 자리면 된다.
        var q = scale.step / u[1];
        var digits = 0;
        while (digits < 3 && Math.abs(Math.round(q * Math.pow(10, digits)) - q * Math.pow(10, digits)) > 1e-6) digits++;
        return function (v) {
            return v === 0 ? '0' : number(v, { unit: u[0], digits: digits, suffix: fmt.suffix, lang: fmt.lang });
        };
    }

    // ── 범주 차트(막대 · 꺾은선 · 영역) ─────────────────────────────────────

    // series 가 있으면 그 열의 값마다 한 계열(긴 표), 없으면 y 의 열마다(넓은 표).
    function categorize(src, opts) {
        var ys = Array.isArray(opts.y) ? opts.y : [opts.y];
        var labels = [];
        var at = {};
        var names = [];
        var byName = {};
        var values = [];
        function slot(name) {
            if (!(name in byName)) {
                byName[name] = names.length;
                names.push(name);
                values.push([]);
            }
            return byName[name];
        }
        src.rows.forEach(function (row) {
            if (!row) return;
            var label = row[opts.x] == null ? '' : String(row[opts.x]);
            if (!(label in at)) {
                at[label] = labels.length;
                labels.push(label);
            }
            var i = at[label];
            if (opts.series) {
                var s = slot(row[opts.series] == null ? '' : String(row[opts.series]));
                if (values[s][i] === undefined) values[s][i] = toNumber(row[ys[0]]);
            } else {
                ys.forEach(function (y) {
                    var s2 = slot(y);
                    if (values[s2][i] === undefined) values[s2][i] = toNumber(row[y]);
                });
            }
        });
        var rename = opts.names || {};
        return {
            labels: labels,
            series: names.map(function (n, k) {
                var vals = [];
                for (var i = 0; i < labels.length; i++) vals.push(values[k][i] === undefined ? null : values[k][i]);
                return { name: rename[n] != null ? String(rename[n]) : n, values: vals };
            })
        };
    }

    function hasValue(series) {
        return series.some(function (s) {
            return s.values.some(function (v) { return v !== null; });
        });
    }

    function txt(x, y, anchor, fill, text, extra) {
        return '<text x="' + r1(x) + '" y="' + r1(y) + '" text-anchor="' + anchor + '" font-size="' + FONT + '" fill="'
            + fill + '"' + (extra || '') + '>' + esc(text) + '</text>';
    }

    function legendSvg(series, colors, x, y) {
        var out = '';
        for (var i = series.length - 1; i >= 0; i--) {
            var name = clip(series[i].name, 16);
            x -= textWidth(name, FONT) + 4;
            out += txt(x, y + 4, 'start', TEXT, name);
            x -= 12;
            out += '<rect x="' + r1(x) + '" y="' + (y - 4) + '" width="8" height="8" rx="2" fill="' + colors[i] + '"/>';
            x -= 10;
        }
        return out;
    }

    function stackedRange(series) {
        var lo = 0;
        var hi = 0;
        series[0].values.forEach(function (_, i) {
            var pos = 0;
            var neg = 0;
            series.forEach(function (s) {
                var v = s.values[i];
                if (v > 0) pos += v;
                else if (v < 0) neg += v;
            });
            hi = Math.max(hi, pos);
            lo = Math.min(lo, neg);
        });
        return [lo, hi];
    }

    function plainRange(series, zero) {
        var lo = Infinity;
        var hi = -Infinity;
        series.forEach(function (s) {
            s.values.forEach(function (v) {
                if (v === null) return;
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            });
        });
        if (zero || (lo > 0 && lo < hi * 0.5)) lo = Math.min(lo, 0);
        if (zero) hi = Math.max(hi, 0);
        return [lo, hi];
    }

    // 막대 끝(값 쪽)만 둥글다. v0 은 바닥, v1 은 값의 좌표 — 가로 막대는 두 축을 바꿔 쓴다.
    function barPath(x, v0, v1, w, horizontal) {
        var r = Math.min(4, Math.abs(v1 - v0), w / 2);
        var d = v0 >= v1 ? r : -r;
        function p(a, b) { return horizontal ? r1(b) + ',' + r1(a) : r1(a) + ',' + r1(b); }
        return 'M' + p(x, v0) + 'L' + p(x, v1 + d) + 'Q' + p(x, v1) + ' ' + p(x + r, v1) + 'L' + p(x + w - r, v1)
            + 'Q' + p(x + w, v1) + ' ' + p(x + w, v1 + d) + 'L' + p(x + w, v0) + 'Z';
    }

    function category(type, el, opts) {
        el = target(el);
        opts = opts || {};
        var w = words();
        var src = source(opts);
        var fmt = fmtOf(opts);
        var horizontal = type === 'bar' && !!opts.horizontal;
        var model = categorize(src, opts);
        var height = opts.height || (horizontal ? Math.max(160, model.labels.length * 26 + 48) : 280);
        if (!model.labels.length || !hasValue(model.series)) return empty(el, opts, w, height);

        var stacked = !!opts.stacked && model.series.length > 1;
        var colors = palette(model.series.length, opts, type === 'bar' ? LINE : REST);
        var range = stacked ? stackedRange(model.series) : plainRange(model.series, type !== 'line');
        var scale = niceScale(range[0], range[1], 4);
        var tick = tickFormatter(scale, fmt);
        var ticks = [];
        for (var t = scale.lo; t <= scale.hi + scale.step / 2; t += scale.step) ticks.push(Math.abs(t) < scale.step / 1e6 ? 0 : t);

        var W = Math.max(240, Math.round(el.clientWidth || 640));
        var H = height;
        var legend = model.series.length > 1;
        var top = legend ? 26 : 12;
        var labelW = 0;
        if (horizontal) {
            model.labels.forEach(function (l) { labelW = Math.max(labelW, textWidth(clip(l, 20), FONT)); });
        } else {
            ticks.forEach(function (v) { labelW = Math.max(labelW, textWidth(tick(v), FONT)); });
        }
        var left = Math.round(Math.min(horizontal ? 160 : 90, labelW) + 10);
        var right = horizontal ? 24 : 12;
        var bottom = 24;
        var plotW = W - left - right;
        var plotH = H - top - bottom;
        var n = model.labels.length;
        var band = (horizontal ? plotH : plotW) / n;
        // 값 → 좌표. 세로 차트는 y, 가로 막대는 x.
        var pos = horizontal
            ? function (v) { return left + plotW * (v - scale.lo) / (scale.hi - scale.lo); }
            : function (v) { return top + plotH * (1 - (v - scale.lo) / (scale.hi - scale.lo)); };
        var zero = pos(Math.max(scale.lo, Math.min(scale.hi, 0)));
        var valueFmt = function (v) { return number(v, fmt); };

        var s = '';
        ticks.forEach(function (v) {
            var p = r1(pos(v));
            s += horizontal
                ? '<line x1="' + p + '" y1="' + top + '" x2="' + p + '" y2="' + (top + plotH) + '" stroke="' + LINE + '"/>'
                + txt(p, top + plotH + 15, 'middle', SUB, tick(v))
                : '<line x1="' + left + '" y1="' + p + '" x2="' + (left + plotW) + '" y2="' + p + '" stroke="' + LINE + '"/>'
                + txt(left - 6, p + 3, 'end', SUB, tick(v));
        });

        // 겹치는 범주 이름은 건너뛴다 — 막대·점의 title 에 있다.
        var widest = 0;
        model.labels.forEach(function (l) { widest = Math.max(widest, textWidth(clip(l, 12), FONT)); });
        var every = horizontal ? 1 : Math.max(1, Math.ceil((widest + 8) / band));
        model.labels.forEach(function (l, i) {
            if (i % every) return;
            var c = (horizontal ? top : left) + band * (i + 0.5);
            s += horizontal ? txt(left - 6, c + 3, 'end', SUB, clip(l, 20)) : txt(c, top + plotH + 15, 'middle', SUB, clip(l, 12));
        });

        if (type === 'bar') {
            var k = stacked ? 1 : model.series.length;
            var groupW = Math.min(band * 0.7, 56 * k);
            var barW = groupW / k;
            var showValues = !stacked && k === 1 && n <= 16;
            var base = [];
            model.series.forEach(function (ser, si) {
                ser.values.forEach(function (v, i) {
                    if (v === null) return;
                    var from = 0;
                    if (stacked) {
                        base[i] = base[i] || { pos: 0, neg: 0 };
                        from = v >= 0 ? base[i].pos : base[i].neg;
                        if (v >= 0) base[i].pos += v;
                        else base[i].neg += v;
                    }
                    var x = (horizontal ? top : left) + band * i + (band - groupW) / 2 + (stacked ? 0 : si * barW);
                    var p0 = pos(from);
                    var p1 = pos(from + v);
                    var fill = model.series.length === 1 && !opts.colors && v < 0 ? DOWN : colors[si];
                    s += '<path d="' + barPath(x, p0, p1, barW, horizontal) + '" fill="' + fill + '"><title>'
                        + esc(model.labels[i] + (legend ? ' · ' + ser.name : '') + ': ' + valueFmt(v)) + '</title></path>';
                    if (showValues) {
                        s += horizontal
                            ? txt(p1 + (v < 0 ? -4 : 4), x + barW / 2 + 3, v < 0 ? 'end' : 'start', TEXT, valueFmt(v))
                            : txt(x + barW / 2, v < 0 ? p1 + 12 : p1 - 5, 'middle', TEXT, valueFmt(v));
                    }
                });
            });
        } else {
            var cum = [];
            model.series.forEach(function (ser, si) {
                var pts = ser.values.map(function (v, i) {
                    if (v === null) return null;
                    var from = stacked ? (cum[i] || 0) : 0;
                    if (stacked) cum[i] = from + v;
                    return { x: left + band * (i + 0.5), y: pos(from + v), y0: pos(from) };
                });
                var segs = [];
                var cur = [];
                pts.forEach(function (p) {
                    if (p) cur.push(p);
                    else if (cur.length) { segs.push(cur); cur = []; }
                });
                if (cur.length) segs.push(cur);
                segs.forEach(function (seg) {
                    var line = seg.map(function (p, j) { return (j ? 'L' : 'M') + r1(p.x) + ',' + r1(p.y); }).join('');
                    if (type === 'area') {
                        var back = seg.slice().reverse().map(function (p) {
                            return 'L' + r1(p.x) + ',' + r1(stacked ? p.y0 : zero);
                        }).join('');
                        s += '<path d="' + line + back + 'Z" fill="' + colors[si] + '" fill-opacity="0.18" stroke="none"/>';
                    }
                    s += '<path d="' + line + '" fill="none" stroke="' + colors[si] + '" stroke-width="2"'
                        + ' stroke-linejoin="round" stroke-linecap="round"/>';
                });
                pts.forEach(function (p, i) {
                    if (!p) return;
                    s += '<circle cx="' + r1(p.x) + '" cy="' + r1(p.y) + '" r="' + (n <= 24 ? 3 : 0) + '" fill="' + colors[si]
                        + '"><title>' + esc(model.labels[i] + (legend ? ' · ' + ser.name : '') + ': ' + valueFmt(ser.values[i]))
                        + '</title></circle>';
                });
            });
        }
        if (legend) s += legendSvg(model.series, colors, W - right, 10);

        var spec = {
            type: type, labels: model.labels, series: model.series, format: fmt,
            horizontal: horizontal, stacked: stacked, colors: colors
        };
        el.innerHTML = titleHtml(opts) + '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ' + W + ' ' + H
            + '" width="100%" style="display:block;max-width:100%;height:auto;overflow:visible" role="img"'
            + ' font-family="inherit" aria-label="' + esc(opts.title || '') + '" data-qv-chart="' + esc(JSON.stringify(spec)) + '">'
            + s + '</svg>' + truncNotice(src, w);
        return el;
    }

    // ── 도넛 ──────────────────────────────────────────────────────────────

    function arc(cx, cy, R, rIn, a0, a1) {
        // 한 바퀴 전체는 호 하나로 그릴 수 없다 — 두 반으로 나눈다.
        if (a1 - a0 >= Math.PI * 2 - 1e-6) {
            return arc(cx, cy, R, rIn, a0, a0 + Math.PI) + arc(cx, cy, R, rIn, a0 + Math.PI, a1);
        }
        var large = a1 - a0 > Math.PI ? 1 : 0;
        function pt(r, a) { return r1(cx + r * Math.sin(a)) + ',' + r1(cy - r * Math.cos(a)); }
        return 'M' + pt(R, a0) + 'A' + R + ',' + R + ' 0 ' + large + ' 1 ' + pt(R, a1) + 'L' + pt(rIn, a1)
            + 'A' + rIn + ',' + rIn + ' 0 ' + large + ' 0 ' + pt(rIn, a0) + 'Z';
    }

    function donut(el, opts) {
        el = target(el);
        opts = opts || {};
        var w = words();
        var src = source(opts);
        var fmt = fmtOf(opts);
        var model = categorize(src, { x: opts.x, y: Array.isArray(opts.y) ? opts.y[0] : opts.y });
        var H = opts.height || 240;
        var values = model.series.length ? model.series[0].values.map(function (v) { return v > 0 ? v : 0; }) : [];
        var sum = values.reduce(function (a, v) { return a + v; }, 0);
        if (!model.labels.length || !(sum > 0)) return empty(el, opts, w, H);

        var colors = opts.colors && opts.colors.length ? opts.colors
            : model.labels.map(function (_, i) { return SHADES[i] || REST; });
        var W = Math.max(240, Math.round(el.clientWidth || 480));
        var R = Math.min(H / 2 - 8, W * 0.25);
        var cx = 8 + R;
        var cy = H / 2;
        var s = '';
        var a = 0;
        values.forEach(function (v, i) {
            if (!v) return;
            var b = a + Math.PI * 2 * v / sum;
            s += '<path d="' + arc(cx, cy, R, R * 0.62, a, b) + '" fill="' + colors[i % colors.length] + '" stroke="#fff"'
                + ' stroke-width="1"><title>' + esc(model.labels[i] + ': ' + number(v, fmt)) + '</title></path>';
            a = b;
        });
        // 가운데 합계와 몫(%)은 받은 행이 전부일 때만.
        if (!src.truncated) {
            s += txt(cx, cy - 4, 'middle', SUB, w.total)
                + txt(cx, cy + 13, 'middle', INK, number(sum, fmt), ' style="font-size:15px;font-weight:700"');
        }
        var lx = cx + R + 20;
        var rowH = Math.min(20, (H - 16) / model.labels.length);
        var y0 = cy - rowH * model.labels.length / 2 + rowH / 2;
        model.labels.forEach(function (l, i) {
            var y = r1(y0 + rowH * i);
            var tail = number(model.series[0].values[i], fmt)
                + (src.truncated ? '' : ' (' + number(values[i] / sum * 100, { digits: 1, suffix: '%' }) + ')');
            s += '<rect x="' + r1(lx) + '" y="' + (y - 4) + '" width="8" height="8" rx="2" fill="' + colors[i % colors.length]
                + '"/>' + txt(lx + 14, y + 4, 'start', TEXT, clip(l, 16)) + txt(W - 4, y + 4, 'end', SUB, tail);
        });
        var spec = {
            type: 'donut', labels: model.labels, series: [{ name: model.series[0].name, values: model.series[0].values }],
            format: fmt, horizontal: false, stacked: false,
            colors: model.labels.map(function (_, i) { return colors[i % colors.length]; })
        };
        el.innerHTML = titleHtml(opts) + '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ' + W + ' ' + H
            + '" width="100%" style="display:block;max-width:100%;height:auto" role="img" font-family="inherit"'
            + ' aria-label="' + esc(opts.title || '') + '" data-qv-chart="' + esc(JSON.stringify(spec)) + '">' + s + '</svg>'
            + truncNotice(src, w);
        return el;
    }

    // ── 핵심 지표 ────────────────────────────────────────────────────────

    // agg 'first'(기본)는 SQL 이 집계한 한 행을 읽는다. sum·avg·min·max·count 는 받은 행이 전부일 때만.
    function aggregate(src, column, agg) {
        var nums = src.rows.map(function (r) { return r ? toNumber(r[column]) : null; })
            .filter(function (v) { return v !== null; });
        if (agg === 'count') return src.rows.length;
        if (!nums.length) return null;
        if (agg === 'sum' || agg === 'avg') {
            var t = nums.reduce(function (a, v) { return a + v; }, 0);
            return agg === 'sum' ? t : t / nums.length;
        }
        if (agg === 'min') return Math.min.apply(null, nums);
        if (agg === 'max') return Math.max.apply(null, nums);
        return null;
    }

    function kpi(el, opts) {
        el = target(el);
        opts = opts || {};
        var w = words();
        var src = source(opts);
        var fmt = fmtOf(opts);
        var agg = opts.agg || 'first';
        var value = opts.value;
        var note = '';
        if (value === undefined && opts.column) {
            if (agg === 'first') {
                value = src.rows.length && src.rows[0] ? src.rows[0][opts.column] : null;
            } else if (src.truncated) {
                value = null;
                note = w.noTotal;
            } else {
                value = aggregate(src, opts.column, agg);
            }
        }
        var html = '<div data-qv="kpi-name" style="font-size:11px;color:' + SUB + '">' + esc(opts.label || '') + '</div>'
            + '<div data-qv="kpi-value" style="margin:8px 0 6px;font-size:18px;font-weight:700;color:' + INK + '">'
            + esc(number(value, fmt)) + '</div>';
        var delta = toNumber(opts.delta);
        if (delta !== null) {
            var dfmt = formatOptions(opts.deltaFormat || fmt);
            html += '<div data-qv="kpi-delta" style="font-size:11px;color:' + (delta < 0 ? DOWN : BLUE) + '">'
                + (delta < 0 ? '▼ ' : delta > 0 ? '▲ ' : '') + esc(number(Math.abs(delta), dfmt))
                + (opts.deltaLabel ? ' ' + esc(opts.deltaLabel) : '') + '</div>';
        }
        el.innerHTML = html + (note ? noticeHtml(note) : '');
        return el;
    }

    // ── 표 ────────────────────────────────────────────────────────────────

    function table(el, opts) {
        el = target(el);
        opts = opts || {};
        var w = words();
        var src = source(opts);
        var top = opts.top || 10;
        var cols = (src.columns || (src.rows[0] ? Object.keys(src.rows[0]) : [])).map(function (c) {
            return typeof c === 'string' ? { name: c } : { name: c.name, label: c.label, format: c.format, align: c.align };
        });
        if (!src.rows.length || !cols.length) return empty(el, opts, w, 120);
        var shown = src.rows.slice(0, top);
        cols.forEach(function (c) {
            c.numeric = c.align ? c.align === 'right' : shown.every(function (r) {
                var v = r ? r[c.name] : null;
                return v == null || v === '' || toNumber(v) !== null;
            }) && shown.some(function (r) { return r && toNumber(r[c.name]) !== null; });
        });
        var cell = 'padding:6px 8px;border-bottom:1px solid ' + LINE + ';';
        var html = titleHtml(opts) + '<table style="width:100%;border-collapse:collapse;font-size:12px;color:' + TEXT + '"><thead><tr>';
        cols.forEach(function (c) {
            html += '<th style="' + cell + 'background:' + BG + ';color:' + INK + ';font-weight:600;text-align:'
                + (c.numeric ? 'right' : 'left') + '">' + esc(c.label != null ? c.label : c.name) + '</th>';
        });
        html += '</tr></thead><tbody>';
        shown.forEach(function (r) {
            html += '<tr>';
            cols.forEach(function (c) {
                var v = r ? r[c.name] : null;
                var text = c.numeric ? number(v, c.format || opts.format) : v == null ? '' : String(v);
                html += '<td style="' + cell + 'text-align:' + (c.numeric ? 'right' : 'left') + '">' + esc(text) + '</td>';
            });
            html += '</tr>';
        });
        // 잘렸는데 총수가 받은 행 수뿐이면 전체를 모르는 것이다 — 받은 행 수를 전체로 적지 않는다.
        var total = src.truncated && src.total <= src.rows.length ? shown.length : src.total;
        el.innerHTML = html + '</tbody></table>'
            + (src.truncated || shown.length < total ? noticeHtml(w.truncated(shown.length, total)) : '');
        return el;
    }

    var chart = {
        bar: function (el, opts) { return category('bar', el, opts); },
        line: function (el, opts) { return category('line', el, opts); },
        area: function (el, opts) { return category('area', el, opts); },
        donut: donut,
        kpi: kpi,
        table: table
    };
    var format = { number: number };

    window.quvi = Object.assign(window.quvi || {}, { chart: chart, format: format });
})();
