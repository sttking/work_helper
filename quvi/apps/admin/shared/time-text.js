// web_quvi shared-js/time-text.js 의 사본 — 이스케이프는 escape.js 를 읽는다.
import './escape.js';
/**
 * 시각을 화면에 적는 유일한 자리 — 화면마다 toLocaleString·잘라 쓰기로 오전·오후, 0 채움이 갈리지 않게 한다.
 * 날짜 꼴은 서버가 그리는 화면과 같은 `common.format.*`(java.time pattern)이고 시각은 늘 24시간제다.
 * 오늘이면 시각만, 올해면 월·일부터, 그 밖에는 연도부터 적는다. 줄인 글에는 연도부터 초까지의 전문을 title 로 단다.
 */
(function () {
    'use strict';

    function esc(s) { return globalThis.QuviEscape.escapeHtml(s); }

    // 글로 온 값은 chat 화면·운영 화면과 같은 규칙(QuviServerTime)으로 읽고, 적기는 브라우저 시간대다.
    // 소수 자리는 밀리초까지만 남긴다 — 그 너머는 브라우저마다 읽기가 갈린다.
    function dateOf(value) {
        if (value == null || value === '') return null;
        var d = value instanceof Date ? value
            : typeof value === 'number' ? new Date(value)
                : globalThis.QuviServerTime.instantOf(String(value).replace(/(\.\d{3})\d+/, '$1'));
        return isNaN(d.getTime()) ? null : d;
    }

    function pad(n) { return n < 10 ? '0' + n : String(n); }

    // zone(IANA 이름)을 주면 그 시계로 적고, 없으면 브라우저 시간대다. 서버 시계로 적는 화면이 쓴다.
    function wallOf(d, zone) {
        if (!zone) {
            return { y: d.getFullYear(), M: d.getMonth() + 1, d: d.getDate(), H: d.getHours(), m: d.getMinutes(), s: d.getSeconds() };
        }
        var f = {};
        new Intl.DateTimeFormat('en-US', {
            timeZone: zone, hourCycle: 'h23', year: 'numeric', month: 'numeric', day: 'numeric',
            hour: 'numeric', minute: 'numeric', second: 'numeric'
        }).formatToParts(d).forEach(function (p) { f[p.type] = Number(p.value); });
        return { y: f.year, M: f.month, d: f.day, H: f.hour, m: f.minute, s: f.second };
    }

    // 번역 파일의 pattern 중 이 화면들이 쓰는 글자만 읽는다.
    function apply(pattern, d, zone) {
        var w = wallOf(d, zone);
        return pattern.replace(/y+|M+|d+|H+|m+|s+/g, function (token) {
            switch (token) {
                case 'yyyy': return String(w.y);
                case 'MMM': return d.toLocaleString(window.I18n.lang, zone ? { month: 'short', timeZone: zone } : { month: 'short' });
                case 'MM': return pad(w.M);
                case 'M': return String(w.M);
                case 'dd': return pad(w.d);
                case 'd': return String(w.d);
                case 'HH': return pad(w.H);
                case 'mm': return pad(w.m);
                case 'ss': return pad(w.s);
                default: return token;
            }
        });
    }

    function dayKey(d, zone) {
        var w = wallOf(d, zone);
        return w.y * 10000 + w.M * 100 + w.d;
    }

    // opts: { minutes?: boolean, zone?: string } — minutes 는 초를 뺀다. 읽을 수 없는 값은 null.
    // date 는 오늘이면 '' 다 — 날짜와 시각을 따로 쌓는 칸이 쓴다. 날마다 글이 달라 같은 날인지 date 로 견줄 수 있다.
    function parts(value, opts) {
        var d = dateOf(value);
        if (!d) return null;
        var zone = opts && opts.zone;
        var now = new Date();
        var full = apply(window.I18n.t('common.format.date'), d, zone);
        var date = dayKey(d, zone) === dayKey(now, zone) ? ''
            : wallOf(d, zone).y === wallOf(now, zone).y ? apply(window.I18n.t('common.format.monthDay'), d, zone) : full;
        return {
            date: date,
            time: apply(opts && opts.minutes ? 'HH:mm' : 'HH:mm:ss', d, zone),
            full: full + ' ' + apply('HH:mm:ss', d, zone)
        };
    }

    // 빈 값은 '', 읽을 수 없는 값은 지어 적지 않고 받은 그대로.
    function text(value, opts) {
        var p = parts(value, opts);
        if (!p) return value == null ? '' : String(value);
        return p.date ? p.date + ' ' + p.time : p.time;
    }

    function html(value, opts) {
        var p = parts(value, opts);
        if (!p) return esc(value == null ? '' : String(value));
        return '<span title="' + esc(p.full) + '">' + esc(p.date ? p.date + ' ' + p.time : p.time) + '</span>';
    }

    // 날짜만 적는 칸(하루를 가리키는 이름표) — 오늘도 날짜를 적고 늘 연도부터다. 읽을 수 없는 값은 null.
    function date(value, opts) {
        var d = dateOf(value);
        return d ? apply(window.I18n.t('common.format.date'), d, opts && opts.zone) : null;
    }

    // 하루의 이름 — 날짜로 묶은 목록의 머리. 올해가 아니면 연도부터. 읽을 수 없는 값은 null.
    function day(value) {
        var d = dateOf(value);
        if (!d) return null;
        var opts = { month: 'long', day: 'numeric', weekday: 'long' };
        if (d.getFullYear() !== new Date().getFullYear()) opts.year = 'numeric';
        return d.toLocaleDateString(window.I18n.lang, opts);
    }

    window.TimeText = { text: text, html: html, parts: parts, date: date, day: day };
})();
