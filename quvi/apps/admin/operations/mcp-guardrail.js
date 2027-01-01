/**
 * MCP Gateway 의 Guardrail 탭 — 정책(Policies) · 시험(Test) · 이벤트(Events) · Linear Probe(mcp-linear-probe.js).
 *
 * 탐지와 판정은 quvi-data 가 tool 인자와 결과에서 한다. 여기서는 정책을 고치고, 문장을 넣어 quvi-data 의 판정을 받아 보여 주고, 이벤트를
 * 읽을 뿐이다 — 화면이 탐지를 흉내 내면 같은 규칙이 두 벌이 된다.
 *
 * 정책은 두 층이다 — 배포 규칙(모든 호출, System Admin 만 고친다)과 내가 선 Universe 의 규칙(그 Universe 사람의 호출에 더해진다).
 * 고칠 수 있는지는 quvi-data 가 층마다 {@code editable} 로 알려 주고, 못 고치는 층은 읽기만 보인다. 시험과 이벤트는 층을 가리지 않고 나에게
 * 걸리는 것·내가 볼 수 있는 것 전부다.
 *
 * web_quvi operations/mcp-guardrail.js 의 사본. 다른 것은 둘이다.
 *  - 읽기·쓰기: REST 대신 호스트를 거친 도구(core/mcp-gateway-api.js).
 *  - 모듈을 실을 때 잡던 뿌리와 이벤트 page 바: {@link mountGuardrail} 이 잡는다(앱은 화면을 처음 세울 때 모듈을 싣는다).
 */
import { guard, notify, el, esc, clipCell, formModal, confirmAction, infoTip } from '../shared/ops-common.js';
import { pageBar } from '../shared/paged-list.js';
import { apiGet, apiPost } from '../core/mcp-gateway-api.js';
import { loadLinearProbe, leaveLinearProbe } from './mcp-linear-probe.js';

const PAGE_SIZE = 50;
const VIEWS = ['policies', 'test', 'events', 'probes', 'examples'];
const DETECTORS = ['PREFILL_JUDGE', 'PII', 'SIZE', 'HIDDEN_CONTENT', 'DENY_PATTERN', 'RATE', 'SQL_STATEMENT'];
const PERSON_INPUT_TOOL = 'UserInput';
const ACTIONS = ['BLOCK', 'MASK', 'FLAG'];
const PII_KINDS = ['RRN', 'PHONE', 'CARD'];
const JUDGE_KINDS = ['PII', 'INJECTION'];
// 상한의 단위는 탐지기가 정한다 — 입력 크기는 글자 수, 호출 빈도는 창 안의 호출 수, Prefill Judge 는 임계값(%). 상한을 안 쓰는 탐지기는 null.
const DEFAULT_LIMIT = { SIZE: 4000, RATE: 60, PREFILL_JUDGE: 50 };
const defaultLimit = detector => DEFAULT_LIMIT[detector] ?? null;
const ACTION_PILL = { BLOCK: 'pill--red', MASK: 'pill--amber', FLAG: 'pill--neutral', SKIPPED: 'pill--amber' };

let root = null;
let overview = { deployment: { mode: 'MONITOR', rules: [], editable: false }, universe: null, alwaysOn: [], countDays: 7 };
// 고른 층 — 'universe' | 'deployment'. 선 Universe 가 있으면 그 층으로 연다: 운영자가 고치는 것은 대개 자기 조직의 규칙이다.
let layer = null;
let view = 'policies';
let eventPage = 0;
let eventPager = null;
let started = false;
let read = false;
// 이벤트의 규칙 조건('층|규칙 id', 없으면 ''). select 의 option 은 정책을 읽어 와야 생기므로 고른 값은 여기가 쥔다.
let eventRule = '';
// 이벤트 읽기는 겹친다(규칙 조건·page 이동·새로 고침·오탐 표시) — 늦게 온 옛 응답이 지금 조건의 표를 덮지 않게 마지막 것만 그린다.
let eventSeq = 0;

const t = (key, ...args) => I18n.t(key, ...args);

/** 한 번만 부른다 — web_quvi 가 모듈을 실을 때 잡던 뿌리와 이벤트 page 바. */
export function mountGuardrail() {
    root = el('mcp-gateway-content');
    eventPager = pageBar('gr', { get: () => eventPage, set: n => { eventPage = n; }, reload: loadEvents });
}

export function showGuardrail(name) {
    view = VIEWS.includes(name) ? name : 'policies';
    // Training Set 은 System Admin 만 본다 — 그 밖의 사람이 주소로 오면 Linear Probe 로 간다.
    const canTrain = !!overview.deployment?.editable;
    if (view === 'examples' && !canTrain) view = 'probes';
    el('lpExamplesTab').hidden = !canTrain;
    root.querySelectorAll('[data-gview]').forEach(b => {
        const on = b.getAttribute('data-gview') === view;
        b.classList.toggle('tabs__tab--active', on);
        b.setAttribute('aria-selected', on ? 'true' : 'false');
    });
    root.querySelectorAll('[data-gpanel]').forEach(p => { p.hidden = p.getAttribute('data-gpanel') !== view; });
    el('grPolicyBar').hidden = view !== 'policies';
    onView(view);
    if (view === 'events') loadEvents();
    if (view === 'probes' || view === 'examples') loadLinearProbe(view, canTrain);
    if (view !== 'probes') leaveLinearProbe();
}

// 안쪽 탭이 바뀌면 주소를 맞추도록 부르는 쪽이 듣는다.
let onView = () => {};
export function onGuardrailView(listener) {
    onView = listener;
}

let onRule = () => {};
export function onGuardrailRule(listener) {
    onRule = listener;
}

export function setGuardrailRule(value) {
    eventRule = value || '';
    el('grEventRule').value = eventRule;
}

let onPage = () => {};
export function onGuardrailPage(listener) {
    onPage = listener;
}

export function setGuardrailPage(page) {
    eventPage = page;
}

export async function loadGuardrail() {
    if (!started) bind();
    const firstRead = !read;
    if (firstRead) renderPending();
    const data = await guard(() => apiGet('/mcp-gateway/guardrail'), t('resources.gateway.gr.loadFailed'));
    if (data) apply(data);
    else if (firstRead) renderUnread();
    fillRuleFilter();
}

// 처음 읽는 동안 — 건수는 값이 아니라 '—' 와 작은 원이고, 모드 줄은 서 있을 자리를 처음부터 잡아 규칙 표가 내려앉지 않게 한다.
function renderPending() {
    const spinner = Loading.html({ inline: true });
    el('grAlwaysCount').innerHTML = spinner;
    el('grBar').innerHTML = modeBarHtml(spinner);
}

// 못 읽었으면 0 건 도 모드 값도 아니다 — 읽는 중이던 표시만 거두고 자리는 그대로 둔다.
function renderUnread() {
    el('grAlwaysCount').textContent = '';
    el('grBar').innerHTML = modeBarHtml('<span>—</span>');
    el('grRulesEmpty').innerHTML = Loading.failHtml();
}

const modeBarHtml = body => `<div class="alert__content"><div class="alert__message gr-mode"><b>${esc(t('resources.gateway.gr.mode'))}</b>${body}</div></div>`;

function apply(data) {
    read = true;
    overview = data;
    if (!layer || (layer === 'universe' && !overview.universe)) layer = overview.universe ? 'universe' : 'deployment';
    renderLayers();
    renderBar();
    renderRules();
}

const current = () => (layer === 'universe' ? overview.universe : overview.deployment) || { mode: 'MONITOR', rules: [], editable: false };

// 시험 결과의 규칙에는 이름이 없다 — 그 규칙은 선 Universe 의 것이니 정책 개요의 이름을 쓴다. 해체되어 이름이 없으면 번호로 부른다.
function layerName(universeId, universeName) {
    if (universeId == null) return t('resources.gateway.gr.layer.deployment');
    const name = universeName ?? (overview.universe?.universeId === universeId ? overview.universe.universeName : null);
    return name ? t('resources.gateway.gr.layer.universeNamed', name) : t('resources.gateway.gr.layer.universe', universeId);
}

const layerTitle = universeId => (universeId == null ? '' : ` title="${esc('#' + universeId)}"`);

function renderLayers() {
    const layers = [['universe', overview.universe], ['deployment', overview.deployment]].filter(([, v]) => v);
    // 탭의 건수는 그 층에서 만든 규칙만 센다 — 상시 켜진 규칙은 두 층 모두에 같이 서니 건수 칸의 '상시' 한 곳에서만 말한다.
    el('grLayers').innerHTML = layers.map(([key, v]) => `<button type="button" class="tabs__tab${key === layer ? ' tabs__tab--active' : ''}"
        role="tab" aria-selected="${key === layer}" data-glayer="${key}"${layerTitle(v.universeId)}>${esc(layerName(v.universeId, v.universeName))}<span class="tabs__count">${v.rules.length}</span></button>`).join('');
    el('grLayers').querySelectorAll('[data-glayer]').forEach(b => b.addEventListener('click', () => {
        layer = b.getAttribute('data-glayer');
        renderLayers();
        renderBar();
        renderRules();
    }));
}

// ── 정책 ──

function renderBar() {
    const cur = current();
    const enforce = cur.mode === 'ENFORCE';
    const scopeHint = t(layer === 'universe' ? 'resources.gateway.gr.layer.universeHint' : 'resources.gateway.gr.layer.deploymentHint');
    // 모드의 뜻과 층의 범위는 처음 한 번 읽는 글이라 i 로 접고, 지금 모드와 못 고치는 이유만 눈에 남긴다.
    el('grLayerTip').innerHTML = infoTip(scopeHint);
    el('grBar').innerHTML = modeBarHtml(infoTip(t(enforce ? 'resources.gateway.gr.enforceHint' : 'resources.gateway.gr.monitorHint'))
        + `<span class="pill ${enforce ? 'pill--red' : 'pill--blue'}">${esc(t(enforce ? 'resources.gateway.gr.enforce' : 'resources.gateway.gr.monitor'))}</span>`
        + `<span>${esc(t(enforce ? 'resources.gateway.gr.enforceShort' : 'resources.gateway.gr.monitorShort'))}</span>`
        + (cur.editable ? `<button type="button" id="grModeToggle" class="button button--xs button--dark">${esc(t(enforce ? 'resources.gateway.gr.toMonitor' : 'resources.gateway.gr.toEnforce'))}</button>`
            : `<span class="settings-hint">${esc(t('resources.gateway.gr.layer.readOnly'))}</span>`));
    el('grModeToggle')?.addEventListener('click', toggleMode);
    el('grAdd').hidden = !cur.editable;
    el('grStarter').hidden = !cur.editable;
}

function scopeOf(rule) {
    if (rule.detector === 'PREFILL_JUDGE') return t('resources.gateway.gr.judge.scope');
    const tools = (rule.tools || []).length ? rule.tools.join(', ') : t('resources.gateway.gr.allTools');
    const fields = (rule.fields || []).length ? ' · ' + rule.fields.join(', ') : '';
    return tools + fields;
}

function settingOf(rule) {
    switch (rule.detector) {
        case 'SIZE': return t('resources.gateway.gr.set.size', rule.limit);
        case 'RATE': return t('resources.gateway.gr.set.rate', rule.limit, rule.windowSeconds);
        case 'DENY_PATTERN': return rule.label
            ? t('resources.gateway.gr.set.patternsLabel', (rule.patterns || []).length, rule.label)
            : t('resources.gateway.gr.set.patterns', (rule.patterns || []).length);
        case 'PII': return (rule.kinds || []).length ? rule.kinds.join(', ') : t('resources.gateway.gr.set.allKinds');
        case 'PREFILL_JUDGE': return t('resources.gateway.gr.set.judge',
            (rule.kinds || []).length ? rule.kinds.join(', ') : JUDGE_KINDS.join(', '), rule.limit);
        default: return '';
    }
}

function renderRules() {
    const cur = current();
    const rules = cur.rules || [];
    const alwaysOn = overview.alwaysOn || [];
    el('grRuleTotal').textContent = String(rules.length);
    el('grAlwaysCount').textContent = alwaysOn.length ? ' · ' + t('resources.gateway.gr.alwaysCount', alwaysOn.length) : '';
    el('grDetectionsHead').textContent = t('resources.gateway.gr.col.detections', overview.countDays);
    el('grRulesEmpty').hidden = rules.length > 0 || alwaysOn.length > 0;
    el('grRulesEmpty').textContent = t('resources.gateway.gr.noRules');
    const fixed = alwaysOn.map(a => `<tr>
        <td><span class="pill-row"><span>${esc(t('resources.gateway.gr.always.' + a.id))}</span><span class="status-badge status-badge--success">${esc(t('resources.gateway.gr.alwaysOn'))}</span></span></td>
        <td><span class="pill pill--neutral">${esc(t('resources.gateway.gr.inbound'))}</span></td>
        <td colspan="2" class="cell-wrap"><span class="settings-hint">${esc(t('resources.gateway.gr.always.' + a.id + '.hint'))}</span></td>
        <td><span class="pill pill--red">${esc(t('resources.gateway.gr.action.BLOCK'))}</span></td><td></td><td></td></tr>`).join('');
    el('grRules').innerHTML = fixed + rules.map(r => {
        const rule = r.rule;
        return `<tr data-rule="${esc(r.id)}">
        <td><span class="pill-row"><span>${esc(r.id)}</span>${rule.enabled ? '' : `<span class="status-badge status-badge--neutral">${esc(t('ops.off'))}</span>`}</span></td>
        <td><span class="pill ${rule.direction === 'INBOUND' ? 'pill--indigo' : 'pill--purple'}">${esc(t(rule.direction === 'INBOUND' ? 'resources.gateway.gr.inbound' : 'resources.gateway.gr.outbound'))}</span></td>
        <td>${esc(t('resources.gateway.gr.detector.' + rule.detector))} <span class="settings-hint">${esc(settingOf(rule))}</span></td>
        <td class="cell-wrap">${esc(scopeOf(rule))}</td>
        <td><span class="pill ${ACTION_PILL[rule.action]}">${esc(t('resources.gateway.gr.action.' + rule.action))}</span></td>
        <td>${esc(String(r.detections))}${r.falsePositives ? ` <span class="settings-hint">${esc(t('resources.gateway.gr.fp', r.falsePositives))}</span>` : ''}</td>
        <td class="admin-table__actions">${cur.editable ? `
            <button type="button" class="button button--xs button--dark" data-act="edit">${esc(t('ops.edit'))}</button>
            <button type="button" class="button button--xs button--danger" data-act="remove">${esc(t('ops.delete'))}</button>` : ''}
        </td></tr>`;
    }).join('');
    el('grRules').querySelectorAll('[data-act]').forEach(btn => btn.addEventListener('click', () => {
        const id = btn.closest('tr').getAttribute('data-rule');
        if (btn.getAttribute('data-act') === 'edit') editRule(id);
        else removeRule(id);
    }));
}

const layerQuery = () => '?layer=' + layer;

async function toggleMode() {
    const next = current().mode === 'ENFORCE' ? 'MONITOR' : 'ENFORCE';
    if (next === 'ENFORCE' && !await confirmAction(t('resources.gateway.gr.enforceConfirm'))) return;
    const result = await guard(() => apiPost('/mcp-gateway/guardrail/mode' + layerQuery(), { mode: next }), t('resources.gateway.gr.saveFailed'));
    if (!result) return;
    apply(result);
}

async function addStarter() {
    const result = await guard(() => apiPost('/mcp-gateway/guardrail/starter-rules' + layerQuery(), {}), t('resources.gateway.gr.saveFailed'));
    if (!result) return;
    apply(result);
    notify(t('resources.gateway.gr.saved'), 'success');
    fillRuleFilter();
}

async function editRule(id) {
    const existing = id ? (current().rules.find(r => r.id === id) || {}).rule : null;
    const cur = existing || { direction: 'INBOUND', detector: 'PII', action: 'FLAG', enabled: true };
    let result;
    const values = await formModal({
        title: id ? t('resources.gateway.gr.edit.title', id) : t('resources.gateway.gr.add'),
        tall: true,
        fields: [
            ...(id ? [] : [{ key: 'id', label: t('resources.gateway.gr.f.id'), type: 'text', required: true, hint: t('resources.gateway.gr.f.id.hint'), hintShown: true }]),
            { key: 'direction', label: t('resources.gateway.gr.col.direction'), type: 'segmented',
              options: [{ value: 'INBOUND', label: t('resources.gateway.gr.inbound') }, { value: 'OUTBOUND', label: t('resources.gateway.gr.outbound') }] },
            { key: 'detector', label: t('resources.gateway.gr.col.detector'), type: 'select',
              options: DETECTORS.map(d => ({ value: d, label: t('resources.gateway.gr.detector.' + d) })) },
            { key: 'action', label: t('resources.gateway.gr.col.action'), type: 'select', hint: t('resources.gateway.gr.f.action.hint'),
              options: ACTIONS.map(a => ({ value: a, label: t('resources.gateway.gr.action.' + a) })) },
            // 사람이 손대지 않은 상한은 탐지기를 바꾸면 그 탐지기의 기본값을 따른다 — 안 그러면 호출 수 60 이 글자 수 60 으로 남는다.
            { key: 'limit', label: t('resources.gateway.gr.f.limit'), type: 'number', min: 1, hint: t('resources.gateway.gr.f.limit.hint'),
              visibleWhen: v => defaultLimit(v.detector) != null,
              adapt: v => (v.detector === 'PREFILL_JUDGE' ? { hint: t('resources.gateway.gr.f.limit.judgeHint') } : {}),
              fill: { value: v => defaultLimit(v.detector), note: t('resources.gateway.gr.f.limit.default') } },
            { key: 'windowSeconds', label: t('resources.gateway.gr.f.window'), type: 'number', min: 1, max: 3600,
              visibleWhen: v => v.detector === 'RATE' },
            { key: 'kinds', label: t('resources.gateway.gr.f.kinds'), type: 'multiselect', hint: t('resources.gateway.gr.f.kinds.hint'),
              options: PII_KINDS.map(k => ({ value: k, label: t('resources.gateway.gr.pii.kind.' + k) })), visibleWhen: v => v.detector === 'PII' },
            // Prefill Judge 는 모델 서버가 프롬프트를 재 거절한다 — 그 모델에 Linear Probe 가 적용돼 있어야 서고, 막은 자리는 모른다(Mask 없음).
            { key: 'judgeKinds', label: t('resources.gateway.gr.f.judgeKinds'), type: 'multiselect', hint: t('resources.gateway.gr.f.judgeKinds.hint'),
              options: JUDGE_KINDS.map(k => ({ value: k, label: t('resources.gateway.gr.judge.kind.' + k) })), visibleWhen: v => v.detector === 'PREFILL_JUDGE' },
            { key: 'patterns', label: t('resources.gateway.gr.f.patterns'), type: 'tags', hint: t('resources.gateway.gr.f.patterns.hint'),
              visibleWhen: v => v.detector === 'DENY_PATTERN' },
            { key: 'label', label: t('resources.gateway.gr.f.label'), type: 'text', hint: t('resources.gateway.gr.f.label.hint'),
              visibleWhen: v => v.detector === 'DENY_PATTERN' },
            // SQL 문장 탐지기에서만 비운 칸이 '모든 tool' 이 아니라 거절이다 — 그때는 필수 표시와 입력 예를 세우고 UserInput 을 채워 둔다.
            { key: 'tools', label: t('resources.gateway.gr.f.tools'), type: 'tags', hint: t('resources.gateway.gr.f.tools.hint'),
              visibleWhen: v => v.detector !== 'PREFILL_JUDGE',
              adapt: v => (v.detector === 'SQL_STATEMENT'
                  ? { hint: t('resources.gateway.gr.f.tools.sqlHint'), placeholder: t('resources.gateway.gr.f.tools.sqlPlaceholder'), required: true } : {}),
              fill: { value: v => (v.detector === 'SQL_STATEMENT' ? [PERSON_INPUT_TOOL] : []) } },
            { key: 'fields', label: t('resources.gateway.gr.f.fields'), type: 'tags', hint: t('resources.gateway.gr.f.fields.hint'),
              visibleWhen: v => v.detector !== 'RATE' && v.detector !== 'PREFILL_JUDGE' },
            { key: 'enabled', label: t('resources.gateway.gr.f.enabled'), type: 'checkbox' }
        ],
        values: {
            ...cur,
            limit: cur.limit ?? defaultLimit(cur.detector),
            windowSeconds: cur.windowSeconds ?? 60,
            kinds: cur.detector === 'PII' ? cur.kinds || [] : [], judgeKinds: cur.detector === 'PREFILL_JUDGE' ? cur.kinds || [] : [],
            patterns: cur.patterns || [], label: cur.label || '', tools: cur.tools || [], fields: cur.fields || []
        },
        submitLabel: t('ops.save'),
        check: v => (id || String(v.id || '').trim() ? null : { error: t('resources.gateway.gr.f.id.required') }),
        save: async values => {
            const ruleId = id || String(values.id || '').trim();
            const body = {
                direction: values.direction, detector: values.detector, action: values.action, enabled: !!values.enabled,
                tools: values.detector === 'PREFILL_JUDGE' ? [] : values.tools || [],
                fields: values.detector === 'PREFILL_JUDGE' ? [] : values.fields || [],
                limit: values.limit === '' || values.limit == null ? null : Number(values.limit),
                windowSeconds: values.windowSeconds === '' || values.windowSeconds == null ? null : Number(values.windowSeconds),
                patterns: values.patterns || [], label: values.detector === 'DENY_PATTERN' ? String(values.label || '').trim() || null : null,
                kinds: values.detector === 'PREFILL_JUDGE' ? values.judgeKinds || [] : values.detector === 'PII' ? values.kinds || [] : []
            };
            result = await apiPost('/mcp-gateway/guardrail/rules/' + encodeURIComponent(ruleId) + layerQuery(), body);
        },
        failureLabel: t('resources.gateway.gr.saveFailed')
    });
    if (!values || !result) return;
    apply(result);
    notify(t('resources.gateway.gr.saved'), 'success');
    fillRuleFilter();
}

async function removeRule(id) {
    if (!await confirmAction(t('resources.gateway.gr.removeConfirm', id),
            { danger: true, confirmLabel: t('ops.delete') })) return;
    const result = await guard(() => apiPost('/mcp-gateway/guardrail/rules/' + encodeURIComponent(id) + '/delete' + layerQuery(), {}),
        t('resources.gateway.gr.saveFailed'));
    if (!result) return;
    apply(result);
    fillRuleFilter();
}

// ── 시험 ──

async function runTest() {
    const text = el('grTestText').value;
    if (!text.trim()) return;
    const result = await guard(() => apiPost('/mcp-gateway/guardrail/test', {
        direction: el('grTestDirection').value, tool: el('grTestTool').value.trim(), field: el('grTestField').value.trim(), text
    }), t('resources.gateway.gr.testFailed'));
    if (!result) return;
    renderTest(text, result);
}

// 찾은 자리를 <mark> 로 칠한다 — 자리는 quvi-data 가 시험 문장 기준으로 보내지만 겹침은 규칙 하나 안에서만 합쳤으니,
// 규칙끼리 겹친 자리는 여기서 하나로 합친다.
function highlight(text, hits) {
    const spans = [];
    for (const h of hits.slice().sort((a, b) => a.start - b.start)) {
        const last = spans[spans.length - 1];
        if (last && h.start < last.end) {
            last.end = Math.max(last.end, h.end);
            if (!last.kinds.includes(h.kind)) last.kinds.push(h.kind);
        } else {
            spans.push({ start: h.start, end: h.end, kinds: [h.kind] });
        }
    }
    let out = '';
    let at = 0;
    for (const s of spans) {
        out += esc(text.slice(at, s.start)) + `<mark title="${esc(s.kinds.join(', '))}">${esc(text.slice(s.start, s.end))}</mark>`;
        at = s.end;
    }
    return out + esc(text.slice(at));
}

// 잰 값 · 기준 칸 — 걸리지 않은 까닭을 읽게 한다. 잰 값은 quvi-data 가 보낸 것만 쓴다(입력 크기는 앞 Enforce 층의 Mask 를 거친 글을 잰다).
function measureCell(r) {
    const hint = s => `<span class="settings-hint">${esc(s)}</span>`;
    switch (r.detector) {
        case 'SIZE': {
            const limit = r.limit ?? 0;
            const standard = t('resources.gateway.gr.set.size', limit.toLocaleString());
            if (r.measured == null) return hint(standard);
            const width = limit > 0 ? Math.min(100, r.measured / limit * 100) : 100;
            return `<span class="gr-meter"><span><b>${esc(t('resources.gateway.gr.measured.chars', r.measured.toLocaleString()))}</b> / ${esc(standard)}</span>`
                + `<span class="gr-meter__bar${r.measured > limit ? ' gr-meter__bar--over' : ''}"><span style="width:${width.toFixed(1)}%"></span></span></span>`;
        }
        case 'RATE':
            return `${esc(settingOf(r))} ${hint('— ' + t('resources.gateway.gr.measured.rateUntestable'))}`;
        case 'PII': {
            if (r.skipped) return '';
            const kinds = (r.kinds || []).length ? r.kinds : PII_KINDS;
            const counts = kinds.map(k => t('resources.gateway.gr.measured.count', k, r.hits.filter(h => h.kind === k).length)).join(' · ');
            const unseen = PII_KINDS.filter(k => !kinds.includes(k));
            return esc(counts) + (unseen.length
                ? ' ' + hint('— ' + t('resources.gateway.gr.measured.kindsOnly', kinds.join('·'), unseen.join('·'))) : '');
        }
        default: return '';
    }
}

function renderTest(text, result) {
    const verdictPill = v => `<span class="pill ${v === 'PASS' ? 'pill--green' : ACTION_PILL[v]}">${esc(t('resources.gateway.gr.verdict.' + v))}</span>`;
    const hits = result.rules.flatMap(r => r.hits || []);
    const rows = result.rules.map(r => `<tr>
        <td><span class="pill-row"><span>${esc(r.ruleId)}</span><span class="settings-hint">${esc(layerName(r.universeId))} · ${esc(t(r.enforced ? 'resources.gateway.gr.enforce' : 'resources.gateway.gr.monitor'))}</span></span></td>
        <td>${esc(t('resources.gateway.gr.detector.' + r.detector))}</td>
        <td><span class="pill ${ACTION_PILL[r.action]}">${esc(t('resources.gateway.gr.action.' + r.action))}</span></td>
        <td class="cell-wrap">${measureCell(r)}</td>
        <td class="cell-wrap">${r.skipped ? `<span class="settings-hint">${esc(t('resources.gateway.gr.skipped.' + r.note))}</span>`
            : (r.hits.length ? r.hits.map(h => `${esc(h.kind)} [${h.start}–${h.end}]`).join(', ')
                : `<span class="settings-hint">${esc(t('resources.gateway.gr.noHit'))}</span>`)}
            ${r.note === 'budget' ? `<span class="pill pill--amber">${esc(t('resources.gateway.gr.budget'))}</span>` : ''}
            ${r.note === 'no-cut' ? `<span class="settings-hint">${esc(t('resources.gateway.gr.noCut'))}</span>` : ''}</td></tr>`).join('');
    el('grTestResult').innerHTML = `
        <div class="alert alert--${result.verdict === 'PASS' ? 'success' : 'warning'}"><div class="alert__content"><div class="alert__message">
            <b>${esc(t('resources.gateway.gr.verdict'))}</b> ${verdictPill(result.verdict)}
            ${result.effective !== result.verdict ? ` — ${esc(t('resources.gateway.gr.monitorPasses'))}` : ''}
        </div></div></div>
        <div><b>${esc(t('resources.gateway.gr.found'))}</b><pre class="code-preview code-preview--block">${highlight(text, hits)}</pre></div>
        <div><b>${esc(t('resources.gateway.gr.passed'))}</b>
            <pre class="code-preview code-preview--block">${result.passed == null ? esc(t('resources.gateway.gr.refused')) : esc(result.passed)}</pre></div>
        <div class="admin-table-wrapper"><div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows">
            <thead><tr><th>${esc(t('resources.gateway.gr.col.rule'))}</th><th>${esc(t('resources.gateway.gr.col.detector'))}</th><th>${esc(t('resources.gateway.gr.col.action'))}</th><th>${esc(t('resources.gateway.gr.col.measured'))}</th><th>${esc(t('resources.gateway.gr.col.hits'))}</th></tr></thead>
            <tbody>${rows}</tbody></table></div></div>`;
}

// ── 이벤트 ──

function fillRuleFilter() {
    const select = el('grEventRule');
    // 값은 '층|규칙 id' — 규칙 id 는 두 층에서 겹칠 수 있다.
    const group = (key, v) => !v || !v.rules.length ? '' : `<optgroup label="${esc(layerName(v.universeId, v.universeName))}">`
        + v.rules.map(r => `<option value="${key}|${esc(r.id)}">${esc(r.id)}</option>`).join('') + '</optgroup>';
    select.innerHTML = `<option value="">${esc(t('resources.gateway.gr.filter.ruleAll'))}</option>`
        + group('universe', overview.universe) + group('deployment', overview.deployment);
    select.value = eventRule;
    // 이제 없는 규칙을 가리키던 조건은 '전체' 로 돌아온 select 를 따라 푼다.
    if (select.value !== eventRule) {
        eventRule = select.value;
        onRule(eventRule);
    }
}

async function loadEvents() {
    const mine = ++eventSeq;
    onPage(eventPage);
    const [ruleLayer, rule] = (eventRule || '|').split('|');
    const query = '?page=' + eventPage + '&size=' + PAGE_SIZE
        + (rule ? '&layer=' + ruleLayer + '&ruleId=' + encodeURIComponent(rule) : '');
    const data = await guard(() => apiGet('/mcp-gateway/guardrail/events' + query), t('resources.gateway.gr.loadFailed'));
    if (mine !== eventSeq || !data) return;
    if (eventPager.settle(data.totalPages)) return loadEvents();
    el('grEventTotal').textContent = String(data.totalElements || 0);
    const rows = data.rows || [];
    el('grEventsEmpty').hidden = rows.length > 0;
    el('grEventsEmpty').textContent = t('resources.gateway.gr.noEvents');
    el('grEvents').innerHTML = rows.map(e => `<tr data-event="${esc(e.id)}">
        <td>${esc(String(e.occurredAt || '').replace('T', ' ').slice(0, 19))}</td>
        <td><span class="pill-row"><span>${esc(e.ruleId)}</span><span class="settings-hint"${layerTitle(e.ruleUniverseId)}>${esc(layerName(e.ruleUniverseId, e.ruleUniverseName))}</span>${e.falsePositive ? `<span class="status-badge status-badge--neutral">${esc(t('resources.gateway.gr.fpBadge'))}</span>` : ''}</span></td>
        <td>${esc(t(e.direction === 'INBOUND' ? 'resources.gateway.gr.inbound' : 'resources.gateway.gr.outbound'))}</td>
        <td>${esc(e.tool)}</td>
        <td>${esc(e.actor)}</td>
        <td><span class="pill ${ACTION_PILL[e.action]}">${esc(t('resources.gateway.gr.action.' + e.action))}</span>
            <span class="settings-hint">${esc(t(e.enforced ? 'resources.gateway.gr.applied' : 'resources.gateway.gr.observed'))}</span></td>
        <td class="cell-wrap">${clipCell(e.preview)}</td>
        <td class="admin-table__actions"><button type="button" class="button button--xs button--dark" data-act="fp">${esc(t(e.falsePositive ? 'resources.gateway.gr.unmarkFp' : 'resources.gateway.gr.markFp'))}</button></td>
    </tr>`).join('');
    const byId = new Map(rows.map(e => [String(e.id), e]));
    el('grEvents').querySelectorAll('[data-act="fp"]').forEach(btn => btn.addEventListener('click', async () => {
        const event = byId.get(btn.closest('tr').getAttribute('data-event'));
        const done = await guard(() => apiPost('/mcp-gateway/guardrail/events/' + event.id + '/false-positive',
            { falsePositive: !event.falsePositive }), t('resources.gateway.gr.saveFailed'));
        if (!done) return;
        loadEvents();
        // 규칙 표의 오탐 수도 이 표시를 따른다.
        guard(() => apiGet('/mcp-gateway/guardrail'), t('resources.gateway.gr.loadFailed')).then(data => {
            if (data) apply(data);
        });
    }));
}

function bind() {
    started = true;
    root.querySelectorAll('[data-gview]').forEach(b => b.addEventListener('click', () => showGuardrail(b.getAttribute('data-gview'))));
    el('grAdd').addEventListener('click', () => editRule(null));
    el('grStarter').addEventListener('click', addStarter);
    el('grTestRun').addEventListener('click', runTest);
    el('grEventsRefresh').addEventListener('click', () => { eventPage = 0; loadEvents(); });
    el('grEventRule').addEventListener('change', () => {
        eventRule = el('grEventRule').value;
        onRule(eventRule);
        eventPage = 0;
        loadEvents();
    });
}
