/**
 * 길이가 정해지지 않은 글을 칸·목록 줄에 넣는 공용 도우미 — 이스케이프, 자르는 클래스(shared-css/clip.css), 전문 `title` 을 한 번에
 * 만든다. admin 은 ops-common.js 의 {@code clipCell}, chat 은 이 {@code window.Clip.html} 을 그대로 쓴다.
 *
 * <p>글만 받는다 — 마크업(링크·칩)이 든 칸은 그 마크업을 직접 쓰고 긴 글 부분만 이것으로 감싼다.
 * 빈 값은 빈 문자열을 돌려준다(자리 표시는 부르는 쪽 몫).
 */
(function () {
    function esc(value) {
        return QuviEscape.escapeHtml(value);
    }

    /**
     * 한 줄로 자르고 전문은 `title` 로 보인다 — 줄 수를 고르는 길은 두지 않았다(칸마다 줄 수가 다르면 행 높이가 제각각이다).
     *
     * @param opts.title 전문 대신 달 글, false 면 `title` 을 달지 않는다
     * @param opts.tag 기본 span. 글 자체가 배경·패딩을 가진 요소(`code`)면 그 요소가 잘리게 그 태그를 준다 — 블록 span 을 그 안에
     *        넣으면 배경이 블록 안쪽에 안 칠해진다 / opts.className 그 요소에 더 달 클래스
     */
    function html(text, opts) {
        if (text == null || text === '') return '';
        var o = opts || {};
        var tag = o.tag === 'code' ? 'code' : 'span';
        var full = o.title === false ? null : (o.title != null ? o.title : text);
        return '<' + tag + ' class="clip' + (o.className ? ' ' + esc(o.className) : '') + '"'
            + (full != null && full !== '' ? ' title="' + esc(full) + '"' : '')
            + '>' + esc(text) + '</' + tag + '>';
    }

    window.Clip = { html: html, esc: esc };
})();
