/**
 * 범위(Universe) 화면.
 *
 * 소스 구성은 선 뒤에 못 바꾼다 — 소스 목록이 곧 그 범위의 정체이기 때문이다. 그래서 고칠 수
 * 있는 것은 이름뿐이고, DB 소스는 조립할 때 한 번 고른다.
 *
 * Semantic Layer 승인·Approval Rule 은 범위의 정체가 아니라 그 범위가 담은 것이라 행에서 따로 열린다 — 그리고 <b>자기가 선
 * 범위에서만</b> 열린다(rowActions). 그 하나를 표에서 바로 찾게 행에 표시하고 둘을 메뉴 밖에 꺼내 둔다.
 *
 * Assignment Condition 은 <b>열로</b> 보이기만 한다 — 고치는 자리는 Users 의 IdP 탭이다(IdP 가 보낸 값으로 역할·배정을
 * 정하는 일이 한 자리에 있어야 해서 옮겼다). 열은 남긴다: 두 범위의 조건이 겹치는 것은 범위 목록 옆에서도 보여야 한다.
 *
 * System Admin 이 아닌 사람에게 제 범위 하나만 보이면 표와 조건 줄 대신 그 범위를 카드 하나로 보인다({@link ownCardRow}) — 한 줄뿐인
 * 목록에는 찾을 것도 정렬할 것도 없다. 만들기·해체를 하는 System Admin 에게는 하나뿐이어도 표다.
 *
 * 주소: `?q=` 이름 거르기 · `?u=<id>` 그 범위의 이름 바꾸기 창. 창을 닫으면 지운다. 못 여는 창을 가리키는 주소(`&open=…`)는 지운다.
 * Semantic Layer 승인·Approval Rule 창은 닫힘을 알려 주지 않아 주소에 싣지 않는다.
 *
 * web_quvi operations/universes.js 의 사본. 다른 것은 다섯이다.
 *  - 카드: 위의 카드 하나는 앱에만 있다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소. 앱은 한 문서라 화면이 설 때마다 {@link Universes.open} 이 새로 연 페이지처럼
 *    주소를 다시 읽는다.
 *  - 읽기·쓰기: REST 대신 호스트를 거친 도구(core/universes-api.js). 쓰기는 부를 때마다 사람이 카드에서 정한다. 지금 사람이 선 범위는
 *    연결이 선 Universe(ReadVersions)이고, 만들기·해체를 여는 역할은 역할에서 읽는다 — web_quvi 는 둘을 서버가 data- 로 심었다.
 *  - 해체: 지워질 것을 세어 보이고 이름을 다시 치게 하는 것은 해체 카드(EditUniverses dissolve)다 — 화면이 미리 세어 묻고 카드가 또
 *    물으면 이름을 두 번 친다. 그래서 화면은 묻지 않고 카드를 세운다.
 *  - Starter Question 창은 없다 — 문항을 보고 고치는 일은 사람이 대화로 묻고 agent 가 같은 도구로 한다. 행에 그 단추가 서지 않고,
 *    그 창을 가리키던 주소(`open=starters`)는 지운다.
 */
import { guard, notify, el, esc, clipCell, formModal, setQuery } from '../shared/ops-common.js';
import '../shared/clip.js';
import '../shared/loading.js';
import { parseSort, formatSort, sortRows, bindSort, sortColumns } from '../shared/table-sort.js';
import { openSlGovernance } from './sl-governance.js';
import { openApprovalRules } from './approval-rules.js';
import { bindRowMenus } from '../shared/row-menu.js';
import { frameLocation } from '../core/frame-history.js';
import { apiGet, apiPost } from '../core/universes-api.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { holdsAny } from '../core/roles.js';
import { GATES } from '../registry.js';

let rows = [];
let dbSources = [];
/** DB Source 목록을 받았나. 못 받은 채 조립하면 소스 없는 Universe 가 서고, 소스는 조립 뒤에 못 더한다. */
let dbSourcesLoaded = false;
/** 범위 id → Assignment Condition. 조건이 없는 범위는 안 담긴다. */
let conditions = {};
/** 지금 사람이 선 범위. System Admin 에게는 목록이 여럿이지만 고칠 수 있는 것은 여전히 이 하나뿐이다. */
let ownUniverseId = null;
/** 만들기·해체는 System Admin 만 — 화면을 가리는 값이지 권한의 근거가 아니다(quvi-data 가 다시 잰다). */
let canLifecycle = false;
/** 늦게 도착한 응답이 그 사이 새로 부른 목록을 덮어쓰지 않게 하는 표. */
let loadToken = 0;
let loadFailed = false;
const DEFAULT_SORT = { col: 'name', dir: 'asc' };
let sort = DEFAULT_SORT;
const SORT_BY = {
    dbSources: r => (r.dbSources || []).map(s => s.label).filter(Boolean).join(', ')
};

async function load() {
    const token = ++loadToken;
    // 둘은 서로를 안 기다린다 — 줄 세우면 화면이 두 번의 왕복만큼 비어 있다.
    const [universes, dbs, conds] = await Promise.all([
        guard(() => apiGet('/universes'), I18n.t('resources.uv.loadFailed')),
        guard(() => apiGet('/db-sources?includeInactive=false'), I18n.t('resources.db.loadFailed')),
        guard(() => apiGet('/universes/assignment-conditions'), I18n.t('resources.uv.conditions.loadFailed'))
    ]);
    if (token !== loadToken) return;
    // 못 읽은 목록을 "조립한 Universe 가 없다" 로 그리지 않는다 — 없는 줄 알고 새로 조립하게 된다.
    loadFailed = universes === undefined;
    rows = universes || [];
    dbSources = dbs || [];
    dbSourcesLoaded = dbs !== undefined;
    conditions = conds || {};
    render();
    if (!loadFailed) fillSources(token);
}

function isOwn(universeId) {
    return ownUniverseId !== null && Number(universeId) === ownUniverseId;
}

function filtered() {
    const q = el('uvSearch').value.trim().toLowerCase();
    return q ? rows.filter(r => (r.name || '').toLowerCase().includes(q)) : rows;
}

/** 카드로 보일 범위. 남의 범위 하나만 보이는 사람에게는 열 수 있는 것이 없어 카드가 아니라 이유를 단 표다. */
function ownCardRow() {
    return !canLifecycle && rows.length === 1 && isOwn(rows[0].universeId) ? rows[0] : null;
}

function showCard(row) {
    el('uvCard').hidden = !row;
    el('uvFilters').hidden = !!row;
    el('uvList').hidden = !!row;
    el('uvCard').innerHTML = row ? cardHtml(row) : '';
}

function cardHtml(r) {
    const field = (label, value, desc, control) => `<div class="settings-field universes__field">
            <div class="settings-field__label universes__field-label">${esc(I18n.t(label))}</div>
            <div class="settings-field__text">${value}<p class="settings-field__desc">${esc(I18n.t(desc))}</p></div>
            ${control || ''}
        </div>`;
    const open = (act, label) => `<button type="button" class="button button--sm button--dark" data-act="${act}"
                aria-label="${esc(I18n.t(label))} ${esc(I18n.t('resources.uv.card.open'))}">${esc(I18n.t('resources.uv.card.open'))}</button>`;
    return `<section class="card universes__card" data-id="${esc(r.universeId)}">
        <div class="card__header card__header--bar">
            <h3 class="card__title universes__card-title">${esc(r.name || '')}</h3>
            <div class="card__actions"><button type="button" class="button button--xs button--dark" data-act="rename">${esc(I18n.t('resources.uv.rename'))}</button></div>
        </div>
        <div class="settings-fields">
            ${field('resources.uv.col.dbSources', `<div>${sourceCell(r.dbSources, s => s.label)}</div>`, 'resources.uv.card.dbSources.desc')}
            ${field('resources.uv.condition', `<div>${conditionCell(r.universeId)}</div>`,
                conditions[r.universeId] ? 'resources.uv.card.condition.desc' : 'resources.uv.condition.movedHint')}
            ${field('resources.gov.button', `<div>${esc(I18n.t('resources.uv.card.governance'))}</div>`, 'resources.uv.card.appliesAtOnce',
                open('governance', 'resources.gov.button'))}
            ${field('resources.approval.button', `<div>${esc(I18n.t('resources.uv.card.approval'))}</div>`, 'resources.uv.card.appliesAtOnce',
                open('approval', 'resources.approval.button'))}
        </div>
    </section>`;
}

function render() {
    const card = ownCardRow();
    showCard(card);
    if (card) return;
    const list = sortRows(filtered(), sort, SORT_BY);
    el('uvTotal').textContent = loadFailed ? '—' : String(list.length);
    const body = el('uvBody');
    const empty = el('uvEmpty');
    if (list.length === 0) {
        body.innerHTML = '';
        empty.textContent = I18n.t(loadFailed ? 'resources.uv.loadFailed'
            : rows.length === 0 ? 'resources.uv.empty' : 'resources.uv.noMatch');
        empty.hidden = false;
        return;
    }
    empty.hidden = true;
    body.innerHTML = list.map(r => {
        const own = isOwn(r.universeId);
        const name = own ? `<span class="pill-row"><span>${esc(r.name || '')}</span><span class="pill pill--blue">${esc(I18n.t('resources.uv.own'))}</span></span>` : esc(r.name || '');
        // 폰 폭에서는 DB Source·조건 칸을 접고 이름 아래 줄로 올린다 — 칸이 다 서면 승인·관리 단추가 화면 밖에 선다.
        const meta = `<div>${sourceCell(r.dbSources, s => s.label)}</div>`
            + (conditions[r.universeId] ? `<div>${esc(I18n.t('resources.uv.condition'))} ${conditionCell(r.universeId)}</div>` : '');
        return `<tr data-id="${esc(r.universeId)}"${own ? ' class="admin-table__row--own"' : ''}>
        <td class="universes__name">${name}<div class="universes__row-meta">${meta}</div></td>
        <td class="cell-wrap cell-wrap--min universes__col-wide">${sourceCell(r.dbSources, s => s.label)}</td>
        <td class="universes__col-wide">${conditionCell(r.universeId)}</td>
        <td class="admin-table__actions"><div class="universes__actions">${rowActions(r, own)}</div></td>
    </tr>`;
    }).join('');
}

/**
 * 행의 손잡이. Semantic Layer 승인·Approval Rule 은 자기가 선 범위에서만 열린다 — 남의 범위 것은
 * <b>System Admin 도</b> 고치지 못한다(범위 안의 내용물은 역할이 아니라 범위로 갈린다). 그래서 자기 행에서는 button 으로
 * 꺼내 두고, 다른 행의 메뉴에는 잠근 채 이유를 단다 — 지우면 열자마자 403 이 뜨고, 그 거절은 권한 문제처럼 읽힌다.
 */
function rowActions(r, own) {
    const button = (act, text) =>
        `<button type="button" class="button button--xs button--dark" data-act="${act}">${esc(text)}</button>`;
    const item = (act, text, lockedReason) => lockedReason
        ? `<button type="button" class="menu__item" role="menuitem" disabled data-tooltip="${esc(lockedReason)}"
                   data-tooltip-pos="left">${esc(text)}</button>`
        : `<button type="button" class="menu__item" role="menuitem" data-act="${act}">${esc(text)}</button>`;
    const upFront = own ? `${button('governance',I18n.t('resources.gov.button'))} ${button('approval', I18n.t('resources.approval.button'))} ` : '';
    return `${upFront}<div class="menu">
        <button type="button" class="button button--xs button--dark menu__trigger" aria-haspopup="true"
                aria-expanded="false">${esc(I18n.t('resources.uv.actions'))}</button>
        <div class="menu__list" role="menu" hidden>
            ${item('rename', I18n.t('resources.uv.rename'))}
            ${own ? '' : item('governance', I18n.t('resources.gov.button'), I18n.t('resources.gov.notOwn'))}
            ${own ? '' : item('approval', I18n.t('resources.approval.button'), I18n.t('resources.approval.notOwn'))}
            ${canLifecycle ? `<button type="button" class="menu__item menu__item--danger" role="menuitem" data-act="delete">${esc(I18n.t('resources.uv.disband'))}</button>` : ''}
        </div>
    </div>`;
}

/** 창을 여는 조작 — 열려 있는 동안 주소가 그 창을 가리킨다. 이름 바꾸기가 기본이라 `open` 을 안 적는다. */
const OPENERS = { rename: id => rename(id) };

async function runAction(act, id) {
    if (act === 'governance') return openGovernance(id);
    if (act === 'approval') return openApproval(id);
    if (act === 'delete') return dissolve(id);
    if (!OPENERS[act]) return;
    setQuery({ u: id, open: act === 'rename' ? null : act });
    try {
        await OPENERS[act](id);
    } finally {
        setQuery({ u: null, open: null });
    }
}

/** 주소가 가리키는 창을 다시 연다. 못 여는 주소(없는 범위·없는 창)는 지운다. */
function restoreOpen() {
    const p = new URLSearchParams(frameLocation.search);
    if (!p.has('u')) return;
    const id = Number(p.get('u'));
    const act = p.get('open') || 'rename';
    const clear = () => setQuery({ u: null, open: null });
    if (loadFailed || !OPENERS[act]) return clear();
    if (!rows.some(r => r.universeId === id)) {
        notify(I18n.t('resources.uv.notFound'), 'error');
        return clear();
    }
    runAction(act, id);
}

async function openGovernance(id) {
    const row = rows.find(r => r.universeId === id) || {};
    await openSlGovernance(id, row.name);
}

async function openApproval(id) {
    const row = rows.find(r => r.universeId === id) || {};
    await openApprovalRules(id, row.name);
}

/**
 * 소스 칸. 세 상태를 구별한다 — `undefined` 아직 묻는 중 · `null` 못 읽음 · 배열 읽음.
 * 못 읽은 것을 "없음" 으로 그리면 해체해도 되는 빈 범위로 보인다.
 */
function sourceCell(list, nameOf) {
    if (list === undefined) return '…';
    if (list === null) return `<span data-tooltip="${esc(I18n.t('resources.uv.sourcesUnreadable'))}">—</span>`;
    // 소스마다 한 줄이다 — ', ' 로 이어 한 줄에 자르면 둘째 소스부터는 보이지 않고, 소스 구성을 볼 자리가 여기뿐이다.
    const names = list.map(nameOf).filter(Boolean);
    return names.length ? names.map(n => clipCell(n)).join('') : esc(I18n.t('resources.none'));
}

/**
 * 소스 구성은 범위마다 따로 물어야 한다 — 목록 응답에 실려 오지 않는다. 한꺼번에 보내고,
 * 다 오면 표를 다시 그린다: 도착 순서대로 셀에 직접 쓰면 그 사이에 다시 그려진 표에 옛 값이
 * 얹힌다.
 */
async function fillSources(token) {
    const results = await Promise.all(rows.map(r =>
        apiGet('/universes/' + r.universeId + '/sources').catch(() => null)));
    if (token !== loadToken) return;
    rows.forEach((r, i) => {
        r.dbSources = results[i] ? (results[i].dbSources || []) : null;
    });
    if (results.some(r => r === null)) notify(I18n.t('resources.uv.sourcesUnreadableSome'), 'error');
    render();
}

async function create() {
    if (!dbSourcesLoaded) {
        notify(I18n.t('resources.uv.create.sourcesNotReady'), 'error');
        return;
    }
    const values = await formModal({
        title: I18n.t('resources.uv.create.title'),
        submitLabel: I18n.t('resources.uv.create.submit'),
        fields: [
            { key: 'name', label: I18n.t('ops.name'), type: 'text', required: true },
            // 여럿 고르기다. 하나만 고르는 칸으로 두면 여기서 고르지 못한 소스를 <b>영영</b>
            // 못 넣는다 — 소스 구성은 선 뒤에 못 바꾸기 때문이다.
            { key: 'dbConnectionIds', label: I18n.t('resources.uv.create.dbSources'), type: 'multiselect',
              options: dbSources.map(s => ({ value: s.id, label: s.label })),
              hint: I18n.t('resources.uv.create.dbSources.hint'), hintShown: true }

        ],
        values: {},
        save: async v => { await apiPost('/universes', { name: v.name, dbConnectionIds: (v.dbConnectionIds || []).map(Number) }); },
        failureLabel: I18n.t('resources.uv.create.failed')
    });
    if (!values) return;
    notify(I18n.t('resources.uv.create.done'), 'success');
    await load();
}

async function rename(id) {
    const row = rows.find(r => r.universeId === id);
    const values = await formModal({
        title: I18n.t('resources.uv.rename.title'), fields: [{ key: 'name', label: I18n.t('ops.name'), type: 'text', required: true }],
        values: { name: row ? row.name : '' }, submitLabel: I18n.t('ops.save'),
        save: async v => { await apiPost('/universes/' + id + '/rename', { name: v.name }); },
        failureLabel: I18n.t('resources.uv.rename.failed')
    });
    if (!values) return;
    await load();
}

/** 조건이 없는 범위는 빈칸이 아니라 `—` 다 — 빈칸은 "아직 안 읽었다" 로도 읽힌다. */
function conditionCell(universeId) {
    const condition = conditions[universeId];
    return condition ? `<code>${esc(condition)}</code>` : '—';
}

/** 해체 — 되돌릴 수 없다. 지워질 것의 수·남는 것·막는 까닭과 이름 다시 치기는 해체 카드가 보이고 묻는다. */
async function dissolve(id) {
    if (await guard(() => apiPost('/universes/' + id + '/delete', {}), I18n.t('resources.uv.delete.failed')) === undefined) return;
    notify(I18n.t('resources.uv.delete.done'), 'success');
    await load();
}

let sorter = null;
// 화면이 설 때마다 하나 — 늦게 끝난 앞 열기가 뒤 열기의 주소 창을 열지 않게.
let openToken = 0;

export const Universes = {
    /** 한 번만 부른다 — web_quvi 의 DOMContentLoaded 가 하던 것 가운데 듣기를 건다. */
    mount() {
        el('uvSearch').addEventListener('input', () => {
            setQuery({ q: el('uvSearch').value.trim() });
            render();
        });
        sorter = bindSort(el('uvTable'), { sort, defaultSort: DEFAULT_SORT, onChange: next => {
            sort = next;
            setQuery({ sort: formatSort(next, DEFAULT_SORT) });
            render();
        } });
        el('uvRefresh').addEventListener('click', load);
        el('uvCreate').addEventListener('click', create);
        bindRowMenus(el('uvBody'));
        [el('uvBody'), el('uvCard')].forEach(box => box.addEventListener('click', ev => {
            const item = ev.target.closest('[data-act]');
            if (!item) return;
            runAction(item.getAttribute('data-act'), Number(item.closest('[data-id]').getAttribute('data-id')));
        }));
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소를 읽고, 선 범위를 안 뒤 처음 읽는다. */
    async open() {
        const mine = ++openToken;
        showCard(null);
        Loading.into(el('uvEmpty'));
        // 읽는 동안 건수를 0 으로 두지 않는다 — 0 은 "없다" 로 읽힌다.
        Loading.into(el('uvTotal'), { inline: true });
        el('uvBody').innerHTML = '';
        canLifecycle = holdsAny(GATES.UNIVERSE_LIFECYCLE);
        el('uvCreate').hidden = !canLifecycle;
        const params = new URLSearchParams(frameLocation.search);
        el('uvSearch').value = params.get('q') || '';
        sort = parseSort(params.get('sort'), { columns: sortColumns(el('uvTable')), defaultSort: DEFAULT_SORT });
        sorter.set(sort);
        // 선 범위를 모르면 어느 행도 내 것으로 그리지 않는다 — 고칠 수 없는 행에 단추를 세우면 열자마자 거절된다.
        ownUniverseId = await SemanticLayerAPI.getUniverseId().then(Number, () => null);
        if (mine !== openToken) return;
        await load();
        if (mine !== openToken) return;
        restoreOpen();
    }
};
