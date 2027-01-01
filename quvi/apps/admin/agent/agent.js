/**
 * Agent 화면 — node 를 축으로 그 node 가 받는 것을 펼치고 그 자리에서 고친다. web_quvi operations/agent.js 의 사본이고, 다른 것은
 * 넷이다: 읽기·쓰기는 core/agent-api.js 가 도구로 보낸다(쓰기는 이름으로 겨누므로 Branch 로 옮긴 행의 id 를 다시 보내지 않는다),
 * 주소는 frame-history 에 산다, Custom Context 탭은 없다(quring 의 Memory·Skill 화면이 옮겨 갔다 — Node 카드는 그 Node 에 실리는
 * 것을 보이기만 하고 Semantic Context 는 Semantic Layer 화면으로 잇는다), 화면은 `Agent.mount`·`open` 으로 선다.
 *
 * 본문(prompt · tool 의 description·parameters · response format · custom context)도 배선(어느 node 에 무엇을 거는가 ·
 * agentTypes · 실릴 node)도 version 의 값이라 version 줄이 가리키는 branch 위에서 고치고, main 이면 quvi-data 가 거절한다.
 * main 으로는 PR 로 오른다. main 에서도 고칠 수 있게 열어 두고, quvi-data 가 그 저장을 거절하면 공용 쓰기 계층이 Branch 를 묻고 세운다.
 *
 * ⛔ 판정을 여기 넣지 말 것 — seed 행 거부·branch 게이트·상한은 quvi-data 가 한다. 여기서 막는 것은 누를 수 없는 단추를
 * 누르게 두지 않는 것뿐이고, 그 판정도 quvi-data 가 준 값(productOwned·branch)으로만 한다.
 */
import { guard, notify, el, esc, formModal, confirmAction, textModal, setQuery, infoTip, clipCell, switchControl } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/agent-api.js';
import { bindTabs } from '../shared/bind-tabs.js';
import { sortRows } from '../shared/table-sort.js';
import { enableNode, disableNode, nodeFields, nodeValues, promptOptions, toolChoiceOptions, offDefaults, sortCategories, categoryLabel, wiringPatch, requirementOff, contextDraftQuery, DECISION_KEYS } from './agent-wiring.js';
import { mountCode, prettyJson, restoreJson, lineCount } from '../shared/code-field.js';
import { onFork } from '../core/branch-write.js';
import { VersionBar } from '../version/version-bar.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { canEditSl, holdsAny } from '../core/roles.js';
import { GATES } from '../registry.js';
import { editToolTuning } from './agent-tool-tuning.js';
import { SQL_AGENT, kindPill } from './agent-custom.js';
import { emptyRow } from './agent-list-table.js';
import { schemaRows } from './agent-tool-params.js';
import { loadDecodingRuleSummary, decodingRuleCard, sectionText as decodingSectionText, showNotApplied } from './agent-decoding-rule.js';
import { loadAnswerTextRule, answerTextCard, bindAnswerTextCard, templateCard, bindTemplateCard } from './agent-answer-text-rule.js';
import { loadDecisionSummary, loadDecisionHeads, decisionCard, DECISION_NODES, withoutHeadLabel, thresholdRefusal, markThreshold } from './agent-decision.js';
import { itemTabs } from '../shared/item-tabs.js';
import { framedList, LOCK } from '../shared/framed-list.js';
import { announceSave } from '../shared/citation-warnings.js';

const SL_PAGE = '/admin/semantic-layer';

const state = {
    universeId: null,
    versionId: null,
    branchName: null,
    groups: [],
    // 지금 보는 Node — 연 Node 탭의 목록은 nodeTabs 가 든다
    selected: null,
    prompts: [],
    tools: [],
    formats: [],
    // 지금 보는 version 의 Semantic Context 항목 id(custom context id).
    mainVersionId: null,
    semanticIds: new Set(),
    // 지금 보는 version 의 Universe 설정 — node 칸이 비었을 때 따르는 값. 못 읽었으면 null.
    universeSetting: null,
    // Branch 의 Tool Tuning. main 에는 없다 — 읽지 않고 빈 값으로 둔다.
    toolTuning: { descriptions: {}, responses: [] },
    // 지금 보는 version 의 Semantic Context 항목 — Node 카드가 이름으로 그 항목을 짚는다(Custom Context 목록은 앱에 없다).
    semanticItems: [],
    // main 위의 첫 쓰기가 판 Branch 에 앉았다 — 판 Branch 의 versionId 는 그 쓰기의 결과가 말하기 전까지 모른다.
    forked: false
};

const onBranch = () => state.versionId !== null || state.forked;
// version 줄이 지금 Branch 를 못 읽었다 — main 이라고 말하지도, main 의 빈 Tool Tuning 을 들지도 않는다.
const branchUnknown = () => !onBranch() && state.mainVersionId === null;

// 본문·배선은 version 의 값이라 Semantic Layer Editor 가 아니면 quvi-data 가 쓰기도 Branch 만들기도 거절한다 — 그 사람에게는
// 이 화면이 읽기 전용이다. 화면을 가리는 값이지 권한의 근거가 아니다(quvi-data 가 다시 잰다). 개인 custom context 는 version 밖이라
// 이 값과 무관하다.
const canEdit = canEditSl();
// Decoding Rule 을 읽는 사람인가 — SQL_AGENT 에 Decoding Rule 안쪽 탭을 세울지 정한다(권한의 근거는 아니다, 판도 그 사람에게만 그려진다).
const canOpenDecodingRule = () => holdsAny(GATES.DECODING_RULE) && !!el('plDecodingPart');
/** 이 화면에서 못 고치는 행 — 제품 소유이거나, 고칠 역할이 없다. */
const fixed = row => row.productOwned || !canEdit;

// ── main 위의 첫 저장 ──
// 이 화면의 행(prompt·tool·response format·custom context)은 Branch 로 복사될 때 새 id 를 받는다. main 에서 읽은 id 로
// 갓 판 Branch 에 쓰면 quvi-data 가 "없는 행" 으로 거절한다. 그래서 판 순간 main 의 id → Branch 의 같은 행 id 를 자연 키로
// 짝지어 두고(adopt), 쓰기와 화면의 id 조회는 전부 branchId() 를 거친다. 아직 다시 그리지 않은 카드(다른 카드에서 고치던 것)
// 의 손잡이가 main id 를 들고 있어도 같은 행에 앉는다.
const idMap = { prompt: new Map(), tool: new Map(), format: new Map() };

function branchId(kind, id) {
    const mapped = idMap[kind].get(String(id));
    return mapped === undefined ? id : mapped;
}

function pairIds(map, before, after, keyOf, idOf) {
    const byKey = new Map(after.map(r => [keyOf(r), idOf(r)]));
    before.forEach(r => {
        const id = byKey.get(keyOf(r));
        if (id !== undefined) map.set(String(idOf(r)), id);
    });
}

/** 고칠 사람인가 — 아니면 까닭을 알리고 멈춘다. main 이어도 그냥 쓴다: quvi-data 가 거절하면 공용 쓰기 계층이 Branch 를 묻는다. */
function editable() {
    if (canEdit) return true;
    notify(I18n.t('common.slEditorOnly'), 'warning');
    return false;
}

// main 위의 쓰기가 Branch 를 판 순간 — 화면을 그 Branch 로 옮기고 main 에서 든 행 id 를 Branch 의 같은 행 id 로 짝짓는다(아직 다시
// 그리지 않은 카드의 손잡이가 main 의 id 를 든다). Branch 마다 한 번만 돈다.
let adopting = null;
function adopt(branch) {
    if (adopting && adopting.versionId === branch.versionId) return adopting.done;
    const before = { prompts: state.prompts, tools: state.tools, formats: state.formats };
    const done = (async () => {
        state.versionId = branch.versionId == null ? state.versionId : branch.versionId;
        state.branchName = branch.branchName;
        state.forked = true;
        renderScope();
        await loadCatalogs();
        pairIds(idMap.prompt, before.prompts, state.prompts, p => p.name + '\u0000' + p.description, p => p.promptId);
        pairIds(idMap.tool, before.tools, state.tools, t => t.toolName, t => t.id);
        pairIds(idMap.format, before.formats, state.formats, f => f.formatName, f => f.id);
    })();
    adopting = { versionId: branch.versionId, done };
    return done;
}
onFork(adopt);


/** 확인 문구의 "어디에서" — main 이면 아직 이름이 없는 새 Branch 다. */
const whereText = () => state.branchName || I18n.t('sl_version.fork.newBranch');

const promptById = id => state.prompts.find(p => String(p.promptId) === String(branchId('prompt', id)));
const toolById = id => state.tools.find(t => String(t.id) === String(branchId('tool', id)));
const formatById = id => state.formats.find(f => String(f.id) === String(branchId('format', id)));

// 카드의 코드 칸 — 그릴 때 자리(mounts)를 모았다가 그 카드를 DOM 에 붙인 뒤 띄운다. 카드를 다시 그릴 때는 그 카드의 것만 닫는다 —
// 다른 카드에서 고치던 본문이 날아가지 않게. 저장은 여기서 값을 읽는다.
let mounts = [];
const cardEditors = new Map(); // editor key → { field, node, sizeKey, compact, card }
// 사람이 손잡이로 끌어 둔 높이 — 카드를 다시 그리면(저장, main 위 첫 저장이 판 Branch 로 옮겨 갈 때) 칸이 줄 수 높이로
// 돌아가지 않게 되건다. 셸에서 Branch 를 골라 바꾸면 페이지를 새로 열므로 처음 높이로 돌아간다.
// editor key 의 행 id 는 Branch 마다 다르므로(main 위 첫 저장도 Branch 를 판다) adopt() 의 자연 키로 건다.
const draggedHeights = new Map(); // sizeKey → style.height

// 다른 탭에서 돌아와 다시 세우는 본문(sizeKey → 고쳐 둔 본문) — 그리는 동안만 있다. 띄울 때의 값(initial)은 저장값 그대로라 고친 표시가 남는다.
let restoring = null;

function mountIn(root, cardKey) {
    mounts.forEach(m => {
        const node = root.querySelector(m.selector);
        if (!node) return;
        const sizeKey = m.sizeKey || m.key;
        const back = !m.readOnly && restoring ? restoring.get(sizeKey) : undefined;
        const field = mountCode(node, back === undefined ? m : { ...m, value: back });
        if (draggedHeights.has(sizeKey)) {
            node.style.height = draggedHeights.get(sizeKey);
            node.setAttribute('data-resized', '');
        }
        cardEditors.set(m.key, { field, node, sizeKey, compact: m.compact, card: m.card || cardKey, initial: m.value, readOnly: m.readOnly });
    });
    mounts = [];
}

function disposeCards(cardKey) {
    cardEditors.forEach((e, k) => {
        if (cardKey && e.card !== cardKey) return;
        if (e.node.hasAttribute('data-resized')) draggedHeights.set(e.sizeKey, e.node.style.height);
        e.field.dispose();
        cardEditors.delete(k);
    });
    if (!cardKey) mounts = [];
}

// 카드를 다시 그리면(저장 뒤 포함) 띄울 때의 값이 새 기준이 된다 — 그래서 띄운 값과만 견준다.
const sameText = (a, b) => String(a ?? '').replace(/\r\n/g, '\n') === String(b ?? '').replace(/\r\n/g, '\n');

function editorsDirty() {
    return Array.from(cardEditors.values()).some(e => !e.readOnly && !sameText(e.field.value(), e.initial));
}

function cardValue(key) {
    const e = cardEditors.get(key);
    if (!e) return null;
    return e.compact === undefined ? e.field.value() : restoreJson(e.field.value(), e.compact);
}

function sizeLabel(text) {
    const t = text || '';
    const lines = lineCount(t);
    return I18n.t(lines === 1 ? 'agent.size.one' : 'agent.size.many', lines.toLocaleString(), t.length.toLocaleString());
}

function versionQs(prefix = '?') {
    return state.versionId ? prefix + 'versionId=' + encodeURIComponent(state.versionId) : '';
}

// ── 범위 ──

// web_quvi 는 운영자 채널 포인터를 읽었다 — 앱은 version 줄이 읽은 지금 Branch 다(version/version-bar.js).
async function resolveVersion() {
    state.versionId = null;
    state.branchName = null;
    state.mainVersionId = null;
    state.forked = false;
    const active = await VersionBar.load();
    if (!active || !active.versionId) return;
    if (active.isMain) {
        state.mainVersionId = active.versionId;
    } else {
        state.versionId = active.versionId;
        state.branchName = active.branchName;
    }
}

// 지금 어느 branch 인가는 셸의 version 줄이 말한다. main 이면 고친 것이 어디로 가는지를 그 줄의 고르기 곁에 적는다.
function renderScope() {
    // version 줄은 모든 화면의 것이다 — 읽는 사이 다른 화면으로 옮겨 갔으면 그 화면의 줄에 적지 않는다.
    if (!el('agent-content').hidden) {
        if (onBranch() || branchUnknown() || !canEdit) VersionBar.note(null);
        else VersionBar.note(I18n.t('agent.mainNotice'), I18n.t('agent.mainNotice.help'));
    }
    el('plEditorOnlyNotice').hidden = canEdit;
}

async function loadCatalogs() {
    await loadBodies(guard);
    await loadVersionValues();
}

async function loadBodies(read) {
    const qs = versionQs();
    const [prompts, tools, formats] = await Promise.all([
        read(() => apiGet('/agent/prompts' + qs), I18n.t('agent.load.prompts')),
        read(() => apiGet('/agent/tools' + qs), I18n.t('agent.load.tools')),
        read(() => apiGet('/agent/response-formats' + qs), I18n.t('agent.load.formats'))
    ]);
    state.prompts = prompts || [];
    state.tools = tools || [];
    state.formats = formats || [];
}

async function loadVersionValues() {
    await loadToolTuning();
    await loadSemanticIds();
    await loadUniverseSetting();
}

/** Branch 에서 못 읽으면 null(모름) — 빈 값으로 두면 그 값을 든 창의 저장(통째로 바꾸기)이 Branch 의 Tool Tuning 을 지운다. */
async function loadToolTuning() {
    state.toolTuning = onBranch() || branchUnknown()
        ? (await guard(() => apiGet('/agent/tool-tuning' + versionQs()), I18n.t('agent.tuning.loadFailed'))) || null
        : { descriptions: {}, responses: [] };
}

const tunedDescription = name => !!state.toolTuning
    && Object.keys(state.toolTuning.descriptions || {}).some(k => sameName(k, name));

/**
 * 이 version 의 Semantic Context 항목. 못 읽으면 빈 집합 — 그때 그 항목들은 이 화면에서 고칠 수 있는 것처럼 서지만,
 * 쓰는 길은 같은 custom context 경로라 결과가 갈리지 않는다.
 */
async function loadSemanticIds() {
    try {
        const data = await SemanticLayerAPI.getSemanticContext();
        state.semanticItems = (data && data.items) || [];
        state.semanticIds = new Set(state.semanticItems.map(c => String(c.id)));
    } catch (e) {
        console.warn('[Agent] failed to read Semantic Context:', e);
        state.semanticItems = [];
        state.semanticIds = new Set();
    }
}

/** 못 읽으면 null — 그때 Universe 설정을 따르는 칸은 막지 않는다(requirementOff). */
async function loadUniverseSetting() {
    try {
        state.universeSetting = (await apiGet('/settings' + versionQs())) || null;
    } catch (e) {
        console.warn('[Agent] failed to read the Universe settings:', e);
        state.universeSetting = null;
    }
}

const isSemantic = item => !!item && state.semanticIds.has(String(item.id));
const semanticHref = item => SL_PAGE + '?tab=context' + (item ? '&item=' + encodeURIComponent(item.title) : '');
const semanticBadge = () => `<span class="pill pill--purple" translate="no">Semantic Context</span>`;

function semanticLink(item, key) {
    return `<a class="button button--xs button--dark" href="${esc(semanticHref(item))}">${esc(I18n.t(key))}</a>`;
}

// ── 왼쪽: node 목록 ──

async function readNodes(read) {
    state.groups = (await read(() => apiGet('/agent/nodes' + versionQs()), I18n.t('agent.load.nodes'))) || [];
}

async function loadNodes() {
    await readNodes(guard);
    renderNav();
}

/**
 * 줄 오른쪽에는 node 마다 다른 것만 싣는다 — tool 개수(tool calling node), 이 node 에 실리는 universe custom context 개수.
 * prompt 개수는 node 종류가 정해(user prompt 칸이 있으면 둘) 고르는 데 도움이 안 되므로 싣지 않는다.
 */
function nodeSub(node) {
    if (!node.enabled) return I18n.t('agent.ctx.reason.off');
    const parts = [];
    if (node.toolCalling) parts.push(I18n.t('agent.nav.tools', (node.tools || []).length));
    const cc = node.customContext;
    if (cc && cc.slot && cc.targeting > 0) parts.push(I18n.t('agent.nav.custom', cc.targeting));
    return parts.join(' · ');
}

/**
 * 고칠 것이 있는 node 에만 서는 경고 — 사유는 quvi-data 가 지어 보낸 꼬리표 그대로 싣는다(prompt 의 "(!) …", tool 의 tag).
 * custom context 는 겨눈 항목이 있는데 prompt 에 자리가 없을 때만 — 자리가 없는 것 자체는 node 의 설계일 수 있다.
 */
function nodeWarnings(node) {
    if (!node.enabled) return [];
    const out = [];
    [[I18n.t('agent.ctx.systemPrompt'), node.systemPrompt], [I18n.t('agent.ctx.userPrompt'), node.userPrompt]].forEach(([label, summary]) => {
        const at = summary ? summary.indexOf('  (!)') : -1;
        if (at >= 0) out.push(label + ': ' + summary.slice(0, at) + ' ' + summary.slice(at).trim());
    });
    (node.tools || []).filter(t => t.tag).forEach(t => out.push(I18n.t('agent.warn.tool', t.name, t.tag)));
    const cc = node.customContext;
    if (cc && !cc.slot && cc.targeting > 0) {
        out.push(I18n.t('agent.warn.noSlot', cc.targeting));
    }
    return out;
}

// 접힌 agent 묶음 — 브라우저에 남긴다(새로 고쳐도 그대로). 선택한 node 가 든 묶음은 접혀 있어도 연다: 지금 보고 있는 것이
// 목록에서 사라지면 어디에 있는지 모른다.
const COLLAPSED_KEY = 'quring.agent.collapsedGroups';

function collapsedGroups() {
    try {
        return new Set(JSON.parse(localStorage.getItem(COLLAPSED_KEY) || '[]'));
    } catch (e) {
        return new Set();
    }
}

// 묶음 머리의 tooltip — 언어별 문장이 있으면 그것, 없으면 서버가 준 영어 한 줄(새 묶음이 문장 없이 생겨도 비지 않게).
function groupHint(g) {
    const key = 'agent.group.' + g.agentType;
    return I18n.has(key) ? I18n.t(key) : (g.description || '');
}

function setCollapsed(agentType, collapsed) {
    const set = collapsedGroups();
    if (collapsed) set.add(agentType); else set.delete(agentType);
    try { localStorage.setItem(COLLAPSED_KEY, JSON.stringify(Array.from(set))); } catch (e) { /* 저장 못 해도 지금 화면은 접힌다 */ }
}

function warningPill(node) {
    const w = nodeWarnings(node);
    return w.length ? `<span class="pill pill--amber" title="${esc(w.join('\n'))}">!</span> ` : '';
}

const CHEVRON = '<svg class="framed-nav__chevron" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"'
    + ' stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="9 18 15 12 9 6"/></svg>';

// 연 Node 탭 — 브라우저에 남긴다(새로 고쳐도 그대로). Universe 마다 따로다: Node 는 같아도 보던 일이 다르다.
const OPEN_NODES_KEY = 'quring.agent.openNodes';
const LIST_OPEN_KEY = 'quring.agent.listOpen';

function renderNav() {
    const nav = el('plNav');
    if (!state.groups.length) {
        nav.innerHTML = `<p class="settings-hint framed-nav__empty">${esc(I18n.t('agent.nav.empty'))}</p>`;
        return;
    }
    const collapsed = collapsedGroups();
    nav.innerHTML = state.groups.map(g => {
        const nodes = g.nodes || [];
        const holdsSelected = nodes.some(n => n.nodeType === state.selected);
        const open = holdsSelected || !collapsed.has(g.agentType);
        const listId = 'plNavGroup-' + g.agentType;
        return `<section class="framed-nav__section">
            <button type="button" class="framed-nav__group" data-group="${esc(g.agentType)}" aria-expanded="${open}"
                    aria-controls="${esc(listId)}" title="${esc(groupHint(g))}">
                ${CHEVRON}
                <span class="framed-nav__group-name">${esc(g.agentType)}</span>
                <span class="pill pill--neutral pill--rounded">${nodes.length}</span>
            </button>
            <div class="framed-nav__nodes" id="${esc(listId)}"${open ? '' : ' hidden'}>
            ${nodes.map(n => `
                <a href="#${esc(n.nodeType)}" class="framed-nav__item${n.enabled ? '' : ' framed-nav__item--off'}${
                    n.nodeType === state.selected ? ' framed-nav__item--active' : ''}" data-node="${esc(n.nodeType)}"${
                    n.nodeType === state.selected ? ' aria-current="true"' : ''}>
                    <span class="framed-nav__name">${esc(n.nodeType)}</span>
                    <span class="framed-nav__sub">${warningPill(n)}${esc(nodeSub(n))}</span>
                </a>`).join('')}
            </div>
        </section>`;
    }).join('');
    nav.querySelectorAll('[data-group]').forEach(btn => btn.addEventListener('click', () => {
        const open = btn.getAttribute('aria-expanded') !== 'true';
        btn.setAttribute('aria-expanded', String(open));
        document.getElementById(btn.getAttribute('aria-controls')).hidden = !open;
        setCollapsed(btn.getAttribute('data-group'), !open);
    }));
    nav.querySelectorAll('[data-node]').forEach(a => a.addEventListener('click', async ev => {
        ev.preventDefault();
        await nodeTabs.pick(a.getAttribute('data-node'));
    }));
    filterNav(el('plNavFilter')?.value || '');
    revealActiveNav(nav);
}

// 주소·북마크로 연 Node 가 긴 목록 아래에 있어도 강조 줄이 보이게 목록 칸만 스크롤한다 — scrollIntoView 는 페이지까지 움직인다.
// 위로 맞출 때는 위에 붙는 묶음 머리 아래로 둔다(머리에 가리지 않게).
function revealActiveNav(nav) {
    const item = nav.querySelector('.framed-nav__item--active');
    if (!item || item.hidden) return;
    const box = nav.getBoundingClientRect();
    const at = item.getBoundingClientRect();
    const head = item.closest('.framed-nav__section')?.querySelector('.framed-nav__group');
    const top = box.top + (head ? head.getBoundingClientRect().height : 0);
    if (at.top < top) nav.scrollTop -= top - at.top;
    else if (at.bottom > box.bottom) nav.scrollTop += at.bottom - box.bottom;
}

/** 이름으로 거른다. 맞는 줄이 없는 묶음은 머리째 숨기고, 접어 둔 묶음도 맞는 줄이 있으면 편다. */
function filterNav(text) {
    const nav = el('plNav');
    const q = text.trim().toLowerCase();
    let any = false;
    nav.querySelectorAll('.framed-nav__section').forEach(section => {
        const items = Array.from(section.querySelectorAll('[data-node]'));
        let hit = false;
        items.forEach(a => {
            const on = !q || a.getAttribute('data-node').toLowerCase().includes(q);
            a.hidden = !on;
            hit = hit || on;
        });
        section.hidden = !hit;
        any = any || hit;
        const list = section.querySelector('.framed-nav__nodes');
        const head = section.querySelector('[data-group]');
        if (q && list && head) {
            list.hidden = false;
            head.setAttribute('aria-expanded', 'true');
        } else if (list && head) {
            const open = section.querySelector('.framed-nav__item--active') || !collapsedGroups().has(head.getAttribute('data-group'));
            list.hidden = !open;
            head.setAttribute('aria-expanded', String(Boolean(open)));
        }
    });
    let none = nav.querySelector('[data-nav-nomatch]');
    if (!none && state.groups.length) {
        none = document.createElement('p');
        none.className = 'settings-hint framed-nav__empty';
        none.setAttribute('data-nav-nomatch', '');
        none.textContent = I18n.t('agent.nav.noMatch');
        nav.appendChild(none);
    }
    if (none) none.hidden = any;
}

function findNode(nodeType) {
    for (const g of state.groups) {
        const n = (g.nodes || []).find(x => x.nodeType === nodeType);
        if (n) return { group: g, node: n };
    }
    return null;
}

// ── 연 Node 의 탭 ──
//
// 탭을 옮겨도 고치던 것은 남는다 — 떠나는 탭의 배선 draft 와 고친 본문을 맡겨 두었다가(parked) 돌아오면 그대로 다시 세운다.
// 카드는 지금 탭 하나만 그린다: 탭마다 카드를 띄워 두면 Monaco 가 탭 수만큼 뜨고, 카드 안의 id 가 겹친다.

const parked = new Map(); // nodeType → { saved, draft, editors: Map(sizeKey → 본문), tools: [toolName] }
// 지금 탭의 카드가 다 섰는가 — 그리는 중(앞 카드는 이미 닫혔다)에 떠나면 맡길 것이 없다. 그때 맡기면 빈 본문으로 앞 것을 덮는다.
let rendered = null;

function activeDirty() {
    return rendered !== null && rendered === state.selected && (editorsDirty() || wiringDirty());
}

const tabDirty = nodeType => (nodeType === state.selected ? activeDirty() : parked.has(nodeType));

/** 지금 탭의 고친 것을 맡긴다. 고친 것이 없으면 맡기지 않는다 — 돌아오면 저장값으로 다시 선다. */
function park(nodeType) {
    if (rendered !== nodeType) return;
    const editors = new Map();
    const tools = new Set();
    cardEditors.forEach(e => {
        if (e.readOnly || sameText(e.field.value(), e.initial)) return;
        editors.set(e.sizeKey, e.field.value());
        const tool = /^tool(?:desc|params):(.+)$/.exec(e.sizeKey);
        if (tool) tools.add(tool[1]);
    });
    if (editors.size || wiringDirty()) {
        parked.set(nodeType, { saved: node$.saved, draft: JSON.parse(JSON.stringify(node$.draft)), editors, tools: Array.from(tools) });
    } else {
        parked.delete(nodeType);
    }
}

/** 탭을 바꿔 그린다 — 주소에는 지금 Node 만 싣는다(받은 주소를 연 사람에게는 그 Node 탭 하나가 더해진다). */
async function showNode(nodeType) {
    // 닫아서 떠난 탭의 고친 것은 버렸다 — 다음 탭을 그릴 때 그 카드의 것을 맡기지 않는다.
    rendered = null;
    state.selected = nodeType;
    frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + frameLocation.search + nodeAddress(nodeType));
    renderNav();
    await renderNode();
}

const nodeTabs = itemTabs({
    strip: el('plNodeTabs'),
    frame: el('plNodeFrame'),
    toggle: el('plNavToggle'),
    panel: el('plNodePanel') || el('plNode'),
    storageKey: OPEN_NODES_KEY + ':' + '',
    navOpenKey: LIST_OPEN_KEY,
    exists: nodeType => Boolean(findNode(nodeType)),
    isOff: nodeType => !findNode(nodeType)?.node.enabled,
    dirty: tabDirty,
    onLeave: park,
    onShow: showNode,
    onDiscard: nodeType => parked.delete(nodeType),
    labels: {
        close: nodeType => I18n.t('agent.ntabs.close', nodeType),
        closeDirty: nodeType => I18n.t('agent.ntabs.closeDirty', nodeType)
    }
});

const markActiveTab = () => { nodeTabs.mark(); refreshBar(); };

// 목록 탭(All prompts …)의 탭 닫기 문구 — Node 탭과 같은 문장이다
const listTabLabels = {
    close: name => I18n.t('agent.ntabs.close', name),
    closeDirty: name => I18n.t('agent.ntabs.closeDirty', name)
};
// 칸을 고치는 동안(input·change, Monaco 칸도 change 를 낸다) 안쪽 탭의 점과 요약을 고친다 — Node 탭의 점은 nodeTabs 가 같은 사건으로 고친다.
['input', 'change'].forEach(type => (el('plNodePanel') || el('plNode'))?.addEventListener(type, () => refreshBar()));

// ── 오른쪽: node 하나 ──
//
// 보는 자리와 고치는 자리가 같다 — 배선(어느 prompt·tool·override)도 본문도 카드 안에서 고친다. 배선은 여러 칸을 함께 고르는
// 일이 많아 카드에 모았다가 Apply 로 branch 에 저장한다. 본문은 branch 위의 저장(Save)이다.

const node$ = { group: null, node: null, view: null, editor: null, saved: null, draft: null };

// 카드마다 Apply 가 실어 보내는 배선 칸
const CARD_KEYS = {
    system: ['systemPromptDescription'],
    user: ['userPromptDescription'],
    tools: ['toolNames', 'residentTools'],
    // 판정 방식은 Decision Node 의 Version 값이다 — Decision Head 카드가 Apply 로 실어 보낸다
    decision: DECISION_KEYS
};

function overrideKeys(editor = node$.editor) {
    return nodeFields(editor).filter(f => f.key.startsWith('ov_') && !DECISION_KEYS.includes(f.key)).map(f => f.key);
}

function keysOf(card) {
    return card === 'node' ? overrideKeys() : CARD_KEYS[card];
}

function sameValue(a, b) {
    return JSON.stringify(a ?? null) === JSON.stringify(b ?? null);
}

function isDirty(card) {
    return keysOf(card).some(k => !sameValue(node$.draft[k], node$.saved[k]));
}

function wiringDirty() {
    return !!(node$.draft && node$.saved && node$.editor) && ['system', 'user', 'tools', 'node', 'decision'].some(isDirty);
}

function contextPath(nodeType, draftQuery = '') {
    const qs = [versionQs(''), draftQuery].filter(Boolean).join('&');
    return '/agent/nodes/' + encodeURIComponent(nodeType) + '/context' + (qs ? '?' + qs : '');
}

// 늦게 온 응답이 나중 고름의 응답을 덮지 않게 — 마지막으로 보낸 읽기만 받는다.
let viewSeq = 0;

/**
 * "이 node 가 받는 것" 을 고르던 배선(저장 전)째 quvi-data 에서 다시 읽는다. 본문·tool 적재를 화면이 따로 풀면 실행과 agent 가
 * 보는 것과 갈린다.
 */
async function loadView() {
    const seq = ++viewSeq;
    const view = await guard(() => apiGet(contextPath(node$.node.nodeType, contextDraftQuery(node$.editor, node$.saved, node$.draft))),
        I18n.t('agent.load.nodeContext'));
    if (view && seq === viewSeq) node$.view = view;
}

/** 배선 칸을 고친 뒤 — 그 카드와, 같은 읽기(prompt 의 자리·Skill 연결)가 정하는 custom context 카드를 다시 그린다. */
async function rewire(card) {
    await loadView();
    rerenderCard(card);
    rerenderCard('custom');
}

const LEAVE_OWNER = 'agent-node';
window.UnsavedGuard?.register(LEAVE_OWNER, () => editorsDirty() || wiringDirty() || parked.size > 0,
    () => I18n.t('agent.leave.node', nodeTabs.ids().filter(tabDirty).join(', ')));

// node 를 빨리 바꿔 고르면 앞 node 의 늦은 응답이 그 node 의 카드·배선을 다시 그리고, Apply 가 그것을 지금 node 에 쓴다 —
// 마지막으로 시작한 그리기만 node$ 와 카드를 바꾼다.
let renderSeq = 0;

async function renderNode(appliedKeys = []) {
    const mine = ++renderSeq;
    const host = el('plNode');
    const found = findNode(state.selected);
    rendered = null;
    if (decisionPartNode !== state.selected) syncDecisionPart(null, null);
    if (state.selected !== SQL_AGENT) syncDecodingPart(null, null);
    disposeCards();
    if (!found) {
        node$.draft = null;
        host.innerHTML = `<div class="empty-state">${esc(I18n.t('agent.node.pick'))}</div>`;
        return;
    }
    const { group, node } = found;
    if (!node.enabled) {
        node$.group = group;
        node$.node = node;
        node$.draft = null;
        host.innerHTML = nodeHeader(group, node) + offPanel(node);
        bindHeader(host, node);
        markActiveTab();
        await fillOffPanel(node, mine);
        return;
    }
    // 주소로 처음 연 판은 읽는 동안 비어 보인다 — 불러오는 표시는 300ms 뒤에야 서므로 그 전에 이 Node 의 머리띠를 먼저 세운다.
    // 이미 Node 가 서 있는 판(탭 전환·다시 그리기)은 읽을 때까지 앞 카드를 그대로 둔다.
    if (!host.querySelector('[data-node-bar]')) {
        host.innerHTML = nodeHeader(group, node) + `<div class="empty-state">${Loading.html()}</div>`;
        bindHeader(host, node);
    }
    ++viewSeq;
    const [view, editor] = await Promise.all([
        guard(() => apiGet(contextPath(node.nodeType)), I18n.t('agent.load.nodeContext')),
        guard(() => apiGet('/agent/nodes/' + encodeURIComponent(node.nodeType) + versionQs()),
            I18n.t('agent.load.nodeWiring'))
    ]);
    if (mine !== renderSeq) return;
    const fresh = !node$.node || node$.node.nodeType !== node.nodeType;
    node$.group = group;
    node$.node = node;
    if (!view || !editor) {
        // 앞 node 의 카드를 남기면 그 배선이 이 node 의 Apply 로 나간다.
        node$.view = null;
        node$.editor = null;
        node$.saved = null;
        node$.draft = null;
        host.innerHTML = nodeHeader(group, node)
            + `<div class="empty-state">${esc(I18n.t(view ? 'agent.load.nodeWiring' : 'agent.load.nodeContext'))}</div>`;
        bindHeader(host, node);
        return;
    }
    node$.view = view;
    node$.editor = editor;
    const saved = nodeValues(editor);
    // 같은 node 를 다시 그리는 것(다른 카드의 저장 뒤)이면 고치던 배선을 잃지 않는다. 다른 탭에서 돌아왔으면 맡겨 둔 것을 되살린다.
    // 맡긴 것이 있으면 언제나 그것이 그 Node 의 마지막 값이다 — 그리는 도중에 떠났다 돌아와 fresh 가 아니어도 그렇다.
    const back = parked.get(node.nodeType) || null;
    node$.draft = fresh || !node$.draft ? JSON.parse(JSON.stringify(saved)) : node$.draft;
    // 떠날 때 고쳐 둔 칸만 얹는다 — 그사이 저장값이 바뀐 칸은 새 저장값을 보인다.
    if (back) Object.keys(back.draft).forEach(k => { if (!sameValue(back.draft[k], back.saved[k])) node$.draft[k] = back.draft[k]; });
    // 쓴 칸은 quvi-data 가 다듬어 돌려준 값("0.70"→0.7)이 친 값과 다를 수 있다 — 그대로 두면 방금 저장한 카드에 Changed 가 남는다.
    appliedKeys.forEach(k => { node$.draft[k] = JSON.parse(JSON.stringify(saved[k] ?? null)); });
    node$.saved = saved;
    if (contextDraftQuery(editor, saved, node$.draft)) await loadView();
    if (mine !== renderSeq) return;
    host.innerHTML = nodeHeader(group, node, true) + ['system', 'user', view.toolCalling ? 'tools' : 'format', 'node', 'custom']
        .map(cardMarkup).join('');
    restoring = back ? back.editors : null;
    mountIn(host);
    bindHeader(host, node);
    host.querySelectorAll('[data-card]').forEach(bindCard);
    // 고친 tool 본문은 그 줄을 펼쳐야 칸이 선다
    if (back) back.tools.forEach(name => {
        const row = state.tools.find(t => t.toolName === name);
        const btn = row && host.querySelector(`[data-expand-tool="${row.id}"]`);
        if (btn) expandTool(btn);
    });
    restoring = null;
    parked.delete(node.nodeType);
    rendered = node.nodeType;
    bindSections(host);
    applySection();
    markActiveTab();
    if (node.nodeType === SQL_AGENT) showDecodingRule(node.nodeType);
    if (node.nodeType === 'ORCHESTRATOR') showAnswerTextRule(node.nodeType);
    if (DECISION_NODES.includes(node.nodeType)) showDecision(node.nodeType);
}

let decodingSeq = 0;
// 지금 Node(SQL_AGENT)의 Decoding Rule 요약 — 탭의 한 줄 요약에도 쓴다. 못 읽었으면 null.
let decodingSummary = null;

/**
 * SQL_AGENT 의 Decoding Rule 요약 — 카드가 다 선 뒤에 읽어 탭 줄에 쓰고, Decoding Rule 탭이 없는 사람에게는 Node 설정 카드 뒤에 카드로
 * 붙인다. 기다리지 않고, 못 읽거나 그리다 실패하면 아무것도 두지 않는다(다른 카드를 막지 않는다). node 카드를 다시 그릴 때마다 새로 읽어
 * Node 설정의 Apply 뒤 판정도 따라온다.
 */
async function showDecodingRule(nodeType) {
    const seq = ++decodingSeq;
    try {
        const summary = await loadDecodingRuleSummary(state.versionId || state.mainVersionId);
        if (seq !== decodingSeq || !node$.node || node$.node.nodeType !== nodeType) return;
        const host = el('plNode');
        decodingSummary = summary;
        host.querySelector('[data-card="decoding"]')?.remove();
        if (canOpenDecodingRule()) {
            // 탭 줄과 바로 아래 목록이 같은 수를 보이므로 카드는 세우지 않는다 — 실리지 않는 까닭만 목록 판 위에 남는다
            showNotApplied(el('drNotApplied'), summary);
        } else {
            // 이 사람에게는 카드가 유일한 요약이다. 그 화면을 열지 못하므로 링크는 달지 않는다.
            const markup = decodingRuleCard(summary, false);
            if (markup) host.querySelector('[data-card="node"]')?.insertAdjacentHTML('afterend', markup);
        }
        applySection();
    } catch (e) {
        console.warn('[Agent] failed to draw the Decoding Rule summary:', e);
    }
}

let answerTextSeq = 0;

/**
 * ORCHESTRATOR 의 답변 본문 규칙 카드 — Decoding Rule 요약처럼 기다리지 않고, 못 읽으면 아무것도 두지 않는다. 규칙은 Version 에 살아 고치면
 * 바로 쓰인다(Apply 가 아니다). 고치는 손잡이는 Decoding Rule 을 고칠 수 있는 사람에게만 선다.
 */
async function showAnswerTextRule(nodeType) {
    const seq = ++answerTextSeq;
    try {
        const versionId = state.versionId || state.mainVersionId;
        const loaded = await loadAnswerTextRule(versionId);
        if (seq !== answerTextSeq || !node$.node || node$.node.nodeType !== nodeType) return;
        const host = el('plNode');
        host.querySelector('[data-card="answer-text"]')?.remove();
        host.querySelector('[data-card="template-grammar"]')?.remove();
        const markup = answerTextCard(loaded, canOpenDecodingRule()) + templateCard(loaded, canOpenDecodingRule());
        if (!markup) return;
        host.querySelector('[data-card="node"]')?.insertAdjacentHTML('afterend', markup);
        const reload = () => showAnswerTextRule(nodeType);
        bindAnswerTextCard(host.querySelector('[data-card="answer-text"]'), loaded, state.versionId, reload);
        bindTemplateCard(host.querySelector('[data-card="template-grammar"]'), loaded, state.versionId, reload);
    } catch (e) {
        console.warn('[Agent] failed to draw the answer text rule:', e);
    }
}

let decisionSeq = 0;
// 지금 그리는 Decision Head 카드의 재료 — 고르던 값(draft)이 바뀌면 이것으로 카드만 다시 그린다
let decision$ = null;

/**
 * Decision Node 의 판정 방식 카드 — Decoding Rule 요약과 같이 기다리지 않고, 못 읽으면 아무것도 두지 않는다. 판정 방식과 가리키는
 * head 는 이 Version 의 값이라 다른 배선 카드처럼 고쳐서 Apply 한다.
 */
async function showDecision(nodeType) {
    const seq = ++decisionSeq;
    try {
        const version = state.versionId || state.mainVersionId;
        const [summary, heads] = await Promise.all([loadDecisionSummary(nodeType, version), loadDecisionHeads(nodeType, version),
            // head 표는 Decision Training 모듈이 그린다 — 그 판을 읽는 사람에게만 있다
            el('plDecisionPart') && !decisionTraining ? import('./decision-training.js').then(m => { decisionTraining = m; }) : null]);
        if (seq !== decisionSeq || !node$.node || node$.node.nodeType !== nodeType) return;
        decision$ = { nodeType, summary, heads };
        drawDecision();
    } catch (e) {
        console.warn('[Agent] failed to draw the Decision Head card:', e);
    }
}

/** head 표의 운영 정확도 창 — head 지우기는 agent 가 한다. */
function bindHeadTable(card) {
    card.querySelector('[data-head-table]')?.addEventListener('click', async ev => {
        const served = ev.target.closest('[data-head-served]');
        if (served) await decisionTraining.openServedHead(decision$.heads.find(h => String(h.id) === served.getAttribute('data-head-served')));
    });
}

function drawDecision() {
    if (!decision$ || !node$.draft || !node$.node || node$.node.nodeType !== decision$.nodeType) return;
    const host = el('plNode');
    host.querySelector('[data-card="decision"]')?.remove();
    // Decision Training 판이 같은 탭 바로 아래에 서므로 그리로 가는 링크는 달지 않는다
    const mode = node$.draft['ov_decisionMode'];
    const markup = decisionCard(decision$.summary, false, {
        nodeType: decision$.nodeType, mode, headId: node$.draft['ov_decisionHeadId'],
        threshold: node$.draft['ov_decisionThreshold'], heads: decision$.heads,
        canEdit, controls: applyControls('decision'),
        headTable: decisionTraining ? decisionTraining.headTableHtml(decision$.heads,
            { chosenId: node$.draft['ov_decisionHeadId'], choosable: canEdit && mode === 'HEAD' }) : null
    });
    if (!markup) return;
    host.querySelector('[data-card="node"]')?.insertAdjacentHTML('afterend', markup);
    const inserted = host.querySelector('[data-card="decision"]');
    if (inserted) {
        bindCard(inserted);
        bindHeadTable(inserted);
    }
    applySection();
    markActiveTab();
}

/** 카드 하나만 다시 그린다 — 다른 카드의 편집기·고치던 값은 그대로 둔다. */
function rerenderCard(key) {
    const old = el('plNode').querySelector(`[data-card="${key}"]`);
    if (!old) return renderNode();
    disposeCards(key);
    const holder = document.createElement('div');
    holder.innerHTML = cardMarkup(key);
    const next = holder.firstElementChild;
    if (!next) { old.remove(); return; }
    old.replaceWith(next);
    mountIn(next, key);
    bindCard(next);
    applySection();
    markActiveTab();
}

function cardMarkup(key) {
    const v = node$.view;
    switch (key) {
        case 'system': return promptCard('system', I18n.t('agent.ctx.systemPrompt'), v.systemPrompt);
        case 'user': return v.userPrompt ? promptCard('user', I18n.t('agent.ctx.userPrompt'), v.userPrompt) : '';
        case 'tools': return toolsCard();
        case 'format': return formatCard();
        case 'node': return nodeSettingsCard();
        case 'custom': return customCard();
        default: return '';
    }
}

// ── Node 안쪽 탭 ──
//
// 한 Node 의 카드를 안쪽 탭으로 나눈다. 카드는 다 그려 두고 지금 탭의 것만 보인다 — 탭을 옮겨도 고치던 본문·배선이 그대로 있고,
// 뒤늦게 서는 카드(Decision Head·Decoding Rule 요약)도 제 탭을 안다. 이름은 Node 탭 줄이 이미 말하므로 판 위에 다시 쓰지 않는다.

const SECTION_OF_CARD = { system: 'prompt', user: 'prompt', tools: 'tools', format: 'format', node: 'settings', decoding: 'decoding',
    'answer-text': 'settings', 'template-grammar': 'settings',
    custom: 'custom', decision: 'decision' };
const sectionOf = new Map(); // nodeType → 안쪽 탭

function sectionsOf(node) {
    const view = node$.view;
    return ['prompt', view && view.toolCalling ? 'tools' : 'format', 'settings', 'custom']
        .concat(DECISION_NODES.includes(node.nodeType) ? ['decision'] : [])
        .concat(node.nodeType === SQL_AGENT && canOpenDecodingRule() ? ['decoding'] : []);
}

function currentSection(node) {
    const want = sectionOf.get(node.nodeType);
    return sectionsOf(node).includes(want) ? want : 'prompt';
}

const SECTION_LABEL = {
    prompt: () => I18n.t('agent.section.prompt'),
    tools: () => I18n.t('agent.ctx.tools'),
    format: () => I18n.t('agent.ctx.responseFormat'),
    settings: () => I18n.t('agent.nodeSettings'),
    custom: () => I18n.t('agent.custom.title'),
    // 이 탭은 head 하나가 아니라 이 Node 를 무엇으로 판정하는가 — 판정 방식·쓸 head·Training Set·Training Run 이다
    decision: () => I18n.t('agent.dm.method'),
    decoding: () => 'Decoding Rule'
};

/** 탭마다 한 줄 요약 — 누르면 그 탭으로 간다. 고르던 배선(저장 전)을 따른다. 꺼진 Node 판은 켜면 받을 값을 넘긴다. */
function sectionSummary(section, wiring = node$) {
    const view = wiring.view || {};
    const draft = wiring.draft || {};
    switch (section) {
        case 'prompt': return draft.systemPromptDescription || I18n.t('agent.ctx.noneParen');
        case 'tools': return I18n.t('agent.tools.wired', (draft.toolNames || []).length);
        case 'format': return view.responseFormat ? view.responseFormat.name : I18n.t('agent.ctx.noneParen');
        case 'settings': {
            const changed = overrideKeys(wiring.editor).filter(k => draft[k] !== null && draft[k] !== undefined && draft[k] !== '').length;
            return changed ? I18n.t('agent.section.changedFields', changed) : I18n.t('agent.section.allFollow');
        }
        case 'custom': {
            const entries = (view.customContext && view.customContext.entries) || [];
            return entries.length ? I18n.t('agent.section.loads', entries.filter(e => e.loads).length, entries.length)
                : I18n.t('agent.ctx.noneParen');
        }
        case 'decision': {
            if (draft.ov_decisionMode === 'PROVIDER') return I18n.t('agent.dm.method.PROVIDER');
            if (draft.ov_decisionMode !== 'HEAD') return withoutHeadLabel(view.nodeType);
            return draft.ov_decisionHeadId ? I18n.t('agent.dm.method.headNumbered', draft.ov_decisionHeadId)
                : I18n.t('agent.dm.method.HEAD');
        }
        case 'decoding': return decodingSummary ? decodingSectionText(decodingSummary) : '';
        default: return '';
    }
}

/** 그 탭의 카드에 Apply·저장하지 않은 것이 있는가. */
function sectionDirty(section) {
    if (!node$.draft || !node$.saved || !node$.editor) return false;
    const cards = Object.keys(SECTION_OF_CARD).filter(c => SECTION_OF_CARD[c] === section);
    const wiring = cards.some(c => (c === 'node' || CARD_KEYS[c]) && isDirty(c));
    return wiring || Array.from(cardEditors.values()).some(e => cards.includes(e.card) && !e.readOnly && !sameText(e.field.value(), e.initial));
}

/** 판 위 한 띠 — 탭마다 요약, 안쪽 탭, 오른쪽에 Node 의 분류·설명·켜고 끄기. 꺼졌거나 못 읽은 Node 는 오른쪽만 선다. */
function nodeHeader(group, node, withSections = false) {
    // 켜기는 꺼진 Node 판의 카드에 선다 — 켤지 정할 재료 곁이다
    const toggle = node.optional && canEdit && node.enabled
        ? `<button type="button" class="button button--sm button--dark" data-act="disable">${esc(I18n.t('agent.node.turnOff'))}</button>`
        : '';
    const side = `<div class="pl-nbar__side">${infoTip(node.flowNote)}
            <span class="pill pill--blue">${esc(group.agentType)}</span>
            ${node.optional ? `<span class="pill pill--neutral">${esc(I18n.t('agent.node.optional'))}</span>` : ''}
            ${toggle}</div>`;
    if (!withSections) return `<div class="pl-nbar" data-node-bar="${esc(node.nodeType)}"><div class="pl-nbar__row">${side}</div></div>`;
    const sections = sectionsOf(node);
    const current = currentSection(node);
    // 안쪽 탭이 곧 그 탭의 한 줄 요약이다 — 이름과 요약을 두 줄로 따로 세우지 않는다
    return `<div class="pl-nbar" data-node-bar="${esc(node.nodeType)}">
        <div class="pl-nbar__row">
            <div class="pl-nbar__tabs" role="tablist" translate="no" aria-label="${esc(I18n.t('agent.section.label'))}">${sections.map(sec => `
                <button type="button" class="pl-nbar__card${sec === current ? ' pl-nbar__card--active' : ''}" role="tab" data-node-section="${sec}"
                        aria-selected="${sec === current}" tabindex="${sec === current ? '0' : '-1'}">
                    <span class="pl-nbar__card-label">${esc(SECTION_LABEL[sec]())}<span class="pl-nbar__dot" aria-hidden="true"></span></span>
                    <span class="pl-nbar__card-value" data-section-value></span></button>`).join('')}
            </div>
            ${side}
        </div>
    </div>`;
}

// ── 꺼진 Node 판 ──
//
// 꺼진 Node 는 저장된 행이 없다 — 판은 켜면 무엇이 바뀌는지와 켜면 받을 배선(편집기·실행 읽기가 행 없이 내 주는 기본값)을 흐리게
// 보인다. 고치는 자리는 켠 뒤의 안쪽 탭 하나뿐이라 여기 값은 누를 수 없다.

/** 위 카드는 바로 서고, 아래 미리보기는 fillOffPanel 이 채운다. */
function offPanel(node) {
    const action = canEdit
        ? `<button type="button" class="button button--sm button--primary" data-act="enable">${esc(I18n.t('agent.node.turnOn'))}</button>
           <span class="pl-off__note">${esc(I18n.t('agent.node.off.preview'))}</span>`
        : `<span class="pl-off__note">${esc(I18n.t('agent.node.off.who'))}</span>`;
    const effect = 'agent.node.off.effect.' + node.nodeType;
    return `<section class="card pl-off" data-off-node="${esc(node.nodeType)}">
        <div class="pl-off__text">
            <h3 class="pl-off__title">${esc(I18n.t('agent.node.isOff'))}</h3>
            ${I18n.has(effect) ? `<p class="pl-off__effect">${esc(I18n.t(effect))}</p>` : ''}
            <ul class="pl-off__list">
                <li data-off-kept hidden></li>
                <li>${esc(I18n.t(onBranch() ? 'agent.node.off.onBranch' : 'agent.node.off.onMain'))}</li>
            </ul>
        </div>
        <div class="pl-off__act">${action}</div>
    </section>
    <div class="pl-off__preview" data-off-preview>${Loading.html()}</div>`;
}

/** Decision Training 판의 수 — 못 읽으면(권한 없음 포함) null 이고 그 줄을 두지 않는다. 판이 토스트를 띄우는 읽기라 여기서는 조용히 진다. */
async function loadTrainingCounts(nodeType) {
    try {
        const version = state.versionId || state.mainVersionId;
        const qs = new URLSearchParams({ nodeType, page: '0', size: '1' });
        if (version) qs.set('versionId', version);
        const [examples, runs] = await Promise.all([apiGet('/decision-training/examples?' + qs),
            apiGet('/decision-training/runs?nodeType=' + encodeURIComponent(nodeType))]);
        return { examples: (examples && examples.total) || 0, runs: Array.isArray(runs) ? runs.length : 0 };
    } catch (e) {
        console.warn('[Agent] failed to read the Decision Training counts:', e);
        return null;
    }
}

async function fillOffPanel(node, mine) {
    const decision = DECISION_NODES.includes(node.nodeType);
    // Decision Training 판을 읽는 사람에게만 그 판이 있다 — 그 수도 그 사람에게만 보인다
    const training = decision && !!el('plDecisionPart');
    const [view, editor, heads, counts] = await Promise.all([
        guard(() => apiGet(contextPath(node.nodeType)), I18n.t('agent.load.nodeContext')),
        guard(() => apiGet('/agent/nodes/' + encodeURIComponent(node.nodeType) + versionQs()), I18n.t('agent.load.nodeWiring')),
        training ? loadDecisionHeads(node.nodeType, state.versionId || state.mainVersionId) : null,
        training ? loadTrainingCounts(node.nodeType) : null
    ]);
    if (mine !== renderSeq) return;
    const host = el('plNode');
    const preview = host.querySelector('[data-off-preview]');
    if (!preview) return;
    if (counts && heads && (counts.examples || heads.length)) {
        const kept = host.querySelector('[data-off-kept]');
        kept.textContent = I18n.t('agent.node.off.kept', counts.examples, heads.length);
        kept.hidden = false;
    }
    if (!view || !editor) {
        preview.innerHTML = Loading.failHtml(I18n.t(view ? 'agent.load.nodeWiring' : 'agent.load.nodeContext'));
        return;
    }
    const wiring = { view, editor, draft: nodeValues(editor) };
    const sections = ['prompt', view.toolCalling ? 'tools' : 'format', 'settings'].concat(decision ? ['decision'] : []);
    const cards = sections.map(sec => {
        const value = sectionSummary(sec, wiring);
        return `<div class="pl-off__card" data-off-section="${sec}"><span class="pl-off__card-label">${esc(SECTION_LABEL[sec]())}</span>
            <span class="pl-off__card-value" title="${esc(value)}">${esc(value)}</span></div>`;
    }).join('');
    const trainingRow = counts ? `<div class="pl-off__training" data-off-training>
            <h4 class="pl-off__training-title">Decision Training</h4>
            <div class="pl-off__row">
                <span class="pill pill--neutral pill--rounded">${esc(I18n.t('agent.node.off.trainingSet', counts.examples))}</span>
                <span class="pill pill--neutral pill--rounded">${esc(I18n.t('agent.node.off.trainingRuns', counts.runs))}</span>
                <span class="pl-off__note">${esc(I18n.t('agent.node.off.trainingNote'))}</span>
            </div>
        </div>` : '';
    preview.innerHTML = `<div class="pl-off__cards" translate="no">${cards}</div>${trainingRow}`;
}

const sectionTabs = host => host.querySelectorAll('[role="tab"][data-node-section]');

/** 지금 안쪽 탭의 카드만 보인다 — 뒤늦게 선 카드도 이것을 거쳐 제 탭에 앉는다. */
function applySection() {
    const host = el('plNode');
    const node = node$.node;
    if (!node || !host.querySelector('[data-node-bar]')) return;
    const current = currentSection(node);
    // Decoding Rule 을 읽지 않는 사람에게는 그 탭이 없다 — 요약 카드는 Node 설정 탭에 선다
    const sectionOfCard = key => (key === 'decoding' && !canOpenDecodingRule() ? 'settings' : SECTION_OF_CARD[key]);
    host.querySelectorAll('[data-card]').forEach(card => { card.hidden = sectionOfCard(card.getAttribute('data-card')) !== current; });
    syncDecisionPart(node, current);
    syncDecodingPart(node, current);
    sectionTabs(host).forEach(tab => {
        const on = tab.getAttribute('data-node-section') === current;
        tab.classList.toggle('pl-nbar__card--active', on);
        tab.setAttribute('aria-selected', String(on));
        tab.tabIndex = on ? 0 : -1;
    });
    refreshBar();
}

/** 고치는 동안 탭의 요약 글과 점만 다시 쓴다 — 탭은 그대로 두어 초점을 지킨다. */
function refreshBar() {
    const host = el('plNode');
    if (!node$.node || !host.querySelector('[data-node-bar]')) return;
    sectionTabs(host).forEach(tab => {
        const sec = tab.getAttribute('data-node-section');
        const value = tab.querySelector('[data-section-value]');
        const text = sectionSummary(sec);
        value.textContent = text;
        value.setAttribute('title', text);
        tab.classList.toggle('pl-nbar__tab--dirty', sectionDirty(sec));
    });
}

function nodeAddress(nodeType) {
    if (!nodeType) return '';
    const node = findNode(nodeType)?.node;
    const section = node && sectionOf.get(nodeType);
    return '#' + nodeType + (section && section !== 'prompt' ? '/' + section : '');
}

async function openSection(section) {
    const node = node$.node;
    if (!node || !sectionsOf(node).includes(section)) return;
    sectionOf.set(node.nodeType, section);
    frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + frameLocation.search + nodeAddress(node.nodeType));
    applySection();
}

function bindSections(host) {
    const bar = host.querySelector('[data-node-bar]');
    if (!bar) return;
    bar.addEventListener('click', ev => {
        const to = ev.target.closest('[data-node-section]');
        if (to) openSection(to.getAttribute('data-node-section'));
    });
    const strip = bar.querySelector('[role="tablist"]');
    strip?.addEventListener('keydown', ev => {
        const tabs = Array.from(strip.querySelectorAll('[data-node-section]'));
        const at = tabs.indexOf(document.activeElement);
        if (at < 0) return;
        const to = ev.key === 'ArrowRight' ? (at + 1) % tabs.length : ev.key === 'ArrowLeft' ? (at - 1 + tabs.length) % tabs.length
            : ev.key === 'Home' ? 0 : ev.key === 'End' ? tabs.length - 1 : -1;
        if (to < 0) return;
        ev.preventDefault();
        openSection(tabs[to].getAttribute('data-node-section'));
        tabs[to].focus();
    });
}

function bindHeader(host, node) {
    const refresh = async () => { node$.node = null; await loadNodes(); await renderNode(); };
    host.querySelector('[data-act="enable"]')?.addEventListener('click',
        async () => { if (editable()) await enableNode(node.nodeType, versionQs(), refresh); });
    host.querySelector('[data-act="disable"]')?.addEventListener('click',
        async () => {
            if (!await confirmAction(I18n.t('agent.node.off.confirm', node.nodeType))) return;
            if (editable()) await disableNode(node.nodeType, versionQs(), refresh);
        });
}

/** 누구 것인가는 분류가 아니라 고칠 수 있나의 문제라 칩이 아니라 글로 — 표의 한 칸이나 카드 곁말에 선다. */
function ownerText(productOwned) {
    return productOwned ? I18n.t('agent.owner.seed') : I18n.t('agent.owner.operator');
}

const APPLY_TITLE = I18n.t('agent.apply.title');

function saveButton(attrs, label = I18n.t('ops.save')) {
    return `<button type="button" class="button button--xs button--primary" ${attrs}>${esc(label)}</button>`;
}

/** 배선을 고친 카드에만 서는 손잡이 — 바뀐 것이 없으면 아무것도 없다. */
function applyControls(key) {
    if (!canEdit || !isDirty(key)) return '';
    // 범위 밖 Threshold 는 확인까지 받은 뒤에야 quvi-data 가 거절한다 — 칸 아래 사유가 서 있는 동안 Apply 를 막는다
    const blocked = key === 'decision' && !!thresholdRefusal(node$.draft['ov_decisionThreshold']);
    return `<span class="status-badge status-badge--warning">${esc(I18n.t('agent.changed'))}</span>
        <button type="button" class="button button--xs button--dark" data-revert="${key}">${esc(I18n.t('agent.revert'))}</button>
        <button type="button" class="button button--xs button--primary" data-apply="${key}" title="${esc(APPLY_TITLE)}"${blocked ? ' disabled' : ''}>${esc(I18n.t('agent.applyWiring'))}</button>`;
}

function card({ key, title, info = '', subtitle = '', head = '', actions = '', body = '', footer = '', flush = false }) {
    return `<section class="card pl-card" data-card="${key}">
        <div class="card__header card__header--bar">
            ${info ? `<div class="info-tip-head"><h3 class="card__title">${esc(title)}</h3>${infoTip(info)}</div>`
                : `<h3 class="card__title">${esc(title)}</h3>`}
            ${subtitle ? `<span class="card__subtitle" title="${esc(subtitle)}">${esc(subtitle)}</span>` : ''}
            ${head}
            ${actions ? `<div class="card__actions">${actions}</div>` : ''}
        </div>
        ${body ? `<div class="card__body${flush ? ' pl-card__flush' : ''}">${body}</div>` : ''}
        ${footer ? `<div class="card__footer">${footer}</div>` : ''}
    </section>`;
}

function promptSelect(key, field) {
    const current = node$.draft[field] || '';
    const options = promptOptions(node$.editor.promptChoices);
    return `<select class="settings-input pl-prompt-select" data-wire="${field}" data-wire-card="${key}"${canEdit ? '' : ' disabled'}
            aria-label="${esc(I18n.t('agent.prompt.select'))}" title="${esc(I18n.t('agent.prompt.select.title'))}">${
        options.map(o => `<option value="${esc(o.value)}"${String(o.value) === String(current) ? ' selected' : ''}>${esc(o.label)}</option>`).join('')
    }</select>`;
}

function promptCard(key, title, wired) {
    const field = CARD_KEYS[key][0];
    const chosen = node$.draft[field] || '';
    const changed = !sameValue(node$.draft[field] || null, node$.saved[field] || null);
    const viewName = node$.view.contextName;
    // 본문은 quvi-data 가 푼 것이다 — 실행처럼 옛 표준 이름으로 물러선 본문도 여기 온다. 카탈로그 행은 고치는 손잡이에만 쓴다.
    // 응답이 고른 description 과 다르면(다시 읽기가 실패한 채) 그 본문은 이 고름의 것이 아니다.
    const resolved = wired && (wired.description || '') === chosen ? wired.content : null;
    const row = chosen ? state.prompts.find(p => p.name === viewName && p.description === chosen) : null;
    let actions = applyControls(key);
    let body;
    let footer = '';
    if (!chosen) {
        body = `<p class="settings-hint">${esc(I18n.t('agent.prompt.none'))}</p>`;
    } else if (resolved == null && !row) {
        body = `<div class="alert alert--warning alert--compact"><div class="alert__content"><p class="alert__message">`
            + esc(I18n.t('agent.prompt.notFound', viewName))
            + `</p></div></div>`;
    } else {
        // 빈 본문은 quvi-data 가 "없음" 으로 푼다 — 그래도 행이 있으면 채울 수 있게 편집기를 띄운다.
        const content = resolved ?? row.content ?? '';
        const id = row ? row.promptId : 'resolved-' + key;
        // 다른 prompt 를 고른 채(아직 Apply 전)면 그 본문을 읽기로만 보인다 — 저장 단추가 어느 행을 고치는지 갈리지 않게.
        const readOnly = !row || fixed(row) || changed;
        // System·User 두 카드가 같은 행을 고를 수 있다 — 칸과 편집기를 카드마다 따로 세워야 둘이 한 칸에 겹치지 않고, 저장이 누른 카드의 글을 읽는다.
        const slot = key + ':' + id;
        mounts.push({ key: 'prompt:' + slot, sizeKey: 'prompt:' + key + '\u0000' + viewName + '\u0000' + chosen,
            selector: `[data-prompt-body="${slot}"]`, value: content, language: 'markdown', readOnly, card: key });
        body = `<div data-prompt-body="${slot}"></div>`;
        if (row && !changed && canEdit) {
            actions += row.productOwned
                ? `<button type="button" class="button button--xs button--dark" data-copy-prompt="${row.promptId}">${esc(I18n.t('agent.prompt.copyAsOperator'))}</button>`
                : saveButton(`data-save-prompt="${row.promptId}" data-prompt-card="${key}"`);
        }
        footer = esc(sizeLabel(content)) + (changed ? ' · ' + esc(I18n.t('agent.prompt.preview'))
            : row && row.productOwned ? ' · ' + esc(I18n.t('agent.productOwned')) : '');
    }
    return card({ key, title, head: promptSelect(key, field), actions, body, footer });
}

const sameName = (a, b) => String(a).toLowerCase() === String(b).toLowerCase();

/** draft 의 Resident 목록에서 그 이름을 넣고 뺀다 — 그 결과 무엇이 Resident 인지는 quvi-data 의 읽기가 답한다. */
function toggleResident(name) {
    const defaults = node$.editor.residentDefaults || [];
    const list = node$.draft.residentTools || defaults;
    const next = list.some(n => sameName(n, name)) ? list.filter(n => !sameName(n, name)) : list.concat([name]);
    const same = next.length === defaults.length && next.every(n => defaults.some(d => sameName(d, n)));
    node$.draft.residentTools = same ? null : next;
    rewire('tools');
}

function toolsCard() {
    const load = node$.view.tools || { entries: [] };
    const loadByName = new Map((load.entries || []).map(t => [t.name, t]));
    const savedNames = node$.saved.toolNames || [];
    const draftNames = node$.draft.toolNames || [];
    const names = savedNames.concat(draftNames.filter(n => !savedNames.includes(n)));
    const choices = node$.editor.tools || [];
    const resolved = new Map(names.map(name => [name, {
        t: loadByName.get(name),
        choice: choices.find(c => c.name === name),
        row: state.tools.find(x => x.toolName === name),
    }]));
    const kindOfName = name => {
        const { t, choice, row } = resolved.get(name);
        return (t && t.category) || (choice && choice.category) || (row && row.category) || 'Other';
    };
    const kinds = byKind(names, kindOfName);
    const toolRow = (name, kind) => {
        const { t, choice, row } = resolved.get(name);
        const removed = !draftNames.includes(name);
        const added = !savedNames.includes(name);
        const pinned = (node$.editor.residentPinned || []).some(p => sameName(p, name));
        // 뺀 tool 은 이 node 가 받지 않으니 읽기에 없다 — 적재 칸이 빈다.
        const pill = !t ? '' : t.resident ? `<span class="pill pill--green">${esc(I18n.t('agent.ctx.resident'))}</span>`
            : `<span class="pill pill--neutral">${esc(I18n.t('agent.ctx.deferred'))}</span>`;
        const loading = t && t.missing ? `<span class="pill pill--amber">${esc(I18n.t('agent.ctx.missing'))}</span>`
            : !t || !canEdit || removed ? pill
            : pinned ? `<span title="${esc(I18n.t('agent.tools.resident.pinned'))}">${pill}</span>`
            : `<button type="button" class="pl-loading-toggle" data-toggle-resident="${esc(name)}"
                title="${esc(I18n.t('agent.tools.resident.toggle'))}">${pill}</button>`;
        const mark = removed ? ` <span class="settings-hint">— ${esc(I18n.t('agent.tools.removed'))}</span>`
            : added ? ` <span class="settings-hint">— ${esc(I18n.t('agent.tools.added'))}</span>` : '';
        // 필수 tool 은 quvi-data 가 빼는 저장을 거절한다 — 뺄 손잡이를 세우지 않는다.
        const required = !!(choice && choice.required);
        const requiredPill = required
            ? ` <span class="pill pill--neutral" title="${esc(I18n.t('agent.tools.required.title'))}">${esc(I18n.t('agent.tools.required'))}</span>` : '';
        const description = row ? row.description : (choice ? choice.description : '');
        const shown = !closedKinds.has(kind);
        const tuned = tunedDescription(name)
            ? ` <span class="pill pill--purple" title="${esc(I18n.t('agent.tuning.pill.title'))}">${esc(I18n.t('agent.tuning.pill'))}</span>` : '';
        const detail = row ? `<tr class="pl-tool-detail" data-tool-detail="${row.id}" data-kind="${esc(kind)}" hidden><td colspan="5">
                <div class="form__group"><label class="form__label">${esc(I18n.t('agent.col.description'))}</label><div data-tool-desc="${row.id}"></div></div>
                <div class="form__group"><label class="form__label">${esc(I18n.t('agent.tool.parameters'))}</label><div data-tool-params="${row.id}"></div></div>
                ${row.productOwned
                    ? `<p class="settings-hint">${esc(I18n.t('agent.productOwned'))}</p>`
                    : !canEdit ? ''
                    : `<div class="pl-tool-detail__actions"><button type="button" class="button button--xs button--primary" data-save-tool="${row.id}">${esc(I18n.t('agent.tool.save'))}</button></div>`}
            </td></tr>` : '';
        return `<tr class="${removed ? 'pl-row--removed' : ''}" data-kind="${esc(kind)}"${shown ? '' : ' hidden'}>
            <td class="pl-kind-item"><button type="button" class="pl-expander" data-expand-tool="${row ? row.id : ''}" aria-expanded="false"${row ? '' : ' disabled'}>${CHEVRON}<span>${esc(name)}</span></button>${requiredPill}${tuned}${mark}</td>
            <td>${loading}</td>
            <td class="cell-wrap">${esc(firstLine(description))}</td>
            <td>${row ? esc(ownerText(row.productOwned)) : ''}</td>
            <td class="admin-table__actions">${canEdit && !required ? `<button type="button" class="button button--xs button--dark" data-toggle-tool="${esc(name)}"
                title="${esc(removed ? I18n.t('agent.tools.keep.title') : I18n.t('agent.tools.remove.title'))}">${removed ? esc(I18n.t('agent.tools.keep')) : '×'}</button>` : ''}</td>
        </tr>${detail}`;
    };
    const builtin = node$.editor.builtinMcps || [];
    const rows = kinds.map(k => kindHeader('tools:' + k.category, categoryLabel(k.category), k.items.length, 5)
        + k.items.map(name => toolRow(name, 'tools:' + k.category)).join('')).join('')
        + (builtin.length ? builtinMcpRows(builtin) : '');
    const count = draftNames.length;
    return card({ key: 'tools', title: I18n.t('agent.ctx.tools'), info: I18n.t('agent.tools.footer'), subtitle: I18n.t('agent.tools.wired', count),
        actions: applyControls('tools')
            + (canEdit && node$.draft.residentTools ? `<button type="button" class="button button--xs button--dark" data-reset-resident
                title="${esc(I18n.t('agent.tools.resident.reset.title'))}">${esc(I18n.t('agent.tools.resident.reset'))}</button>` : '')
            + (kinds.length > 1 ? collapseAllButton(kinds.map(k => 'tools:' + k.category)) : '')
            + (canEdit ? `<button type="button" class="button button--xs button--dark" data-tool-tuning
                title="${esc(I18n.t('agent.tuning.button.title'))}">${esc(I18n.t('agent.tuning.button'))}</button>` : '')
            + (canEdit ? `<button type="button" class="button button--xs button--dark" data-add-tools>${esc(I18n.t('agent.tools.add'))}</button>` : ''),
        body: (kinds.length ? `<p class="pl-kind-summary settings-hint">${kindSummary(kinds)}</p>` : '') + offDefaultsStrip()
            + `<div class="admin-table-wrapper"><div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows">
            <thead><tr><th>${esc(I18n.t('agent.col.tool'))}</th><th>${esc(I18n.t('agent.col.loading'))}</th><th>${esc(I18n.t('agent.col.description'))}</th><th>${esc(I18n.t('agent.col.ownedBy'))}</th><th class="admin-table__actions"></th></tr></thead>
            <tbody>${rows || emptyRow(5, I18n.t('agent.tools.wiredEmpty'))}</tbody>
        </table></div></div>`,
        flush: true,
        footer: builtin.length ? builtinMcpFooter() : '' });
}

/**
 * 제품이 이 node 에 기본으로 붙이는데 꺼져 있는 tool 의 수와 묶음 — 기본 배선은 node 를 만들 때만 걸려 뒤에 나온 tool 은 기존 node 가
 * 받지 못하고, 그 사실이 + tool 추가 창의 꼬리표에만 있으면 왜 못 하는지를 그 창을 열어 이름을 찾아봐야 안다.
 * 경고색이 아니다 — 운영자가 일부러 꺼 둘 수 있다.
 */
function offDefaultsStrip() {
    const kinds = offDefaults(node$.editor.tools, node$.draft.toolNames);
    if (!kinds.length) return '';
    const total = kinds.reduce((n, k) => n + k.names.length, 0);
    const chips = kinds.map(k => `<span class="pill pill--neutral" data-tooltip="${esc(k.names.join(', '))}">`
        + `<b>${esc(categoryLabel(k.category))}</b> ${k.names.length}</span>`).join('');
    const actions = canEdit ? `<button type="button" class="button button--xs button--dark" data-pick-defaults>${esc(I18n.t('agent.tools.offDefaults.pick'))}</button>
        <button type="button" class="button button--xs button--primary" data-wire-defaults>${esc(I18n.t('agent.tools.offDefaults.all'))}</button>` : '';
    return `<div class="alert alert--info alert--compact pl-off-defaults" data-off-defaults><div class="alert__content">
        <div class="pl-off-defaults__head"><div class="info-tip-head"><p class="alert__message">${esc(I18n.t('agent.tools.offDefaults', total))}</p>${
            infoTip(I18n.t(node$.node.nodeType === 'QUVI_BOT' ? 'agent.tools.offDefaults.tipQuviBot' : 'agent.tools.offDefaults.tip'))}</div>${actions}</div>
        <div class="pl-off-defaults__kinds">${chips}</div></div></div>`;
}

function wireOffDefaults() {
    const names = offDefaults(node$.editor.tools, node$.draft.toolNames).flatMap(k => k.names);
    node$.draft.toolNames = (node$.draft.toolNames || []).concat(names);
    rewire('tools');
}

/** 이 node 가 쓰는 QUVI 내장 MCP Server(표면마다 한 줄) — 보기만 하는 행이다. 누가 어떤 tool 을 부를 수 있는지는 MCP Gateway 가 정한다. */
function builtinMcpRows(builtins) {
    const kind = 'tools:mcp-server';
    const shown = !closedKinds.has(kind);
    return kindHeader(kind, I18n.t('agent.mcp.kind'), builtins.length, 5)
        + builtins.map(builtin => {
            const count = builtin.tools.length;
            const policy = builtin.policyCount > 0
                ? I18n.t(builtin.defaultAllow ? 'agent.mcp.policy.someAllow' : 'agent.mcp.policy.someDeny', count, builtin.policyCount)
                : I18n.t(builtin.defaultAllow ? 'agent.mcp.policy.none' : 'agent.mcp.policy.noneDeny', count);
            const chips = builtin.tools.map(name => `<span class="pill pill--neutral">${esc(name)}</span>`).join('');
            return `<tr data-kind="${kind}"${shown ? '' : ' hidden'}>
            <td class="pl-kind-item"><b>${esc(builtin.name)}</b> <span class="settings-hint">${esc(I18n.t('agent.mcp.builtin'))}</span></td>
            <td><span class="pill pill--blue">${esc(I18n.t('agent.mcp.kind'))}</span></td>
            <td class="cell-wrap">${esc(I18n.t('agent.mcp.desc.' + builtin.purpose))}
                <div class="settings-hint">${esc(policy)}</div>
                <div class="pl-mcp-tools">${chips}</div></td>
            <td>${esc(ownerText(true))}</td>
            <td></td></tr>`;
        }).join('');
}

function builtinMcpFooter() {
    return esc(I18n.t('agent.mcp.footer.pre'))
        + `<a href="/admin/mcp-gateway">${esc(I18n.t('agent.mcp.footer.link'))}</a>`
        + esc(I18n.t('agent.mcp.footer.post'));
}

function firstLine(text) {
    const s = String(text || '');
    return s.length > 140 ? s.slice(0, 140) + '…' : s;
}

function formatCard() {
    const v = node$.view;
    const rf = v.responseFormat;
    if (!rf) {
        return card({ key: 'format', title: I18n.t('agent.ctx.responseFormat'),
            body: `<p class="settings-hint">${esc(I18n.t('agent.format.notFound', v.contextName || ''))}</p>` });
    }
    const row = state.formats.find(f => f.formatName === rf.name);
    if (!row) return card({ key: 'format', title: I18n.t('agent.ctx.responseFormat'), subtitle: rf.name });
    const readOnly = fixed(row);
    const pretty = prettyJson(row.schema);
    mounts.push({ key: 'format:' + row.id, sizeKey: 'format:' + row.formatName, selector: `[data-format-body="${row.id}"]`, value: pretty.text,
        language: 'json', readOnly, compact: pretty.compact, card: 'format' });
    return card({ key: 'format', title: I18n.t('agent.ctx.responseFormat'), info: I18n.t('agent.format.chosenBy'), subtitle: row.formatName,
        actions: fixed(row) ? '' : saveButton(`data-save-format="${row.id}"`),
        body: `<div data-format-body="${row.id}"></div>`,
        footer: row.productOwned ? esc(I18n.t('agent.format.productOwned')) : '' });
}

// Node 설정에서 위 층을 따르는 칸까지 펼쳤는가 — 화면을 떠나기 전까지 Node 를 바꿔도 그대로다.
let showFollowingFields = false;

/**
 * 모달에 있던 LLM override — 설정 화면처럼 한 줄씩. 빈 칸은 위 층(Universe 설정·제품 기본값)을 따른다.
 * 바꾼 칸(저장했거나 지금 고치는 칸)만 먼저 보이고, 따르는 칸은 접어 둔다 — 스무 칸 남짓 가운데 대개 한두 칸만 바꾼다.
 */
function nodeSettingsCard() {
    const fields = nodeFields(node$.editor).filter(f => f.key.startsWith('ov_') && !DECISION_KEYS.includes(f.key));
    const filled = k => { const v = node$.draft[k]; return v !== null && v !== undefined && v !== ''; };
    const following = fields.filter(f => !filled(f.key) && sameValue(node$.draft[f.key] ?? '', node$.saved[f.key] ?? '')).map(f => f.key);
    const rows = fields.map(f => {
        const v = node$.draft[f.key];
        const value = v === null || v === undefined ? '' : String(v);
        const id = 'plOv_' + f.key;
        const off = requirementOff(f, node$.draft, state.universeSetting);
        const control = f.type === 'select'
            ? `<select class="settings-input" id="${id}" data-wire="${esc(f.key)}" data-wire-card="node"${off || !canEdit ? ' disabled' : ''}>${
                (f.options || []).map(o => `<option value="${esc(o.value)}"${String(o.value) === value ? ' selected' : ''}>${esc(o.label ?? o.value)}</option>`).join('')}</select>`
            : `<input type="${f.type === 'number' ? 'number' : 'text'}" class="settings-input" id="${id}" data-wire="${esc(f.key)}"
                data-wire-card="node" value="${esc(value)}"${f.placeholder ? ` placeholder="${esc(f.placeholder)}"` : ''}${canEdit ? '' : ' disabled'}>`;
        // 얹힌 칸은 따르는 칸 아래 들여 서고, 그 칸이 꺼져 있으면 고를 수 없다 — 값은 그대로 둔다(다시 켜면 살아난다).
        // note 자리는 미리 낸다: 켜고 끌 때 글이 생겼다 사라지며 줄 높이가 뛰지 않게.
        // 이 카드는 Node 판 폭을 다 쓴다 — 컨트롤을 오른쪽 끝에 세우면 라벨에서 멀어, 판정 방식 카드처럼 라벨 아래로 내린다.
        const fold = following.includes(f.key) ? ` data-following${showFollowingFields ? '' : ' hidden'}` : '';
        return `<div class="settings-field settings-field--stacked settings-field--stacked-fit${f.requires || f.child ? ' settings-field--child' : ''}"${fold}>
            <div class="settings-field__text"><div class="info-tip-head"><label class="settings-field__label" for="${id}">${esc(f.label)}</label>${infoTip(f.hint)}</div>
                ${f.requires ? `<span class="settings-field__note" data-requires-note="${esc(f.key)}">${
                    off ? esc(f.offNote || '') : ''}</span>` : ''}</div>
            <div class="settings-field__control">${control}</div>
        </div>`;
    }).join('');
    return `<section class="card pl-card" data-card="node">
        <div class="card__header card__header--bar">
            <h3 class="card__title">${esc(I18n.t('agent.nodeSettings'))}</h3><span class="card__subtitle">${esc(I18n.t('agent.nodeSettings.subtitle'))}</span>
            ${isDirty('node') ? `<div class="card__actions">${applyControls('node')}</div>` : ''}
        </div>
        <div class="settings-fields">${rows}</div>
        ${following.length === fields.length && !showFollowingFields
            ? `<div class="card__body"><p class="settings-hint">${esc(I18n.t('agent.settings.allFollow'))}</p></div>` : ''}
        ${following.length ? `<div class="card__footer"><button type="button" class="button button--xs button--dark" data-settings-following
            aria-expanded="${showFollowingFields}">${esc(showFollowingFields ? I18n.t('agent.settings.hideFollowing')
                : I18n.t('agent.settings.showFollowing', following.length))}</button></div>` : ''}
    </section>`;
}

/** 이 node 에 실리지 않는 까닭 하나 — 서버의 loads 가 겹쳐 보는 조건을 앞에서부터 짚는다. 가릴 수 없으면 빈 문자열이다. */
function notLoadedReason(e, cc, group, nodeType) {
    if (!e.active) return I18n.t('agent.custom.why.off');
    if (!cc.slot) return I18n.t('agent.custom.why.noSlot');
    if (!(e.agentTypes || []).includes(group.agentType)) {
        return I18n.t('agent.custom.why.otherAgent', (e.agentTypes || []).join(', '));
    }
    if (!(e.nodes || []).includes(nodeType)) return I18n.t('agent.custom.why.otherNode');
    if (e.kind === 'SKILL' && !cc.skillPull) return I18n.t('agent.custom.why.skillNotLinked');
    if (e.productSkillName) return I18n.t('agent.custom.why.productSkillName');
    return '';
}

function customCard() {
    const v = node$.view;
    const group = node$.group;
    const cc = v.customContext || { entries: [] };
    const entries = cc.entries || [];
    const lines = entries.map(e => {
        const item = state.semanticItems.find(c => c.title === e.title) || null;
        const kind = kindPill(e.kind);
        const here = node$.node.nodeType;
        // 판정은 status-badge, 분류(소유자·node)는 pill — 색이 "잘됐다" 로 읽히는가 "다른 종류다" 로 읽히는가가 가른다.
        // 안 실리는 까닭은 배지에 올렸을 때만 보인다 — 줄마다 문장이 서면 카드가 시끄럽다.
        const why = e.loads ? '' : notLoadedReason(e, cc, group, here);
        const status = e.loads
            ? `<span class="status-badge status-badge--success">${esc(I18n.t('agent.custom.status.loads'))}</span>`
            : `<span class="status-badge status-badge--neutral"${why ? ` data-tooltip="${esc(why)}" data-tooltip-pos="left"` : ''}>${
                esc(I18n.t('agent.custom.status.not'))}</span>`;
        const owner = `<span class="pill pill--neutral">${esc(I18n.t('agent.custom.owner.universe'))}</span>`;
        const semantic = isSemantic(item);
        const nodeChips = (e.nodes || []).length
            ? e.nodes.map(n => `<span class="pill ${n === here ? 'pill--indigo' : 'pill--neutral'}">${esc(n)}</span>`).join('')
            : `<span class="pill pill--neutral">—</span>`;
        // 켜짐·실릴 자리·본문은 Custom Context 탭의 일인데 그 탭은 quring 으로 갔다 — 여기는 이 node 에 실리는지 보여 주고, Semantic
        // Context 만 그것을 고치는 Semantic Layer 화면으로 잇는다.
        const edit = semantic ? semanticLink(item, 'agent.custom.editInSemanticContext') : '';
        return `<div class="settings-field">
            <div class="settings-field__text">
                <div class="info-tip-head"><span class="settings-field__label">${esc(e.title)} ${kind} ${owner}${semantic ? ' ' + semanticBadge() : ''}</span></div>
                ${e.description ? `<p class="settings-field__desc">${esc(e.description)}</p>` : ''}
                <div class="settings-field__chips"><span class="settings-field__chips-label">${esc(I18n.t('agent.custom.where.label'))}</span>${nodeChips}</div>
            </div>
            <div class="settings-field__control settings-field__control--stack">${status}${edit}</div>
        </div>`;
    }).join('');
    const sqlAgent = node$.node.nodeType === SQL_AGENT;
    const add = sqlAgent ? semanticLink(null, 'agent.custom.addInSemanticContext') : '';
    const slot = cc.slot ? '' : `<div class="card__body"><div class="alert alert--warning alert--compact"><div class="alert__content">
        <p class="alert__message">${esc(I18n.t('agent.custom.noSlot'))}</p></div></div></div>`;
    return `<section class="card pl-card" data-card="custom">
        <div class="card__header card__header--bar">
            <div class="info-tip-head"><h3 class="card__title">${esc(I18n.t('agent.custom.title'))}</h3>${infoTip(I18n.t(sqlAgent ? 'agent.custom.node.hintSqlAgent' : 'agent.custom.node.hint'))}</div>
            ${add ? `<div class="card__actions">${add}</div>` : ''}
        </div>
        ${slot}
        <div class="settings-fields">${lines || `<p class="settings-hint card__body">${esc(I18n.t('agent.custom.node.empty'))}</p>`}</div>
    </section>`;
}

// ── 쓰기 ──

function bindCard(root) {
    // 배선 칸 — 고치면 draft 에만 담고 Changed·Apply 를 세운다.
    // 값은 nodeValues 가 읽은 꼴(문자열, 빈 칸은 '')대로 담는다 — 숫자·null 로 바꾸면 저장값과 꼴이 갈려 Apply 뒤에도
    // Changed 가 남는다. 숫자·null 로 접는 것은 wiringPatch 가 한다.
    root.querySelectorAll('[data-wire]').forEach(input => {
        const card = input.getAttribute('data-wire-card');
        const take = () => { node$.draft[input.getAttribute('data-wire')] = input.value; };
        if (card === 'decision' && input.tagName === 'INPUT' && input.getAttribute('data-wire') === 'ov_decisionThreshold') {
            // Provider Decision 의 Threshold — 칸만 바뀌니 node 칸처럼 치는 중에 범위와 손잡이만 바꿔 단다. change 에 카드를 다시 그리면 그 blur 에 Apply 클릭이 삼켜진다.
            input.addEventListener('input', () => { take(); markThreshold(input); refreshActions(card); });
        } else if (card === 'decision') {
            // 판정 방식을 바꾸면 head 칸이 서고 사라진다 — 카드를 다시 그린다. head 가 하나뿐이면 그것을 고른다.
            input.addEventListener('change', () => {
                take();
                // Threshold 는 head 마다 잰 값이고 Provider Decision 의 것은 사람이 적은 값이다 — head 나 판정 방식을 바꾸면 그 기본으로 돌아간다
                const wire = input.getAttribute('data-wire');
                if ((wire === 'ov_decisionHeadId' || wire === 'ov_decisionMode') && 'ov_decisionThreshold' in node$.draft) {
                    node$.draft['ov_decisionThreshold'] = '';
                }
                const mode = node$.draft['ov_decisionMode'];
                const heads = decision$ ? decision$.heads : [];
                if (mode === 'HEAD' && !node$.draft['ov_decisionHeadId'] && heads.length === 1) {
                    node$.draft['ov_decisionHeadId'] = String(heads[0].id);
                }
                drawDecision();
            });
        } else if (card === 'node') {
            // 설정 칸은 치는 중에도(input) 손잡이를 세운다 — change 는 초점이 나가야 오고, 그때 카드를 통째로 다시 그리면
            // 치던 초점이 날아가고 그 blur 에 밀려 Apply 클릭이 삼켜진다. 칸은 두고 머리의 손잡이만 바꿔 단다.
            input.addEventListener('input', () => { take(); refreshActions(card); syncRequirements(root); });
        } else {
            input.addEventListener('change', () => { take(); rewire(card); });
        }
    });
    root.querySelectorAll('[data-toggle-tool]').forEach(btn => btn.addEventListener('click', () => {
        const name = btn.getAttribute('data-toggle-tool');
        const list = node$.draft.toolNames || [];
        node$.draft.toolNames = list.includes(name) ? list.filter(n => n !== name) : list.concat([name]);
        rewire('tools');
    }));
    root.querySelectorAll('[data-toggle-resident]').forEach(btn => btn.addEventListener('click',
        () => toggleResident(btn.getAttribute('data-toggle-resident'))));
    root.querySelector('[data-reset-resident]')?.addEventListener('click', () => {
        node$.draft.residentTools = null;
        rewire('tools');
    });
    root.querySelector('[data-add-tools]')?.addEventListener('click', () => addTools());
    root.querySelector('[data-pick-defaults]')?.addEventListener('click', () => addTools({ defaultsOnly: true }));
    root.querySelector('[data-wire-defaults]')?.addEventListener('click', wireOffDefaults);
    root.querySelector('[data-settings-following]')?.addEventListener('click', () => {
        showFollowingFields = !showFollowingFields;
        rerenderCard('node');
    });
    root.querySelector('[data-tool-tuning]')?.addEventListener('click', openToolTuning);
    bindApply(root);
    root.querySelectorAll('[data-expand-tool]').forEach(btn => btn.addEventListener('click', () => expandTool(btn)));
    bindKinds(root);
    root.querySelectorAll('[data-save-tool]').forEach(btn => btn.addEventListener('click', () => saveToolInline(btn.getAttribute('data-save-tool'))));
    root.querySelectorAll('[data-save-prompt]').forEach(btn => btn.addEventListener('click', () =>
        savePrompt(btn.getAttribute('data-save-prompt'),
            cardValue('prompt:' + btn.getAttribute('data-prompt-card') + ':' + btn.getAttribute('data-save-prompt')))));
    root.querySelectorAll('[data-copy-prompt]').forEach(btn => btn.addEventListener('click', () =>
        copyPrompt(promptById(btn.getAttribute('data-copy-prompt')))));
    root.querySelectorAll('[data-save-format]').forEach(btn => btn.addEventListener('click', () =>
        saveFormat(btn.getAttribute('data-save-format'), cardValue('format:' + btn.getAttribute('data-save-format')))));
}

/** 따르는 칸을 고치는 즉시 얹힌 칸을 막거나 푼다 — 카드를 다시 그리지 않는다(치던 초점을 지킨다). */
function syncRequirements(root) {
    nodeFields(node$.editor).filter(f => f.requires).forEach(f => {
        const control = root.querySelector(`[data-wire="${f.key}"]`);
        if (!control) return;
        const off = requirementOff(f, node$.draft, state.universeSetting);
        control.disabled = off || !canEdit;
        const note = root.querySelector(`[data-requires-note="${f.key}"]`);
        if (note) note.textContent = off ? (f.offNote || '') : '';
    });
}

function bindApply(root) {
    root.querySelectorAll('[data-revert]').forEach(btn => btn.addEventListener('click', () => {
        const key = btn.getAttribute('data-revert');
        keysOf(key).forEach(k => { node$.draft[k] = JSON.parse(JSON.stringify(node$.saved[k] ?? null)); });
        if (key === 'decision') drawDecision(); else if (key === 'node') rerenderCard(key); else rewire(key);
    }));
    root.querySelectorAll('[data-apply]').forEach(btn => btn.addEventListener('click', () => applyWiring(btn.getAttribute('data-apply'))));
}

function refreshActions(key) {
    const card = el('plNode').querySelector(`[data-card="${key}"]`);
    if (!card) return;
    const header = card.querySelector('.card__header');
    let actions = header.querySelector('.card__actions');
    const markup = applyControls(key);
    if (!markup) { if (actions) actions.remove(); return; }
    if (!actions) {
        actions = document.createElement('div');
        actions.className = 'card__actions';
        header.appendChild(actions);
    }
    actions.innerHTML = markup;
    bindApply(actions);
}

async function applyWiring(key) {
    // 보낼 배선(editor·saved·draft)이 읽혀 온 node 에 쓴다 — node$.node 를 따르면 다른 node 의 배선을 덮을 수 있다.
    const nodeType = node$.editor.nodeType;
    // main 이면 확인을 묻지 않는다 — 저장이 거절되면 뜨는 Branch 대화상자가 어디에 담을지를 확인한다.
    const forking = !onBranch();
    if (!editable()) return;
    if (!forking && !await confirmAction(I18n.t('agent.apply.confirm', nodeType, state.branchName))) return;
    const saved = await guard(() => apiPost('/agent/nodes/' + encodeURIComponent(nodeType) + versionQs(),
        wiringPatch(node$.editor, node$.saved, node$.draft, keysOf(key))), I18n.t('agent.apply.failed'));
    if (saved === undefined) return;
    notify(I18n.t('agent.apply.done'), 'success');
    // 다시 읽어 저장값을 갱신한다. 다른 카드에서 고치던 배선은 draft 에 남는다(renderNode 의 같은 node 규칙).
    await loadNodes();
    await renderNode(keysOf(key));
}

/** 붙일 수 있는 tool — quvi-data 가 나열한 것 중 아직 이 node 에 없는 것. `defaultsOnly` 면 그중 꺼진 제품 기본 tool 만. */
async function addTools({ defaultsOnly = false } = {}) {
    const current = new Set(node$.draft.toolNames || []);
    const pool = defaultsOnly ? (node$.editor.tools || []).filter(t => t.stateTag) : node$.editor.tools;
    const options = toolChoiceOptions(pool, { exclude: current, sameState: defaultsOnly });
    if (!options.length) { notify(I18n.t('agent.tools.allWired'), 'info'); return; }
    const title = I18n.t(defaultsOnly ? 'agent.tools.offDefaults.pickTitle' : 'agent.tools.add.title', node$.node.nodeType);
    const picked = await formModal({ title, submitLabel: I18n.t('ops.add'),
        fields: [{ key: 'names', label: I18n.t('agent.ctx.tools'), type: 'multiselect', options }], values: { names: [] } });
    if (!picked || !(picked.names || []).length) return;
    node$.draft.toolNames = Array.from(current).concat(picked.names);
    rewire('tools');
}

// main 의 Tool Tuning 은 늘 비어 있고(quvi-data 가 main 에서는 읽지도 싣지도 않는다) 판 Branch 도 빈 칸에서 시작하므로,
// main 에서 연 창의 값을 판 Branch 에 그대로 써도 읽지 않은 값을 덮지 않는다.
async function openToolTuning() {
    // 열기 직전 다시 읽어 지금 저장된 값을 든다. 못 읽으면 guard 가 이미 알렸으니 열지만 않는다.
    if (onBranch() || branchUnknown()) {
        await loadToolTuning();
        if (!state.toolTuning) { rerenderCard('tools'); return; }
    }
    const saved = await editToolTuning({
        title: I18n.t('agent.tuning.title', whereText()),
        tools: state.tools,
        current: state.toolTuning,
        save: data => apiPost('/agent/tool-tuning' + versionQs(), data)
    });
    if (!saved) return;
    notify(I18n.t('agent.tuning.saved', state.branchName), 'success');
    await loadToolTuning();
    rerenderCard('tools');
}

/** tool 행을 그 자리에서 펼친다 — 본문 편집기는 펼칠 때 띄운다(행마다 미리 띄우면 tool 수만큼 Monaco 가 뜬다). */
function expandTool(btn) {
    const id = btn.getAttribute('data-expand-tool');
    if (!id) return;
    const detail = el('plNode').querySelector(`[data-tool-detail="${id}"]`);
    const open = btn.getAttribute('aria-expanded') !== 'true';
    btn.setAttribute('aria-expanded', String(open));
    detail.hidden = !open;
    if (!open || cardEditors.has('tooldesc:' + id)) return;
    const row = toolById(id);
    const readOnly = fixed(row);
    const params = prettyJson(row.parameters);
    mounts.push({ key: 'tooldesc:' + id, sizeKey: 'tooldesc:' + row.toolName, selector: `[data-tool-desc="${id}"]`, value: row.description || '',
        language: 'markdown', readOnly, card: 'tools' });
    mounts.push({ key: 'toolparams:' + id, sizeKey: 'toolparams:' + row.toolName, selector: `[data-tool-params="${id}"]`, value: params.text,
        language: 'json', readOnly, compact: params.compact, card: 'tools' });
    mountIn(detail, 'tools');
}

async function saveToolInline(id) {
    // 값을 먼저 읽는다 — 편집기는 이 id 로 열려 있고, Branch 를 판 뒤에는 쓰는 id 가 바뀐다.
    const body = { description: cardValue('tooldesc:' + id), parameters: cardValue('toolparams:' + id) };
    if (!editable()) return;
    const done = await guard(() => apiPost('/agent/tools/' + branchId('tool', id) + versionQs(), body),
        I18n.t('agent.tool.saveFailed'));
    if (done !== undefined) await afterWrite(I18n.t('agent.tool.saved', state.branchName), 'tools');
}

/**
 * 본문을 쓴 뒤 — 목록 줄의 개수·경고와 카탈로그를 다시 읽는다. node 화면이면 쓴 카드만 다시 그린다(다른 카드에서 고치던 것을
 * 지키려고). `card` 가 없거나 목록 탭이면 지금 탭을 다시 그린다.
 */
/** `saved` 는 쓰기 응답 — 본문 저장이면 인용 경고(`descriptionWarnings`)를 싣고 온다. */
async function afterWrite(message, cardKey, saved) {
    announceSave(saved, message);
    await Promise.all([loadCatalogs(), loadNodes()]);
    if (activeTab === 'node' && cardKey && node$.view) {
        // 본문·켜짐·실림은 node 가 받는 것의 읽기가 정한다 — 그것만 다시 읽는다.
        await loadView();
        rerenderCard(cardKey);
        return;
    }
    await renderActive();
}

async function savePrompt(promptId, content) {
    if (!editable()) return;
    const id = branchId('prompt', promptId);
    if (await guard(() => writePrompt(id, content), I18n.t('agent.prompt.saveFailed')) !== undefined) await afterPromptWrite(id);
}

/** id 는 branchId 를 거친 것이다. */
function writePrompt(id, content) {
    return apiPost('/agent/prompts/' + id + versionQs(), { content });
}

async function afterPromptWrite(id) {
    const row = promptById(id);
    const saved = node$.saved || {};
    const cards = row ? ['system', 'user'].filter(k => row.description === saved[CARD_KEYS[k][0]]) : [];
    await afterWrite(I18n.t('agent.prompt.saved', state.branchName), cards[0] || 'system');
    // 두 카드가 같은 행을 걸었으면 다른 카드도 새 본문으로 — 한쪽만 다시 그리면 다른 쪽에 옛 본문이 고친 채로 남는다.
    if (cards.length > 1 && activeTab === 'node' && node$.view) rerenderCard(cards[1]);
}

/** seed 행은 못 고친다 — 같은 이름 아래 새 description 으로 복사하고, 쓰려면 배선에서 고른다. */
async function copyPrompt(row) {
    if (!row) return;
    const submitted = await formModal({
        title: I18n.t('agent.prompt.copy.title', row.name),
        submitLabel: I18n.t('agent.create'),
        fields: [
            { key: 'description', label: I18n.t('agent.prompt.description'), type: 'text',
              hint: I18n.t('agent.prompt.copy.hint'), hintShown: true },
            { key: 'content', label: I18n.t('agent.body'), type: 'code', language: 'markdown' }
        ],
        values: { description: '', content: row.content || '' },
        save: async v => {
            if (!editable()) return false;
            await apiPost('/agent/prompts' + versionQs(), { promptName: row.name, description: v.description, content: v.content });
        },
        failureLabel: I18n.t('agent.prompt.createFailed')
    });
    if (submitted) await afterWrite(I18n.t('agent.prompt.created', state.branchName));
}

async function deletePrompt(row) {
    if (!row || !await confirmAction(I18n.t('agent.prompt.delete.confirm', row.name, row.description, whereText()),
            { danger: true, confirmLabel: I18n.t('common.delete') })) return;
    if (!editable()) return;
    const done = await guard(() => apiPost('/agent/prompts/' + branchId('prompt', row.promptId) + '/delete' + versionQs()),
        I18n.t('agent.prompt.deleteFailed'));
    if (done !== undefined) await afterWrite(I18n.t('agent.prompt.deleted', state.branchName));
}

async function openTool(row) {
    if (!row) return;
    if (fixed(row)) {
        await textModal({ title: row.toolName, sections: [
            { label: I18n.t('agent.col.description'), text: row.description || '', language: 'markdown' },
            { label: I18n.t('agent.tool.parameters'), text: prettyJson(row.parameters).text, language: 'json' }
        ] });
        return;
    }
    const params = prettyJson(row.parameters);
    const submitted = await formModal({
        title: row.toolName,
        fields: [
            { key: 'description', label: I18n.t('agent.col.description'), type: 'code', language: 'markdown' },
            { key: 'parameters', label: I18n.t('agent.tool.parameters'), type: 'code', language: 'json' }
        ],
        values: { description: row.description || '', parameters: params.text },
        save: async v => {
            if (!editable()) return false;
            await apiPost('/agent/tools/' + branchId('tool', row.id) + versionQs(),
                { description: v.description, parameters: restoreJson(v.parameters || '', params.compact) });
        },
        failureLabel: I18n.t('agent.tool.saveFailed')
    });
    if (submitted) await afterWrite(I18n.t('agent.tool.saved', state.branchName));
}

async function saveFormat(formatId, schema) {
    if (!editable()) return;
    if (await guard(() => writeFormat(formatId, schema), I18n.t('agent.format.saveFailed')) !== undefined) {
        await afterWrite(I18n.t('agent.format.saved', state.branchName), 'format');
    }
}

function writeFormat(formatId, schema) {
    return apiPost('/agent/response-formats/' + branchId('format', formatId) + versionQs(), { schema });
}

// ── 실릴 agent 태그(prompt·response format) — 비면 universal. version 의 배선이라 다른 본문처럼 branch 에서 고친다 ──

/** AgentType 전부 — node 목록이 enum 순서대로 묶음을 다 준다. custom context 의 agent 칸(agent-custom.js)은 그것을 받는 agent 만이라 여기엔 좁다. */
function allAgentOptions() {
    return state.groups.map(g => ({ value: g.agentType, label: g.agentType }));
}

function agentsCell(types) {
    return (types || []).length
        ? `<span class="pill-row">${types.map(t => `<span class="pill pill--blue">${esc(t)}</span>`).join('')}</span>`
        : `<span class="settings-hint">${esc(I18n.t('agent.agents.all'))}</span>`;
}

const TAGGED = {
    prompt: { path: id => '/agent/prompts/' + branchId('prompt', id), name: r => r.name, id: r => r.promptId,
        hint: r => I18n.t('agent.agents.hint.prompt', r.name) },
    format: { path: id => '/agent/response-formats/' + branchId('format', id), name: r => r.formatName, id: r => r.id,
        hint: () => I18n.t('agent.agents.hint.format') }
};

async function editAgents(kind, row) {
    if (!row) return;
    const t = TAGGED[kind];
    const submitted = await formModal({
        title: I18n.t('agent.agents.title', t.name(row)),
        fields: [{ key: 'agentTypes', label: I18n.t('agent.col.agents'), type: 'multiselect', options: allAgentOptions(),
            hint: t.hint(row) }],
        values: { agentTypes: row.agentTypes || [] },
        save: async v => {
            if (!editable()) return false;
            await apiPost(t.path(t.id(row)) + '/agent-types' + versionQs(), { agentTypes: v.agentTypes || [] });
        },
        failureLabel: I18n.t('agent.agents.saveFailed')
    });
    if (submitted) await afterWrite(I18n.t('agent.agents.saved', t.name(row), state.branchName));
}

// ── 목록 탭 ──

// 목록은 이름순이다 — quvi-data 가 주는 순서(이름 → 설명)와 같다.
const LIST_DEFAULT_SORT = { col: 'name', dir: 'asc' };

// Agent 태그가 없는 행 — 모든 Agent 에 실린다. 목록에서는 그 묶음에 따로 선다.
const UNTAGGED = '-';

// ── 목록 탭의 판 — 본문은 판에서 바로 고친다. 탭을 옮기면 고치던 본문을 맡겨 두었다가 돌아오면 다시 세운다. ──

/** 탭마다 하나 — 지금 판의 본문 칸과, 떠난 탭들의 고쳐 둔 본문(id → 글). */
function paneBody() {
    return { id: null, field: null, initial: '', compact: undefined, parked: new Map() };
}

function bodyDirty(body, id) {
    if (String(id) === String(body.id) && body.field) return !sameText(body.field.value(), body.initial);
    return body.parked.has(String(id));
}

function parkBody(body, id) {
    if (String(id) !== String(body.id) || !body.field) return;
    if (sameText(body.field.value(), body.initial)) body.parked.delete(String(id));
    else body.parked.set(String(id), body.field.value());
}

/** 판에 본문 칸을 세운다 — 맡겨 둔 글이 있으면 그것으로. 띄울 때의 값(initial)은 저장값이라 고친 표시가 남는다. */
function mountBody(body, id, node, { value, language, readOnly, compact }) {
    body.field?.dispose();
    const back = readOnly ? undefined : body.parked.get(String(id));
    body.id = String(id);
    body.initial = value;
    body.compact = compact;
    body.field = mountCode(node, { value: back === undefined ? value : back, language, readOnly });
    body.parked.delete(String(id));
}

const bodyValue = body => (body.compact === undefined ? body.field.value() : restoreJson(body.field.value(), body.compact));

/** Agent 로 묶는다 — 태그가 없는 행은 모든 Agent 에 실리므로 그 묶음에 따로 선다. 여러 Agent 에 걸린 행은 묶음마다 선다. */
function byAgent(rows, toItem) {
    const order = state.groups.map(g => g.agentType);
    const groups = new Map();
    rows.forEach(r => {
        const types = r.agentTypes && r.agentTypes.length ? r.agentTypes : [UNTAGGED];
        types.forEach(t => {
            if (!groups.has(t)) groups.set(t, []);
            groups.get(t).push(toItem(r));
        });
    });
    const rank = t => (t === UNTAGGED ? -1 : order.indexOf(t) < 0 ? order.length : order.indexOf(t));
    return Array.from(groups.keys()).sort((a, b) => rank(a) - rank(b) || a.localeCompare(b))
        .map(t => ({ label: t === UNTAGGED ? I18n.t('agent.agents.all') : t, items: groups.get(t) }));
}

/** 판 위 한 줄 — 분류 칩·정보 왼쪽, 조작 오른쪽. 이름은 탭이 말한다 — 탭에서 잘리는 긴 이름(prompt)만 판이 그 위에 다시 쓴다. */
function paneHead(meta, actions) {
    return `<div class="pl-pane__head"><div class="pl-pane__meta">${meta}</div>${actions ? `<div class="pl-pane__actions">${actions}</div>` : ''}</div>`;
}

const promptLabel = p => p.name + ' · ' + p.description;
const promptBody = paneBody();

// 목록 탭 넷이 같은 틀을 쓴다 — 요소 id(plPromptsFilter …)와 연 탭을 남기는 열쇠는 이 화면의 것이다.
const listFrame = key => ({ key, idPrefix: 'pl', navOpenKey: LIST_OPEN_KEY,
    storageKey: 'quring.agent.open.' + key + ':' + '' });

const promptList = framedList({
    host: el('plPrompts'),
    ...listFrame('Prompts'),
    title: I18n.t('agent.tab.prompts'),
    searchLabel: I18n.t('ops.form.filterPlaceholder'),
    emptyText: I18n.t('agent.prompts.empty'),
    noMatchText: I18n.t('agent.list.noMatch'),
    // 같은 이름을 줄마다 되풀이하면 좁은 목록에서 변형을 가르는 설명이 잘린다 — 이름은 소제목으로 올리고 줄에는 설명만.
    legend: `${LOCK} ${esc(I18n.t('agent.owner.legend'))}`,
    groups: () => byAgent(sortRows(state.prompts, LIST_DEFAULT_SORT, { name: p => p.name + ' ' + p.description }), p => ({
        id: String(p.promptId), label: p.description || p.name, head: p.name, lock: p.productOwned ? ownerText(true) : null, filterText: promptLabel(p) })),
    exists: id => !!promptById(id),
    dirty: id => bodyDirty(promptBody, id),
    onLeave: id => parkBody(promptBody, id),
    onDiscard: id => promptBody.parked.delete(String(id)),
    renderItem: (id, pane) => {
        const p = promptById(id);
        const readOnly = fixed(p);
        const actions = !canEdit ? '' : `<button type="button" class="button button--sm button--dark" data-agents-prompt="${p.promptId}">${esc(I18n.t('agent.col.agents'))}</button>
            ${p.productOwned ? `<button type="button" class="button button--sm button--dark" data-copy-prompt="${p.promptId}">${esc(I18n.t('agent.copy'))}</button>`
                : `<button type="button" class="button button--sm button--danger" data-delete="${p.promptId}">${esc(I18n.t('ops.delete'))}</button>
                   <button type="button" class="button button--sm button--primary" data-save-pane>${esc(I18n.t('ops.save'))}</button>`}`;
        pane.innerHTML = `<h2 class="pl-pane__title">${esc(promptLabel(p))}</h2>`
            + paneHead(`<span class="settings-hint">${esc(ownerText(p.productOwned))}</span>${agentsCell(p.agentTypes)}
                <span class="settings-hint">${esc(I18n.t('agent.ctx.chars', (p.content || '').length.toLocaleString()))}</span>`, actions)
            + `<div class="pl-pane__body" data-pane-body></div>`;
        mountBody(promptBody, id, pane.querySelector('[data-pane-body]'), { value: p.content || '', language: 'markdown', readOnly });
        pane.querySelector('[data-agents-prompt]')?.addEventListener('click', () => editAgents('prompt', p));
        pane.querySelector('[data-copy-prompt]')?.addEventListener('click', () => copyPrompt(p));
        pane.querySelector('[data-delete]')?.addEventListener('click', () => deletePrompt(p));
        pane.querySelector('[data-save-pane]')?.addEventListener('click', async () => {
            const content = promptBody.field.value();
            if (!editable()) return;
            const target = branchId('prompt', p.promptId);
            if (await guard(() => writePrompt(target, content), I18n.t('agent.prompt.saveFailed')) !== undefined) await afterPromptWrite(target);
        });
    },
    labels: { ...listTabLabels, name: id => { const p = promptById(id); return p ? promptLabel(p) : id; } }
});

function renderPromptList() {
    const first = sortRows(state.prompts, LIST_DEFAULT_SORT, { name: p => p.name + ' ' + p.description })[0];
    return promptList.render(first ? String(first.promptId) : null);
}

// ── tool 을 종류(seed 의 category)로 묶어 보인다 — + Add tool 고르기 창과 같은 머리·순서 ──

/** 접은 묶음. 카드를 다시 그려도(배선을 고치면 다시 그린다) 접은 것이 유지된다. 키는 `{자리}:{category}`. */
const closedKinds = new Set();

function byKind(items, categoryOf) {
    const groups = new Map();
    items.forEach(it => {
        const c = categoryOf(it) || 'Other';
        if (!groups.has(c)) groups.set(c, []);
        groups.get(c).push(it);
    });
    return sortCategories(Array.from(groups.keys())).map(c => ({ category: c, items: groups.get(c) }));
}

/** 다시 그려도 지금 상태를 말하게 — 전부 접혀 있으면 "Expand all". */
function collapseAllButton(ids) {
    const allClosed = ids.length > 0 && ids.every(id => closedKinds.has(id));
    return `<button type="button" class="button button--xs button--dark" data-kinds-all="${allClosed ? 'open' : 'close'}">${
        esc(allClosed ? I18n.t('ops.expandAll') : I18n.t('ops.collapseAll'))}</button>`;
}

function kindSummary(kinds) {
    return kinds.map(k => `${esc(categoryLabel(k.category))} ${k.items.length}`).join(' · ');
}

function kindHeader(id, label, count, colspan) {
    const open = !closedKinds.has(id);
    return `<tr class="pl-kind-row" data-kind-head="${esc(id)}"><td colspan="${colspan}">
        <button type="button" class="pl-expander" data-kind-toggle="${esc(id)}" aria-expanded="${open}">${CHEVRON}<span>${esc(label)}</span>
        <span class="pill pill--neutral pill--rounded">${count}</span></button></td></tr>`;
}

function setKindOpen(root, id, open) {
    if (open) closedKinds.delete(id); else closedKinds.add(id);
    const btn = root.querySelector(`[data-kind-toggle="${CSS.escape(id)}"]`);
    if (btn) btn.setAttribute('aria-expanded', String(open));
    root.querySelectorAll(`[data-kind="${CSS.escape(id)}"]`).forEach(r => {
        // 펼친 본문 행은 접을 때만 닫는다 — 다시 열면 이름 행만 선다(본문은 이름을 눌러 다시 연다).
        if (r.hasAttribute('data-tool-detail')) {
            if (!open) r.hidden = true;
            return;
        }
        r.hidden = !open;
        if (!open) r.querySelector('[data-expand-tool]')?.setAttribute('aria-expanded', 'false');
    });
}

function bindKinds(root) {
    root.querySelectorAll('[data-kind-toggle]').forEach(btn => btn.addEventListener('click', () =>
        setKindOpen(root, btn.getAttribute('data-kind-toggle'), btn.getAttribute('aria-expanded') !== 'true')));
    root.querySelectorAll('[data-kinds-all]').forEach(btn => btn.addEventListener('click', () => {
        const open = btn.getAttribute('data-kinds-all') === 'open';
        root.querySelectorAll('[data-kind-toggle]').forEach(t => setKindOpen(root, t.getAttribute('data-kind-toggle'), open));
        btn.setAttribute('data-kinds-all', open ? 'close' : 'open');
        btn.textContent = open ? I18n.t('ops.collapseAll') : I18n.t('ops.expandAll');
    }));
}

/** tool 이름 → 그것을 쓰는(켜진) node. 목록 읽기가 준 배선 그대로다. */
function nodesUsing() {
    const out = new Map();
    state.groups.forEach(g => (g.nodes || []).filter(n => n.enabled).forEach(n => (n.tools || []).forEach(t => {
        if (!out.has(t.name)) out.set(t.name, []);
        out.get(t.name).push(n.nodeType);
    })));
    return out;
}

/** 목록 칸의 한 줄 — 이름과 쓰는 Node 칩. 고른 줄이 읽는 창에 서 있다. */
/** 읽는 창 — 설명 전문·쓰는 Node·인자. 고칠 수 있는 tool 만 [Edit] 이 서고, 고치는 창은 예전 그대로다. */
function toolPaneHtml(t, using) {
    if (!t) return `<p class="settings-hint">${esc(I18n.t('agent.tools.empty'))}</p>`;
    const nodes = using.get(t.toolName) || [];
    const rows = schemaRows(t.parameters);
    const schema = prettyJson(t.parameters).text;
    const table = rows && rows.length ? `<div class="admin-table-wrapper"><div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows">
        <thead><tr><th>${esc(I18n.t('agent.tool.param.name'))}</th><th>${esc(I18n.t('agent.tool.param.type'))}</th><th></th>
        <th>${esc(I18n.t('agent.tool.param.meaning'))}</th></tr></thead>
        <tbody>${rows.map(r => `<tr><td class="pl-tools__param">${esc(r.name)}</td><td>${esc(r.type)}</td>
            <td>${r.required ? `<span class="pl-tools__required">${esc(I18n.t('agent.tool.param.required'))}</span>`
                : `<span class="settings-hint">${esc(I18n.t('agent.tool.param.optional'))}</span>`}</td>
            <td class="cell-wrap cell-wrap--min">${esc(r.description)}${r.choices.length ? `<div class="settings-hint">${esc(I18n.t('agent.tool.param.oneOf', r.choices.join(' | ')))}</div>` : ''}</td></tr>`).join('')}</tbody>
    </table></div></div>` : `<p class="settings-hint">${esc(I18n.t('agent.tool.param.none'))}</p>`;
    // 이름은 탭이 말한다 — 판 위 한 줄에는 쓰는 Node·주인과 [Edit] 만
    return paneHead(`${nodes.map(n => `<span class="pill pill--blue">${esc(n)}</span>`).join('')}${t.handlerMissing
            ? `<span class="pill pill--amber" title="${esc(I18n.t('agent.tools.handlerMissing.title'))}">${esc(I18n.t('agent.tools.handlerMissing'))}</span>` : ''}
            <span class="settings-hint">${esc(ownerText(t.productOwned))}</span>`, fixed(t) ? ''
            : `<button type="button" class="button button--sm button--dark" data-tool="${t.id}">${esc(I18n.t('ops.edit'))}</button>`)
        + `<p class="pl-tools__desc">${esc(t.description || '')}</p>
        <h3 class="pl-tools__section">${esc(I18n.t('agent.tool.param.title'))}</h3>${table}
        ${schema ? `<button type="button" class="button button--sm button--dark pl-tools__schema-toggle" data-schema-toggle aria-expanded="false">${esc(I18n.t('agent.tool.schema.show'))}</button>
        <pre class="code-preview code-preview--block" data-schema hidden>${esc(schema)}</pre>` : ''}`;
}

function bindToolPane(host) {
    host.querySelector('[data-tool]')?.addEventListener('click', ev =>
        openTool(toolById(ev.currentTarget.getAttribute('data-tool'))));
    const toggle = host.querySelector('[data-schema-toggle]');
    toggle?.addEventListener('click', () => {
        const open = toggle.getAttribute('aria-expanded') !== 'true';
        toggle.setAttribute('aria-expanded', String(open));
        toggle.textContent = I18n.t(open ? 'agent.tool.schema.hide' : 'agent.tool.schema.show');
        host.querySelector('[data-schema]').hidden = !open;
    });
}

// All tools — By node 와 같은 틀. 목록은 tool 종류(+ Add tool 고르기 창과 같은 머리·순서)로 묶고 묶음 안은 이름순이다.
const toolList = framedList({
    host: el('plTools'),
    ...listFrame('Tools'),
    title: I18n.t('agent.tools.list.label'),
    searchLabel: I18n.t('ops.form.filterPlaceholder'),
    emptyText: I18n.t('agent.tools.empty'),
    noMatchText: I18n.t('agent.list.noMatch'),
    groups: () => {
        const using = nodesUsing();
        return byKind(sortRows(state.tools, LIST_DEFAULT_SORT, { name: t => t.toolName }), t => t.category).map(k => ({
            label: categoryLabel(k.category),
            items: k.items.map(t => {
                const nodes = using.get(t.toolName) || [];
                return { id: t.toolName, label: t.toolName, filterText: t.toolName + ' ' + (t.description || ''),
                    sub: t.handlerMissing ? I18n.t('agent.tools.handlerMissing')
                        : nodes.length ? I18n.t('agent.list.nodes', nodes.length) : I18n.t('agent.tools.notWired') };
            })
        }));
    },
    exists: name => state.tools.some(t => t.toolName === name),
    renderItem: (name, pane) => {
        pane.innerHTML = `<div class="pl-tools__pane">${toolPaneHtml(state.tools.find(t => t.toolName === name), nodesUsing())}</div>`;
        bindToolPane(pane);
    },
    labels: listTabLabels
});

function renderToolList() {
    const first = byKind(sortRows(state.tools, LIST_DEFAULT_SORT, { name: t => t.toolName }), t => t.category)[0];
    return toolList.render(first ? first.items[0].toolName : null);
}

/** 이름·설명 글과 agent 고르기를 함께 건다 — 둘 중 하나만 바뀌어도 다른 하나가 풀리지 않게. 둘 다 같은 꼴의 목록이 쓴다. */

const formatBody = paneBody();

const formatList = framedList({
    host: el('plFormats'),
    ...listFrame('Formats'),
    title: I18n.t('agent.tab.formats'),
    searchLabel: I18n.t('ops.form.filterPlaceholder'),
    emptyText: I18n.t('agent.formats.empty'),
    noMatchText: I18n.t('agent.list.noMatch'),
    groups: () => byAgent(sortRows(state.formats, LIST_DEFAULT_SORT, { name: f => f.formatName }), f => ({
        id: String(f.id), label: f.formatName, sub: ownerText(f.productOwned), filterText: f.formatName + ' ' + (f.description || '') })),
    exists: id => !!formatById(id),
    dirty: id => bodyDirty(formatBody, id),
    onLeave: id => parkBody(formatBody, id),
    onDiscard: id => formatBody.parked.delete(String(id)),
    renderItem: (id, pane) => {
        const f = formatById(id);
        const readOnly = fixed(f);
        const pretty = prettyJson(f.schema);
        const actions = !canEdit ? '' : `<button type="button" class="button button--sm button--dark" data-agents-format="${f.id}">${esc(I18n.t('agent.col.agents'))}</button>
            ${readOnly ? '' : `<button type="button" class="button button--sm button--primary" data-save-pane>${esc(I18n.t('ops.save'))}</button>`}`;
        pane.innerHTML = paneHead(`<span class="settings-hint">${esc(ownerText(f.productOwned))}</span>${agentsCell(f.agentTypes)}`, actions)
            + `<div class="pl-pane__body" data-pane-body></div>`;
        mountBody(formatBody, id, pane.querySelector('[data-pane-body]'), { value: pretty.text, language: 'json', readOnly, compact: pretty.compact });
        pane.querySelector('[data-agents-format]')?.addEventListener('click', () => editAgents('format', f));
        pane.querySelector('[data-save-pane]')?.addEventListener('click', () => saveFormat(f.id, bodyValue(formatBody)));
    },
    labels: { ...listTabLabels, name: id => formatById(id)?.formatName || id }
});

function renderFormatList() {
    const first = sortRows(state.formats, LIST_DEFAULT_SORT, { name: f => f.formatName })[0];
    return formatList.render(first ? String(first.id) : null);
}

// 목록 탭에서 고친 본문도 이 화면의 저장하지 않은 것이다 — 셸이 하는 이동(Branch 전환·로그아웃)과 새로고침이 말없이 버리지 않게.
const LIST_LEAVE_OWNER = 'agent-list';
const listBodies = [[promptList, promptBody], [formatList, formatBody]];
const dirtyListItems = () => listBodies.flatMap(([list, body]) => list.ids().filter(id => bodyDirty(body, id)).map(list.name));
window.UnsavedGuard?.register(LIST_LEAVE_OWNER, () => dirtyListItems().length > 0, () => dirtyListItems().join(', '));

// ── 탭 ──

const PANELS = { node: renderNode, prompts: renderPromptList, tools: renderToolList,
    formats: renderFormatList };
let activeTab = 'node';
let tabsApi = null;
// Decision Training 판이 주소에 싣는 것 — 그 판을 떠나면 걷는다. 안 걷으면 옛 조건이 다른 탭 주소에 남는다.
const DECISION_TRAINING_QUERY = { section: null, status: null, answer: null, page: null };

/** 판을 처음 보일 때 모듈을 읽는다 — 판정 Node 를 열지 않는 사람에게는 Training Set 의 코드가 가지 않는다. */
let decisionTraining = null;
let decisionPartNode = null;

/** Decision Head 안쪽 탭일 때만 그 Node 의 Decision Training 판이 판정 방식 카드 아래에 선다. */
async function syncDecisionPart(node, section) {
    const part = el('plDecisionPart');
    if (!part) return;
    const show = activeTab === 'node' && !!node && rendered === node.nodeType && section === 'decision';
    part.hidden = !show;
    if (!show) {
        if (decisionPartNode !== null) {
            decisionPartNode = null;
            setQuery(DECISION_TRAINING_QUERY);
            decisionTraining?.leaveDecisionTraining();
        }
        return;
    }
    if (decisionPartNode === node.nodeType) return;
    decisionPartNode = node.nodeType;
    decisionTraining = decisionTraining || await import('./decision-training.js');
    await decisionTraining.mountDecisionTraining({
        nodeType: node.nodeType,
        // 이 Version 의 Agent 에 없거나 꺼진 Node 는 Training Run 이 시작을 거절한다(quvi)
        isNodeOn: type => Boolean(findNode(type)?.node.enabled),
        openNode: () => el('plNode').querySelector('[data-card="decision"]')?.scrollIntoView?.({ block: 'start' }),
        headsChanged: () => showDecision(node.nodeType)
    });
}

let decodingRules = null;
let decodingPartShown = false;

/** SQL_AGENT 의 Decoding Rule 안쪽 탭일 때만 규칙 목록 판이 선다. */
async function syncDecodingPart(node, section) {
    const part = el('plDecodingPart');
    if (!part) return;
    const show = activeTab === 'node' && !!node && rendered === node.nodeType && section === 'decoding';
    part.hidden = !show;
    if (!show) {
        if (decodingPartShown) {
            decodingPartShown = false;
            decodingRules?.leaveDecodingRules();
        }
        return;
    }
    if (decodingPartShown) return;
    decodingPartShown = true;
    decodingRules = decodingRules || await import('./decoding-rules.js');
    await decodingRules.mountDecodingRules();
}

/** 다른 탭의 링크에서 Node 탭으로 건너간다. */
async function openNodeCard(nodeType, section) {
    await tabsApi.activate('node');
    if (!findNode(nodeType)) return;
    if (section) sectionOf.set(nodeType, section);
    await nodeTabs.open(nodeType, { force: section !== undefined && nodeType === state.selected });
}

// node 탭은 열 때마다 카드를 다시 띄운다 — 배선 draft 는 남지만 편집기에서 고치던 본문은 사라진다.
async function canOpenTab(tab) {
    return tab !== 'node' || !editorsDirty() || await window.UnsavedGuard.confirmLeave(LEAVE_OWNER);
}

// `#<node>` 는 node 탭의 칸이다 — 다른 탭 주소에 남으면 그 탭이 고른 것과 다른 node 를 가리킨다(Decision Training 의 `?node=`).
function writeNodeHash(tab) {
    const hash = tab === 'node' ? nodeAddress(state.selected) : '';
    frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + frameLocation.search + hash);
}

function openTab(tab) {
    activeTab = tab;
    writeNodeHash(tab);
    if (tab !== 'node') {
        syncDecisionPart(null, null);
        syncDecodingPart(null, null);
    }
    return PANELS[tab]();
}

function renderActive() {
    return PANELS[activeTab]();
}

// 주소창에 같은 화면의 다른 `#<node>/<안쪽 탭>` 을 넣거나 뒤로·앞으로 가면 주소만 바뀐다 — 그 Node·안쪽 탭을 다시 연다.
// 화면이 적는 주소는 모두 replaceState 라 이 사건을 다시 부르지 않는다.
async function openFromHash() {
    const [nodeType, section = 'prompt'] = decodeURIComponent(frameLocation.hash.slice(1)).split('/');
    if (!findNode(nodeType)) {
        writeNodeHash(activeTab);
        return;
    }
    if (activeTab !== 'node') {
        await openNodeCard(nodeType, section);
        return;
    }
    if (nodeType === state.selected && rendered === nodeType) {
        await openSection(section);
        writeNodeHash(activeTab);
        return;
    }
    // Node 탭을 누른 것과 같다 — 떠나는 Node 의 고친 것은 맡겨 둔다(openNodeCard 는 판을 다시 띄워 본문을 잃는다)
    sectionOf.set(nodeType, section);
    await nodeTabs.open(nodeType, { force: nodeType === state.selected });
}

// 읽는 동안의 click 은 받지 않는다(판을 채울 data 가 아직 없다).
let loaded = false;
let opening = null;

// web_quvi 의 DOMContentLoaded 한 번 몫 — 탭 줄과 찾기 칸을 잇고, 그 판을 읽지 못하는 역할이면 판을 걷는다(web_quvi 의 th:if).
function mount() {
    const root = el('agent-content');
    if (!holdsAny(GATES.DECISION_TRAINING)) el('plDecisionPart')?.remove();
    if (!holdsAny(GATES.DECODING_RULE)) el('plDecodingPart')?.remove();
    // 탭은 `?tab=` 에, 고른 node 는 `#<node>` 에 산다 — 둘이 따로라 탭을 옮겨도 node 깊은 링크(`/admin/agent#sql_agent`)가
    // 그대로 서고, node 탭으로 돌아오면 보던 node 가 선다.
    tabsApi = bindTabs(el('plTabs'), { panels: root, storage: 'query', canActivate: async tab => loaded && await canOpenTab(tab), onActivate: openTab });
    el('plNavFilter')?.addEventListener('input', ev => filterNav(ev.target.value));
}

// 처음 읽는 넷(Node·Prompt·Tool·Response Format)이 모두 실패한 자리 — 빈 목록을 그리면 설정이 지워진 것으로 읽힌다.
function showLoadFailed(failures) {
    const box = el('plLoadFailed');
    // 고치는 일의 안내라 고칠 것이 없는 동안은 걷는다 — 다시 읽을 때 renderScope 가 세운다.
    el('agent-content').querySelectorAll('.pl-notice').forEach(n => { n.hidden = true; });
    el('plBody').hidden = true;
    box.innerHTML = `<svg class="pl-load-failed__icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"
            stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v6M12 16.5v.01"/></svg>
        <h2 class="pl-load-failed__title">${esc(I18n.t('agent.load.failed.title'))}</h2>
        <p class="pl-load-failed__text">${esc(I18n.t('agent.load.failed.all'))}<br>${esc(I18n.t('agent.load.failed.kept'))}</p>
        <button type="button" class="button button--primary" data-agent-reload>${esc(I18n.t('agent.load.failed.reload'))}</button>
        <details class="pl-load-failed__reason">
            <summary>${esc(I18n.t('agent.load.failed.reason', failures[0].message))} · ${esc(I18n.t('agent.load.failed.detail'))}</summary>
            <ul>${failures.map(f => `<li>${esc(f.label + ': ' + f.message)}</li>`).join('')}</ul>
        </details>`;
    box.querySelector('[data-agent-reload]').addEventListener('click', () => Agent.open());
    box.hidden = false;
}

let loadSeq = 0;

// 화면이 설 때마다 — web_quvi 가 page 를 열 때 하던 읽기. 다른 화면에서 돌아오거나 version 줄이 Branch 를 바꿔 다시 열면 처음부터 읽는다.
async function load() {
    const root = el('agent-content');
    const tabs = tabsApi;
    const mine = ++loadSeq;
    loaded = false;
    el('plLoadFailed').hidden = true;
    el('plBody').hidden = false;
    // 목록과 판은 node 를 읽어 와야 차므로 그 사이 비어 보이지 않게 자리마다 불러오는 표시를 세운다 — 곧 renderNav·renderNode 가 덮는다.
    el('plNav').innerHTML = `<div class="framed-nav__empty">${Loading.html()}</div>`;
    el('plNode').innerHTML = `<div class="empty-state">${Loading.html()}</div>`;
    // 주소의 탭은 읽어 오기 전 첫 그림부터 세운다 — 안 그러면 Node 탭과 빈 판이 먼저 서고 한동안 뒤에야 바뀐다.
    const addressTab = tabs.fromAddress();
    activeTab = 'node';
    tabs.paint(addressTab || tabs.first());
    if (addressTab && addressTab !== tabs.first()) {
        const panel = root.querySelector(`[data-panel="${addressTab}"]`);
        if (panel && !panel.firstElementChild) panel.innerHTML = `<div class="empty-state">${Loading.html()}</div>`;
    }
    await resolveVersion();
    renderScope();
    // 옛 Decision Training 탭의 주소(`?tab=decision-training&node=…`, 북마크·옛 화면 주소의 이동) — 그 Node 탭의 Decision Head 안쪽 탭으로 연다.
    // 조건(status·answer·page·section)은 그 판이 그대로 읽는다.
    const moved = new URLSearchParams(frameLocation.search);
    const movedNode = moved.get('tab') === 'decision-training' ? (moved.get('node') || '') : null;
    if (movedNode !== null) setQuery({ tab: null, node: null });
    // 넷이 모두 실패하면 알림 넷 대신 본문 한자리에 말한다 — 다 읽어 볼 때까지 알리지 않고 모은다.
    const failures = [];
    const collect = async (fn, label) => {
        try {
            return await fn();
        } catch (e) {
            console.error('[Agent] ' + label, e);
            failures.push({ label, message: e && e.message ? e.message : String(e) });
            return undefined;
        }
    };
    await Promise.all([readNodes(collect), loadBodies(collect)]);
    // 읽는 사이 다시 연 화면(Branch 바꾸기)이 있으면 그쪽이 그린다.
    if (mine !== loadSeq) return;
    if (failures.length === 4) {
        showLoadFailed(failures);
        return;
    }
    failures.forEach(f => notify(f.label + ': ' + f.message, 'error'));
    renderNav();
    await loadVersionValues();
    // `#<node>` 또는 `#<node>/<안쪽 탭>`
    let [fromHash, fromSection] = decodeURIComponent(frameLocation.hash.slice(1)).split('/');
    if (movedNode !== null) {
        fromHash = findNode(movedNode) ? movedNode : DECISION_NODES.find(n => findNode(n)?.node.enabled) || '';
        fromSection = 'decision';
    }
    if (findNode(fromHash) && fromSection) sectionOf.set(fromHash, fromSection);
    const first = state.groups.flatMap(g => g.nodes || []).find(n => n.enabled);
    state.selected = nodeTabs.restore(findNode(fromHash) ? fromHash : null, first && first.nodeType);
    if (movedNode !== null) frameHistory.replaceState(frameHistory.state, '', frameLocation.pathname + frameLocation.search + nodeAddress(state.selected));
    renderNav();
    await renderNode();
    loaded = true;
    const tab = tabs.fromAddress();
    if (tab && tab !== tabs.first()) await tabs.activate(tab);
}

export const Agent = {
    mount,
    open() {
        opening = load();
        return opening;
    },
    // 같은 화면 안의 뒤로·앞으로 가기 — web_quvi 의 hashchange(`#<node>/<안쪽 탭>`). 다른 탭(`?tab=`)으로의 뒤로 가기는 다시 연다.
    pop() {
        if (!loaded) return opening;
        const tab = tabsApi.fromAddress() || tabsApi.first();
        if (tab !== activeTab) return load();
        return openFromHash();
    }
};
