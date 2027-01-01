/**
 * MCP Event — event 조건의 등록·수정·삭제 요청과 그 승인·반려, 켬/끔·시험, 그리고 구독의 목록·끊기와 [받는 곳으로 구독]. 판정(검사,
 * 승인 규칙, 구독자 신원으로 돌리기, 받는 곳 이름 확인, 끊기)은 전부 quvi-data 가 하고 이 화면은 사람이 친 값을 실어 보내 돌아온 것을
 * 그린다. 탭은 주소의 #subscriptions 가 고른다.
 *
 * web_quvi operations/mcp-events.js 의 사본. 다른 것은 셋이다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소. 앱은 한 문서라 화면이 설 때마다 {@link McpEvents.open} 이 새로 연 페이지처럼
 *    주소(탭·거르기·정렬)를 다시 읽는다 — 뒤로 가기로 hash 만 바뀌어도 그 길로 다시 선다(web_quvi 의 hashchange).
 *  - 읽기·쓰기: REST 대신 호스트를 거친 operator tool(core/mcp-event-api.js 의 createApi — 주소·본문은 web_quvi 그대로). 쓰기는 부를
 *    때마다 서버가 사람에게 묻는다.
 *  - 조건 SQL 칸: 앱은 Semantic Layer 자동완성 편집기를 싣지 않아 맨 textarea 다(shared/ops-common.js formModal 의 sql 칸).
 */
import { guard, notify, esc, clipCell, el, formModal, textModal, listModal, confirmAction, switchControl, setQuery, userNames, personHtml, pickableSources, instantOf } from '../shared/ops-common.js';
import '../shared/clip.js';
import '../shared/time-text.js';
import { createApi } from '../core/mcp-event-api.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { listFolders } from './list-folders.js';
import { parseSort, formatSort, sortRows, bindSort, sortColumns } from '../shared/table-sort.js';

const BASE = '/api/mcp-event';
/** 이 Universe 의 event 조건 폴더 — 운영자 모두가 같은 것을 본다. 조건의 정의 밖이라 요청·승인을 거치지 않는다. */
const folders = listFolders({ api: createApi(BASE + '/folders'), collapseKey: 'quvi.mcpEvent.collapsedFolders', colspan: 10,
    rowSelector: 'tr[data-id]', rowId: tr => tr.dataset.id, nameOf: id => ((conditions || []).find(c => c.id === id) || {}).name,
    onChange: () => renderConditions() });
const MINUTES = [1, 5, 10, 30, 60];
/** 승인이 켜진 배포인가 — 목록과 함께 온다. 켜져 있으면 저장이 곧 요청이다. */
let approvalRequired = true;
/** 이 Universe 의 DB Source 자리(binding)와 그 기본 자리 — 목록과 함께 온다. */
let sources = [];
let defaultSourceId = null;
/** userId → 이름 — 못 읽었으면 비어 있다. */
let names = new Map();
const nameOf = userId => names.get(userId) || userId;

const sourceLabel = id => {
    if (id == null) return '-';
    const s = sources.find(x => String(x.universeSourceId) === String(id));
    return s ? (s.label || String(id)) : I18n.t('mcp_event.source.unknown', id);
};

const { get, post } = createApi(BASE);

const fmt = value => (value ? TimeText.text(value, { minutes: true }) : '-');

/**
 * 조건 SQL 의 `:이름` — 표의 줄을 미리 세우는 데만 쓴다. 정본은 quvi-data 의 판정이고(저장이 어긋남을 거절한다), 따옴표·주석 안과
 * `::` cast 는 자리가 아니라는 규칙을 같이 따른다.
 */
function bindNames(sql) {
    const names = [];
    const s = sql || '';
    let i = 0;
    while (i < s.length) {
        const c = s[i];
        if (c === "'" || c === '"' || c === '`') {
            i++;
            while (i < s.length) {
                if (s[i] === c) {
                    if (s[i + 1] === c) { i += 2; continue; }
                    i++;
                    break;
                }
                i++;
            }
        } else if (c === '-' && s[i + 1] === '-') {
            const eol = s.indexOf('\n', i);
            i = eol < 0 ? s.length : eol;
        } else if (c === '/' && s[i + 1] === '*') {
            const close = s.indexOf('*/', i + 2);
            i = close < 0 ? s.length : close + 2;
        } else if (c === ':' && s[i + 1] === ':') {
            i += 2;
        } else if (c === ':' && /[A-Za-z_]/.test(s[i + 1] || '') && !/[A-Za-z0-9_]/.test(s[i - 1] || '')) {
            let j = i + 1;
            while (j < s.length && /[A-Za-z0-9_]/.test(s[j])) j++;
            const name = s.slice(i + 1, j);
            if (!names.includes(name)) names.push(name);
            i = j;
        } else {
            i++;
        }
    }
    return names;
}

const intervalLabel = c => (c.everyMinutes ? I18n.t('mcp_event.interval.minutes', c.everyMinutes) : (c.cron || '-'));
const PARAM_TYPES = ['NUMBER', 'TEXT', 'DATE'];
const typeLabel = type => I18n.t('mcp_event.param.' + (PARAM_TYPES.includes(type) ? type : 'TEXT').toLowerCase());

/** 구독 인자 하나의 한 줄 — 사람이 읽는 이름(설명이 있으면 설명)·종류·필수/기본값. SQL 자리 이름은 승인하는 사람이 SQL 과 맞춰 본다. */
const paramText = p => [p.description || p.name, typeLabel(p.type),
    p.defaultValue ? I18n.t('mcp_event.param.defaultIs', p.defaultValue) : I18n.t('mcp_event.param.required')].join(' · ');

/** 받는 방식 — quvi-data 는 poll·push·webhook 낱말로 말한다(events/list 는 소문자, 구독은 대문자). */
const MODES = ['POLL', 'PUSH', 'WEBHOOK'];
const modePill = mode => {
    const m = String(mode || '').toUpperCase();
    if (!MODES.includes(m)) return `<span class="pill pill--rounded">${esc(mode || '-')}</span>`;
    return `<span class="pill pill--rounded" title="${esc(I18n.t('mcp_event.mode.' + m + '.hint'))}">${esc(I18n.t('mcp_event.mode.' + m))}</span>`;
};

/** 조건을 사람 말(설명)로 세우고 event 이름은 그 아래 흐리게 — client 가 구독할 때 쓰는 이름이라 지우지는 않는다. */
const conditionTitleHtml = (name, description) => (description ? `<div>${clipCell(description)}</div>` : '')
    + `<div class="settings-hint"><code>${esc(name)}</code></div>`;
const descriptionOf = name => {
    const c = (conditions || []).find(x => x.name === name);
    return c ? c.description : null;
};
const notifyLabel = c => I18n.t(c.notifyOn === 'NEW_ROWS' ? 'mcp_event.notify.newRows' : 'mcp_event.notify.becomesMet');

function checkBadge(c) {
    if (!c.lastCheckAt) return '-';
    const failed = !!c.lastCheckError;
    return `${esc(fmt(c.lastCheckAt))} · <span class="status-badge status-badge--${failed ? 'error' : 'success'}"${
        failed ? ` title="${esc(c.lastCheckError)}"` : ''}>${esc(I18n.t(failed ? 'mcp_event.check.failed' : 'mcp_event.check.ok'))}</span>`;
}

// ── 탭 ──

const root = () => el('mcp-events-content');

function showTab(name) {
    root().querySelectorAll('[data-tab]').forEach(t => {
        const on = t.getAttribute('data-tab') === name;
        t.classList.toggle('tabs__tab--active', on);
        t.setAttribute('aria-selected', on ? 'true' : 'false');
    });
    root().querySelectorAll('[data-panel]').forEach(p => { p.hidden = p.getAttribute('data-panel') !== name; });
    frameHistory.replaceState(null, '', frameLocation.pathname + frameLocation.search + (name === 'subscriptions' ? '#subscriptions' : ''));
}

const tabFromAddress = () => (frameLocation.hash === '#subscriptions' ? 'subscriptions' : 'conditions');

// ── 조건 ──

/** 불러온 전부. `null` 은 못 읽음 — 빈 목록과 갈라 그린다. */
let conditions = [];
let condToken = 0;
const COND_DEFAULT_SORT = { col: 'updated', dir: 'desc' };
let condSort = COND_DEFAULT_SORT;
const COND_SORT_BY = {
    name: c => c.description || c.name,
    subscriptions: c => c.subscriptions,
    lastCheck: c => (c.lastCheckAt ? instantOf(c.lastCheckAt) : null),
    updated: c => (c.updatedAt ? instantOf(c.updatedAt) : null)
};

function showCondEmpty(text) {
    showCondStatus(esc(text));
}

function showCondStatus(html) {
    el('meCondBody').innerHTML = '';
    el('meCondEmpty').innerHTML = html;
    el('meCondEmpty').hidden = false;
}

async function loadConditions() {
    const token = ++condToken;
    el('meCondTotal').textContent = '—';
    showCondStatus(Loading.html());
    try {
        const [loaded, people] = await Promise.all([get('/conditions'), userNames(), folders.load()]);
        if (token !== condToken) return;
        names = people;
        approvalRequired = !!(loaded && loaded.approvalRequired);
        sources = (loaded && loaded.sources) || [];
        defaultSourceId = loaded ? loaded.defaultSourceId : null;
        conditions = (loaded && loaded.conditions) || [];
    } catch (e) {
        if (token !== condToken) return;
        conditions = null;
        showCondGuide(false);
        el('meCondTable').hidden = false;
        showCondStatus(Loading.failHtml(e && e.message ? e.message : String(e)));
        return;
    }
    fillEventFilter();
    renderConditions();
    syncRecipientButton();
    // 구독 표의 조건 설명·인자 이름은 조건에서 온다.
    if (subReady) renderSubscriptions();
}

/**
 * 거르기 없이 조건이 하나도 없으면 아직 시작하지 않은 것이다 — 「없음」과 만드는 길은 안내 카드 한 곳에서 말하고, 걸 것 없는 건수·거르기와
 * [Saved SQL]·[새 event 조건] 은 걷는다.
 */
function showCondGuide(on) {
    el('meCondFilters').hidden = false;
    el('meCondGuide').hidden = !on;
    ['meCondCount', 'meCondEnabled', 'meCondQuery', 'meCondFromSaved', 'meCondCreate'].forEach(id => { el(id).hidden = on; });
}

function renderConditions() {
    if (conditions === null) return;
    const enabled = el('meCondEnabled').value;
    const q = (el('meCondQuery').value || '').trim().toLowerCase();
    const list = sortRows(conditions.filter(c => (!enabled || (enabled === 'on') === !!c.enabled)
        && (!q || (c.name || '').toLowerCase().includes(q) || (c.description || '').toLowerCase().includes(q))), condSort, COND_SORT_BY);
    const none = conditions.length === 0 && !enabled && !q;
    showCondGuide(none);
    el('meCondTotal').textContent = String(list.length);
    el('meCondEmpty').hidden = list.length > 0 || none;
    if (list.length === 0 && !none) {
        showCondEmpty(I18n.t(conditions.length === 0 ? 'mcp_event.empty' : 'mcp_event.noMatch'));
        el('meCondTable').hidden = false;
        return;
    }
    const body = el('meCondBody');
    // 만들어 둔 빈 폴더는 조건이 없어도 선다(LF-C3) — 그때만 안내 카드 위에 표를 남긴다.
    const bodyHtml = folders.html(list, { idOf: c => c.id, filtered: !!(enabled || q), rowsHtml: rows => rows.map(conditionRowHtml).join('') });
    el('meCondTable').hidden = !bodyHtml;
    body.innerHTML = bodyHtml;
    folders.wire(body);
    wireConditionRows(body);
}

function conditionRowHtml(c) {
    return `<tr data-id="${esc(c.id)}">
        <td class="cell-wrap cell-wrap--min">${conditionTitleHtml(c.name, c.description)}${stateLine(c)}</td>
        <td>${switchControl({ id: 'meEnabled-' + c.id, attr: 'data-act', key: 'toggle', checked: c.enabled, disabled: c.state !== 'ACTIVE' })}</td>
        <td class="cell-wrap">${esc(sourceLabel(c.universeSourceId))}</td>
        <td>${esc(intervalLabel(c))}</td>
        <td>${esc(notifyLabel(c))}</td>
        <td class="cell-wrap">${(c.parameters || []).length ? (c.parameters || []).map(p =>
            `<span class="pill pill--neutral" title="${esc(':' + p.name)}">${esc(paramText(p))}</span>`).join(' ') : '-'}</td>
        <td class="admin-table__num">${esc(c.subscriptions ?? 0)}</td>
        <td style="white-space:nowrap;">${checkBadge(c)}</td>
        <td style="white-space:nowrap;">${esc(fmt(c.updatedAt))}</td>
        <td class="admin-table__actions">
            ${c.pending ? `<button type="button" class="button button--xs button--primary" data-act="review">${esc(I18n.t('mcp_event.request.review'))}</button>` : ''}
            <button type="button" class="button button--xs button--dark" data-act="test">${esc(I18n.t('mcp_event.test'))}</button>
            ${c.pending ? '' : `<button type="button" class="button button--xs button--dark" data-act="edit">${esc(I18n.t(approvalRequired ? 'mcp_event.request.edit' : 'ops.edit'))}</button>`}
            ${c.pending ? '' : `<button type="button" class="button button--xs button--danger" data-act="delete">${esc(I18n.t(approvalRequired && c.state === 'ACTIVE' ? 'mcp_event.request.delete' : 'ops.delete'))}</button>`}
        </td>
    </tr>`;
}

function wireConditionRows(body) {
    const byId = id => conditions.find(c => c.id === id);
    body.querySelectorAll('tr[data-id]').forEach(row => {
        const c = byId(row.getAttribute('data-id'));
        const on = (act, fn) => { const b = row.querySelector(`[data-act="${act}"]`); if (b) b.addEventListener(act === 'toggle' ? 'change' : 'click', fn); };
        on('toggle', e => toggle(c, e.target.checked));
        on('review', () => review(c));
        on('test', () => testRow(c));
        on('edit', () => edit(c));
        on('delete', () => remove(c));
    });
}

/** 이름 아래 한 줄 — 승인 대기·반려를 말한다. 승인된 조건에 대기 요청이 없으면 아무것도 없다. */
function stateLine(c) {
    if (c.pending) {
        const kind = I18n.t('mcp_event.request.kind.' + c.pending.kind.toLowerCase());
        return `<div><span class="status-badge status-badge--warning">${esc(I18n.t('mcp_event.request.pending', kind))}</span>
            <span class="settings-hint">${I18n.t('mcp_event.request.by', personHtml(names, c.pending.requestedBy), esc(fmt(c.pending.requestedAt)))}</span></div>`;
    }
    if (c.state === 'REJECTED_REGISTRATION') {
        return `<div><span class="status-badge status-badge--neutral">${esc(I18n.t('mcp_event.request.rejected'))}</span></div>`;
    }
    return '';
}

/** 대기 요청 보기 — 요청한 SQL 과 칸들, 그리고 승인·반려. 요청자 자신은 승인하지 못한다(거두기는 반려로). */
async function review(c) {
    const p = c.pending;
    const d = p.definition || {};
    // 수정 요청이면 지금 쓰는 값(목록의 행 = 승인된 정의)과 다른 칸에 그 값을 덧붙인다 — 승인하는 사람이 바뀌는 것을 본다.
    const now = p.kind === 'UPDATE' ? c : null;
    const fields = def => ({
        source: sourceLabel(def.universeSourceId),
        description: def.description || '-',
        interval: intervalLabel(def),
        notify: notifyLabel(def) + (def.notifyOn === 'NEW_ROWS' ? ` (${def.keyColumn})` : ''),
        payload: I18n.t(def.payload === 'ROWS' ? 'mcp_event.payload.rows' : 'mcp_event.payload.count'),
        args: (def.parameters || []).map(x => `${paramText(x)} (:${x.name})`).join(', ') || '-',
        sql: def.sql || ''
    });
    const asked = fields(d);
    const current = now ? fields(now) : null;
    const withNow = key => asked[key] + (current && current[key] !== asked[key] ? ` — ${I18n.t('mcp_event.request.was', current[key])}` : '');
    const summary = [
        [I18n.t('mcp_event.request.kindLabel'), I18n.t('mcp_event.request.kind.' + p.kind.toLowerCase())],
        [I18n.t('mcp_event.request.requestedBy'), `${nameOf(p.requestedBy)} · ${fmt(p.requestedAt)}`],
        [I18n.t('mcp_event.form.dbSource'), withNow('source')],
        [I18n.t('mcp_event.form.description'), withNow('description')],
        [I18n.t('mcp_event.col.interval'), withNow('interval')],
        [I18n.t('mcp_event.col.notify'), withNow('notify')],
        [I18n.t('mcp_event.form.payload'), withNow('payload')],
        [I18n.t('mcp_event.col.arguments'), withNow('args')],
        [I18n.t('mcp_event.request.memo'), p.memo || '-']
    ];
    const sqlChanged = current && current.sql !== asked.sql;
    const canApprove = !(approvalRequired && p.mine);
    const actions = [];
    if (canApprove) {
        actions.push({ id: 'approve', label: I18n.t('mcp_event.request.approve'), run: async ({ close }) => {
            const ok = await guard(() => post(`/conditions/${encodeURIComponent(c.id)}/revisions/${p.revision}/approve`), I18n.t('mcp_event.request.decideFailed'));
            if (ok === undefined) return;
            notify(I18n.t('mcp_event.request.approved'), 'success');
            close();
            loadConditions();
            loadSubscriptions();
        } });
    }
    actions.push({ id: 'reject', danger: true, label: I18n.t(p.mine ? 'mcp_event.request.withdraw' : 'mcp_event.request.reject'), run: async ({ close }) => {
        if (!await confirmAction(I18n.t('mcp_event.request.reject.confirm'), { danger: true })) return;
        const ok = await guard(() => post(`/conditions/${encodeURIComponent(c.id)}/revisions/${p.revision}/reject`, {}), I18n.t('mcp_event.request.decideFailed'));
        if (ok === undefined) return;
        notify(I18n.t('mcp_event.request.rejectedDone'), 'success');
        close();
        loadConditions();
    } });
    await textModal({
        title: I18n.t('mcp_event.request.title', c.description || c.name),
        sections: [
            { label: I18n.t('mcp_event.request.summary'), html: `<div class="kv-list">${summary.map(([k, v]) =>
                `<div class="kv-list__row"><span class="kv-list__key">${esc(k)}</span><span class="kv-list__value">${esc(v)}</span></div>`).join('')}</div>${!canApprove
                ? `<p class="alert alert--compact alert--info">${esc(I18n.t('mcp_event.request.ownRequest'))}</p>` : ''}` },
            { label: I18n.t('mcp_event.form.sql'), text: d.sql || '', language: 'sql' },
            ...(sqlChanged ? [{ label: I18n.t('mcp_event.request.sqlNow'), text: current.sql, language: 'sql' }] : [])
        ],
        actions
    });
}

function requestOf(c) {
    return {
        name: c.name, description: c.description, sql: c.sql, parameters: c.parameters || [],
        everyMinutes: c.everyMinutes ?? null, cron: c.cron ?? null, notifyOn: c.notifyOn, keyColumn: c.keyColumn,
        payload: c.payload, enabled: !!c.enabled, universeSourceId: c.universeSourceId ?? null
    };
}

/** 모달 값 → 저장 요청. */
function requestFromForm(v) {
    const cron = v.interval === 'cron';
    return {
        name: (v.name || '').trim(), description: v.description, sql: v.sql,
        parameters: (v.parameters || []).map(p => ({ name: p.name, type: p.type || 'NUMBER', description: p.description, defaultValue: p.defaultValue })),
        everyMinutes: cron ? null : Number(v.interval), cron: cron ? v.cron : null,
        notifyOn: v.notifyOn, keyColumn: v.notifyOn === 'NEW_ROWS' ? v.keyColumn : null, payload: v.payload, enabled: !!v.enabled,
        universeSourceId: v.universeSourceId ? Number(v.universeSourceId) : null, memo: v.memo || null
    };
}

/** 켬/끔은 승인 밖이라 바로 반영된다. */
async function toggle(c, enabled) {
    const saved = await guard(() => post('/conditions/' + encodeURIComponent(c.id) + '/enabled', { enabled }), I18n.t('mcp_event.saveFailed'));
    if (saved !== undefined) notify(I18n.t('mcp_event.saved'), 'success');
    loadConditions();
}

function testLine(r) {
    const seconds = (r.elapsedMs / 1000).toFixed(2);
    return I18n.t(r.rowCount > 0 ? 'mcp_event.test.met' : 'mcp_event.test.notMet', r.rowCount + (r.truncated ? '+' : ''), seconds);
}

/** 결과 열 — 키 칸을 고를 자리에서 쓴다. */
const columnsHtml = columns => columns.map(col => `<code class="code-preview code-preview--inline">${esc(col)}</code>`).join(' ');

/** 시험이 돌려준 열을 키 칸의 후보로 건다 — 손으로 친 열 이름이 결과에 없으면 저장은 되고 알림만 안 온다. */
function offerKeyColumns(overlay, columns) {
    const input = overlay && overlay.querySelector('input[data-field="keyColumn"]');
    if (!input) return;
    let list = overlay.querySelector('#meKeyColumns');
    if (!list) {
        list = document.createElement('datalist');
        list.id = 'meKeyColumns';
        input.after(list);
        input.setAttribute('list', list.id);
        input.setAttribute('autocomplete', 'off');
    }
    list.innerHTML = columns.map(col => `<option value="${esc(col)}"></option>`).join('');
}

async function testRow(c) {
    const r = await guard(() => post('/test', { ...requestOf(c), arguments: {} }), I18n.t('mcp_event.test.failed'));
    if (r === undefined) return;
    notify(testLine(r), r.rowCount > 0 ? 'success' : 'info');
}

// agent 와 API 는 1분 이상 아무 분 수나 저장한다 — 목록에 없는 저장값은 칸에 보태야 저장해도 그 값이 그대로 간다.
const minutesChoices = keep => (keep && !MINUTES.includes(Number(keep)) ? [...MINUTES, Number(keep)].sort((a, b) => a - b) : MINUTES);

function fieldsOf(editing, keepId, keepMinutes) {
    const types = [
        { value: 'NUMBER', label: I18n.t('mcp_event.param.number') },
        { value: 'TEXT', label: I18n.t('mcp_event.param.text') },
        { value: 'DATE', label: I18n.t('mcp_event.param.date') }
    ];
    return [
        { key: 'name', label: I18n.t('mcp_event.form.name'), type: 'text', required: true, disabled: editing, hint: I18n.t('mcp_event.form.name.hint'), hintShown: true },
        { key: 'description', label: I18n.t('mcp_event.form.description'), type: 'text', required: true, hint: I18n.t('mcp_event.form.description.hint') },
        { key: 'universeSourceId', label: I18n.t('mcp_event.form.dbSource'), type: 'select', required: true,
          options: pickableSources(sources, keepId).map(s => ({ value: String(s.universeSourceId),
              label: (s.label || String(s.universeSourceId)) + (String(s.universeSourceId) === String(defaultSourceId) ? ' ' + I18n.t('mcp_event.source.default') : '') })),
          hint: I18n.t('mcp_event.form.dbSource.hint') },
        { key: 'sql', label: I18n.t('mcp_event.form.sql'), type: 'sql', required: true, hint: I18n.t('mcp_event.form.sql.hint') },
        { key: 'parameters', label: I18n.t('mcp_event.form.parameters'), type: 'rows', rowKey: 'name', rowPrefix: ':',
          rowLabel: I18n.t('mcp_event.param.slot'), rowsFrom: v => bindNames(v.sql), emptyLabel: I18n.t('mcp_event.form.parameters.none'),
          columns: [
              { key: 'type', label: I18n.t('mcp_event.param.type'), type: 'select', options: types },
              { key: 'description', label: I18n.t('mcp_event.param.description'), type: 'text' },
              { key: 'defaultValue', label: I18n.t('mcp_event.param.default'), type: 'text', narrow: true }
          ],
          hint: I18n.t('mcp_event.form.parameters.hint') },
        { key: 'interval', label: I18n.t('mcp_event.form.interval'), type: 'select', required: true,
          options: minutesChoices(keepMinutes).map(m => ({ value: String(m), label: I18n.t('mcp_event.interval.minutes', m) }))
              .concat([{ value: 'cron', label: I18n.t('mcp_event.interval.cron') }]) },
        { key: 'cron', label: I18n.t('mcp_event.form.cron'), type: 'text', visibleWhen: v => v.interval === 'cron', hint: I18n.t('mcp_event.form.cron.hint') },
        { key: 'notifyOn', label: I18n.t('mcp_event.form.notify'), type: 'select', options: [
            { value: 'BECOMES_MET', label: I18n.t('mcp_event.notify.becomesMet.long') },
            { value: 'NEW_ROWS', label: I18n.t('mcp_event.notify.newRows.long') }] },
        { key: 'keyColumn', label: I18n.t('mcp_event.form.keyColumn'), type: 'text', visibleWhen: v => v.notifyOn === 'NEW_ROWS', hint: I18n.t('mcp_event.form.keyColumn.hint') },
        { key: 'payload', label: I18n.t('mcp_event.form.payload'), type: 'select', options: [
            { value: 'COUNT', label: I18n.t('mcp_event.payload.count') },
            { value: 'ROWS', label: I18n.t('mcp_event.payload.rows') }] },
        // 켬/끔은 승인 밖이다 — 이미 있는 조건은 목록의 스위치로 바꾼다. 새 조건은 승인되면 이 값으로 선다.
        ...(editing ? [] : [{ key: 'enabled', label: I18n.t('mcp_event.form.enabled'), type: 'checkbox', hint: I18n.t('mcp_event.form.enabled.hint') }]),
        ...(approvalRequired ? [{ key: 'memo', label: I18n.t('mcp_event.request.memo'), type: 'text', hint: I18n.t('mcp_event.request.memo.hint') }] : [])
    ];
}

/**
 * 모달 옆 열 — client 가 `events/list` 에서 볼 모습과, 저장하면 거절될 사유. 둘 다 quvi-data 가 만든다. 사람이 읽는 카드로 그리고
 * 원문 JSON 은 접어 둔다 — 카드는 그 원문을 읽어 그린 것이라 둘이 어긋나지 않는다.
 */
async function previewHtml(values) {
    const p = await post('/preview', requestFromForm(values));
    const d = p.descriptor || {};
    const input = d.inputSchema || {};
    const required = new Set(input.required || []);
    const args = Object.entries(input.properties || {}).map(([name, prop]) => {
        const type = prop.format === 'date' ? 'DATE' : prop.type === 'number' ? 'NUMBER' : 'TEXT';
        return `<span class="pill pill--neutral" title="${esc(':' + name)}">${esc(paramText({ name, type, description: prop.description,
            defaultValue: required.has(name) ? null : String(prop.default ?? '') }))}</span>`;
    });
    const carries = ((d.payloadSchema || {}).properties || {}).rows ? 'mcp_event.payload.rows' : 'mcp_event.payload.count';
    const row = (key, value) => `<div class="kv-list__row"><span class="kv-list__key">${esc(key)}</span><span class="kv-list__value kv-list__value--chips">${value}</span></div>`;
    return `<div class="kv-list__title">${esc(I18n.t('mcp_event.preview.title'))}</div>
        <div class="card">
            <div class="card__header">
                <div class="card__title">${d.description ? esc(d.description) : `<span class="settings-hint">${esc(I18n.t('mcp_event.preview.noDescription'))}</span>`}</div>
                <div class="settings-hint"><code>${esc(d.name || '—')}</code></div>
            </div>
            <div class="card__body"><div class="kv-list">
                ${row(I18n.t('mcp_event.col.arguments'), args.length ? args.join('') : esc(I18n.t('mcp_event.preview.noArguments')))}
                ${row(I18n.t('mcp_event.col.mode'), (d.delivery || []).map(modePill).join(''))}
                ${row(I18n.t('mcp_event.col.notify'), esc(notifyLabel(values)))}
                ${row(I18n.t('mcp_event.form.payload'), esc(I18n.t(carries)))}
            </div></div>
        </div>
        ${p.problem ? `<p class="alert alert--compact alert--warning">${esc(p.problem)}</p>` : ''}
        <details class="kv-list__fold kv-list__title--spaced">
            <summary class="settings-hint">${esc(I18n.t('mcp_event.preview.raw'))}</summary>
            <pre class="code-preview code-preview--block code-preview--resizable">${esc(JSON.stringify(d, null, 2))}</pre>
        </details>`;
}

/** 고르기 칸의 처음 값 — 그 Universe 의 기본 자리, 그것이 비활성이거나 없으면 첫 활성 소스. */
const firstSource = () => {
    const pickable = pickableSources(sources);
    const chosen = pickable.find(s => String(s.universeSourceId) === String(defaultSourceId)) || pickable[0];
    return chosen ? String(chosen.universeSourceId) : '';
};

/** from — 새 조건을 채울 저장된 SQL `{ title, values }`. 고칠 때는 쓰지 않는다. */
async function edit(c, from) {
    const values = c ? {
        name: c.name, description: c.description, sql: c.sql, parameters: c.parameters || [],
        interval: c.cron ? 'cron' : String(c.everyMinutes || 10), cron: c.cron, notifyOn: c.notifyOn || 'BECOMES_MET',
        keyColumn: c.keyColumn, payload: c.payload || 'COUNT', enabled: !!c.enabled,
        universeSourceId: c.universeSourceId != null ? String(c.universeSourceId) : firstSource()
    } : { interval: '10', notifyOn: 'BECOMES_MET', payload: 'COUNT', enabled: true, parameters: [], universeSourceId: firstSource(), ...(from && from.values) };
    const filled = await formModal({
        title: I18n.t(c ? 'mcp_event.form.titleEdit' : 'mcp_event.form.titleNew'),
        notice: from ? I18n.t('mcp_event.fromSaved.notice', from.title) : undefined,
        fields: fieldsOf(!!c, c ? c.universeSourceId : null, c ? c.everyMinutes : null),
        values,
        submitLabel: I18n.t(approvalRequired ? 'mcp_event.request.submit' : 'ops.save'),
        // 확인용이라 접어 둔다 — 저장하면 거절될 사유는 저장할 때 quvi-data 가 다시 말한다.
        aside: { render: previewHtml, toggle: { label: I18n.t('mcp_event.preview.toggle') } },
        extraActions: [{
            id: 'test', label: I18n.t('mcp_event.test'),
            run: async (v, node) => {
                node.hidden = false;
                node.className = '';
                node.innerHTML = Loading.html({ running: true });
                try {
                    const r = await post('/test', { ...requestFromForm(v), arguments: {} });
                    const columns = r.columns || [];
                    // 키 칸이 결과 열에 없으면 새 행을 가려낼 수 없다 — 저장 전에 여기서 말한다.
                    const missingKey = v.notifyOn === 'NEW_ROWS' && v.keyColumn && columns.length && !columns.includes(v.keyColumn);
                    node.className = 'alert alert--compact alert--' + (missingKey ? 'warning' : r.rowCount > 0 ? 'success' : 'info');
                    node.innerHTML = `<b>${esc(testLine(r))}</b>`
                        + (columns.length ? `<br>${esc(I18n.t('mcp_event.test.columnsLabel'))} ${columnsHtml(columns)}` : '')
                        + (missingKey ? `<br>${esc(I18n.t('mcp_event.test.keyMissing', v.keyColumn))}` : '')
                        + (v.notifyOn === 'NEW_ROWS' && columns.length ? `<br><span class="settings-hint">${esc(I18n.t('mcp_event.test.keyOffered'))}</span>` : '');
                    offerKeyColumns(node.closest('.modal'), columns);
                } catch (e) {
                    node.className = 'alert alert--compact alert--error';
                    node.textContent = I18n.t('mcp_event.test.failed') + ': ' + (e && e.message ? e.message : e);
                }
            }
        }],
        save: async v => {
            if (c) v.name = c.name;
            await post(c ? '/conditions/' + encodeURIComponent(c.id) : '/conditions', requestFromForm(v));
        },
        failureLabel: I18n.t('mcp_event.saveFailed')
    });
    if (!filled) return;
    notify(I18n.t(approvalRequired ? 'mcp_event.request.sent' : 'mcp_event.saved'), 'success');
    loadConditions();
}

/**
 * [저장된 SQL 에서] — DB 화면의 저장된 SQL(내 것과 이 Universe 에 공유된 것) 하나를 골라 새 조건 요청 폼을 채운다. 본문을 복사할 뿐
 * 저장된 SQL 과 이어 두지 않는다 — 요청·승인은 폼에 실린 SQL 그대로에 걸린다.
 */
async function fromSavedSql() {
    const saved = await guard(() => get('/saved-sql'), I18n.t('mcp_event.fromSaved.loadFailed'));
    if (saved === undefined) return;
    if (!saved || !saved.length) {
        notify(I18n.t('mcp_event.fromSaved.none'), 'info');
        return;
    }
    let chosen = null;
    await listModal({
        title: I18n.t('mcp_event.fromSaved.title'),
        help: I18n.t('mcp_event.fromSaved.intro'),
        render: () => savedSqlPicker(saved),
        onAction: async (act, id, ctx) => {
            if (act !== 'pick') return;
            chosen = saved.find(x => String(x.id) === String(id));
            ctx.close();
        }
    });
    if (!chosen) return;
    // 저장할 때의 DB Source 가 이 Universe 에 없거나(지워진 자리) 비활성이면 기본 자리로 연다 — 고르기 칸이 빈 값으로 서지 않게.
    const known = pickableSources(sources).some(x => String(x.universeSourceId) === String(chosen.universeSourceId));
    await edit(null, { title: chosen.title, values: {
        sql: chosen.sql,
        description: chosen.title,
        universeSourceId: known ? String(chosen.universeSourceId) : firstSource()
    } });
}

function savedSqlPicker(saved) {
    // DB Source 가 하나뿐이면 칸을 두지 않는다 — 모든 행에 같은 이름이 서서 SQL 칸의 폭만 먹는다. 고른 뒤 폼에서 보인다.
    const showSource = new Set(saved.map(x => sourceLabel(x.universeSourceId))).size > 1;
    const oneLine = sql => String(sql || '').replace(/\s+/g, ' ').trim();
    return `<div class="admin-table-wrapper">
        <table class="admin-table admin-table--inert-rows">
          <thead><tr><th>${esc(I18n.t('mcp_event.fromSaved.name'))}</th>${showSource ? `<th>${esc(I18n.t('mcp_event.form.dbSource'))}</th>` : ''}
            <th>${esc(I18n.t('mcp_event.form.sql'))}</th><th>${esc(I18n.t('mcp_event.col.updated'))}</th><th></th></tr></thead>
          <tbody>${saved.map(x => `<tr data-id="${esc(x.id)}">
            <td class="cell-wrap cell-wrap--min">${clipCell(x.title)}${x.shared
                ? ` <span class="status-badge status-badge--neutral">${esc(I18n.t('mcp_event.fromSaved.shared'))}</span>` : ''}${x.ownerName
                ? `<div class="settings-hint">${esc(x.ownerName)}</div>` : ''}</td>
            ${showSource ? `<td title="${esc(sourceLabel(x.universeSourceId))}">${esc(sourceLabel(x.universeSourceId))}</td>` : ''}
            <td class="cell-fill" title="${esc(x.sql || '')}"><code>${esc(oneLine(x.sql))}</code></td>
            <td style="white-space:nowrap;">${esc(fmt(x.updatedAt || x.createdAt))}</td>
            <td class="admin-table__actions">
              <button type="button" class="button button--xs button--primary" data-act="pick">${esc(I18n.t('mcp_event.fromSaved.pick'))}</button>
            </td>
          </tr>`).join('')}</tbody>
        </table>
      </div>`;
}

async function remove(c) {
    const asRequest = approvalRequired && c.state === 'ACTIVE';
    const message = c.subscriptions > 0 ? I18n.t('mcp_event.delete.confirmSubscribed', c.subscriptions) : I18n.t('mcp_event.delete.confirm');
    if (!await confirmAction(asRequest ? message + ' ' + I18n.t('mcp_event.delete.afterApproval') : message,
        { danger: true, confirmLabel: I18n.t(asRequest ? 'mcp_event.request.delete' : 'ops.delete') })) return;
    const ok = await guard(() => post('/conditions/' + encodeURIComponent(c.id) + '/delete', {}), I18n.t('mcp_event.deleteFailed'));
    if (ok === undefined) return;
    notify(I18n.t(asRequest ? 'mcp_event.request.sent' : 'mcp_event.deleted'), 'success');
    loadConditions();
    loadSubscriptions();
}

// ── 구독 ──

let subscriptions = [];
let subToken = 0;
/** 구독을 한 번이라도 읽었나 — 조건이 늦게 오면 구독 표를 그 설명으로 다시 그리는데, 읽기 전이면 "구독이 없습니다" 가 먼저 선다. */
let subReady = false;
const SUB_DEFAULT_SORT = { col: 'created', dir: 'desc' };
let subSort = SUB_DEFAULT_SORT;
const SUB_SORT_BY = {
    event: s => descriptionOf(s.eventName) || s.eventName,
    person: s => nameOf(s.userId),
    created: s => (s.createdAt ? instantOf(s.createdAt) : null),
    lastDelivery: s => (lastShownAt(s) ? instantOf(lastShownAt(s)) : null)
};

/** 마지막 알림 칸의 시각 — push 는 스트림이 보낸 때를 남기지 않아 알림을 쌓은 때다. */
const lastShownAt = s => (s.mode === 'PUSH' ? s.lastNotifiedAt : s.lastDeliveryAt);

/**
 * 고른 event 의 이름 — 주소의 `subEvent` 에서 온다. 고르기 칸의 선택지는 조건·구독을 읽어야 서므로 칸의 값 대신 이것이 정본이고,
 * 선택지가 아직 없을 때 비워졌다가 다음에 다시 서도 잃지 않는다.
 */
let subEvent = '';

function fillEventFilter() {
    const select = el('meSubEvent');
    const current = subEvent;
    const events = Array.from(new Set([...(conditions || []).map(c => c.name), ...(subscriptions || []).map(s => s.eventName)]))
        .sort((a, b) => String(descriptionOf(a) || a).localeCompare(String(descriptionOf(b) || b)));
    select.innerHTML = `<option value="">${esc(I18n.t('mcp_event.filter.allConditions'))}</option>`
        + events.map(n => `<option value="${esc(n)}"${n === current ? ' selected' : ''}>${esc(descriptionOf(n) || n)}</option>`).join('');
}

function showSubEmpty(text) {
    showSubStatus(esc(text));
}

function showSubStatus(html) {
    el('meSubBody').innerHTML = '';
    el('meSubEmpty').innerHTML = html;
    el('meSubEmpty').hidden = false;
}

async function loadSubscriptions() {
    const token = ++subToken;
    el('meSubTotal').textContent = '—';
    showSubStatus(Loading.html());
    try {
        const [loaded, people] = await Promise.all([get('/subscriptions'), userNames()]);
        if (token !== subToken) return;
        names = people;
        subscriptions = loaded || [];
    } catch (e) {
        if (token !== subToken) return;
        subscriptions = null;
        el('meSubCount').textContent = '';
        showSubStatus(Loading.failHtml(e && e.message ? e.message : String(e)));
        return;
    }
    subReady = true;
    el('meSubCount').textContent = String(subscriptions.length);
    fillEventFilter();
    renderSubscriptions();
}

function hostOf(url) {
    try {
        return new URL(url).host;
    } catch (_) {
        return url || '';
    }
}

function modeCell(s) {
    const mode = String(s.mode || '').toUpperCase();
    if (mode === 'RECIPIENT') {
        return `<span class="pill pill--rounded">${esc(I18n.t('mcp_event.sub.mode.recipient'))}</span> ${esc(s.recipient || '')}`;
    }
    if (mode === 'WEBHOOK') {
        return `${modePill(s.mode)} <span title="${esc(s.url || '')}">${esc(hostOf(s.url))}</span>`
            + (s.expiresAt ? ` <span class="settings-hint">· ${esc(I18n.t('mcp_event.sub.ttlUntil', fmt(s.expiresAt)))}</span>` : '');
    }
    return modePill(s.mode);
}

/**
 * 마지막 알림 결과 — quvi-data 는 분류 낱말(connection_refused·http_4xx…) 또는 보낸 HTTP 상태 숫자로 남긴다. 사람 말로 옮기고 원문은
 * 마우스를 올리면 본다. 모르는 낱말은 그대로 둔다(quvi-data 가 분류를 더했는데 화면이 아직 모르는 것).
 */
const DELIVERY_RESULTS = ['taken', 'no_delivery_channel', 'connection_refused', 'timeout', 'tls_error', 'io_error', 'http_4xx', 'http_5xx', 'secret_unreadable'];
function deliveryLabel(result) {
    if (/^2\d\d$/.test(result)) return I18n.t('mcp_event.delivery.sent');
    return DELIVERY_RESULTS.includes(result) ? I18n.t('mcp_event.delivery.' + result) : result;
}

function deliveryCell(s) {
    if (!s.conditionEnabled) return `- <span class="settings-hint">${esc(I18n.t('mcp_event.sub.conditionOff'))}</span>`;
    if (s.lastCheckError) {
        return `<span class="status-badge status-badge--error" title="${esc(s.lastCheckError)}">${esc(I18n.t('mcp_event.check.failed'))}</span>`;
    }
    if (s.mode === 'RECIPIENT') return s.lastDeliveryAt ? recipientOutcome(s) : '-';
    if (s.mode === 'PUSH') return s.lastNotifiedAt ? esc(fmt(s.lastNotifiedAt)) : '-';
    const result = s.lastDeliveryResult || '';
    // 보낼 길이 없으면 시도 자체가 없어 시각이 비어 있다 — 그래도 알릴 것이 쌓이고 있다는 것은 말한다.
    if (result === 'no_delivery_channel') {
        return `<span class="status-badge status-badge--warning" title="${esc(I18n.t('mcp_event.delivery.no_delivery_channel.hint'))}">${
            esc(deliveryLabel(result))}</span>${waitingHtml(s)}`;
    }
    if (!s.lastDeliveryAt) return '-';
    const failed = !!s.deliveryFailedSince;
    return `${esc(fmt(s.lastDeliveryAt))} · <span class="status-badge status-badge--${failed ? 'error' : 'success'}" title="${esc(result)}">${
        esc(deliveryLabel(result))}</span>${failed ? waitingHtml(s) : ''}`;
}

/**
 * 받는 곳으로 건 구독의 마지막 결과 — Notification 의 보냄·보류·거절. 사유는 `code — 덧말` 로 오고, code 는 Notification 화면과 같은
 * 이름으로 읽는다. 보류는 문이 제 일을 한 것이라 실패 색이 아니다.
 */
function recipientOutcome(s) {
    const status = s.lastDeliveryResult || '';
    const tone = status === 'SENT' ? 'success' : status === 'HELD' ? 'warning' : 'error';
    const label = I18n.t('notification.outcome.' + status);
    const detail = s.lastDeliveryDetail || '';
    const cut = detail.indexOf(' — ');
    const code = cut < 0 ? detail : detail.slice(0, cut);
    const key = 'notification.reason.' + code;
    const reason = code && I18n.t(key) !== key ? I18n.t(key) : code;
    const title = [reason, cut < 0 ? '' : detail.slice(cut + 3)].filter(Boolean).join(' — ');
    return `${esc(fmt(s.lastDeliveryAt))} · <span class="status-badge status-badge--${tone}"${title ? ` title="${esc(title)}"` : ''}>${
        esc(label)}</span>${reason ? ` <span class="settings-hint">${esc(reason)}</span>` : ''}`;
}

/** 쌓였는데 아직 못 보낸 알림 수 — 받는 쪽이 살아나면 차례로 보낸다. */
const waitingHtml = s => (s.pending > 0 ? ` <span class="settings-hint">· ${esc(I18n.t('mcp_event.delivery.waiting', s.pending))}</span>` : '');

/** 구독이 채운 인자 — 칩 하나에 사람이 읽는 이름과 값. 이름은 조건의 인자 설명을 쓰고, 없으면 SQL 자리 이름이다. */
function argsHtml(s) {
    const entries = Object.entries(s.arguments || {});
    if (!entries.length) return '-';
    const c = (conditions || []).find(x => x.name === s.eventName);
    const labelOf = name => {
        const p = c && (c.parameters || []).find(x => x.name === name);
        return p && p.description ? p.description : name;
    };
    return entries.map(([k, v]) => `<span class="pill pill--neutral" title="${esc(':' + k)}">${esc(labelOf(k))} <b>${
        esc(typeof v === 'object' ? JSON.stringify(v) : v)}</b></span>`).join(' ');
}

function renderSubscriptions() {
    if (subscriptions === null) return;
    const event = el('meSubEvent').value;
    const mode = el('meSubMode').value;
    const q = (el('meSubQuery').value || '').trim().toLowerCase();
    const list = sortRows(subscriptions.filter(s => (!event || s.eventName === event) && (!mode || s.mode === mode)
        && (!q || [s.userId, names.get(s.userId)].some(x => (x || '').toLowerCase().includes(q)))), subSort, SUB_SORT_BY);
    el('meSubTotal').textContent = String(list.length);
    if (list.length === 0) {
        showSubEmpty(I18n.t(subscriptions.length === 0 ? 'mcp_event.sub.empty' : 'mcp_event.noMatch'));
        return;
    }
    el('meSubEmpty').hidden = true;
    const body = el('meSubBody');
    body.innerHTML = list.map(s => `<tr data-id="${esc(s.id)}">
        <td class="cell-wrap cell-wrap--min">${conditionTitleHtml(s.eventName, descriptionOf(s.eventName))}</td>
        <td class="cell-wrap">${argsHtml(s)}</td>
        <td>${personHtml(names, s.userId)}</td>
        <td>${modeCell(s)}</td>
        <td style="white-space:nowrap;">${esc(fmt(s.createdAt))}</td>
        <td style="white-space:nowrap;">${deliveryCell(s)}</td>
        <td class="admin-table__actions">
            <button type="button" class="button button--xs button--danger" data-act="cut">${esc(I18n.t('mcp_event.sub.cut'))}</button>
        </td>
    </tr>`).join('');
    body.querySelectorAll('tr').forEach(row => {
        const s = subscriptions.find(x => x.id === row.getAttribute('data-id'));
        row.querySelector('[data-act="cut"]').addEventListener('click', () => cut(s));
    });
}

const liveConditions = () => (conditions || []).filter(c => c.state === 'ACTIVE' && c.enabled);

/** 구독할 조건이 없으면 [받는 곳으로 구독] 을 끄고 그 곁에 까닭과 조건 탭으로 가는 길을 세운다 — 꺼진 button 은 제 까닭을 말하지 못한다. */
function syncRecipientButton() {
    const none = liveConditions().length === 0;
    el('meSubRecipient').disabled = none;
    el('meSubRecipientBlocked').hidden = !none;
}

/**
 * [받는 곳으로 구독] — 승인되고 켜진 조건, 그 구독 인자, 이 Universe 의 받는 곳 이름을 고른다. 구독한 사람은 나다(quvi-data 가 부른
 * 사람으로 남긴다). 인자 칸은 고른 조건의 인자마다 한 줄이다.
 */
async function subscribeRecipient() {
    const live = liveConditions();
    if (!live.length) {
        notify(I18n.t('mcp_event.sub.recipient.noConditions'), 'info');
        return;
    }
    const recipients = await guard(() => get('/recipients'), I18n.t('mcp_event.sub.recipient.loadFailed'));
    if (recipients === undefined) return;
    if (!recipients || !recipients.length) {
        notify(I18n.t('mcp_event.sub.recipient.noRecipients'), 'info');
        return;
    }
    const byId = id => live.find(c => c.id === id);
    const filled = await formModal({
        title: I18n.t('mcp_event.sub.recipient.title'),
        notice: I18n.t('mcp_event.sub.recipient.intro'),
        fields: [
            { key: 'conditionId', label: I18n.t('mcp_event.sub.recipient.condition'), type: 'select', required: true,
              options: live.map(c => ({ value: c.id, label: c.name })) },
            { key: 'arguments', label: I18n.t('mcp_event.sub.recipient.arguments'), type: 'rows', rowKey: 'name', rowPrefix: ':',
              rowLabel: I18n.t('mcp_event.param.slot'), emptyLabel: I18n.t('mcp_event.sub.recipient.noArguments'),
              rowsFrom: v => ((byId(v.conditionId) || {}).parameters || []).map(p => p.name),
              columns: [{ key: 'value', label: I18n.t('mcp_event.sub.recipient.argument'), type: 'text' }],
              hint: I18n.t('mcp_event.sub.recipient.argumentsHint') },
            { key: 'recipient', label: I18n.t('mcp_event.sub.recipient.recipient'), type: 'select', required: true,
              options: recipients.map(r => ({ value: r.name, label: r.name + (r.description ? ' — ' + r.description : '') })),
              hint: I18n.t('mcp_event.sub.recipient.recipientHint') }
        ],
        values: { conditionId: live[0].id, recipient: recipients[0].name, arguments: [] },
        submitLabel: I18n.t('mcp_event.sub.recipient.submit'),
        save: async v => {
            const args = {};
            (v.arguments || []).forEach(a => { if (a.value != null && String(a.value).trim() !== '') args[a.name] = String(a.value).trim(); });
            await post('/subscriptions', { conditionId: v.conditionId, arguments: args, recipient: v.recipient });
        },
        failureLabel: I18n.t('mcp_event.sub.recipient.failed')
    });
    if (!filled) return;
    notify(I18n.t('mcp_event.sub.recipient.done'), 'success');
    loadSubscriptions();
    loadConditions();
}

async function cut(s) {
    if (!await confirmAction(I18n.t('mcp_event.sub.cut.confirm', nameOf(s.userId), descriptionOf(s.eventName) || s.eventName),
        { danger: true, confirmLabel: I18n.t('mcp_event.sub.cut') })) return;
    const ok = await guard(() => post('/subscriptions/' + encodeURIComponent(s.id) + '/delete'), I18n.t('mcp_event.sub.cutFailed'));
    if (ok === undefined) return;
    notify(I18n.t('mcp_event.sub.cutDone'), 'success');
    loadSubscriptions();
    loadConditions();
}

// 정렬 머리는 한 번 걸고(mount), 화면이 설 때마다 주소의 정렬로 머리만 고친다(sortFromAddress).
function bindTableSort(tableId, queryKey, defaultSort, apply) {
    return bindSort(el(tableId), { sort: null, defaultSort, onChange: next => {
        setQuery({ [queryKey]: formatSort(next, defaultSort) });
        apply(next);
    } });
}

function sortFromAddress(sorter, tableId, queryKey, defaultSort) {
    const sort = parseSort(new URLSearchParams(frameLocation.search).get(queryKey), { columns: sortColumns(el(tableId)), defaultSort });
    sorter.set(sort);
    return sort;
}

let condSorter = null;
let subSorter = null;

export const McpEvents = {
    /** 한 번만 부른다 — web_quvi 의 DOMContentLoaded 가 하던 것 가운데 듣기를 건다. */
    mount() {
        root().querySelectorAll('[data-tab]').forEach(t => t.addEventListener('click', () => showTab(t.getAttribute('data-tab'))));

        el('meCondRefresh').addEventListener('click', loadConditions);
        el('meCondCreate').addEventListener('click', () => edit(null));
        folders.bindCreate(el('meCondNewFolder'));
        el('meCondFromSaved').addEventListener('click', fromSavedSql);
        el('meCondGuideCreate').addEventListener('click', () => edit(null));
        el('meCondGuideFromSaved').addEventListener('click', fromSavedSql);
        el('meCondEnabled').addEventListener('change', () => { setQuery({ enabled: el('meCondEnabled').value }); renderConditions(); });
        el('meCondQuery').addEventListener('input', () => { setQuery({ q: el('meCondQuery').value.trim() }); renderConditions(); });
        condSorter = bindTableSort('meCondTable', 'sort', COND_DEFAULT_SORT, next => { condSort = next; renderConditions(); });

        el('meSubRefresh').addEventListener('click', loadSubscriptions);
        el('meSubRecipient').addEventListener('click', subscribeRecipient);
        el('meSubToConditions').addEventListener('click', () => showTab('conditions'));
        el('meSubEvent').addEventListener('change', () => {
            subEvent = el('meSubEvent').value;
            setQuery({ subEvent });
            renderSubscriptions();
        });
        el('meSubMode').addEventListener('change', () => { setQuery({ subMode: el('meSubMode').value }); renderSubscriptions(); });
        el('meSubQuery').addEventListener('input', () => { setQuery({ subQ: el('meSubQuery').value.trim() }); renderSubscriptions(); });
        subSorter = bindTableSort('meSubTable', 'subSort', SUB_DEFAULT_SORT, next => { subSort = next; renderSubscriptions(); });
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 템플릿의 처음 모양으로 되돌리고, 주소의 탭·거르기·정렬을 되살려 두 목록을 읽는다. */
    open() {
        conditions = [];
        subscriptions = [];
        subReady = false;
        el('meCondFilters').hidden = true;
        el('meCondTable').hidden = true;
        el('meCondGuide').hidden = true;
        el('meSubCount').textContent = '';
        showTab(tabFromAddress());
        // 목록 조건은 주소가 정본이다 — 읽어서 칸에 꽂고, 바뀔 때마다 주소에 되쓴다. 모르는 값은 select 가 전체로 읽는다.
        const address = new URLSearchParams(frameLocation.search);
        el('meCondEnabled').value = address.get('enabled') || '';
        el('meCondQuery').value = address.get('q') || '';
        condSort = sortFromAddress(condSorter, 'meCondTable', 'sort', COND_DEFAULT_SORT);
        subEvent = address.get('subEvent') || '';
        el('meSubMode').value = address.get('subMode') || '';
        el('meSubQuery').value = address.get('subQ') || '';
        subSort = sortFromAddress(subSorter, 'meSubTable', 'subSort', SUB_DEFAULT_SORT);
        return Promise.all([loadConditions(), loadSubscriptions()]);
    }
};
