// web_quvi js/trace/json-tree.js 의 사본.
// Trace 의 JSON 을 접히는 나무로 그린다 — DOM 에는 펼친 곳만 선다. 통째로 칠해 그리면 수십만 자짜리 node state 에서
// token span 이 수만 개라 판을 여는 순간 레이아웃이 몇 초씩 멈췄다. 처음엔 위에서부터 OPEN_BUDGET 줄 안에 드는 만큼 펼치므로
// 작은 JSON 은 전부 펼친 채로 보이고, 큰 JSON 은 위쪽 몇 단만 펼치고 나머지는 접힌 채 개수만 보인다.

const OPEN_BUDGET = 2000;  // 한 번에 펼쳐 그리는 줄 수 — 처음 그릴 때와 접힌 곳을 펼칠 때 같다
const CHUNK = 100;         // 한 container 의 자식을 한 번에 그리는 개수, 나머지는 [더 보기]
const STRING_CUT = 10_000; // 문자열 값을 처음 보이는 길이, 나머지는 [나머지 보기]

const isContainer = (v) => v !== null && typeof v === 'object';
const entriesOf = (v) => (Array.isArray(v) ? v.map((x, i) => [i, x]) : Object.entries(v));

// 문자열 값 안의 줄바꿈(\n)은 실제 줄로 펼친다 — node state·output 에 실린 prompt·SQL 이 한 줄로 늘어서면 못 읽는다.
// 이스케이프된 역슬래시(\\)는 건너뛰어 원문의 글자 '\n' 은 그대로 둔다.
function quoted(s) {
    return JSON.stringify(s).replace(/\\(\\|n)/g, (m, c) => (c === 'n' ? '\n' : m));
}

// 펼칠 container 들 — seeds 부터 너비 우선으로, 각자 처음 그릴 자식 수의 합이 budget 안에 드는 데까지.
// force 면 첫 seed 는 budget 을 넘어도 연다(사람이 누른 그 하나).
function openPlan(seeds, force) {
    const open = new Set();
    const queue = seeds.filter(isContainer);
    let budget = OPEN_BUDGET;
    while (queue.length) {
        const v = queue.shift();
        const shown = Math.min(entriesOf(v).length, CHUNK);
        if (!(force && open.size === 0) && shown > budget) break;
        open.add(v);
        budget -= shown;
        for (const [, child] of entriesOf(v).slice(0, CHUNK)) if (isContainer(child)) queue.push(child);
    }
    return open;
}

function span(cls, text) {
    const s = document.createElement('span');
    s.className = cls;
    s.textContent = text;
    return s;
}

function button(cls, text) {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = cls;
    b.textContent = text;
    return b;
}

function scalar(v) {
    if (typeof v === 'string') {
        if (v.length <= STRING_CUT) return [span('hd-jt__str', quoted(v))];
        const head = span('hd-jt__str', quoted(v.slice(0, STRING_CUT)).slice(0, -1) + '…');
        const rest = button('hd-jt__more', I18n.t('trace.detail.json.restChars', v.length - STRING_CUT));
        rest._jt = { full: v, head };
        return [head, rest];
    }
    if (typeof v === 'number') return [span('hd-jt__num', String(v))];
    return [span('hd-jt__lit', String(v))];
}

function summary(v) {
    const n = entriesOf(v).length;
    return Array.isArray(v) ? I18n.t('trace.detail.json.items', n) : I18n.t('trace.detail.json.keys', n);
}

// key 가 null 이면 배열의 원소다.
function line(key, v, last, plan) {
    const comma = last ? '' : ',';
    const row = document.createElement('div');
    row.className = 'hd-jt__line';
    const toggle = isContainer(v) ? button('hd-jt__toggle', '▸') : null;
    if (toggle) row.append(toggle);
    if (key !== null) row.append(span('hd-jt__key', JSON.stringify(key)), ': ');
    if (!toggle) {
        row.append(...scalar(v), comma);
        return row;
    }
    const [open, close] = Array.isArray(v) ? ['[', ']'] : ['{', '}'];
    const node = document.createElement('div');
    toggle.setAttribute('aria-expanded', 'false');
    toggle.setAttribute('aria-label', I18n.t('trace.detail.json.toggle'));
    const folded = span('hd-jt__folded', `${open}…${close}${comma} `);
    folded.append(span('hd-jt__count', summary(v)));
    const opened = span('hd-jt__opened', open);
    opened.hidden = true;
    row.append(folded, opened);

    const body = document.createElement('div');
    body.className = 'hd-jt__body';
    body.hidden = true;
    const tail = document.createElement('div');
    tail.className = 'hd-jt__line';
    tail.hidden = true;
    tail.textContent = close + comma;
    node.append(row, body, tail);
    toggle._jt = { value: v, body, tail, folded, opened, drawn: 0 };
    if (plan.has(v)) expand(toggle, plan);
    return node;
}

// 자식을 CHUNK 개 더 그린다. 남은 게 있으면 끝에 [더 보기] 를 둔다. plan 이 없으면 이번에 그릴 자식들로 새로 세운다.
function drawMore(state, plan) {
    const entries = entriesOf(state.value);
    state.more?.remove();
    const end = Math.min(state.drawn + CHUNK, entries.length);
    plan ??= openPlan(entries.slice(state.drawn, end).map(([, c]) => c), false);
    for (let i = state.drawn; i < end; i++) {
        const [k, child] = entries[i];
        state.body.append(line(Array.isArray(state.value) ? null : k, child, i === entries.length - 1, plan));
    }
    state.drawn = end;
    state.more = null;
    if (end < entries.length) {
        state.more = button('hd-jt__more', I18n.t('trace.detail.json.more', entries.length - end));
        state.more._jt = { container: state };
        state.body.append(state.more);
    }
}

function expand(toggle, plan) {
    const s = toggle._jt;
    if (s.drawn === 0) drawMore(s, plan ?? openPlan([s.value], true));
    setOpen(toggle, true);
}

function setOpen(toggle, on) {
    const s = toggle._jt;
    toggle.setAttribute('aria-expanded', String(on));
    s.body.hidden = !on;
    s.tail.hidden = !on;
    s.folded.hidden = on;
    s.opened.hidden = !on;
}

function onClick(e) {
    const b = e.target.closest('.hd-jt__toggle, .hd-jt__more');
    if (!b || !b._jt) return;
    const s = b._jt;
    if (b.classList.contains('hd-jt__toggle')) {
        if (b.getAttribute('aria-expanded') === 'true') setOpen(b, false);
        else expand(b);
    } else if (s.container) {
        drawMore(s.container);
    } else {
        s.head.textContent = quoted(s.full);
        b.remove();
    }
}

/** {@code el} 의 내용을 {@code value} 의 나무로 바꾼다. 같은 el 에 다시 불러도 click 손잡이는 하나다. */
export function renderJsonTree(el, value) {
    el.textContent = '';
    if (isContainer(value)) el.append(line(null, value, true, openPlan([value], true)));
    else el.append(...scalar(value));
    if (!el._jtWired) {
        el._jtWired = true;
        el.addEventListener('click', onClick);
    }
}
