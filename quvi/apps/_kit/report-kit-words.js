// The words the chart kit (report-kit.js) writes on a chart, in the console's language. It stands right before the kit, which reads
// window.__qvKitWords once as it loads. The console puts its language in the frame's address (`lang`), so it is known before any
// script runs; an address that carries none is read in the browser's language.
//
// The Canvas puts this file, Chart.js and the kit ahead of a draft's own scripts, and the save puts them at the head of the app the
// draft becomes. An app made from a report gets the same words from report-compat.js, which has them already.
//
// ⛔ Not a module: it is planted as the text of a classic <script>.
(function () {
    'use strict';

    if (window.__qvKitWords) return;
    var WORDS = {
        ko: { empty: '데이터 없음', truncated: '앞 {0}행만 표시', truncatedOf: '앞 {0}행만 표시 · 전체 {1}행',
            noTotal: '잘린 데이터라 합계를 내지 않았습니다', total: '합계', units: '조:1e12,억:1e8,만:1e4' },
        en: { empty: 'No data', truncated: 'Showing the first {0} rows', truncatedOf: 'Showing the first {0} of {1} rows',
            noTotal: 'Not totalled: the data is truncated', total: 'Total', units: 'B:1e9,M:1e6,K:1e3' }
    };
    var given = new URLSearchParams(String(location.hash || '').replace(/^#/, '')).get('lang');
    var language = String(given !== null ? given : (navigator.language || '')).toLowerCase();
    window.__qvKitWords = language.indexOf('ko') === 0 ? WORDS.ko : WORDS.en;
})();
