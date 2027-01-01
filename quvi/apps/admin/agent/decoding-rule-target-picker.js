/**
 * Decoding Rule 편집 창의 대상 고르기 — Semantic Column 후보를 테이블별로 묶고, 이름뿐 아니라 label·설명·Physical 이름으로도
 * 찾게 한다. 테이블이 많은 Universe 에서 이름을 외워 치지 않아도 고를 수 있게 하려는 것이다.
 *
 * 칸 자체는 formModal 의 static 칸이고(`targetButtonHtml`), 고른 값은 그 안의 숨은 input(`data-field`)이 쥔다 — formModal 이
 * 다른 칸처럼 읽는다. static 칸은 창의 어느 칸이 바뀌어도 다시 그려지므로 고르기 창은 그 칸 밖, overlay 에 띄운다.
 */
import { esc } from '../shared/ops-common.js';

// 한 번에 그리는 column 줄 — 넘으면 검색어를 좁히라고 한다. 수천 줄을 그리면 치는 동안 창이 멈춘다.
const MAX_ROWS = 300;
const TEXT_TYPE = /char|text|string|clob/i;

const norm = s => String(s || '').toLowerCase();

// label 이 column 이름과 같으면(채우지 않은 label) 이름을 두 번 세우지 않는다.
const labelOf = (c, column) => c.label && c.label !== column ? c.label : '';

function tableOf(c) {
    const name = String(c.semanticName || '');
    const dot = name.indexOf('.');
    return dot < 0 ? name : name.slice(0, dot);
}

function columnOf(c) {
    const name = String(c.semanticName || '');
    const dot = name.indexOf('.');
    return dot < 0 ? name : name.slice(dot + 1);
}

function mark(text, q) {
    const s = esc(text || '');
    if (!q) return s;
    const i = norm(text).indexOf(q);
    if (i < 0) return s;
    const raw = String(text);
    return esc(raw.slice(0, i)) + '<mark>' + esc(raw.slice(i, i + q.length)) + '</mark>' + esc(raw.slice(i + q.length));
}

/**
 * 칸 — 고른 column 을 두 줄(label·column / 테이블)로 보이고, 숨은 input 이 값을 쥔다.
 *
 * @param fieldKey  formModal 이 읽을 칸 이름
 * @param text      지금 값(semantic `table.column`)
 * @param candidate 그 값의 후보. 없으면 값만 보인다(이 Version 에 싣는 column 이 없는 규칙)
 */
export function targetButtonHtml(fieldKey, text, candidate, placeholder) {
    const hidden = `<input type="hidden" data-field="${esc(fieldKey)}" value="${esc(text || '')}">`;
    let body;
    if (candidate) {
        const label = labelOf(candidate, columnOf(candidate));
        body = `<span class="dr-pick__l1"><strong>${esc(label || columnOf(candidate))}</strong>${label ? `<code>${esc(columnOf(candidate))}</code>` : ''}</span>
            <span class="dr-pick__l2"><code>${esc(tableOf(candidate))}</code>${candidate.tableDescription
                ? ' · ' + esc(firstLine(candidate.tableDescription)) : ''}</span>`;
    } else if (text) {
        body = `<span class="dr-pick__l1"><code>${esc(text)}</code></span>`;
    } else {
        body = `<span class="dr-pick__placeholder">${esc(placeholder)}</span>`;
    }
    const title = candidate ? candidate.physicalName + (candidate.description ? '\n' + candidate.description : '') : '';
    return `${hidden}<button type="button" class="dr-pick" data-dr-pick aria-haspopup="listbox"${title ? ` title="${esc(title)}"` : ''}>${body}</button>`;
}

function firstLine(text) {
    return String(text || '').split(/\r?\n/)[0];
}

/**
 * 창이 붙은 뒤 한 번 부른다. 칸을 누르면 고르기 창이 열리고, 고르면 숨은 input 에 값을 넣고 change 를 올린다.
 *
 * @param opts.candidates 후보(`semanticName`·`physicalName`·`label`·`type`·`description`·`tableDescription`)
 * @param opts.isTaken    이미 규칙이 있는 후보인가 — 흐리게 서고 고르지 못한다
 */
export function mountTargetPicker(overlay, { fieldKey, candidates, isTaken }) {
    const state = { open: false, q: '', textOnly: false, expanded: new Set(), cursor: 0, pop: null };
    const items = candidates.map(c => ({ c, table: tableOf(c), column: columnOf(c), taken: !!isTaken(c) }));

    const anchor = () => overlay.querySelector('[data-dr-pick]');
    const hidden = () => overlay.querySelector(`input[type="hidden"][data-field="${CSS.escape(fieldKey)}"]`);

    function matchOf(it, q) {
        if (!q) return { hit: true, score: 0, why: '' };
        const name = norm(it.column).includes(q) || norm(it.c.label).includes(q);
        const desc = norm(it.c.description).includes(q);
        const table = norm(it.table).includes(q) || norm(it.c.tableDescription).includes(q);
        const phys = norm(it.c.physicalName).includes(q);
        const why = name ? '' : desc ? 'description' : table ? '' : phys ? 'physical' : '';
        return { hit: name || desc || table || phys, score: name ? 0 : desc ? 1 : table ? 2 : 3, why, table };
    }

    function visible() {
        const q = norm(state.q.trim());
        const out = [];
        for (const it of items) {
            if (state.textOnly && !TEXT_TYPE.test(it.c.type || '')) continue;
            const m = matchOf(it, q);
            if (m.hit) out.push(Object.assign({ m }, it));
        }
        // 이름이 맞은 column 이 위로 — Enter 는 맨 위를 고른다.
        if (q) out.sort((a, b) => a.m.score - b.m.score);
        return out;
    }

    function bodyHtml() {
        const q = norm(state.q.trim());
        const rows = visible();
        if (!rows.length) {
            return `<div class="dr-pop__empty">${esc(q ? I18n.t('curation.dr.pick.noMatch', state.q.trim()) : I18n.t('curation.dr.pick.none'))}</div>`;
        }
        const groups = [];
        const byTable = new Map();
        rows.forEach(r => {
            let g = byTable.get(r.table);
            if (!g) { g = { table: r.table, desc: r.c.tableDescription, rows: [] }; byTable.set(r.table, g); groups.push(g); }
            g.rows.push(r);
        });
        let shown = 0;
        let pickable = 0;
        const html = groups.map(g => {
            const open = !!q || state.expanded.has(g.table);
            const descHit = q && norm(g.desc).includes(q);
            const head = `<button type="button" class="dr-pop__group${open ? ' dr-pop__group--open' : ''}" data-pick-group="${esc(g.table)}"${q ? ' tabindex="-1"' : ''}>
                <span class="dr-pop__caret" aria-hidden="true">▸</span><code class="dr-pop__table">${mark(g.table, q)}</code>
                <span class="dr-pop__table-desc">${g.desc ? mark(firstLine(g.desc), q) : ''}</span>
                <span class="dr-pop__count">${g.rows.length}</span></button>`
                + (descHit && open ? `<div class="dr-pop__why dr-pop__why--table">${esc(I18n.t('curation.dr.pick.why.tableDescription'))}</div>` : '');
            if (!open || shown >= MAX_ROWS) return head;
            const rowsHtml = g.rows.slice(0, Math.max(0, MAX_ROWS - shown)).map(r => {
                shown++;
                const i = r.taken ? -1 : pickable++;
                const why = r.m.why ? `<span class="dr-pop__why">${esc(I18n.t('curation.dr.pick.why.' + r.m.why))}</span>` : '';
                const label = labelOf(r.c, r.column);
                return `<div class="dr-pop__row${r.taken ? ' dr-pop__row--taken' : ''}${q && i === state.cursor ? ' dr-pop__row--cursor' : ''}" role="option"
                        ${r.taken ? 'aria-disabled="true"' : `data-pick-value="${esc(r.c.semanticName)}" data-pick-index="${i}"`}>
                    <span class="dr-pop__name"><strong>${mark(label || r.column, q)}</strong>${label ? `<code>${mark(r.column, q)}</code>` : ''}${why}</span>
                    <span class="dr-pop__type">${esc(r.taken ? I18n.t('curation.dr.pick.taken') : (r.c.type || ''))}</span>
                    ${r.c.description ? `<span class="dr-pop__desc">${mark(firstLine(r.c.description), q)}</span>` : ''}
                </div>`;
            }).join('');
            return head + rowsHtml;
        }).join('');
        const more = rows.length > shown && groups.some(g => q || state.expanded.has(g.table))
            ? `<div class="dr-pop__empty">${esc(I18n.t('curation.dr.pick.more', rows.length - shown))}</div>` : '';
        return html + more;
    }

    function countText() {
        const rows = visible();
        return I18n.t('curation.dr.pick.count', new Set(rows.map(r => r.table)).size, rows.length);
    }

    function paint() {
        if (!state.pop) return;
        state.pop.querySelector('[data-pick-body]').innerHTML = bodyHtml();
        state.pop.querySelector('[data-pick-count]').textContent = countText();
        const cur = state.pop.querySelector('.dr-pop__row--cursor');
        if (cur) cur.scrollIntoView({ block: 'nearest' });
    }

    function place() {
        const a = anchor();
        if (!state.pop || !a) return;
        const r = a.getBoundingClientRect();
        const width = Math.max(r.width, Math.min(560, window.innerWidth - r.left - 16));
        state.pop.style.left = r.left + 'px';
        state.pop.style.width = width + 'px';
        const below = window.innerHeight - r.bottom - 12;
        // 아래가 좁으면 위로 연다 — 창 아래쪽 칸에서 목록이 화면 밖으로 잘리지 않게.
        if (below < 280 && r.top > below) {
            state.pop.style.top = '';
            state.pop.style.bottom = (window.innerHeight - r.top + 6) + 'px';
            state.pop.style.maxHeight = Math.min(480, r.top - 16) + 'px';
        } else {
            state.pop.style.bottom = '';
            state.pop.style.top = (r.bottom + 6) + 'px';
            state.pop.style.maxHeight = Math.min(480, below) + 'px';
        }
    }

    function open() {
        if (state.open) return;
        state.open = true;
        state.q = '';
        state.cursor = 0;
        // 고른 것이 있으면 그 테이블을 펼친 채 연다.
        const chosen = items.find(it => it.c.semanticName === (hidden() || {}).value);
        if (chosen) state.expanded.add(chosen.table);
        const pop = document.createElement('div');
        pop.className = 'dr-pop';
        pop.setAttribute('role', 'dialog');
        pop.innerHTML = `
            <div class="dr-pop__search"><input type="search" class="settings-input" data-pick-q autocomplete="off"
                placeholder="${esc(I18n.t('curation.dr.pick.search'))}" aria-label="${esc(I18n.t('curation.dr.pick.search'))}"></div>
            <div class="dr-pop__filters"><button type="button" class="dr-pop__chip" data-pick-text aria-pressed="false">${esc(I18n.t('curation.dr.pick.textOnly'))}</button></div>
            <div class="dr-pop__body" role="listbox" data-pick-body></div>
            <div class="dr-pop__foot"><span>${esc(I18n.t('curation.dr.pick.keys'))}</span><span data-pick-count></span></div>`;
        overlay.appendChild(pop);
        state.pop = pop;
        // 고르기 창 안의 입력은 창의 칸이 아니다 — formModal 의 다시 그리기·Enter 저장·Esc 닫기에 닿지 않게 여기서 멈춘다.
        ['input', 'change'].forEach(t => pop.addEventListener(t, ev => {
            ev.stopPropagation();
            if (t === 'input' && ev.target.matches('[data-pick-q]')) {
                state.q = ev.target.value;
                state.cursor = 0;
                paint();
            }
        }));
        pop.addEventListener('keydown', onKey);
        pop.addEventListener('click', onClick);
        anchor().classList.add('dr-pick--open');
        paint();
        place();
        pop.querySelector('[data-pick-q]').focus();
    }

    function close(refocus) {
        if (!state.open) return;
        state.open = false;
        if (state.pop) state.pop.remove();
        state.pop = null;
        const a = anchor();
        if (a) {
            a.classList.remove('dr-pick--open');
            if (refocus) a.focus();
        }
    }

    function choose(value) {
        const input = hidden();
        close(false);
        if (!input) return;
        input.value = value;
        input.dispatchEvent(new Event('change', { bubbles: true }));
        const a = anchor();
        if (a) a.focus();
    }

    function onKey(ev) {
        if (ev.key === 'Escape') {
            ev.preventDefault();
            ev.stopPropagation();
            close(true);
            return;
        }
        if (!ev.target.matches('[data-pick-q]')) return;
        const count = state.pop.querySelectorAll('[data-pick-index]').length;
        if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') {
            ev.preventDefault();
            if (!state.q.trim() || !count) return;
            state.cursor = Math.max(0, Math.min(count - 1, state.cursor + (ev.key === 'ArrowDown' ? 1 : -1)));
            paint();
        } else if (ev.key === 'Enter') {
            ev.preventDefault();
            const row = state.pop.querySelector('.dr-pop__row--cursor[data-pick-value]');
            if (row) choose(row.getAttribute('data-pick-value'));
        }
    }

    function onClick(ev) {
        const text = ev.target.closest('[data-pick-text]');
        if (text) {
            state.textOnly = !state.textOnly;
            text.setAttribute('aria-pressed', String(state.textOnly));
            text.classList.toggle('dr-pop__chip--on', state.textOnly);
            state.cursor = 0;
            paint();
            return;
        }
        const group = ev.target.closest('[data-pick-group]');
        if (group) {
            if (state.q.trim()) return;
            const t = group.getAttribute('data-pick-group');
            if (state.expanded.has(t)) state.expanded.delete(t); else state.expanded.add(t);
            paint();
            // 다시 그리면 누른 머리가 사라져 포커스가 창 밖으로 떨어진다 — Esc·↑↓ 가 계속 듣게 검색칸으로 돌려 둔다.
            state.pop.querySelector('[data-pick-q]').focus();
            return;
        }
        const row = ev.target.closest('[data-pick-value]');
        if (row) choose(row.getAttribute('data-pick-value'));
    }

    overlay.addEventListener('click', ev => {
        if (ev.target.closest('[data-dr-pick]')) {
            if (state.open) close(true); else open();
        }
    });
    overlay.addEventListener('keydown', ev => {
        if (state.open && ev.key === 'Escape' && !ev.defaultPrevented) {
            ev.preventDefault();
            ev.stopPropagation();
            close(true);
        }
    }, true);
    overlay.addEventListener('mousedown', ev => {
        if (state.open && !ev.target.closest('.dr-pop') && !ev.target.closest('[data-dr-pick]')) close(false);
    });
    // 폼 열이 스크롤하면 칸이 움직인다 — 창이 칸을 따라간다.
    overlay.addEventListener('scroll', place, true);
    window.addEventListener('resize', place);
    return { close: () => close(false) };
}
