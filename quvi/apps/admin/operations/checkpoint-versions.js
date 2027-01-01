/**
 * Resources Version — 정의를 바꾼 한 건이 한 줄이고, 줄은 날짜로 묶여 최신순으로 선다. 줄을 펴면 그 항목의 바꾸기 전·후가 서고, 지난 모습으로 되돌릴 수 있으면 그 자리에서
 * 되돌린다. "시점 보기" 가 하나 더 있다 — 그때 항목마다 무엇이 걸려 있었나. 펼친 기록에서 그 기록 직후의 시점 보기로 바로 간다.
 * 무엇이 보이는지(남의 Universe 의 항목)와 되돌릴 수 있는지는 quvi-data 가 정한다 — 여기서 다시 거르지 않는다.
 *
 * web_quvi operations/checkpoint-versions.js 의 사본. 다른 것은 다섯이다.
 *  - Resources 사슬만: Users Version 탭(users 사슬·그 주소 이벤트·IdP 안내)은 Users 화면이 앱에 없어 뺐다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소. 앱은 한 문서라 화면이 설 때마다 {@link ResourcesVersions.open} 이 새로 연 페이지처럼
 *    주소를 다시 읽는다.
 *  - 길: REST 대신 호스트를 거친 도구(core/resources-versions-api.js). 되돌리기 단추는 data-can-restore 대신 역할에서 읽는다.
 *  - 날짜 칸: 앱에는 달력 부품(flatpickr)이 없어 다른 앱 화면처럼 브라우저의 날짜 칸이다.
 *  - 변경 이력: 열로 나눈 표 대신 날짜 머리와 줄이라 정렬이 없다. 조건은 찾기 칸 하나·종류·기간이고, 고르면 바로 읽는다.
 */
import { guard, notify, esc, confirmAction, setQuery, instantOf } from '../shared/ops-common.js';
import '../shared/time-text.js';
import { frameLocation } from '../core/frame-history.js';
import { holdsAny } from '../core/roles.js';
import { GATES } from '../registry.js';
import { ResourcesVersionsAPI } from '../core/resources-versions-api.js';
import { itemName } from './version-item-name.js';
import { PERIOD_DAYS, parseLogAddress, logAddress, parsePointAddress, pointAddress } from './checkpoint-versions-address.js';
import { groupByKind, isWide } from './point-view-groups.js';

const GROUPS = ['universe', 'dbSource', 'pipeline', 'mcpServer', 'toolPolicy', 'guardrail', 'attributeMapping', 'apiKey'];
const PILL = {
    universe: 'green', dbSource: 'blue', pipeline: 'indigo', mcpServer: 'amber', toolPolicy: 'purple', guardrail: 'blue', attributeMapping: 'indigo', apiKey: 'neutral'
};
const PAGE_SIZE = 50;
const CUSTOM = 'custom';
const FIND_DELAY_MS = 300;

function t(key, ...args) {
    return I18n.t('resources_version.' + key, ...args);
}

function label(prefix, key) {
    const k = 'resources_version.' + prefix + '.' + key;
    return I18n.has(k) ? I18n.t(k) : key;
}

function pill(group) {
    return `<span class="pill pill--${PILL[group] || 'neutral'}">${esc(label('group', group))}</span>`;
}

// datetime-local 칸의 값 — 분까지만 보인다. 조회에는 이 값이 아니라 받은 시각을 그대로 쓴다.
function localInput(iso) {
    if (!iso) return '';
    const d = instantOf(iso);
    const p = n => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

// 값 하나를 한 줄로 — 목록은 쉼표로, 오너·매핑 같은 묶음은 그 안의 값만.
function show(value) {
    if (value === null || value === undefined || value === '') return '—';
    if (typeof value === 'boolean') return value ? t('on') : t('off');
    if (Array.isArray(value)) {
        if (value.length === 0) return '—';
        return value.map(v => (v !== null && typeof v === 'object') ? Object.values(v).filter(x => x !== null).join(' · ') : String(v)).join(', ');
    }
    if (typeof value === 'object') return Object.entries(value).map(([k, v]) => k + ' ' + show(v)).join(' · ');
    return String(value);
}

function changedFields(entry) {
    const before = entry.before || {};
    const after = entry.after || {};
    const keys = Array.from(new Set(Object.keys(before).concat(Object.keys(after))));
    return keys.filter(k => JSON.stringify(before[k]) !== JSON.stringify(after[k]));
}

function summary(view) {
    const e = view.entry;
    if (e.op === 'BASELINE') return esc(t('op.baseline'));
    if (e.op === 'CREATE') return esc(t('op.create'));
    if (e.op === 'DELETE') return `${esc(t('op.delete'))} <span class="status-badge status-badge--neutral">${esc(t('noResurrect'))}</span>`;
    const parts = changedFields(e).slice(0, 2).map(k =>
        `${esc(label('field', k))} <code>${esc(show((e.before || {})[k]))}</code> → <code>${esc(show((e.after || {})[k]))}</code>`);
    (e.secrets || []).forEach(s => parts.push(`${esc(label('field', s))} ${esc(t('secretChanged'))}`));
    const more = changedFields(e).length > 2 ? ` ${esc(t('more', changedFields(e).length - 2))}` : '';
    const prefix = e.op === 'RESTORE' ? esc(t('op.restore')) + ' — ' : '';
    return prefix + parts.join(' · ') + more;
}

// 줄이 잘릴 때 title 로 보이는 전문 — summary 와 같은 글을 마크업 없이.
function summaryText(view) {
    const e = view.entry;
    if (e.op === 'BASELINE') return t('op.baseline');
    if (e.op === 'CREATE') return t('op.create');
    if (e.op === 'DELETE') return `${t('op.delete')} ${t('noResurrect')}`;
    const fields = changedFields(e);
    const parts = fields.slice(0, 2).map(k => `${label('field', k)} ${show((e.before || {})[k])} → ${show((e.after || {})[k])}`);
    (e.secrets || []).forEach(s => parts.push(`${label('field', s)} ${t('secretChanged')}`));
    const more = fields.length > 2 ? ` ${t('more', fields.length - 2)}` : '';
    const prefix = e.op === 'RESTORE' ? t('op.restore') + ' — ' : '';
    return prefix + parts.join(' · ') + more;
}

function who(e) {
    const actor = e.actor ? esc(e.actor) : `<span class="settings-hint">${esc(t('unknownActor'))}</span>`;
    return e.note ? `${actor} <span class="settings-hint">${esc(e.note)}</span>` : actor;
}

function detailHtml(view, canRestore) {
    const e = view.entry;
    const keys = Array.from(new Set(Object.keys(e.before || {}).concat(Object.keys(e.after || {}))));
    const rows = keys.map(k => {
        const changed = JSON.stringify((e.before || {})[k]) !== JSON.stringify((e.after || {})[k]);
        const cell = (v, kind) => `<span class="code-preview code-preview--inline${changed ? ' code-preview--diff-' + kind : ''}">${esc(show(v))}</span>`;
        return `<tr><td>${esc(label('field', k))}</td><td>${e.before ? cell(e.before[k], 'old') : '—'}</td><td>${e.after ? cell(e.after[k], 'new') : '—'}</td></tr>`;
    }).concat((e.secrets || []).map(s =>
        `<tr><td>${esc(label('field', s))}</td><td colspan="2">${esc(t('secretChanged'))}</td></tr>`));
    const jump = `<button type="button" class="button button--sm button--dark" data-jump="${esc(e.id)}">${esc(t('jumpToPoint'))}</button>`;
    const action = !canRestore ? ''
        : view.restorable
        ? `<button type="button" class="button button--sm button--primary" data-restore="${esc(e.id)}">${esc(t('restore', view.number))}</button>`
        : `<span class="settings-hint">${esc(t('why.' + view.notRestorable))}</span>`;
    return `<div class="checkpoint-log__detail">
        <div class="admin-table-wrapper"><div class="admin-table-scroll">
            <table class="admin-table admin-table--inert-rows">
                <thead><tr><th>${esc(t('col.field'))}</th><th>${esc(t('col.before'))}</th><th>${esc(t('col.after'))}</th></tr></thead>
                <tbody>${rows.join('')}</tbody>
            </table>
        </div></div>
        <div class="admin-form__actions">${jump}${action}</div>
    </div>`;
}

// 이어진 줄을 하루씩 묶는다 — 하루는 줄의 시각과 같은 브라우저 시간대로 가른다.
function byDay(rows) {
    const days = [];
    rows.forEach(view => {
        const at = view.entry.at;
        const key = TimeText.date(at) || String(at);
        const last = days[days.length - 1];
        if (last && last.key === key) last.rows.push(view);
        else days.push({ key, name: TimeText.day(at) || String(at), rows: [view] });
    });
    return days;
}

function rowHtml(view, restore) {
    const e = view.entry;
    const time = TimeText.parts(e.at, { minutes: true });
    const open = state.open === e.id;
    const row = `<div class="checkpoint-log__row">
        <span class="checkpoint-log__time"${time ? ` title="${esc(time.full)}"` : ''}>${esc(time ? time.time : e.at)}</span>
        <div class="checkpoint-log__body">
            <div class="checkpoint-log__item"><strong>${esc(itemName(e, I18n))}</strong>${pill(view.group)}</div>
            <div class="clip checkpoint-log__change" title="${esc(summaryText(view))}">${summary(view)}</div>
        </div>
        <span class="checkpoint-log__who">${who(e)} · ${esc(view.number)}</span>
        <button type="button" class="button button--xs button--dark" data-open="${esc(e.id)}" aria-expanded="${open}">${esc(open ? t('close') : t('view'))}</button>
    </div>`;
    return open ? row + detailHtml(view, restore) : row;
}

// 시점 보기 — 종류별 묶음 머리에 개수, 항목마다 칸을 이름·값 격자로 다 펼친다. 종류 표지는 한 색이라 글자로 가른다.
function pointItem(p) {
    const fields = p.unreadable
        ? `<span class="settings-hint">${esc(t('point.unreadable'))}</span>`
        : p.state
        ? `<dl class="point-item__fields">${Object.entries(p.state).map(([k, v]) => {
            const text = show(v);
            return `<div${isWide(text) ? ' class="point-item__field--wide"' : ''}><dt>${esc(label('field', k))}</dt><dd><code>${esc(text)}</code></dd></div>`;
        }).join('')}</dl>`
        : `<span class="settings-hint">${esc(t('point.deleted'))}</span>`;
    return `<div class="point-item">
        <div class="point-item__name">${esc(itemName(p, I18n))}</div>
        ${fields}
        <div class="point-item__last">${esc(p.lastNumber || '')} · ${TimeText.html(p.lastAt)}</div>
    </div>`;
}

function pointHtml(items, order) {
    if (items.length === 0) return `<p class="settings-hint point-empty">${esc(t('empty'))}</p>`;
    return groupByKind(items, order).map(g => `<section class="point-group">
        <div class="point-group__head"><span class="pill pill--neutral">${esc(label('group', g.group))}</span><span class="point-group__count">${esc(t('point.count', g.items.length))}</span></div>
        ${g.items.map(pointItem).join('')}
    </section>`).join('');
}

let root = null;
let findTimer = 0;
// pointAt 은 고른 시점의 정확한 시각이다 — 칸을 손으로 고치면 비우고 칸의 값을 쓴다.
const state = { page: 0, rows: [], open: null, last: 0, days: '', pointAt: '' };
let loadToken = 0;

function q(name) {
    return root.querySelector(`[data-cv="${name}"]`);
}

// 되돌리기는 운영자와 Access Admin 만 — 읽는 Auditor 에게 quvi-data 가 열지 않는다. 화면을 가리는 값이지 권한의 근거가 아니다
// (quvi-data 가 다시 잰다). 역할은 호스트가 말한 뒤에 알므로 그릴 때마다 읽는다.
function canRestore() {
    return holdsAny(GATES.RESOURCES_VERSION_RESTORE);
}

function markup() {
    const options = GROUPS.map(g => `<option value="${esc(g)}">${esc(label('group', g))}</option>`).join('');
    const periods = PERIOD_DAYS.map(d => `<option value="${d}">${esc(d === '1' ? t('period.today') : t('period.days', d))}</option>`).join('');
    return `
        <div class="tabs" role="tablist" translate="no">
            <button type="button" class="tabs__tab tabs__tab--active" data-cv-tab="log">${esc(t('tab.log'))}</button>
            <button type="button" class="tabs__tab" data-cv-tab="point">${esc(t('tab.point'))}</button>
        </div>
        <div class="admin-list__panel" data-cv-panel="log">
            <div class="admin-filters">
                <label class="admin-filter-search checkpoint-log__find">
                    <svg class="admin-filter-search__icon" fill="none" stroke="currentColor" viewBox="0 0 24 24" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="11" cy="11" r="7"/><line x1="21" y1="21" x2="16.65" y2="16.65"/></svg>
                    <input type="text" class="admin-filter-input" data-cv="q" placeholder="${esc(t('filter.find'))}" aria-label="${esc(t('filter.find'))}">
                </label>
                <select class="admin-filter-input" data-cv="group" aria-label="${esc(t('filter.kind'))}"><option value="">${esc(t('allKinds'))}</option>${options}</select>
                <select class="admin-filter-input" data-cv="period" aria-label="${esc(t('filter.period'))}"><option value="">${esc(t('period.all'))}</option>${periods}<option value="${CUSTOM}">${esc(t('period.custom'))}</option></select>
                <div class="admin-filter-group" data-cv="range" hidden>
                    <input type="date" class="admin-filter-input" data-cv="from" aria-label="${esc(t('filter.from'))}"> ~ <input type="date" class="admin-filter-input" data-cv="to" aria-label="${esc(t('filter.to'))}">
                </div>
                <div class="admin-filters__end"><span class="admin-filter-count"><strong data-cv="total">0</strong> ${esc(t('count'))}</span></div>
            </div>
            <div class="admin-table-wrapper"><div class="admin-table-scroll" data-cv="rows"></div>
            <div class="admin-table-empty" data-cv="empty">${Loading.html()}</div></div>
            <div class="admin-pagination"><div class="admin-pagination__inner">
                <button type="button" class="button button--dark button--sm" data-cv="prev">‹</button>
                <span data-cv="pageInfo"></span>
                <button type="button" class="button button--dark button--sm" data-cv="next">›</button>
            </div></div>
        </div>
        <div class="admin-list__panel" data-cv-panel="point" hidden>
            <div class="admin-filters">
                <span class="admin-filter-label">${esc(t('point.at'))}</span>
                <input type="datetime-local" class="admin-filter-input" data-cv="at">
                <select class="admin-filter-input" data-cv="pointGroup"><option value="">${esc(t('allKinds'))}</option>${options}</select>
                <div class="admin-filter-actions"><button type="button" class="button button--primary button--sm" data-cv="pointSearch">${esc(t('point.show'))}</button></div>
            </div>
            <div class="alert alert--info alert--compact" data-cv="pointNote">${esc(t('point.note'))}</div>
            <div class="admin-table-wrapper"><div class="admin-table-scroll" data-cv="pointRows"></div></div>
        </div>`;
}

// 서버는 from·to 의 하루를 서버 시계로 가른다 — 오늘도 그 시계로 센다.
function serverDay(daysAgo) {
    return new Intl.DateTimeFormat('en-CA', { timeZone: globalThis.QuviServerTime.zone, year: 'numeric', month: '2-digit', day: '2-digit' })
        .format(new Date(Date.now() - daysAgo * 86400000));
}

function range() {
    const period = q('period').value;
    if (period === CUSTOM) return { from: q('from').value, to: q('to').value };
    return period ? { from: serverDay(Number(period) - 1), to: '' } : { from: '', to: '' };
}

function writeAddress() {
    const period = q('period').value;
    const custom = period === CUSTOM;
    setQuery(logAddress({
        group: q('group').value, q: q('q').value.trim(), days: custom ? '' : period,
        from: custom ? q('from').value : '', to: custom ? q('to').value : '', page: state.page
    }));
}

function reload() {
    clearTimeout(findTimer);
    state.page = 0;
    return load();
}

function showEmpty(text) {
    showStatus(`<p>${esc(text)}</p>`);
}

function showStatus(html) {
    q('empty').innerHTML = html;
    q('empty').hidden = false;
}

async function load() {
    const token = ++loadToken;
    const params = { page: state.page, size: PAGE_SIZE, group: q('group').value, q: q('q').value.trim(), ...range() };
    writeAddress();
    // 앞 조건의 줄을 남겨 두면 새 조건의 결과로 읽힌다.
    state.rows = [];
    state.open = null;
    render();
    showStatus(Loading.html());
    // 건수도 같다 — 읽는 동안 0 이나 앞 조건의 건수를 두면 "없다"·새 결과로 읽힌다.
    q('total').innerHTML = Loading.html({ inline: true });
    const page = await guard(() => ResourcesVersionsAPI.list(params), t('loadFailed'));
    if (token !== loadToken) return;
    if (!page) {
        // 못 읽은 것을 "기록 없음" 으로 그리지 않는다.
        q('total').textContent = '—';
        showStatus(Loading.failHtml());
        return;
    }
    const last = Math.max(0, Math.ceil(page.total / PAGE_SIZE) - 1);
    // 주소로 들어온 page 가 기록이 줄어 끝을 넘었으면 끝으로 붙는다.
    if (state.page > last) {
        state.page = last;
        await load();
        return;
    }
    state.rows = page.items || [];
    state.last = last;
    q('total').textContent = String(page.total);
    if (state.rows.length > 0) q('empty').hidden = true;
    else showEmpty(t('empty'));
    q('pageInfo').textContent = `${state.page + 1} / ${last + 1}`;
    q('prev').disabled = state.page <= 0;
    q('next').disabled = state.page >= last;
    render();
}

function render() {
    const restore = canRestore();
    const days = byDay(state.rows);
    q('rows').innerHTML = days.map((day, i) => {
        // 쪽의 끝에 걸린 날은 나머지가 옆 쪽에 있을 수 있다 — 이 쪽에 선 것만 세어 그날의 건수라고 적지 않는다.
        const cut = (i === 0 && state.page > 0) || (i === days.length - 1 && state.page < state.last);
        return `<div class="checkpoint-log__day"><strong>${esc(day.name)}</strong>${cut ? '' : `<span>${esc(t('dayCount', day.rows.length))}</span>`}</div>`
            + day.rows.map(view => rowHtml(view, restore)).join('');
    }).join('');
    q('rows').querySelectorAll('[data-open]').forEach(b => b.addEventListener('click', () => {
        state.open = state.open === b.dataset.open ? null : b.dataset.open;
        render();
    }));
    q('rows').querySelectorAll('[data-restore]').forEach(b => b.addEventListener('click', () => restoreEntry(b.dataset.restore)));
    q('rows').querySelectorAll('[data-jump]').forEach(b => b.addEventListener('click', () => jumpToPoint(b.dataset.jump)));
}

function jumpToPoint(id) {
    const view = state.rows.find(r => r.entry.id === id);
    if (!view) return;
    // 모든 항목을 보이는 단추라 종류 조건을 비운다.
    state.pointAt = view.entry.at;
    q('at').value = localInput(view.entry.at);
    q('pointGroup').value = '';
    showTab('point');
    loadPoint();
}

// 새로 연 페이지는 주소를 쓰지 않고 탭만 세운다 — 주소의 시점 key 는 사람이 탭을 바꿀 때까지 그대로다.
function selectTab(name) {
    root.querySelectorAll('[data-cv-tab]').forEach(x => x.classList.toggle('tabs__tab--active', x.dataset.cvTab === name));
    root.querySelectorAll('[data-cv-panel]').forEach(p => { p.hidden = p.dataset.cvPanel !== name; });
}

function showTab(name) {
    selectTab(name);
    writePointAddress(name === 'point');
}

function writePointAddress(open) {
    setQuery(pointAddress({ open, at: state.pointAt || (q('at').value ? new Date(q('at').value).toISOString() : ''), group: q('pointGroup').value }));
}

async function restoreEntry(id) {
    const view = state.rows.find(r => r.entry.id === id);
    if (!view || !await confirmAction(t('restoreConfirm', itemName(view.entry, I18n), view.number))) return;
    const done = await guard(() => ResourcesVersionsAPI.restore(view.entry), t('restoreFailed'));
    if (done === undefined) return;
    notify(t('restored', view.number), 'success');
    // 되돌리기는 그 항목을 고치는 저장을 그대로 탄다 — 그 저장이 남긴 경고(지금은 DB Source 의 것뿐)를 여기서 띄우지
    // 않으면 되돌린 운영자는 못 본다. 모르는 코드도 코드 그대로 띄운다.
    for (const code of (done && done.warnings) || []) {
        const key = 'resources.db.warning.' + code;
        notify(I18n.has(key) ? I18n.t(key) : code, 'warning');
    }
    state.page = 0;
    await load();
}

async function loadPoint() {
    const at = state.pointAt || (q('at').value ? new Date(q('at').value) : new Date()).toISOString();
    writePointAddress(true);
    const items = await guard(() => ResourcesVersionsAPI.state(at, q('pointGroup').value), t('loadFailed'));
    if (!items) return;
    q('pointNote').textContent = t('point.note');
    q('pointRows').innerHTML = pointHtml(items, GROUPS);
}

export const ResourcesVersions = {
    /** 한 번만 부른다 — web_quvi 가 페이지를 열 때 하던 것 가운데 판을 그리고 듣기를 건다. */
    mount() {
        root = document.querySelector('#resources-versions-content [data-checkpoint-chain="resources"]');
        // 루트와 판이 admin-list 의 판이라야 조건 줄·page 바가 서고 표만 스크롤한다 — 맨 div 로 두면 admin-list 가 직계만
        // 고정하므로 판째로 잘리거나, 담는 쪽이 판 전체를 스크롤시켜야 했다.
        root.classList.add('admin-list__panel');
        root.innerHTML = markup();
        q('group').addEventListener('change', reload);
        q('period').addEventListener('change', () => {
            const custom = q('period').value === CUSTOM;
            // 직접 고르기는 걸려 있던 기간의 날짜로 연다 — 빈 칸으로 열면 그 기간이 통째로 풀린다.
            q('from').value = custom && state.days ? serverDay(Number(state.days) - 1) : '';
            q('to').value = custom && state.days ? serverDay(0) : '';
            state.days = custom ? '' : q('period').value;
            q('range').hidden = !custom;
            reload();
        });
        q('from').addEventListener('change', reload);
        q('to').addEventListener('change', reload);
        q('q').addEventListener('input', () => {
            clearTimeout(findTimer);
            const path = frameLocation.pathname;
            findTimer = setTimeout(() => {
                // 그 사이 다른 화면으로 옮겼으면 읽지 않는다 — 읽기는 지금 주소에 조건을 쓴다.
                if (frameLocation.pathname === path) reload();
            }, FIND_DELAY_MS);
        });
        q('q').addEventListener('keydown', ev => {
            if (ev.key === 'Enter' && !ev.isComposing) reload();
        });
        q('prev').addEventListener('click', () => { state.page = Math.max(0, state.page - 1); load(); });
        q('next').addEventListener('click', () => { state.page += 1; load(); });
        root.querySelectorAll('[data-cv-tab]').forEach(b => b.addEventListener('click', () => {
            showTab(b.dataset.cvTab);
            if (b.dataset.cvTab === 'point' && !q('pointRows').innerHTML) loadPoint();
        }));
        q('pointSearch').addEventListener('click', loadPoint);
        q('at').addEventListener('input', () => { state.pointAt = ''; });
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소를 읽어 칸·탭을 세우고 처음 읽는다. */
    open() {
        const initial = parseLogAddress(frameLocation.search, GROUPS);
        const point = parsePointAddress(frameLocation.search, GROUPS);
        clearTimeout(findTimer);
        ['group', 'q', 'from', 'to'].forEach(k => { q(k).value = initial[k]; });
        const custom = !!(initial.from || initial.to);
        q('period').value = custom ? CUSTOM : initial.days;
        q('range').hidden = !custom;
        state.days = initial.days;
        state.page = initial.page;
        state.rows = [];
        state.open = null;
        state.pointAt = point.at;
        q('at').value = localInput(point.at);
        q('pointGroup').value = point.group;
        q('pointRows').innerHTML = '';
        selectTab('log');
        const first = load();
        if (point.open) {
            showTab('point');
            loadPoint();
        }
        return first;
    }
};
