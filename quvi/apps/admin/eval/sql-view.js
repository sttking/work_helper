/**
 * Eval Case 페이지의 읽기 전용 SQL 칸 — web_quvi 가 띄우던 읽기 전용 Monaco(`shared/fragments/code-editor` + MonacoEditorWrapper)의 자리.
 * 앱은 Monaco 를 싣지 않으므로(번들 크기·`worker-src 'none'`) 탐색기의 SQL 칸과 같은 토크나이저(SgSqlHighlight)로 칠한 `<pre>` 다.
 * 편집기 레지스트리(`window.editors`)와 같은 이름의 손잡이(getValue·applySemanticTokenHighlights·clearSemanticHighlights)를 두어,
 * Semantic Layer 참조 색(eval-sl-references.js)이 web_quvi 와 같은 말로 칠한다.
 *
 * 계약: 칸의 markup 은 {@link sqlBoxMarkup} 으로만 그리고 글은 그 곁의 `{id}-data`/`…-data-…` textarea 에 둔다 — {@link mount} 가
 * 읽어 칠한다. 칸을 갈아 끼우면 다시 mount 한다(옛 칸의 손잡이는 {@link viewOf} 가 버린다).
 */

const views = new Map();

// Monaco findMatches 의 낱말 경계 — 영문·숫자·밑줄·한글은 낱말 글자다.
const WORD_SEP = ' \t\n\r`~!@#$%^&*()-=+[{]}\\|;:\'",.<>/?';

/** web_quvi code-editor 조각의 자리 — 바깥 상자의 id 는 `{id}Container`(참조 범례가 그 앞에 선다). */
export function sqlBoxMarkup(id, height) {
    const e = DOMUtils.escapeHtml;
    return '<div id="' + e(id) + 'Container" class="eval__sql-box"' + (height ? ' style="height: ' + e(height) + ';"' : '') + '>'
        + '<pre id="' + e(id) + '" class="sg-sql eval__sql-code"></pre></div>';
}

// 문자열·주석 자리 — 그 안의 같은 낱말은 칠하지 않는다(값에 든 같은 낱말). Monaco 의 SQL 토큰과 같은 셋: '…'·--·/* */.
function excludedSpans(text) {
    const out = [];
    let i = 0;
    while (i < text.length) {
        const c = text[i];
        if (c === "'") {
            let j = i + 1;
            while (j < text.length && !(text[j] === "'" && text[j + 1] !== "'")) j += text[j] === "'" ? 2 : 1;
            out.push([i, j + 1]);
            i = j + 1;
        } else if (c === '-' && text[i + 1] === '-') {
            const end = text.indexOf('\n', i);
            out.push([i, end < 0 ? text.length : end]);
            i = end < 0 ? text.length : end;
        } else if (c === '/' && text[i + 1] === '*') {
            const end = text.indexOf('*/', i + 2);
            out.push([i, end < 0 ? text.length : end + 2]);
            i = end < 0 ? text.length : end + 2;
        } else {
            i++;
        }
    }
    return out;
}

function isSep(ch) {
    return ch === undefined || WORD_SEP.indexOf(ch) >= 0;
}

/** 칠할 자리들 — 대소문자를 가리지 않는 낱말 하나(Monaco findMatches 처럼). 한 자리가 여러 spec 에 걸리면 먼저 온 spec 이 이긴다. */
export function markRanges(text, specs) {
    const lower = text.toLowerCase();
    const excluded = excludedSpans(text);
    const inExcluded = (at) => excluded.some(([s, e]) => at >= s && at < e);
    const taken = [];
    const overlaps = (s, e) => taken.some(r => s < r.end && e > r.start);
    (specs || []).forEach(spec => {
        if (!spec || !spec.names) return;
        spec.names.forEach(rawName => {
            if (!rawName) return;
            const needle = String(rawName).toLowerCase();
            let at = lower.indexOf(needle);
            while (at >= 0) {
                const end = at + needle.length;
                const bounded = (isSep(text[at - 1]) || isSep(text[at])) && (isSep(text[end]) || isSep(text[end - 1]));
                if (bounded && (spec.inStrings || !inExcluded(at)) && !overlaps(at, end)) {
                    const title = spec.hoverText || (spec.hoverPrefix ? spec.hoverPrefix + rawName : null);
                    taken.push({ start: at, end: end, className: spec.className, title: title });
                }
                at = lower.indexOf(needle, at + 1);
            }
        });
    });
    return taken.sort((a, b) => a.start - b.start);
}

function openTag(range) {
    return '<span class="' + DOMUtils.escapeHtml(range.className) + '"'
        + (range.title ? ' title="' + DOMUtils.escapeHtml(range.title) + '"' : '') + '>';
}

/**
 * 칠한 HTML 위에 자리 표시를 얹는다 — HTML 의 글자 자리(entity 는 한 글자)를 원문의 자리로 세며 span 을 연다. 표시가 칠하기 span 의
 * 경계를 넘으면 그 경계에서 닫고 다시 연다(태그가 엇갈리지 않게).
 */
export function markHtml(html, ranges) {
    if (!ranges.length) return html;
    let out = '';
    let pos = 0;
    let i = 0;
    let r = 0;
    let open = null;
    while (i <= html.length) {
        if (open && pos === open.end) { out += '</span>'; open = null; r++; continue; }
        if (!open && r < ranges.length && pos === ranges[r].start) { out += openTag(ranges[r]); open = ranges[r]; continue; }
        if (i === html.length) break;
        const c = html[i];
        if (c === '<') {
            const j = html.indexOf('>', i);
            const tag = html.slice(i, j + 1);
            out += open ? '</span>' + tag + openTag(open) : tag;
            i = j + 1;
            continue;
        }
        if (c === '&') {
            const j = html.indexOf(';', i);
            out += html.slice(i, j + 1);
            i = j + 1;
        } else {
            out += c;
            i++;
        }
        pos++;
    }
    if (open) out += '</span>';
    return out;
}

function highlighted(text) {
    return window.SgSqlHighlight ? window.SgSqlHighlight.toHtml(text) : DOMUtils.escapeHtml(text);
}

function SqlView(el, text) {
    this.el = el;
    this.text = text || '';
    this.specs = null;
    this.render();
}

SqlView.prototype.render = function () {
    const html = highlighted(this.text);
    this.el.innerHTML = this.specs ? markHtml(html, markRanges(this.text, this.specs)) : html;
};
SqlView.prototype.getValue = function () { return this.text; };
SqlView.prototype.setValue = function (text) { this.text = text || ''; this.render(); };
SqlView.prototype.applySemanticTokenHighlights = function (specs) {
    this.specs = specs && specs.length ? specs : null;
    this.render();
};
SqlView.prototype.clearSemanticHighlights = function () {
    this.specs = null;
    this.render();
};

/** 칸 `id` 에 `dataId` 의 글을 칠해 단다. 칸이 없으면 null. */
export function mount(id, dataId) {
    const el = document.getElementById(id);
    if (!el) return null;
    const data = dataId ? document.getElementById(dataId) : null;
    const text = data ? String(data.value || data.textContent || '').trim() : '';
    const view = new SqlView(el, text);
    views.set(id, view);
    return view;
}

/** 지금 문서에 선 칸의 손잡이 — 칸이 갈렸거나 없으면 null. */
export function viewOf(id) {
    const view = views.get(id);
    if (!view) return null;
    if (document.getElementById(id) !== view.el) { views.delete(id); return null; }
    return view;
}
