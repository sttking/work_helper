/**
 * 우리가 무는 원격 MCP Server 카탈로그 — 목록 틀(framed-list)이다. 왼쪽 목록은 폴더 묶음이고, 고른 서버가 위 탭으로 서며, 판은
 * mcp-server-pane 이 그린다. 서버 하나의 주소는 `#서버 id` 다.
 *
 * Webhook 도 같은 목록에 선다. 목록 줄은 이름 · 상태 점 · 꼬리표(Webhook·대기)만 — 나머지 값은 판이 말한다.
 *
 * web_quvi operations/mcp-servers.js 의 사본. 다른 것은 셋이다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소(`?state=&type=` 와 `#서버 id`). 앱은 한 문서라 화면이 설 때마다
 *    {@link McpServers.open} 이 새로 연 페이지처럼 주소를 다시 읽고, 같은 화면 안의 뒤로 가기는 {@link McpServers.pop} 이 받는다.
 *    옛 `/admin/mcp-servers/{id}` 는 web_quvi 의 redirect 처럼 `#id` 로 옮긴다.
 *  - 길: 목록·폴더는 REST 대신 도구다(core/mcp-servers-api.js · core/list-folders-api.js). 폴더 옮기기도 부를 때마다 사람에게 묻는다.
 *  - 연 탭·접은 폴더: 앱 문서에는 브라우저 저장소가 없어 이 문서가 사는 동안만 남는다.
 */
import { el, esc, setQuery } from '../shared/ops-common.js';
import { framedList } from '../shared/framed-list.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { registerServer, registerWebhook, notifyRequest, pendingLabel, loadCatalog } from './mcp-server-form.js';
import { bindGuide, setGuideValues } from './integration-guide.js';
import { navFolders } from './nav-folders.js';
import { mcpServerPane } from './mcp-server-pane.js';
import { AppliedBar } from './applied-bar.js';

const PLUS = '<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.25" stroke-linecap="round"'
    + ' aria-hidden="true"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg>';
// 끔·반려는 한 칸이다 — 둘 다 지금 tool 을 내주지 않는 서버다.
const STATES = ['', 'active', 'pending', 'off'];
const TYPES = ['', 'WEBHOOK'];

let catalog = { approvalRequired: false, servers: [] };
let state = '';
let type = '';
let framed = null;

const byId = id => (catalog.servers || []).find(s => String(s.id) === String(id));
const nameOf = s => s.name || s.alias;

let folders = null;
let pane = null;

function mountParts() {
    folders = navFolders({
        base: '/api/list-folders/mcp-server',
        collapseKey: 'quvi.mcpServer.collapsedFolders',
        nameOf: id => { const s = byId(id); return s ? nameOf(s) : id; },
        onChange: () => framed && framed.list(),
        hintKey: 'ops.folder.hintDeployment',
        allLabel: I18n.t('resources.mcp.list.all')
    });

    pane = mcpServerPane({
        linkBase: el('mcp-servers-content').getAttribute('data-gateway-href') || '/admin/mcp-gateway',
        onChanged: () => load(),
        onGone: () => load()
    });
}

const off = s => s.state !== 'ACTIVE' || !s.enabled;

// 판정 점 — 승인을 기다리는 것이 먼저 보인다. 글자는 hover 이름표다.
function markOf(s) {
    if (s.pending) return { tone: 'warning', label: pendingLabel(s.pending) };
    if (s.state === 'PENDING_REGISTRATION') return { tone: 'warning', label: I18n.t('resources.mcp.state.pendingRegistration') };
    if (s.state === 'REJECTED_REGISTRATION') return { tone: 'error', label: I18n.t('resources.mcp.state.rejectedRegistration') };
    return s.enabled ? { tone: 'success', label: I18n.t('ops.on') } : { tone: 'neutral', label: I18n.t('ops.off') };
}

function itemOf(s) {
    const tags = [];
    if (s.webhook) tags.push({ label: I18n.t('resources.mcp.type.WEBHOOK') });
    if (s.pending) tags.push({ label: I18n.t('resources.mcp.filter.pendingShort'), tone: 'warning' });
    return {
        id: String(s.id),
        label: nameOf(s),
        filterText: [s.name, s.alias, s.endpoint, s.title, s.description].filter(Boolean).join(' ').toLowerCase(),
        // 승인을 기다리는 줄은 흐리게 하지 않는다 — 눈이 가야 하는 줄이다.
        off: off(s) && !s.pending,
        mark: markOf(s),
        tags
    };
}

function matches(s) {
    if (type && (type === 'WEBHOOK') !== !!s.webhook) return false;
    if (state === 'active') return !off(s) && !s.pending;
    if (state === 'pending') return !!s.pending || s.state === 'PENDING_REGISTRATION';
    if (state === 'off') return off(s) && !s.pending && s.state !== 'PENDING_REGISTRATION';
    return true;
}

function visible() {
    return (catalog.servers || []).filter(matches)
        .sort((a, b) => String(nameOf(a)).localeCompare(String(nameOf(b))));
}

// ── 틀 ──────────────────────────────────────────────────────────────────────

function segmented(attr, values, current, labelOf, aria) {
    return `<div class="segmented segmented--sm" role="group" aria-label="${esc(aria)}">${values.map(v =>
        `<button type="button" class="segmented__option${v === current ? ' segmented__option--active' : ''}" ${attr}="${esc(v)}"
            aria-pressed="${v === current}">${esc(labelOf(v))}</button>`).join('')}</div>`;
}

const stateLabel = v => I18n.t({ '': 'resources.mcp.filter.state.all', active: 'ops.on', pending: 'resources.mcp.filter.pendingShort',
    off: 'resources.mcp.filter.offOrRejected' }[v]);
const typeLabel = v => I18n.t(v ? 'resources.mcp.type.WEBHOOK' : 'resources.mcp.type.filter.any');

function searchAside() {
    const item = (id, label, desc, attr = '') => `<button type="button" id="${id}" class="menu__item" role="menuitem"${attr}>${esc(label)}${
        desc ? `<span class="menu__desc">${esc(desc)}</span>` : ''}</button>`;
    return `<div class="menu mcp-servers__create">
        <button type="button" id="mcpCreateMenu" class="button button--sm button--primary button--square menu__trigger menu__trigger--icon"
                aria-haspopup="true" aria-expanded="false" aria-label="${esc(I18n.t('resources.mcp.createMenu'))}"
                data-tooltip="${esc(I18n.t('resources.mcp.createMenu'))}">${PLUS}</button>
        <div class="menu__list" role="menu" hidden>
            ${item('mcpCreate', I18n.t('resources.mcp.createMenu.server'), I18n.t('resources.mcp.createMenu.server.desc'))}
            ${item('mcpImport', I18n.t('resources.mcp.createMenu.import'), I18n.t('resources.mcp.createMenu.import.desc'))}
            ${item('mcpCreateWebhook', I18n.t('resources.mcp.createMenu.webhook'), I18n.t('resources.mcp.createMenu.webhook.desc'))}
            <div class="menu__divider" role="separator" data-folder-only></div>
            ${item('mcpNewFolder', I18n.t('resources.mcp.createMenu.folder'), '', ' data-folder-only')}
            <div class="menu__divider" role="separator"></div>
            ${item('mcpServerGuideOpen', I18n.t('integration_guide.mcpServer.open'))}
        </div>
    </div>`;
}

function listHead() {
    return `<div class="mcp-servers__filters">
        ${segmented('data-mcp-state', STATES, state, stateLabel, I18n.t('ops.status'))}
        ${segmented('data-mcp-type', TYPES, type, typeLabel, I18n.t('resources.mcp.type'))}
    </div>`;
}

function bindHead(list) {
    const trigger = list.querySelector('#mcpCreateMenu');
    const menu = trigger.parentNode.querySelector('.menu__list');
    const setOpen = open => {
        menu.hidden = !open;
        trigger.setAttribute('aria-expanded', String(open));
    };
    trigger.addEventListener('click', ev => {
        ev.stopPropagation();
        list.querySelectorAll('[data-folder-only]').forEach(n => { n.hidden = !folders.writable(); });
        setOpen(menu.hidden);
    });
    menu.addEventListener('click', () => setOpen(false));
    document.addEventListener('click', ev => { if (!menu.hidden && !menu.contains(ev.target)) setOpen(false); });
    document.addEventListener('keydown', ev => { if (ev.key === 'Escape' && !menu.hidden) setOpen(false); });
    list.querySelector('#mcpCreate').addEventListener('click', () => create(false));
    list.querySelector('#mcpImport').addEventListener('click', () => create(true));
    list.querySelector('#mcpCreateWebhook').addEventListener('click', createWebhook);
    list.querySelector('#mcpNewFolder').addEventListener('click', () => folders.create());
    bindGuide('mcpServerGuideTemplate', 'mcpServerGuideOpen');
    const pick = (attr, set) => list.querySelectorAll(`[${attr}]`).forEach(btn => btn.addEventListener('click', () => {
        list.querySelectorAll(`[${attr}]`).forEach(b => {
            const on = b === btn;
            b.classList.toggle('segmented__option--active', on);
            b.setAttribute('aria-pressed', String(on));
        });
        set(btn.getAttribute(attr));
        setQuery({ state, type });
        framed.list();
    }));
    pick('data-mcp-state', v => { state = v; });
    pick('data-mcp-type', v => { type = v; });
}

function writeAddress(id) {
    frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + frameLocation.search + (id ? '#' + id : ''));
}

const addressed = () => decodeURIComponent(frameLocation.hash.slice(1)) || null;

function createFramed() {
    return framedList({
        host: el('mcpFrame'),
        key: 'Servers',
        idPrefix: 'mcp',
        storageKey: 'quvi.mcpServers.open',
        navOpenKey: 'quvi.mcpServers.listOpen',
        title: I18n.t('resources.mcp.list.label'),
        searchLabel: I18n.t('resources.mcp.filter.search'),
        emptyText: I18n.t('resources.mcp.pick'),
        noMatchText: I18n.t('resources.mcp.noMatch'),
        groups: () => folders.groups(visible(), s => String(s.id), !!(state || type), itemOf),
        collapse: folders.collapse,
        exists: id => !!byId(id),
        renderItem: async (id, host) => {
            writeAddress(id);
            await pane.render(id, host);
        },
        listFooter: () => (catalog.servers || []).length ? ''
            : `<p class="settings-hint framed-nav__empty">${esc(I18n.t('resources.mcp.empty'))}</p>`,
        bindFooter: nav => folders.wire(nav),
        searchAside: searchAside(),
        listHead: listHead(),
        bindHead,
        labels: {
            name: id => { const s = byId(id); return s ? nameOf(s) : id; },
            close: name => I18n.t('resources.mcp.tab.close', name),
            closeDirty: name => I18n.t('resources.mcp.tab.close', name)
        }
    });
}

async function load() {
    const [result] = await Promise.all([loadCatalog(), folders.load()]);
    catalog = result || { approvalRequired: false, servers: [] };
    if (result) AppliedBar.approval(result.approvalRequired);
    setGuideValues('mcpServerGuideTemplate', { callbackUrl: catalog.oauthCallbackUrl });
    if (!framed) {
        framed = createFramed();
        await framed.render(null, addressed());
        return;
    }
    // 판에 연 서버가 사라졌으면 render 가 그 탭을 걷고 다음 탭을 그린다. 그대로 있으면 목록만 다시 그린다 — 판은 이미 새로 읽었다.
    if (framed.ids().some(id => !byId(id))) await framed.render();
    else framed.list();
}

async function openCreated(created) {
    await load();
    if (created && created.id != null && byId(created.id)) await framed.open(String(created.id));
}

async function createWebhook() {
    const created = await registerWebhook({ approvalRequired: catalog.approvalRequired });
    if (!created) return;
    notifyRequest(created, I18n.t(created.state === 'ACTIVE' ? 'resources.wh.create.done' : 'resources.mcp.requested'));
    await openCreated(created);
}

async function create(byServerJson) {
    const created = await registerServer({ approvalRequired: catalog.approvalRequired, byServerJson });
    if (!created) return;
    notifyRequest(created, I18n.t(created.state === 'ACTIVE' ? 'resources.mcp.create.done' : 'resources.mcp.requested'));
    await openCreated(created);
}

// 주소의 `?state=&type=` 가 거르기의 정본이다. 목록에 없는 값은 전체로 읽는다(옛 주소의 rejected 는 끔·반려 칸이다).
function restoreFilters() {
    const p = new URLSearchParams(frameLocation.search);
    const s = p.get('state') === 'rejected' ? 'off' : (p.get('state') || '');
    state = STATES.includes(s) ? s : '';
    type = TYPES.includes(p.get('type') || '') ? (p.get('type') || '') : '';
}

// 옛 `/admin/mcp-servers/{id}` 는 목록의 `#id` 로 넘어온다(web_quvi McpServerViewController 의 redirect).
function legacyAddress() {
    const m = /^\/admin\/mcp-servers\/([^/]+)$/.exec(frameLocation.pathname);
    if (m) frameHistory.replaceState(null, '', '/admin/mcp-servers' + frameLocation.search + '#' + m[1]);
}

// 거르기 단추를 주소의 값으로 맞춘다 — 틀을 이미 세운 뒤 다른 주소로 다시 설 때.
function paintFilters() {
    const list = el('mcpServersList');
    if (!list) return;
    const paint = (attr, value) => list.querySelectorAll(`[${attr}]`).forEach(b => {
        const on = b.getAttribute(attr) === value;
        b.classList.toggle('segmented__option--active', on);
        b.setAttribute('aria-pressed', String(on));
    });
    paint('data-mcp-state', state);
    paint('data-mcp-type', type);
}

export const McpServers = {
    mount() {
        mountParts();
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소의 거르기·서버를 읽고 목록을 다시 읽는다. */
    async open() {
        legacyAddress();
        restoreFilters();
        paintFilters();
        await load();
        const id = addressed();
        if (framed && id && byId(id) && id !== framed.active()) await framed.open(id);
    },
    /** 같은 화면 안의 뒤로 가기 — web_quvi 의 hashchange 처럼 주소의 서버를 연다. */
    async pop() {
        restoreFilters();
        paintFilters();
        if (framed) framed.list();
        const id = addressed();
        if (framed && id && byId(id) && id !== framed.active()) await framed.open(id);
    }
};
