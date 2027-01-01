/**
 * HTML 이스케이프의 유일한 본문 — 텍스트와 속성값(attr="…"·attr='…') 자리 모두에 쓰므로 따옴표까지 바꾼다.
 * 로그인 전 화면도 쓰므로 다른 스크립트에 기대지 않고, 모든 셸이 i18n 조각에서 가장 먼저 싣는다. 이 규칙을 고칠 곳은 여기 하나다.
 *
 * <p>⚠️ onclick="f('…')" 같은 inline JS 문자열 안은 이것으로 못 막는다(속성값이 먼저 풀린다) — data-* 로 넘긴다.
 */
(function () {
    'use strict';

    function escapeHtml(text) {
        if (text == null) return '';
        return String(text)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    globalThis.QuviEscape = { escapeHtml: escapeHtml };
})();
