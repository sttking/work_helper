/**
 * MCP Gateway — Tool Policy · Guardrail · 호출 기록 · 신원 연결.
 *
 * 정책의 판정은 quvi-data 가 tool 을 부르기 직전에 한다. 여기서는 정책을 고치고 읽기만 한다 — 화면이 판정을 흉내 내면
 * 같은 규칙이 두 벌이 된다.
 *
 * web_quvi operations/mcp-gateway.js 의 사본. 다른 것은 넷이다.
 *  - 주소: 브라우저 주소 대신 frame-history 의 주소. 앱은 한 문서라 화면이 설 때마다 {@link McpGateway.open} 이 새로 연 페이지처럼
 *    주소를 다시 읽고 다시 읽어 오며, 뒤로·앞으로 가기({@link McpGateway.pop})는 web_quvi 의 hashchange 자리다.
 *  - 읽기·쓰기: REST 대신 호스트를 거친 도구(core/mcp-gateway-api.js).
 *  - 로그인(OIDC) 카드: web_quvi 자체의 설정이라 quvi-data 의 도구가 줄 수 없어 그 카드만 읽지 못한다고 적는다. 호출 기록과 서버 표는
 *    도구로 읽는다.
 *  - 모듈을 실을 때 걸던 듣기: {@link McpGateway.mount} 가 한 번 건다.
 */
import { guard, notify, el, esc, clipCell, formModal, confirmAction, switchControl } from '../shared/ops-common.js';
import { parseSort, formatSort, sortRows, bindSort } from '../shared/table-sort.js';
import { loadGuardrail, showGuardrail, onGuardrailView, onGuardrailRule, setGuardrailRule, onGuardrailPage, setGuardrailPage, mountGuardrail } from './mcp-guardrail.js';
import { pageBar } from '../shared/paged-list.js';
import { policyWhoHtml } from './tool-policy-who.js';
import '../shared/role-labels.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { apiGet, apiPost, answers } from '../core/mcp-gateway-api.js';

let root = null;
const PAGE_SIZE = 50;

const TABS = ['policy', 'guardrail', 'calls', 'identity'];

// 이만큼 기다려도 Tool Policy 목록이 오지 않으면 읽는 중 표시에 기다린 초를 싣는다 — 응답 상한(분 단위)까지 같은 원만 돌면
// 기다릴지 떠날지 알 수 없다. [다시 시도] 는 읽기가 실패한 뒤에만 세운다 — 느릴 뿐인 읽기를 버리고 다시 물으면 처음부터 다시 기다린다.
const POLICIES_SLOW_MS = 10000;

// 읽기 전·못 읽었을 때는 null 이다. 기본값을 지어 두면 못 읽은 배포에도 "모두 허용" 이 그려지고 바꾸기가 그 값에서 다음 값을 셈한다.
let policies = null;
let policiesFailed = false;
// 느리다고 본 뒤 기다린 초. 0 이면 아직 느리지 않다.
let policiesWaitedSec = 0;
// 앞 읽기의 타이머·늦은 응답이 나중 읽기의 자리를 덮지 않게 버린다.
let policiesAsk = 0;
let universes = [];
// 못 읽은 목록은 빈 목록과 다르다 — 빈 목록으로 칸을 그리면 저장이 걸려 있던 Universe 를 모두 지운다.
let universesFailed = false;
let callPager = null;
// Next 연타·조건 바꾸기가 Calls 읽기를 겹쳐 시작한다 — 늦게 온 앞 page 의 응답이 지금 주소 아래 옛 줄을 그리지 않게 버린다.
let callsToken = 0;

// Tool Policy 표만 정렬한다 — 다 실어 온다. Calls 는 서버가 page 를 자르고 정렬 인자를 받지 않는다.
// 기본은 서버가 주는 순서(이름, 대소문자 무시)와 같다.
const TOOL_SORT = { col: 'name', dir: 'asc' };
const TOOL_SORT_COLUMNS = ['name', 'source', 'kind'];
const TOOL_SORT_ACCESSORS = {
    name: t => t.name,
    source: t => t.source || 'quvi',
    kind: t => !!t.operation
};
let toolSorter = null;

// ── 주소 — `#<tab>`, Calls 는 그 뒤에 `?actor=…&tool=…&allowed=true|false&from=…&to=…&page=…`, Tool Policy 는 `?source=…&has=with|without&exposure=shown|hidden&q=…&sort=…`, Guardrail 은
// `?view=test|events` 와 이벤트 보기의 `rule=<층>|<규칙 id>&page=…`. 기본값(Tool Policy 탭·첫 page·조건 없음·기본 정렬)은 적지 않는다. ──

const HAS_VALUES = ['with', 'without'];
const EXPOSURE_VALUES = ['shown', 'hidden'];
const ALLOWED_VALUES = ['true', 'false'];
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const S = { tab: 'policy', actor: '', tool: '', allowed: '', from: '', to: '', page: 0, toolSort: TOOL_SORT, source: '', has: '', exposure: '', q: '', gview: 'policies', grule: '', gpage: 0 };

function readAddress() {
    const h = frameLocation.hash.replace(/^#/, '');
    const i = h.indexOf('?');
    const tab = i >= 0 ? h.slice(0, i) : h;
    const p = new URLSearchParams(i >= 0 ? h.slice(i + 1) : '');
    S.tab = TABS.includes(tab) ? tab : 'policy';
    // 탭마다 제 조건만 읽는다 — 다른 탭의 주소가 이미 그린 표와 갈라지지 않게 그대로 둔다.
    if (S.tab === 'policy') {
        S.toolSort = parseSort(p.get('sort'), { columns: TOOL_SORT_COLUMNS, defaultSort: TOOL_SORT });
        S.source = p.get('source') || '';
        S.has = HAS_VALUES.includes(p.get('has')) ? p.get('has') : '';
        S.exposure = EXPOSURE_VALUES.includes(p.get('exposure')) ? p.get('exposure') : '';
        S.q = (p.get('q') || '').trim();
        return;
    }
    if (S.tab === 'guardrail') {
        S.gview = p.get('view') || 'policies';
        S.grule = p.get('rule') || '';
        S.gpage = Math.max(0, parseInt(p.get('page'), 10) || 0);
        return;
    }
    if (S.tab !== 'calls') return;
    S.actor = (p.get('actor') || '').trim();
    S.tool = (p.get('tool') || '').trim();
    S.allowed = ALLOWED_VALUES.includes(p.get('allowed')) ? p.get('allowed') : '';
    S.from = DATE.test(p.get('from') || '') ? p.get('from') : '';
    S.to = DATE.test(p.get('to') || '') ? p.get('to') : '';
    S.page = Math.max(0, parseInt(p.get('page'), 10) || 0);
}

function writeAddress() {
    const p = new URLSearchParams();
    if (S.tab === 'calls') {
        if (S.actor) p.set('actor', S.actor);
        if (S.tool) p.set('tool', S.tool);
        if (S.allowed) p.set('allowed', S.allowed);
        if (S.from) p.set('from', S.from);
        if (S.to) p.set('to', S.to);
        if (S.page > 0) p.set('page', String(S.page));
    } else if (S.tab === 'policy') {
        const sort = formatSort(S.toolSort, TOOL_SORT);
        if (sort) p.set('sort', sort);
        if (S.source) p.set('source', S.source);
        if (S.has) p.set('has', S.has);
        if (S.exposure) p.set('exposure', S.exposure);
        if (S.q) p.set('q', S.q);
    } else if (S.tab === 'guardrail') {
        if (S.gview !== 'policies') p.set('view', S.gview);
        if (S.gview === 'events' && S.grule) p.set('rule', S.grule);
        if (S.gview === 'events' && S.gpage > 0) p.set('page', String(S.gpage));
    }
    const qs = p.toString().replace(/%2C/gi, ',').replace(/%7C/gi, '|');
    const hash = S.tab === 'policy' && !qs ? '' : '#' + S.tab + (qs ? '?' + qs : '');
    frameHistory.replaceState(null, '', frameLocation.pathname + frameLocation.search + hash);
}

// ── Tool Policy ──

async function loadPolicies() {
    // 응답 전에는 건수·기본값 '—'·읽는 중이다 — 건수 '0' 과 빈 기본값 띠는 "정책이 하나도 없다" 로 읽힌다.
    const ask = ++policiesAsk;
    policiesFailed = false;
    policiesWaitedSec = 0;
    renderPolicies();
    let waiting = null;
    const slow = setTimeout(() => {
        if (ask !== policiesAsk || policies) return;
        // 선 원은 그대로 두고 글만 바꾼다 — 다시 그리면 300ms 지연이 다시 걸려 원이 깜빡인다.
        const showWaited = () => Loading.update(el('gwToolsEmpty'), { text: policiesSlowText() });
        policiesWaitedSec = POLICIES_SLOW_MS / 1000;
        showWaited();
        waiting = setInterval(() => {
            if (ask !== policiesAsk) return;
            policiesWaitedSec++;
            showWaited();
        }, 1000);
    }, POLICIES_SLOW_MS);
    const [p, u] = await Promise.all([
        guard(() => apiGet('/mcp-gateway/tool-policies'), I18n.t('resources.gateway.loadFailed')),
        guard(() => apiGet('/universes'), I18n.t('resources.uv.loadFailed'))
    ]);
    clearTimeout(slow);
    clearInterval(waiting);
    if (ask !== policiesAsk) return;
    policiesWaitedSec = 0;
    if (p) policies = p;
    else {
        policiesFailed = true;
        // 이 탭에 다시 서면 다시 읽는다.
        loaded.delete('policy');
    }
    universes = u || [];
    universesFailed = !u;
    fillSourceFilter();
    // 이제 없는 source 를 가리키던 주소는 '전체' 로 돌아온 select 를 따라 고친다.
    if (p && S.source !== el('gwSource').value) {
        S.source = el('gwSource').value;
        writeAddress();
    }
    renderPolicies();
}

function policiesSlowText() {
    return I18n.t('resources.gateway.slow', policiesWaitedSec);
}

// select 의 option 은 Tool Policy 를 읽어 와야 생기므로 고른 값은 S 가 쥐고 option 을 다시 그릴 때마다 되세운다.
function fillSourceFilter() {
    const select = el('gwSource');
    const sources = [...new Set((policies ? policies.tools : []).map(t => t.source).filter(Boolean))].sort();
    select.innerHTML = `<option value="">${esc(I18n.t('resources.gateway.filter.sourceAll'))}</option>`
        + `<option value="quvi">quvi</option>`
        + sources.map(s => `<option value="${esc(s)}">${esc(s)}</option>`).join('');
    select.value = S.source;
}

function renderPolicies() {
    if (!policies) {
        // 기본값 띠는 읽는 중에도 선다 — 숨겼다가 목록이 올 때 세우면 표가 그만큼 아래로 밀린다. 꺼 둔 [바꾸기] 는 띠의 높이를 맞춘다.
        // [바꾸기] 는 값 문장보다 앞에 둔다 — 문장 길이가 읽어 와야 정해지므로 뒤에 두면 목록이 올 때 단추가 옆으로 옮겨 간다.
        el('gwDefault').hidden = false;
        el('gwDefault').innerHTML = `<div class="alert__content"><div class="alert__message">`
            + (policiesFailed ? `<b>${esc(I18n.t('resources.gateway.default.label'))}</b> ${esc(I18n.t('resources.gateway.default.unread'))}`
                : `<button type="button" class="button button--xs button--dark" disabled>${esc(I18n.t('resources.gateway.default.change'))}</button>`
                + ` <b>${esc(I18n.t('resources.gateway.default.label'))}</b> —`)
            + `</div></div>`;
        el('gwToolTotal').textContent = '—';
        el('gwTools').innerHTML = '';
        el('gwToolsEmpty').hidden = false;
        // 읽는 중에도 첫 select 가 이름 없이 비어 서지 않게 '전체' 를 먼저 둔다.
        fillSourceFilter();
        const empty = el('gwToolsEmpty');
        if (policiesFailed) {
            empty.innerHTML = Loading.failHtml()
                + `<button type="button" class="button button--ghost button--xs" data-gw-tools-retry>${esc(I18n.t('resources.gateway.retry'))}</button>`;
            empty.querySelector('[data-gw-tools-retry]').addEventListener('click', loadPolicies);
        } else {
            // 읽는 중에 거르기 칸을 칠 때마다 다시 그리면 300ms 지연이 매번 다시 걸려 읽는 중 줄이 칠 동안 보이지 않는다 — 선 줄은 그대로 둔다.
            Loading.update(empty, policiesWaitedSec ? { text: policiesSlowText() } : undefined);
        }
        return;
    }
    el('gwDefault').hidden = false;
    el('gwDefault').innerHTML = `<div class="alert__content"><div class="alert__message">`
        + `<button type="button" id="gwDefaultToggle" class="button button--xs button--dark">${esc(I18n.t('resources.gateway.default.change'))}</button>`
        + ` <b>${esc(I18n.t('resources.gateway.default.label'))}</b> `
        + esc(I18n.t(policies.defaultAllow ? 'resources.gateway.default.allow' : 'resources.gateway.default.deny'))
        + ` — ${esc(I18n.t(policies.defaultAllow ? 'resources.gateway.default.allowHint' : 'resources.gateway.default.denyHint'))}</div></div>`;
    el('gwDefaultToggle').addEventListener('click', toggleDefault);

    const source = el('gwSource').value;
    const has = S.has;
    const exposure = S.exposure;
    const q = S.q.toLowerCase();
    const rows = sortRows(policies.tools.filter(t =>
        (!source || (source === 'quvi' ? !t.source : t.source === source))
        && (!has || (has === 'with' ? !!t.policy : !t.policy))
        && (!exposure || (t.exposable && (exposure === 'hidden') === isHidden(t)))
        && (!q || t.name.toLowerCase().includes(q))), S.toolSort, TOOL_SORT_ACCESSORS);
    el('gwToolTotal').textContent = String(rows.length);
    el('gwToolsEmpty').hidden = rows.length > 0;
    // 목록은 왔는데 걸린 거르기에 맞는 줄이 없을 뿐이면 "tool 이 없습니다" 로 읽히지 않게 거르기 탓임을 밝히고 지우는 길을 둔다 —
    // 읽는 동안 친 글도 목록이 오면 이 문구로 드러난다.
    if (rows.length === 0 && policies.tools.length > 0 && (source || has || exposure || q)) {
        el('gwToolsEmpty').innerHTML = `${esc(I18n.t('resources.gateway.noToolsMatch'))} `
            + `<button type="button" class="button button--ghost button--xs" data-gw-clear-filter>${esc(I18n.t('resources.gateway.clearFilter'))}</button>`;
        el('gwToolsEmpty').querySelector('[data-gw-clear-filter]').addEventListener('click', clearToolFilters);
    } else {
        el('gwToolsEmpty').textContent = I18n.t('resources.gateway.noTools');
    }
    el('gwTools').innerHTML = rows.map((t, i) => `<tr data-tool="${esc(t.name)}">
        <td><span class="pill-row"><span>${esc(t.name)}</span>${t.known ? '' : `<span class="status-badge status-badge--neutral">${esc(I18n.t('resources.gateway.gone'))}</span>`}${unwiredBadge(t)}</span></td>
        <td><span class="pill ${t.source ? 'pill--indigo' : 'pill--neutral'}">${esc(t.source || 'quvi')}</span></td>
        <td><span class="pill ${t.operation ? 'pill--amber' : 'pill--neutral'}">${esc(I18n.t(t.operation ? 'resources.gateway.kind.operation' : 'resources.gateway.kind.read'))}</span></td>
        <td>${isHidden(t) ? '<span class="settings-hint">—</span>' : who(t)}</td>
        <td>${exposureCell(t, i)}</td>
        <td class="admin-table__actions">
            <button type="button" class="button button--xs button--dark" data-act="edit">${esc(I18n.t(t.policy ? 'ops.edit' : 'resources.gateway.addPolicy'))}</button>
            ${t.policy ? `<button type="button" class="button button--xs button--danger" data-act="remove">${esc(I18n.t('resources.gateway.removePolicy'))}</button>` : ''}
        </td>
    </tr>`).join('');
    el('gwTools').querySelectorAll('[data-exposure]').forEach(box => box.addEventListener('change', () => {
        setExposed(box.getAttribute('data-exposure'), box.checked);
    }));
    el('gwTools').querySelectorAll('[data-act]').forEach(btn => btn.addEventListener('click', () => {
        const tool = btn.closest('tr').getAttribute('data-tool');
        if (btn.getAttribute('data-act') === 'edit') editPolicy(tool);
        else removePolicy(tool);
    }));
}

function clearToolFilters() {
    S.source = '';
    S.has = '';
    S.exposure = '';
    S.q = '';
    el('gwHasPolicy').value = '';
    el('gwExposure').value = '';
    el('gwToolSearch').value = '';
    fillSourceFilter();
    writeAddress();
    renderPolicies();
}

// 운영자 표면의 줄은 숨기지 않아도 그 사람의 agent 가 싣는 것만 나간다 — 어느 agent 도 싣지 않는 줄이 "내는 중" 으로만 보이면
// 배선이 빠진 배포가 보이지 않는다. 숨김은 그대로 고를 수 있다(배선하기 전에 미리 숨기는 자리다).
function unwiredBadge(t) {
    return t.unwired ? `<span class="status-badge status-badge--neutral" data-tooltip="${esc(I18n.t('resources.gateway.unwired.tip'))}">`
        + `${esc(I18n.t('resources.gateway.unwired'))}</span>` : '';
}

function isHidden(t) {
    return !!(t.exposable && t.policy && t.policy.hidden);
}

// 노출은 표면이 그 tool 을 내는가이고 위의 "부를 수 있는 사람"과 다른 축이다 — 표면 정책 하나가 둘 다 담지만,
// 숨겨도 걸려 있던 조건은 지우지 않아 다시 내면 그대로 돌아온다.
function exposureCell(t, i) {
    if (!t.exposable) return '<span class="settings-hint">—</span>';
    const shown = !isHidden(t);
    return `<label class="toggle toggle--mini">${switchControl({ id: 'gwExposure-' + i, attr: 'data-exposure', key: t.name, checked: shown })}`
        + `<span class="toggle__label">${esc(I18n.t(shown ? 'resources.gateway.exposure.on' : 'resources.gateway.exposure.off'))}</span></label>`;
}

async function setExposed(tool, shown) {
    const t = policies.tools.find(row => row.name === tool);
    const current = (t && t.policy) || {};
    if (!shown) {
        const core = tool.slice(tool.indexOf(':') + 1) === 'AskData';
        const message = I18n.t('resources.gateway.exposure.hideConfirm', tool)
            + (core ? ' ' + I18n.t('resources.gateway.exposure.hideAskData') : '');
        if (!await confirmAction(message, { danger: true, confirmLabel: I18n.t('resources.gateway.exposure.hide') })) {
            renderPolicies();
            return;
        }
    }
    const conditions = (current.roles || []).length || (current.universeIds || []).length
        || (current.users || []).length || (current.denyMessage || '').trim();
    // 숨기느라 생긴 정책은 다시 낼 때 조건이 없으면 걷는다 — 빈 정책 줄이 "Tool Policy 있음" 으로 남지 않게. 숨기기 전에도 있던
    // 정책은 조건이 없어도 남긴다: 조건 없는 정책은 "누구나" 라서, 걷으면 tool 이름의 정책이나 기본 거절로 닫힌다.
    const call = shown && !conditions && !current.keepOnShow
        ? () => apiPost('/mcp-gateway/tool-policies/' + encodeURIComponent(tool) + '/delete', {})
        : () => apiPost('/mcp-gateway/tool-policies/' + encodeURIComponent(tool), {
            roles: current.roles || [],
            universeIds: current.universeIds || [],
            users: current.users || [],
            denyMessage: current.denyMessage || '',
            hidden: !shown,
            keepOnShow: !shown && !!(t && t.policy)
        });
    const result = await guard(call, I18n.t('resources.gateway.saveFailed'));
    if (result) policies = result;
    renderPolicies();
}

function who(t) {
    return policyWhoHtml(t, policies.defaultAllow, universes);
}

async function toggleDefault() {
    const next = !policies.defaultAllow;
    if (!next && !await confirmAction(I18n.t('resources.gateway.default.denyConfirm'))) return;
    const result = await guard(() => apiPost('/mcp-gateway/tool-policies/default', { defaultAllow: next }),
        I18n.t('resources.gateway.saveFailed'));
    if (!result) return;
    policies = result;
    renderPolicies();
}

async function editPolicy(tool) {
    if (universesFailed) {
        notify(I18n.t('resources.gateway.universes.unread'), 'error');
        return;
    }
    const current = (policies.tools.find(t => t.name === tool) || {}).policy || {};
    // Tool Policy 는 배포 전체의 것이고 이 목록은 보는 사람의 Universe 만 담는다 — 칸이 못 보여 주는 id 는 저장에 그대로 실어 보낸다.
    // 빼면 보이지 않는 Universe 의 제한이 조용히 풀리고, 다 빠지면 빈 목록이 되어 "모든 Universe" 가 된다.
    const listed = new Set(universes.map(u => u.universeId));
    const unlisted = (current.universeIds || []).filter(id => !listed.has(id));
    let result;
    const values = await formModal({
        title: I18n.t('resources.gateway.policy.title', tool),
        fields: [
            { key: 'roles', label: I18n.t('resources.gateway.roles'), type: 'multiselect', hint: I18n.t('resources.gateway.roles.hint'), hintShown: true,
              options: QuviRoles.ROLES.map(r => ({ value: r.code, label: r.label })) },
            { key: 'universeIds', label: 'Universe', type: 'multiselect', hint: I18n.t('resources.gateway.universes.hint'),
              options: universes.map(u => ({ value: String(u.universeId), label: u.name })) },
            ...(unlisted.length ? [{ key: 'unlistedUniverses', type: 'static',
                html: `<span class="settings-hint">${esc(I18n.t('resources.gateway.universes.unlisted', unlisted.length))}</span>` }] : []),
            { key: 'users', label: I18n.t('resources.gateway.users'), type: 'text', hint: I18n.t('resources.gateway.users.hint') },
            { key: 'denyMessage', label: I18n.t('resources.gateway.denyMessage'), type: 'textarea',
              hint: I18n.t('resources.gateway.denyMessage.hint') }
        ],
        values: {
            roles: current.roles || [],
            universeIds: (current.universeIds || []).map(String),
            users: (current.users || []).join(', '),
            denyMessage: current.denyMessage || ''
        },
        submitLabel: I18n.t('ops.save'),
        save: async v => {
            result = await apiPost('/mcp-gateway/tool-policies/' + encodeURIComponent(tool), {
                roles: v.roles || [],
                universeIds: [...(v.universeIds || []).map(Number), ...unlisted],
                users: (v.users || '').split(',').map(s => s.trim()).filter(Boolean),
                denyMessage: v.denyMessage,
                hidden: !!current.hidden,
                keepOnShow: !!current.keepOnShow
            });
        },
        failureLabel: I18n.t('resources.gateway.saveFailed')
    });
    if (!values || !result) return;
    policies = result;
    notify(I18n.t('resources.gateway.saved'), 'success');
    renderPolicies();
}

async function removePolicy(tool) {
    if (!await confirmAction(I18n.t('resources.gateway.removeConfirm', tool),
            { danger: true, confirmLabel: I18n.t('resources.gateway.removePolicy') })) return;
    const result = await guard(() => apiPost('/mcp-gateway/tool-policies/' + encodeURIComponent(tool) + '/delete', {}),
        I18n.t('resources.gateway.saveFailed'));
    if (!result) return;
    policies = result;
    renderPolicies();
}

// ── 호출 기록 ──

async function loadCalls() {
    const token = ++callsToken;
    writeAddress();
    // tool 이름은 한 일(`tool.<이름>`)의 앞부분으로 건다 — Audit Log 와 같은 조건을 쓰고 따로 거르지 않는다.
    const params = new URLSearchParams({ actionPrefix: 'tool.' + S.tool, page: S.page, size: PAGE_SIZE });
    if (S.actor) params.set('actor', S.actor);
    if (S.allowed) params.set('allowed', S.allowed);
    if (S.from) params.set('from', S.from);
    if (S.to) params.set('to', S.to);
    const query = '?' + params;
    const data = await guard(() => apiGet('/audit-log' + query), I18n.t('resources.gateway.loadFailed'));
    if (token !== callsToken || !data) return;
    if (callPager.settle(data.totalPages)) return loadCalls();
    el('gwCallTotal').textContent = String(data.totalElements || 0);
    const rows = data.rows || [];
    el('gwCallsEmpty').hidden = rows.length > 0;
    el('gwCallsEmpty').textContent = I18n.t('resources.gateway.noCalls');
    el('gwCalls').innerHTML = rows.map(r => `<tr>
        <td>${esc(String(r.loggedAt || '').replace('T', ' ').slice(0, 19))}</td>
        <td>${esc(r.actor || '')}</td>
        <td>${esc(String(r.action || '').replace(/^tool\./, ''))}</td>
        <td><span class="status-badge status-badge--${r.allowed ? 'success' : 'error'}">${esc(I18n.t(r.allowed ? 'resources.gateway.allowed' : 'resources.gateway.blocked'))}</span></td>
        <td class="cell-wrap cell-wrap--min">${clipCell(r.reason)}</td>
        <td class="cell-fill" title="${esc(r.requestSummary || '')}">${esc(r.requestSummary || '')}</td>
    </tr>`).join('');
}

// 읽는 도구가 없는 자리 — 비워 두면 설정이 없는 것으로 읽힌다.
function unreadHtml() {
    return Loading.failHtml(I18n.t('resources.gateway.noTool'));
}

// ── 신원 연결 ──

async function loadIdentity() {
    const loginRead = answers('/mcp-gateway/login');
    const [login, servers] = await Promise.all([
        loginRead ? guard(() => apiGet('/mcp-gateway/login'), I18n.t('resources.gateway.loadFailed')) : Promise.resolve(null),
        guard(() => apiGet('/mcp-gateway/identity'), I18n.t('resources.gateway.loadFailed'))
    ]);
    const row = (k, v) => `<div class="kv-list__row"><span class="kv-list__key">${esc(k)}</span><span class="kv-list__value">${v}</span></div>`;
    if (!loginRead) {
        el('gwLogin').innerHTML = unreadHtml();
    } else if (login) {
        const oidc = login.oidc || [];
        el('gwLogin').innerHTML = row(I18n.t('resources.gateway.sso'), oidc.length
                ? `<span class="status-badge status-badge--success">${esc(I18n.t('resources.gateway.oidcOn'))}</span>`
                : `<span class="status-badge status-badge--neutral">${esc(I18n.t('resources.gateway.oidcOff'))}</span>`)
            + oidc.map(o => row(I18n.t('resources.gateway.idp'), esc(o.issuer || o.registrationId))).join('');
    }
    const list = servers || [];
    el('gwServersEmpty').hidden = list.length > 0;
    el('gwServersEmpty').textContent = I18n.t('resources.mcp.empty');
    el('gwServers').innerHTML = list.map(s => {
        const oauth = s.authMode === 'OAUTH';
        return `<tr>
            <td><span class="pill-row"><span>${esc(s.alias)}</span>${s.enabled ? '' : `<span class="status-badge status-badge--neutral">${esc(I18n.t('ops.off'))}</span>`}</span></td>
            <td>${esc(s.authMode)}</td>
            <td class="cell-wrap"><span class="pill ${oauth ? 'pill--green' : 'pill--neutral'}">${esc(I18n.t(oauth ? 'resources.gateway.prop.oauth' : 'resources.gateway.prop.none'))}</span>
                <span class="settings-hint">${esc(I18n.t(oauth ? 'resources.gateway.prop.oauth.hint' : 'resources.gateway.prop.none.hint'))}</span></td>
            <td>${esc(oauth ? (s.oauthIssuer || I18n.t('resources.gateway.issuer.discovered')) : '—')}</td>
            <td>${oauth ? esc(s.grantCount) : '—'}</td>
        </tr>`;
    }).join('');
}

// ── 탭 ──

const loaded = new Set();

function showTab(name) {
    S.tab = name;
    root.querySelectorAll('[data-tab]').forEach(t => {
        const on = t.getAttribute('data-tab') === name;
        t.classList.toggle('tabs__tab--active', on);
        t.setAttribute('aria-selected', on ? 'true' : 'false');
    });
    root.querySelectorAll('[data-panel]').forEach(p => { p.hidden = p.getAttribute('data-panel') !== name; });
    writeAddress();
    if (name === 'guardrail') showGuardrail(S.gview);
    if (loaded.has(name)) return;
    loaded.add(name);
    if (name === 'policy') loadPolicies();
    else if (name === 'guardrail') loadGuardrail().then(() => showGuardrail(S.gview));
    else if (name === 'calls') loadCalls();
    else if (name === 'identity') loadIdentity();
}

function goCalls(page) {
    S.page = page;
    loadCalls();
    el('gwCalls').closest('.admin-table-scroll').scrollTop = 0;
}

function searchCalls() {
    S.actor = el('gwActor').value.trim();
    S.tool = el('gwCallTool').value.trim();
    S.allowed = el('gwAllowed').value;
    S.from = el('gwFrom').value;
    S.to = el('gwTo').value;
    goCalls(0);
}

// 손으로 고친 주소·뒤로 가기 — 주소가 가리키는 탭과 조건으로 다시 선다.
function fromAddress() {
    readAddress();
    el('gwActor').value = S.actor;
    el('gwCallTool').value = S.tool;
    el('gwAllowed').value = S.allowed;
    el('gwFrom').value = S.from;
    el('gwTo').value = S.to;
    el('gwHasPolicy').value = S.has;
    el('gwExposure').value = S.exposure;
    el('gwToolSearch').value = S.q;
    if (loaded.has('policy')) fillSourceFilter();
    setGuardrailRule(S.grule);
    setGuardrailPage(S.gpage);
    toolSorter.set(S.toolSort);
    const reload = S.tab === 'calls' && loaded.has('calls');
    const resort = S.tab === 'policy' && loaded.has('policy');
    showTab(S.tab);
    if (reload) loadCalls();
    if (resort) renderPolicies();
}

export const McpGateway = {
    /** 한 번만 부른다 — web_quvi 가 DOMContentLoaded 에 걸던 듣기. */
    mount() {
        root = el('mcp-gateway-content');
        mountGuardrail();
        onGuardrailView(v => { S.gview = v; if (S.tab === 'guardrail') writeAddress(); });
        onGuardrailRule(r => { S.grule = r; if (S.tab === 'guardrail') writeAddress(); });
        onGuardrailPage(n => { S.gpage = n; if (S.tab === 'guardrail') writeAddress(); });
        root.querySelectorAll('[data-tab]').forEach(t => t.addEventListener('click', () => showTab(t.getAttribute('data-tab'))));
        // 조건이 바뀔 때마다 주소를 맞춘다 — 입력 칸은 replaceState 라 history 를 쌓지 않는다.
        const filterChanged = () => {
            S.source = el('gwSource').value;
            S.has = el('gwHasPolicy').value;
            S.exposure = el('gwExposure').value;
            S.q = el('gwToolSearch').value.trim();
            writeAddress();
            renderPolicies();
        };
        ['gwSource', 'gwHasPolicy', 'gwExposure'].forEach(id => el(id).addEventListener('change', filterChanged));
        el('gwToolSearch').addEventListener('input', filterChanged);
        toolSorter = bindSort(el('gwTools').closest('table'), {
            sort: S.toolSort, defaultSort: TOOL_SORT,
            onChange(next) { S.toolSort = next; writeAddress(); renderPolicies(); }
        });
        callPager = pageBar('gw', {
            get: () => S.page,
            set: n => { S.page = n; },
            reload: loadCalls,
            scroll: el('gwCalls').closest('.admin-table-scroll')
        });
        el('gwCallsRefresh').addEventListener('click', searchCalls);
        ['gwActor', 'gwCallTool'].forEach(id => el(id).addEventListener('keydown', ev => { if (ev.key === 'Enter') searchCalls(); }));
        ['gwAllowed', 'gwFrom', 'gwTo'].forEach(id => el(id).addEventListener('change', searchCalls));
    },
    /** 화면이 설 때마다 — 새로 연 페이지처럼 읽은 것을 버리고 주소가 가리키는 탭과 조건으로 다시 읽는다. */
    open() {
        loaded.clear();
        policies = null;
        policiesFailed = false;
        ['gwToolsEmpty', 'grRulesEmpty', 'grEventsEmpty', 'gwCallsEmpty', 'gwServersEmpty'].forEach(id => Loading.into(el(id)));
        fromAddress();
    },
    /** 뒤로·앞으로 가기 — web_quvi 의 hashchange. 읽은 것은 그대로 두고 주소의 탭과 조건으로 선다. */
    pop() {
        fromAddress();
    }
};
