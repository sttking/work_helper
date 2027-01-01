/**
 * web_quvi common/code-field.js 의 colorizeCode·colorizeHtml 과 같은 이름·같은 계약. web_quvi 는 Monaco 의 colorize 로 칠했고, 앱은
 * Monaco 를 싣지 않으므로(번들 크기·`worker-src 'none'`) SQL 은 탐색기의 SQL 칸과 같은 가벼운 토크나이저(SgSqlHighlight)로 칠하고
 * JSON 은 글자 그대로 둔다.
 */

function sqlHtml(text) {
    return window.SgSqlHighlight ? window.SgSqlHighlight.toHtml(text) : null;
}

/** node 의 글을 칠한다. 칠할 수 없는 언어면 글자 그대로 둔다. */
export function colorizeCode(node, text, language) {
    var html = language === 'sql' ? sqlHtml(text) : null;
    if (html != null) node.innerHTML = html;
    return Promise.resolve();
}

/**
 * 칠한 HTML — 줄 끝마다 `<br/>` 이 붙는다(web_quvi 와 같은 꼴). 칠할 수 없는 언어면 거절한다 — 부른 쪽이 글자 그대로 둔다.
 * 여러 줄 주석은 줄마다 따로 칠해 줄 경계에서 끊긴다(토크나이저는 줄 단위로 부른다).
 */
export function colorizeHtml(text, language) {
    if (language !== 'sql' || !window.SgSqlHighlight) return Promise.reject(new Error('no colorizer for ' + language));
    return Promise.resolve(String(text).split('\n').map(function (line) { return sqlHtml(line) + '<br/>'; }).join(''));
}

// ── Agent 화면의 본문 칸 — web_quvi 의 lineCount·prettyJson·restoreJson·mountCode 와 같은 이름·같은 계약 ──

// web_quvi 의 칸과 같은 높이 셈(줄 높이 19px, 위아래 16px, 6~30줄).
var LINE_PX = 19;
var PADDING_PX = 16;
var MIN_LINES = 6;
var MAX_LINES = 30;

export function lineCount(text) {
    return text ? String(text).split('\n').length : 0;
}

/**
 * JSON 이면 들여 써서 펼친다. `compact` 는 원래 한 줄이었는가 — 저장할 때 원래 꼴로 되돌릴 근거다(tool parameters 는 매 호출 모델에게
 * 그대로 실리므로, 보기 좋게 펼친 공백을 그대로 저장하면 그만큼 token 이 는다).
 */
export function prettyJson(text) {
    var raw = text == null ? '' : String(text);
    try {
        return { text: JSON.stringify(JSON.parse(raw), null, 2), compact: raw.indexOf('\n') < 0 };
    } catch (e) {
        return { text: raw, compact: false };
    }
}

/** {@link prettyJson} 으로 펼친 것을 원래 꼴로. JSON 이 아니게 고쳤으면 그대로 둔다 — 거부는 quvi-data 가 한다. */
export function restoreJson(text, compact) {
    if (!compact) return text;
    try {
        return JSON.stringify(JSON.parse(text));
    } catch (e) {
        return text;
    }
}

/**
 * `host` 안에 본문 칸을 세운다. 앱은 Monaco 를 싣지 않는다 — web_quvi 가 편집기를 못 띄웠을 때 그 자리에 세우던 맨 textarea 다.
 * → { value, setValue, focus, dispose }
 */
export function mountCode(host, opts) {
    var o = opts || {};
    var value = o.value == null ? '' : String(o.value);
    var lines = Math.min(o.maxLines || MAX_LINES, Math.max(o.minLines || MIN_LINES, lineCount(value)));
    host.classList.add('code-field');
    host.style.height = (lines * LINE_PX + PADDING_PX) + 'px';
    var area = document.createElement('textarea');
    area.className = 'form__input code-field__fallback';
    area.value = value;
    area.readOnly = !!o.readOnly;
    area.spellcheck = false;
    // 카드와 폼은 칸의 change 로 고친 표시를 다시 그린다 — 치는 동안에도 따라가게 input 을 change 로 넘긴다(web_quvi 의 Monaco 칸과 같다).
    if (!o.readOnly) area.addEventListener('input', function () { host.dispatchEvent(new Event('change', { bubbles: true })); });
    host.appendChild(area);
    return {
        value: function () { return area.value; },
        setValue: function (text) { area.value = text == null ? '' : String(text); },
        focus: function () { area.focus(); },
        dispose: function () { area.remove(); }
    };
}
