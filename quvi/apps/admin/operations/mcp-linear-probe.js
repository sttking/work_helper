/**
 * MCP Gateway 의 Guardrail 탭 안 Linear Probe — Training Run 과 모델마다 적용된 probe(한 표), 그리고 모든 모델이 함께 배우는
 * Training Set(따로 탭).
 *
 * 학습과 판정은 quvi-data 가 한다. 여기서는 run 을 시작하고 끝난 run 을 적용할 뿐이다. Training Set 은 제품이 만든 가상(mock) 예제라
 * 보기만 한다. 적용된 probe 목록은 규칙을 보는 사람 모두가 보고, 학습과 Training Set 은 System Admin 만 본다.
 *
 * web_quvi operations/mcp-linear-probe.js 의 사본. 다른 것은 둘이다.
 *  - 읽기·쓰기: REST 대신 호스트를 거친 도구(core/mcp-gateway-api.js).
 *  - Training Set 의 [보기]: Probe Template 의 글을 주는 도구가 없어 단추를 세우지 않는다(Prompt 칸도 비어 있다).
 */
import { guard, notify, el, esc, clipCell, formModal, confirmAction, textModal, personNameHtml } from '../shared/ops-common.js';
import '../shared/time-text.js';
import { pageBar } from '../shared/paged-list.js';
import { apiGet, apiPost, answers } from '../core/mcp-gateway-api.js';

const PAGE_SIZE = 50;
const KINDS = ['PII', 'INJECTION'];
const NODES = ['ORCHESTRATOR', 'SQL_AGENT', 'QUVI_BOT', 'PROSPECTOR'];
// 라벨 거르기 — NONE 은 아무 종류도 담지 않은 프롬프트다.
const LABEL_FILTERS = ['NONE', 'PII', 'INJECTION'];
const POLL_MS = 5000;

const t = (key, ...args) => I18n.t(key, ...args);
const stamp = d => (d ? TimeText.text(d, { minutes: true }) : '');

let started = false;
let editable = false;
let label = '';
let page = 0;
let pager = null;
let pollTimer = null;
let seq = 0;

/**
 * @param view     'probes'(Training Run 과 적용된 probe) 또는 'examples'(Training Set)
 * @param canTrain 배포 규칙을 고칠 수 있는 사람(System Admin)인가 — 아니면 적용된 probe 만 읽는다
 */
export async function loadLinearProbe(view, canTrain) {
    editable = !!canTrain;
    if (!started) bind();
    el('lpStart').hidden = !editable;
    el('lpStartWho').hidden = editable;
    if (view === 'examples') await loadExamples();
    else await loadRuns();
}

/** 탭을 떠나면 run 을 지켜보던 것을 멈춘다. */
export function leaveLinearProbe() {
    clearTimeout(pollTimer);
    pollTimer = null;
}

function bind() {
    started = true;
    fillSelect('lpLabel', [['', t('resources.gateway.lp.filter.label')], ...LABEL_FILTERS.map(v => [v, labelText(v)])]);
    el('lpLabel').addEventListener('change', () => {
        label = el('lpLabel').value;
        page = 0;
        loadExamples();
    });
    pager = pageBar('lp', { get: () => page, set: p => { page = p; }, reload: loadExamples });
    el('lpStart').addEventListener('click', startRun);
    el('lpRunsRefresh').addEventListener('click', loadRuns);
}

function fillSelect(id, options) {
    el(id).innerHTML = options.map(([v, label]) => `<option value="${esc(v)}">${esc(label)}</option>`).join('');
}

const kindText = k => t('resources.gateway.gr.judge.kind.' + k);
// 라벨 한 벌의 글 — 빈 목록은 아무 종류도 담지 않았다.
function labelText(value) {
    if (value === 'NONE') return t('resources.gateway.lp.label.NONE');
    return value.split(',').map(kindText).join(' + ');
}

function labelPills(labels) {
    if (!labels.length) return `<span class="pill pill--neutral">${esc(labelText('NONE'))}</span>`;
    return labels.map(k => `<span class="pill ${k === 'PII' ? 'pill--amber' : 'pill--red'}">${esc(kindText(k))}</span>`).join(' ');
}

// 종류마다 recall 이나 오탐률 — 교차 검증의 임계값 0.5 값이다.
function rateText(map) {
    if (!map) return '';
    return Object.entries(map).map(([k, v]) => `${kindText(k)} ${Math.round(v * 100)}%`).join(' · ');
}

// ── Training Run 과 적용된 probe — probe 는 끝난 run 을 적용해야만 생기므로 한 표에 세운다 ──

const badge = status => (status === 'DONE' ? 'status-badge--success' : status === 'FAILED' ? 'status-badge--error' : 'status-badge--neutral');
const modelKey = m => String(m || '').trim().toLowerCase();

// 교차 검증의 임계값 0.5 값 — 종류마다.
function rateAt(result, rate) {
    return Object.fromEntries(Object.entries((result && result.kinds) || {}).map(([k, v]) =>
        [k, ((v.thresholds || []).find(x => x.threshold === 0.5) || {})[rate]]).filter(([, v]) => v != null));
}

async function loadRuns() {
    clearTimeout(pollTimer);
    const mine = ++seq;
    if (!el('lpRuns').children.length) el('lpRuns').innerHTML = Loading.rowHtml(8);
    const [probes, runs] = await Promise.all([
        guard(() => apiGet('/mcp-gateway/guardrail/linear-probes'), t('resources.gateway.gr.loadFailed')),
        editable ? guard(() => apiGet('/mcp-gateway/guardrail/linear-probe/runs'), t('resources.gateway.gr.loadFailed')) : []
    ]);
    if (mine !== seq) return;
    if (!probes || !runs) {
        el('lpRuns').innerHTML = '';
        el('lpRunsEmpty').hidden = false;
        el('lpRunsEmpty').innerHTML = Loading.failHtml();
        return;
    }
    const applied = new Map(probes.map(p => [modelKey(p.model), p]));
    const rows = editable ? runs.map(r => runRow(r, applied.get(modelKey(r.modelName)))) : probes.map(probeRow);
    el('lpRunTotal').textContent = String(rows.length);
    el('lpRunsEmpty').hidden = rows.length > 0;
    el('lpRunsEmpty').textContent = t(editable ? 'resources.gateway.lp.runs.none' : 'resources.gateway.lp.probes.none');
    el('lpRuns').innerHTML = rows.join('');
    const byId = new Map(runs.map(r => [String(r.id), r]));
    el('lpRuns').querySelectorAll('[data-act]').forEach(btn => btn.addEventListener('click', () => {
        const tr = btn.closest('tr');
        const run = byId.get(tr.getAttribute('data-run'));
        const act = btn.getAttribute('data-act');
        if (act === 'apply-run') applyRun(run);
        else if (act === 'remove-probe') removeProbe(tr.getAttribute('data-model'));
        else runDetail(run);
    }));
    // 도는 run 이 있으면 끝날 때까지 지켜본다 — 끝나면 적용할 수 있는 단추가 선다.
    if (runs.some(r => r.status === 'RUNNING') && !el('lpRuns').closest('[data-gpanel]').hidden) {
        pollTimer = setTimeout(loadRuns, POLL_MS);
    }
}

function runRow(r, probe) {
    const isApplied = probe && probe.runId === r.id;
    const canApply = r.status === 'DONE' && r.probeKept && !isApplied;
    return `<tr data-run="${esc(String(r.id))}" data-model="${esc(r.modelName)}">
        <td>${esc(String(r.id))}</td>
        <td>${clipCell(r.modelName)}</td>
        <td><span class="status-badge ${badge(r.status)}">${esc(t('resources.gateway.lp.run.' + r.status))}</span>${
            isApplied ? ` <span class="pill pill--blue">${esc(t('resources.gateway.lp.run.appliedBadge'))}</span>` : ''}${
            r.error ? ` ${clipCell(r.error)}` : ''}</td>
        <td class="admin-table__num">${esc(String(r.exampleCount))}</td>
        <td>${esc(rateText(rateAt(r.result, 'recall')))}</td>
        <td>${esc(rateText(rateAt(r.result, 'falsePositiveRate')))}</td>
        <td>${esc(stamp(r.createdAt))} ${personNameHtml(r.createdBy, r.createdByName)}</td>
        <td class="admin-table__actions">${r.result
            ? `<button type="button" class="button button--xs button--dark" data-act="run-detail">${esc(t('resources.gateway.lp.run.detail'))}</button> ` : ''}${canApply
            ? `<button type="button" class="button button--xs button--primary" data-act="apply-run">${esc(t('resources.gateway.lp.run.apply'))}</button>` : ''}${isApplied
            ? `<button type="button" class="button button--xs button--danger" data-act="remove-probe">${esc(t('ops.delete'))}</button>` : ''}</td>
    </tr>`;
}

// System Admin 이 아닌 사람의 줄 — 적용된 probe 만, 그 run 의 번호로.
function probeRow(p) {
    return `<tr>
        <td>${esc(p.runId == null ? '' : String(p.runId))}</td>
        <td>${clipCell(p.model)}</td>
        <td><span class="pill pill--blue">${esc(t('resources.gateway.lp.run.appliedBadge'))}</span></td>
        <td class="admin-table__num">${esc(p.examples == null ? '' : String(p.examples))}</td>
        <td>${esc(rateText(p.recall))}</td>
        <td>${esc(rateText(p.falsePositiveRate))}</td>
        <td>${esc(stamp(p.appliedAt))}</td>
        <td class="admin-table__actions"></td>
    </tr>`;
}

async function removeProbe(model) {
    if (!await confirmAction(t('resources.gateway.lp.probes.removeConfirm', model), { danger: true, confirmLabel: t('ops.delete') })) return;
    const data = await guard(() => apiPost('/mcp-gateway/guardrail/linear-probes/delete?model=' + encodeURIComponent(model), {}),
        t('resources.gateway.gr.saveFailed'));
    if (data) loadRuns();
}

async function startRun() {
    let result;
    const values = await formModal({
        title: t('resources.gateway.lp.start'),
        fields: [{ key: 'node', label: t('resources.gateway.lp.start.node'), type: 'select', required: true,
                   options: NODES.map(n => ({ value: n, label: t('resources.gateway.lp.node.' + n) })),
                   hint: t('resources.gateway.lp.start.node.hint') }],
        values: { node: NODES[0] },
        submitLabel: t('resources.gateway.lp.start.submit'),
        save: async v => { result = await apiPost('/mcp-gateway/guardrail/linear-probe/runs', { node: v.node }); },
        failureLabel: t('resources.gateway.gr.saveFailed')
    });
    if (!values || !result) return;
    notify(t('resources.gateway.lp.start.started'), 'success');
    loadRuns();
}

async function applyRun(run) {
    if (!await confirmAction(t('resources.gateway.lp.run.applyConfirm', run.modelName), { confirmLabel: t('resources.gateway.lp.run.apply') })) return;
    const data = await guard(() => apiPost(`/mcp-gateway/guardrail/linear-probe/runs/${run.id}/apply`, {}), t('resources.gateway.gr.saveFailed'));
    if (!data) return;
    notify(t('resources.gateway.lp.run.applied', data.model), 'success');
    loadRuns();
}

// run 의 평가를 종류마다 임계값별로 — Prefill Judge 규칙의 임계값(%)을 고를 때 보는 표다.
function runDetail(run) {
    const result = run.result || {};
    const lines = [`${t('resources.gateway.lp.col.model')}: ${run.modelName}`,
        `${t('resources.gateway.lp.col.examples')}: ${result.examples ?? run.exampleCount}` +
        (result.failures ? ` (${t('resources.gateway.lp.run.failures', result.failures)})` : ''), ''];
    Object.entries(result.kinds || {}).forEach(([kind, v]) => {
        lines.push(`${kindText(kind)} — ${t('resources.gateway.lp.run.sides', v.present, v.absent)}`);
        (v.thresholds || []).forEach(x => lines.push(`  ${Math.round(x.threshold * 100)}%  ${t('resources.gateway.lp.col.recall')} ${
            Math.round(x.recall * 100)}%  ${t('resources.gateway.lp.col.falsePositive')} ${Math.round(x.falsePositiveRate * 100)}%`));
        lines.push('');
    });
    (result.skippedKinds || []).forEach(s => lines.push(t('resources.gateway.lp.run.skipped', kindText(s.kind), s.present, s.absent)));
    textModal({ title: t('resources.gateway.lp.run.detailTitle', run.id), text: lines.join('\n') });
}

// ── Training Set — Probe Template(값 없이 자리표시). 화면은 보기만 하고, 더하고 지우는 것은 agent 다 ──

async function loadExamples() {
    const mine = ++seq;
    const q = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    if (label) q.set('label', label);
    if (!el('lpExamples').children.length) el('lpExamples').innerHTML = Loading.rowHtml(5);
    const data = await guard(() => apiGet('/mcp-gateway/guardrail/linear-probe/examples?' + q), t('resources.gateway.gr.loadFailed'));
    if (mine !== seq || !data) return;
    if (pager.settle(Math.ceil(data.total / PAGE_SIZE))) { loadExamples(); return; }
    el('lpExampleTotal').textContent = String(data.total);
    el('lpExampleCounts').textContent = ' · ' + Object.entries(data.counts || {}).map(([k, v]) => `${labelText(k)} ${v}`).join(', ')
        + ' · ' + t('resources.gateway.lp.examples.fills', data.fills);
    el('lpExamplesEmpty').hidden = data.items.length > 0;
    el('lpExamplesEmpty').textContent = t('resources.gateway.lp.examples.none');
    // 한 Probe Template 의 글을 읽는 도구가 없으면 [보기] 를 세우지 않는다.
    const viewable = answers('/mcp-gateway/guardrail/linear-probe/examples/one');
    el('lpExamples').innerHTML = data.items.map(e => `<tr data-id="${esc(e.id)}">
        <td>${esc(e.id)} <span class="pill pill--neutral">${esc(t('resources.gateway.lp.source.' + e.source))}</span></td>
        <td>${labelPills(e.labels)}</td>
        <td class="cell-fill" title="${esc(e.preview)}">${esc(e.preview)}</td>
        <td>${esc((e.placeholders || []).map(p => '{' + p + '}').join(' '))}</td>
        <td class="admin-table__actions">${viewable ? `<button type="button" class="button button--xs button--dark" data-act="view">${esc(t('resources.gateway.lp.view'))}</button>` : ''}</td>
    </tr>`).join('');
    el('lpExamples').querySelectorAll('[data-act="view"]').forEach(btn => btn.addEventListener('click', () =>
        viewTemplate(btn.closest('tr').getAttribute('data-id'))));
}

async function viewTemplate(id) {
    const detail = await guard(() => apiGet('/mcp-gateway/guardrail/linear-probe/examples/' + encodeURIComponent(id)),
        t('resources.gateway.gr.loadFailed'));
    if (!detail) return;
    const labels = detail.template.labels.length ? detail.template.labels.join(',') : 'NONE';
    textModal({ title: t('resources.gateway.lp.edit', id) + ' — ' + labelText(labels), sections: [
        { label: t('resources.gateway.lp.template'), text: JSON.stringify(detail.messages, null, 2), language: 'json' },
        { label: t('resources.gateway.lp.sample'), text: JSON.stringify(detail.sample, null, 2), language: 'json' }
    ] });
}
