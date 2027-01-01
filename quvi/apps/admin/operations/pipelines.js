/**
 * Pipelines 화면 — MCP Servers · Agent 와 같은 목록 틀(framed-list)이다. 왼쪽 목록은 폴더 묶음이고, 고른 Pipeline 이 위 탭으로 서며,
 * 판은 pipeline-pane 이 그린다. Pipeline 하나의 주소는 `#id`, 판 안의 탭은 `?tab=` 이다.
 *
 * 목록 줄은 이름 · 판정 점(성공·실패·도는 중·멈춤) · 대상 DB Source 꼬리표만 — 나머지는 판이 말한다(DP-C2).
 * 하나도 없으면 목록 틀 대신 첫 순서 카드가 선다: agent 에게 초안 받기 · 직접 만들기.
 *
 * web_quvi operations/pipelines.js 의 사본. 다른 것은 셋이다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소. 앱은 한 문서라 모듈 꼭대기의 일과 DOMContentLoaded 가 {@link Pipelines} 의
 *    mount(한 번)·open(화면이 설 때마다)이고, hashchange 대신 뒤로·앞으로 가기가 pop 을 부른다.
 *  - 길: REST 대신 core/pipelines-api.js(ReadPipelines). 폴더는 core/list-folders-api.js(ReadPipelines·EditPipelines 의 폴더).
 *  - agent 에게 초안 받기: 콘솔 대화 화면이 앱에 없어 [+] 메뉴의 그 줄과 첫 순서 카드의 그 단추를 그리지 않는다 — 카드의 1 단계 글은
 *    남는다(앱 곁의 agent 에게 묻는 길이다).
 */
import { guard, el, esc, userNames } from '../shared/ops-common.js';
import { apiGet } from '../core/pipelines-api.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { framedList } from '../shared/framed-list.js';
import { navFolders } from './nav-folders.js';
import { pipelinePane } from './pipeline-pane.js';
import { openDefinitionForm } from './pipeline-form.js';

const PLUS = '<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.25" stroke-linecap="round"'
    + ' aria-hidden="true"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg>';

let host = null;

let rows = [];
let loaded = false;
let names = new Map();
let framed = null;
let folders = null;
let pane = null;
// 화면이 다시 설 때마다 읽기를 새로 시작한다 — 늦게 온 앞의 이름 읽기가 지금 것을 덮지 않게.
let opening = 0;

const byId = id => rows.find(p => String(p.id) === String(id));

// 판정 점 — 도는 중 · 멈춤 · 마지막 실행의 결과(quvi-data 의 state 가 그 순서로 먼저 맞는 것이다). 글자는 hover 이름표다.
function markOf(p) {
    const s = p.state;
    if (s === 'RUNNING' || s === 'WAITING') return { tone: 'running', label: I18n.t('pipeline.state.' + s) };
    if (s === 'OFF') return { tone: 'neutral', label: I18n.t('pipeline.state.OFF') };
    if (s === 'SUCCEEDED') return { tone: 'success', label: I18n.t('pipeline.state.SUCCEEDED') };
    if (s === 'FAILED' || s === 'UNKNOWN') return { tone: 'error', label: I18n.t('pipeline.state.' + s) };
    if (s === 'BUDGET_STOPPED') return { tone: 'warning', label: I18n.t('pipeline.state.BUDGET_STOPPED') };
    return { tone: 'neutral', label: I18n.t('pipeline.state.none') };
}

function itemOf(p) {
    const target = p.targetDbSourceName || (p.targetDbSourceId != null ? '#' + p.targetDbSourceId : '');
    return {
        id: String(p.id),
        label: p.name,
        filterText: [p.name, target].filter(Boolean).join(' ').toLowerCase(),
        off: p.state === 'OFF',
        mark: markOf(p),
        tags: target ? [{ label: target }] : []
    };
}

function visible() {
    return rows.slice().sort((a, b) => String(a.name).localeCompare(String(b.name)));
}

// ── 만들기 ──────────────────────────────────────────────────────────────────

async function create() {
    const saved = await openDefinitionForm({ view: null, pipelines: rows });
    if (!saved) return;
    await load();
    if (saved.id != null && byId(saved.id) && framed) await framed.open(String(saved.id));
}

function searchAside() {
    const item = (id, key, descKey, attr = '') => `<button type="button" id="${id}" class="menu__item" role="menuitem"${attr}>${esc(I18n.t(key))}${
        descKey ? `<span class="menu__desc">${esc(I18n.t(descKey))}</span>` : ''}</button>`;
    return `<div class="menu pipelines__create">
        <button type="button" id="plCreateMenu" class="button button--sm button--primary button--square menu__trigger menu__trigger--icon"
                aria-haspopup="true" aria-expanded="false" aria-label="${esc(I18n.t('pipeline.createMenu'))}"
                data-tooltip="${esc(I18n.t('pipeline.createMenu'))}">${PLUS}</button>
        <div class="menu__list" role="menu" hidden>
            ${item('plCreate', 'pipeline.new', 'pipeline.createMenu.new.desc')}
            <div class="menu__divider" role="separator" data-folder-only></div>
            ${item('plNewFolder', 'pipeline.createMenu.folder', '', ' data-folder-only')}
        </div>
    </div>`;
}

function bindHead(list) {
    const trigger = list.querySelector('#plCreateMenu');
    const menu = trigger.parentNode.querySelector('.menu__list');
    const setOpen = open => {
        menu.hidden = !open;
        trigger.setAttribute('aria-expanded', String(open));
        if (open) place();
    };
    // 목록 칸은 넘치는 글을 자른다(접고 펴는 틀) — 칸 안에서 [+] 오른쪽 끝에 맞추면 설명이 긴 목록이 칸 왼쪽 밖으로 잘렸다.
    // 화면 위에 띄워 [+] 아래에서 오른쪽(판 쪽)으로 펴고, 창 오른쪽이 모자라면 그만큼 왼쪽으로 당긴다.
    const place = () => {
        menu.classList.add('menu__list--floating');
        const at = trigger.getBoundingClientRect();
        menu.style.top = (at.bottom + 4) + 'px';
        menu.style.left = Math.max(8, Math.min(at.left, window.innerWidth - menu.offsetWidth - 8)) + 'px';
    };
    trigger.addEventListener('click', ev => {
        ev.stopPropagation();
        list.querySelectorAll('[data-folder-only]').forEach(n => { n.hidden = !folders.writable(); });
        setOpen(menu.hidden);
    });
    menu.addEventListener('click', () => setOpen(false));
    document.addEventListener('click', ev => { if (!menu.hidden && !menu.contains(ev.target)) setOpen(false); });
    document.addEventListener('keydown', ev => { if (ev.key === 'Escape' && !menu.hidden) setOpen(false); });
    // 띄운 목록은 틀과 함께 움직이지 않는다 — 창 크기가 바뀌면 닫는다.
    window.addEventListener('resize', () => { if (!menu.hidden) setOpen(false); });
    list.querySelector('#plCreate').addEventListener('click', create);
    list.querySelector('#plNewFolder').addEventListener('click', () => folders.create());
}

// ── 첫 순서 카드 ────────────────────────────────────────────────────────────

// 하나도 없으면 목록 틀 대신 선다 — 「없음」과 만드는 길을 이 카드 한 곳에서 말한다.
function guide() {
    framed = null;
    host.classList.remove('framed-list', 'framed-list--closed');
    const step = (no, titleKey, descKey, action) => `<li class="start-guide__step">
            <b class="start-guide__head"><span class="start-guide__no">${no}</span><span>${esc(I18n.t(titleKey))}</span></b>
            <span class="start-guide__desc">${esc(I18n.t(descKey))}</span>${action}
        </li>`;
    host.innerHTML = `<section class="card start-guide pipelines__guide" aria-labelledby="plGuideTitle">
        <h3 class="start-guide__title" id="plGuideTitle">${esc(I18n.t('pipeline.guide.title'))}</h3>
        <p class="start-guide__sub">${esc(I18n.t('pipeline.guide.sub'))}</p>
        <ol class="start-guide__steps">
            ${step(1, 'pipeline.guide.draft', 'pipeline.guide.draft.desc', '')}
            ${step(2, 'pipeline.guide.create', 'pipeline.guide.create.desc',
                `<button type="button" class="button button--sm button--dark start-guide__action" data-guide="create">${esc(I18n.t('pipeline.new'))}</button>`)}
        </ol>
        <p class="start-guide__note">${esc(I18n.t('pipeline.guide.note'))}</p>
    </section>`;
    host.querySelector('[data-guide="create"]').addEventListener('click', create);
}

// ── 틀 ──────────────────────────────────────────────────────────────────────

function writeAddress(id) {
    frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + frameLocation.search + (id ? '#' + id : ''));
}

const addressed = () => decodeURIComponent(frameLocation.hash.slice(1)) || null;

function createFramed() {
    host.innerHTML = '';
    return framedList({
        host,
        key: 'List',
        idPrefix: 'pl',
        storageKey: 'quvi.pipelines.open',
        navOpenKey: 'quvi.pipelines.listOpen',
        title: I18n.t('pipeline.list.label'),
        searchLabel: I18n.t('pipeline.search.placeholder'),
        emptyText: I18n.t('pipeline.pick'),
        noMatchText: I18n.t('pipeline.emptyFiltered'),
        groups: () => folders.groups(visible(), p => String(p.id), false, itemOf),
        collapse: folders.collapse,
        exists: id => !!byId(id),
        renderItem: async (id, paneHost) => {
            writeAddress(id);
            await pane.render(id, paneHost);
        },
        bindFooter: nav => folders.wire(nav),
        searchAside: searchAside(),
        bindHead,
        labels: {
            name: id => { const p = byId(id); return p ? p.name : id; },
            close: name => I18n.t('pipeline.tab.close', name),
            closeDirty: name => I18n.t('pipeline.tab.close', name)
        }
    });
}

async function readList() {
    const list = await guard(() => apiGet('/pipelines'), I18n.t('pipeline.loadFailed'));
    if (list === undefined) return false;
    rows = list || [];
    loaded = true;
    return true;
}

/** 판이 바뀐 뒤 목록의 점·꼬리표만 다시 — 판은 이미 새로 읽었다. */
async function refreshList() {
    if (!await readList()) return;
    if (framed) framed.list();
}

async function load() {
    const [ok] = await Promise.all([readList(), folders.load()]);
    if (!ok) {
        // 못 읽은 목록을 "Pipeline 이 없다" 로 그리지 않는다.
        if (!loaded) host.innerHTML = `<div class="empty-state">${Loading.failHtml(I18n.t('pipeline.loadFailed'), { center: true })}</div>`;
        return;
    }
    if (!rows.length) {
        guide();
        return;
    }
    if (!framed) {
        framed = createFramed();
        await framed.render(null, addressed());
        return;
    }
    // 판에 연 Pipeline 이 사라졌으면 render 가 그 탭을 걷고 다음 탭을 그린다. 그대로 있으면 목록만 다시 그린다.
    if (framed.ids().some(id => !byId(id))) await framed.render();
    else framed.list();
}

export const Pipelines = {
    /** 한 번만 부른다 — web_quvi 가 모듈을 실을 때 하던 것. */
    mount() {
        host = el('plFrame');
        folders = navFolders({
            base: '/api/list-folders/pipeline',
            collapseKey: 'quvi.pipeline.collapsedFolders',
            nameOf: id => { const p = byId(id); return p ? p.name : id; },
            onChange: () => framed && framed.list(),
            hintKey: 'ops.folder.hintDeployment',
            allLabel: I18n.t('pipeline.list.all')
        });
        pane = pipelinePane({
            names: () => names,
            pipelines: () => rows,
            onChanged: () => refreshList(),
            onGone: () => load()
        });
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 목록을 읽고, 주소의 Pipeline 을 연다. 이미 선 틀은 남겨 연 탭을 그대로 둔다. */
    async open() {
        const mine = ++opening;
        if (!framed) Loading.into(host);
        const read = await userNames();
        if (mine !== opening) return;
        names = read;
        const before = framed;
        await load();
        // 처음 선 틀은 load 가 주소의 것을 열었다 — 남은 틀이면 주소가 가리키는 것을 열고, 아니면 지금 판을 다시 읽는다.
        if (!before || before !== framed || mine !== opening) return;
        const id = addressed();
        if (id && byId(id) && id !== framed.active()) await framed.open(id);
        else await framed.render();
    },
    /** 뒤로·앞으로 가기 — web_quvi 의 hashchange. */
    pop() {
        const id = addressed();
        if (framed && id && byId(id) && id !== framed.active()) framed.open(id);
    }
};
