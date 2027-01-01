// web_quvi common/dom-utils.js 가운데 이스케이프와 사람 이름 — 이스케이프의 본문은 escape.js 하나다. 클립보드 복사(copyToClipboard)는
// shared/code-copy.js 에 있다.
window.DOMUtils = {
    escapeHtml(text) {
        return QuviEscape.escapeHtml(text);
    },
    personHtml(userId, name) {
        if (!userId) return '';
        return name && name !== userId
            ? `<span class="person" data-tooltip="${DOMUtils.escapeHtml(userId)}">${DOMUtils.escapeHtml(name)}</span>`
            : DOMUtils.escapeHtml(userId);
    }
};
