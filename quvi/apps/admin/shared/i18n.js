/**
 * 화면 문자열 — web_quvi shared-js/i18n.js 의 사본. 다른 것은 문장이 오는 곳이다: web_quvi 는 서버가 심은 언어 한 벌을 읽고,
 * 앱은 둘을 싣고 호스트가 말한 언어(host context 의 `lang`)를 useLanguage 로 고른다.
 *
 * <p>계약: `I18n.t(key, ...args)` 의 자리표시는 `{0}`·`{1}` 이고, 인자를 넘길 때만 치환한다. 인자가 있는
 * 문장의 작은따옴표는 `''` 로 적는다(web_quvi 의 properties 그대로). 없는 key 는 key 를 그대로 돌려준다(화면이 비지 않게).
 */
import { MESSAGES } from './messages.js';

var bundle = { lang: 'en', messages: MESSAGES.en };
var warned = {};

function format(text, args) {
    // 따옴표를 먼저 풀고 인자를 넣는다 — 순서가 뒤집히면 인자 속 '' 까지 하나로 줄어든다.
    return text
        .replace(/''/g, "'")
        .replace(/\{(\d+)\}/g, function (match, index) {
            var value = args[Number(index)];
            return value === undefined || value === null ? match : String(value);
        });
}

function t(key) {
    var text = bundle.messages[key];
    if (text === undefined) {
        if (!warned[key]) {
            warned[key] = true;
            console.warn('[i18n] missing key: ' + key);
        }
        return key;
    }
    var args = Array.prototype.slice.call(arguments, 1);
    return args.length ? format(text, args) : text;
}

function has(key) {
    return Object.prototype.hasOwnProperty.call(bundle.messages, key);
}

/** `ko`·`ko-KR` 은 한국어, 그 밖은 영어 — web_quvi 가 가진 두 벌이다. */
export function useLanguage(lang) {
    var ko = /^ko\b/i.test(String(lang || ''));
    bundle = ko ? { lang: 'ko', messages: MESSAGES.ko } : { lang: 'en', messages: MESSAGES.en };
    document.documentElement.lang = bundle.lang;
}

window.I18n = { t: t, has: has, get lang() { return bundle.lang; } };

/**
 * 템플릿의 문장 — web_quvi 는 서버가 `th:text="#{key}"` 를 채우고, 앱의 markup 은 그 자리에 key 를 적어 두고 여기서 채운다.
 * `data-i18n`(글, 인자는 `data-i18n-arg`, 여럿이면 `data-i18n-args`), `data-i18n-placeholder`, `data-i18n-title`, `data-i18n-label`(aria-label·data-tooltip — icon-button
 * 조각의 자리), `data-i18n-aria`(aria-label 만), `data-i18n-tooltip`(data-tooltip 만 — `th:attr="data-tooltip=…"` 의 자리), `data-info-tip`·`data-info-tip-html`(info-tip 조각의 tip·tipHtml). 언어를 고른 뒤 한 번 부른다.
 */
export function translate(root) {
    root.querySelectorAll('[data-i18n]').forEach(function (node) {
        var arg = node.getAttribute('data-i18n-arg');
        // 인자가 여럿이면 JSON 배열(`data-i18n-args`) — `#{key('02:00', '06:00')}` 의 자리.
        var args = node.getAttribute('data-i18n-args');
        var key = node.getAttribute('data-i18n');
        node.textContent = args !== null ? t.apply(null, [key].concat(JSON.parse(args)))
            : arg === null ? t(key) : t(key, arg);
    });
    root.querySelectorAll('[data-i18n-placeholder]').forEach(function (node) {
        node.setAttribute('placeholder', t(node.getAttribute('data-i18n-placeholder')));
    });
    root.querySelectorAll('[data-i18n-title]').forEach(function (node) {
        node.setAttribute('title', t(node.getAttribute('data-i18n-title')));
    });
    root.querySelectorAll('[data-i18n-label]').forEach(function (node) {
        var label = t(node.getAttribute('data-i18n-label'));
        node.setAttribute('aria-label', label);
        node.setAttribute('data-tooltip', label);
    });
    root.querySelectorAll('[data-i18n-aria]').forEach(function (node) {
        node.setAttribute('aria-label', t(node.getAttribute('data-i18n-aria')));
    });
    root.querySelectorAll('[data-i18n-tooltip]').forEach(function (node) {
        node.setAttribute('data-tooltip', t(node.getAttribute('data-i18n-tooltip')));
    });
    root.querySelectorAll('[data-info-tip]').forEach(function (node) {
        node.outerHTML = window.InfoTip.html(t(node.getAttribute('data-info-tip')));
    });
    // tipHtml 조각 — 번역 파일의 신뢰된 markup(<b>·<br>)을 담은 문장.
    root.querySelectorAll('[data-info-tip-html]').forEach(function (node) {
        node.outerHTML = window.InfoTip.htmlRaw(t(node.getAttribute('data-info-tip-html')));
    });
}
