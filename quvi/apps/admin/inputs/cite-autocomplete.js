// web_quvi semantic-layer/inputs/cite-autocomplete.js 의 사본.
/**
 * [[인용]] 자동완성 — textarea 에서 `[[` 뒤를 치면 후보가 caret 아래에 뜨고, 고르면 `[[이름]]` 으로 닫힌다.
 * 후보는 부르는 쪽이 준다(`source()` → `[{ name, badge, kind }]`) — 이 모듈은 무엇이 인용할 수 있는 것인지 모른다.
 */

var DATA_KEY = '__citeAC';
var MAX_SHOW = 30;
var OPEN_RE = /\[\[([^\[\]\r\n]*)$/;

// caret 의 화면 좌표 — 같은 글꼴·폭의 거울 div 에 caret 앞까지를 붓고 끝에 표지를 세워 그 자리를 잰다.
var MIRROR_PROPS = ['boxSizing', 'width', 'borderTopWidth', 'borderRightWidth', 'borderBottomWidth', 'borderLeftWidth',
    'paddingTop', 'paddingRight', 'paddingBottom', 'paddingLeft', 'fontStyle', 'fontVariant', 'fontWeight', 'fontSize',
    'lineHeight', 'fontFamily', 'textAlign', 'textTransform', 'textIndent', 'letterSpacing', 'wordSpacing', 'tabSize'];

function caretPoint(textarea, index) {
    var style = window.getComputedStyle(textarea);
    var mirror = document.createElement('div');
    MIRROR_PROPS.forEach(function (p) { mirror.style[p] = style[p]; });
    mirror.style.position = 'absolute';
    mirror.style.visibility = 'hidden';
    mirror.style.whiteSpace = 'pre-wrap';
    mirror.style.overflowWrap = 'break-word';
    mirror.style.top = '0';
    mirror.style.left = '-9999px';
    mirror.textContent = textarea.value.slice(0, index);
    var mark = document.createElement('span');
    mark.textContent = '​';
    mirror.appendChild(mark);
    document.body.appendChild(mirror);
    var lineHeight = parseFloat(style.lineHeight) || parseFloat(style.fontSize) * 1.4 || 18;
    var point = { left: mark.offsetLeft, top: mark.offsetTop + lineHeight };
    document.body.removeChild(mirror);
    var rect = textarea.getBoundingClientRect();
    return {
        left: rect.left + window.scrollX + point.left - textarea.scrollLeft,
        top: rect.top + window.scrollY + Math.min(point.top - textarea.scrollTop, textarea.clientHeight) + 2
    };
}

function lower(s) { return s == null ? '' : String(s).toLowerCase(); }

function filterItems(items, query) {
    var q = lower(query).trim();
    if (!q) return items;
    var starts = [], contains = [];
    items.forEach(function (it) {
        var n = lower(it.name);
        if (n.indexOf(q) === 0) starts.push(it);
        else if (n.indexOf(q) >= 0) contains.push(it);
    });
    return starts.concat(contains);
}

export const CiteAutocomplete = {
    /**
     * @param textarea 붙일 칸
     * @param source   () => 후보 배열. 열 때마다 부른다 — 편집 중에 후보가 바뀌어도(받는 중이던 Semantic Column) 따라간다.
     */
    attach: function (textarea, source) {
        if (!textarea) return;
        this.detach(textarea);
        var dd = null, shown = [], active = 0, open = null;

        function hide() {
            if (dd && dd.parentNode) dd.parentNode.removeChild(dd);
            dd = null; shown = []; open = null;
        }

        function paint() {
            dd.innerHTML = '';
            shown.slice(0, MAX_SHOW).forEach(function (item, i) {
                var row = document.createElement('div');
                row.className = 'sg-col-dropdown-item' + (i === active ? ' sg-col-dropdown-item--active' : '');
                row.setAttribute('data-index', String(i));
                var name = document.createElement('span');
                name.className = 'sg-col-dropdown-name';
                name.textContent = item.name;
                row.appendChild(name);
                var badge = document.createElement('span');
                badge.className = item.kind === 'expression' ? 'sg-col-dropdown-badge sg-col-dropdown-badge--expr'
                    : item.kind === 'column' ? 'sg-col-dropdown-badge sg-col-dropdown-badge--column' : 'sg-col-dropdown-badge';
                badge.textContent = item.badge || '';
                row.appendChild(badge);
                row.addEventListener('mousedown', function (e) { e.preventDefault(); pick(item); });
                dd.appendChild(row);
            });
            if (shown.length > MAX_SHOW) {
                var more = document.createElement('div');
                more.className = 'sg-col-dropdown-item';
                more.textContent = I18n.t('semantic_layer.autocomplete.more', shown.length - MAX_SHOW);
                dd.appendChild(more);
            }
            var rows = dd.querySelectorAll('[data-index]');
            if (rows[active]) rows[active].scrollIntoView({ block: 'nearest' });
        }

        function refresh() {
            var caret = textarea.selectionStart;
            if (caret == null || caret !== textarea.selectionEnd) { hide(); return; }
            var m = OPEN_RE.exec(textarea.value.slice(0, caret));
            if (!m) { hide(); return; }
            shown = filterItems(source() || [], m[1]);
            if (!shown.length) { hide(); return; }
            open = { start: caret - m[1].length, end: caret };
            active = 0;
            if (!dd) {
                dd = document.createElement('div');
                dd.className = 'sg-col-dropdown';
                document.body.appendChild(dd);
            }
            var at = caretPoint(textarea, open.start);
            dd.style.left = at.left + 'px';
            dd.style.top = at.top + 'px';
            dd.style.width = '360px';
            paint();
        }

        function pick(item) {
            if (!open) return;
            var v = textarea.value;
            // 이미 닫는 괄호가 붙어 있으면(고쳐 쓰는 중) 그것을 다시 쓰지 않는다.
            var tail = v.slice(open.end);
            var close = tail.indexOf(']]') === 0 ? '' : ']]';
            textarea.value = v.slice(0, open.start) + item.name + close + tail;
            var caret = open.start + item.name.length + 2;
            textarea.setSelectionRange(caret, caret);
            hide();
            textarea.dispatchEvent(new Event('input', { bubbles: true }));
            textarea.focus();
        }

        function onKeydown(e) {
            if (!dd) return;
            var n = Math.min(shown.length, MAX_SHOW);
            if (e.key === 'ArrowDown') { e.preventDefault(); active = (active + 1) % n; paint(); }
            else if (e.key === 'ArrowUp') { e.preventDefault(); active = (active - 1 + n) % n; paint(); }
            else if (e.key === 'Enter' || e.key === 'Tab') { e.preventDefault(); pick(shown[active]); }
            else if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); hide(); }
        }
        function onInput() { refresh(); }
        function onClick() { refresh(); }
        function onBlur() { setTimeout(hide, 150); }

        textarea.addEventListener('keydown', onKeydown);
        textarea.addEventListener('input', onInput);
        textarea.addEventListener('click', onClick);
        textarea.addEventListener('blur', onBlur);
        textarea[DATA_KEY] = { hide: hide, listeners: { keydown: onKeydown, input: onInput, click: onClick, blur: onBlur } };
    },

    detach: function (textarea) {
        var ac = textarea && textarea[DATA_KEY];
        if (!ac) return;
        ac.hide();
        Object.keys(ac.listeners).forEach(function (k) { textarea.removeEventListener(k, ac.listeners[k]); });
        delete textarea[DATA_KEY];
    }
};
