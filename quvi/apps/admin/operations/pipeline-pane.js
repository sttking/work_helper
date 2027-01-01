/**
 * Pipelines 목록 틀의 판 하나 — 연 Pipeline 의 안쪽 탭 다섯: 개요 · 정의 · 실행 기록 · 격리된 행 · 만든 것(DP-C2).
 * Pipeline 이름은 위 탭이 말하므로 판에 다시 쓰지 않는다. 안쪽 탭은 주소의 `?tab=` 이다(Pipeline 은 `#id`).
 *
 * 판정(System Admin 만·누름 제한)은 quvi-data 가 한다 — 화면은 거절의 사유를 그대로 보인다. 원본·격리 레코드는 quvi-data 가 가린 채
 * 온다(DP-I16).
 *
 * web_quvi operations/pipeline-pane.js 의 사본. 다른 것은 넷이다.
 *  - 길: REST 대신 core/pipelines-api.js, 주소는 frame-history 의 것(bindTabs 가 쓴다).
 *  - 격리 레코드의 원문: 도구가 싣지 않아(고객 데이터) '—' 로 그린다 — 빈 글로 그리면 원문이 비어 있는 것으로 읽힌다.
 *  - 파일 올리기 단추가 없다 — 파일을 받는 도구가 없다.
 *  - 도는 실행을 다시 읽는 것은 이 화면이 앞에 서 있을 때만이다 — 앱은 한 문서라 다른 화면으로 옮겨도 판이 문서에 남는다.
 */
import { guard, notify, esc, clipCell, confirmAction, bindTabs, bindMenu, personHtml, infoTip } from '../shared/ops-common.js';
import { apiGet, apiPost } from '../core/pipelines-api.js';
import { label, openDefinitionForm, openHandlingForm, previewSource, currentDocument, backfill, reset, revert } from './pipeline-form.js';

const MORE = '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true" width="16" height="16"><circle cx="5" cy="12" r="1.8"/>'
    + '<circle cx="12" cy="12" r="1.8"/><circle cx="19" cy="12" r="1.8"/></svg>';
// 새로고침 아이콘 — Thymeleaf `shared/fragments/icon-button :: refresh` 와 같은 그림이다.
const REFRESH = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
    + '<path d="M4 4v5h.582m15.356 2A8.001 8.001 0 004.582 9m0 0H9m11 11v-5h-.581m0 0a8.003 8.003 0 01-15.357-2m15.357 2H15"/></svg>';
const TABS = ['overview', 'definition', 'runs', 'quarantine', 'objects'];
const RUN_STATES = ['', 'SUCCEEDED', 'FAILED', 'BUDGET_STOPPED', 'RUNNING', 'WAITING', 'SKIPPED', 'UNKNOWN'];
const STATE_TONE = { SUCCEEDED: 'success', FAILED: 'error', UNKNOWN: 'error', BUDGET_STOPPED: 'warning', WAITING: 'neutral', RUNNING: 'neutral', SKIPPED: 'neutral' };
const RUN_PAGE = 20;
// 도는 실행이 있는 동안만 판을 다시 읽는다 — 끝난 실행이 누르지 않아도 결과로 바뀌게.
const RUNNING_POLL_MS = 5000;
// quvi-data 가 실행 하나의 격리 레코드를 한 번에 돌려주는 수(PipelineService.QUARANTINE_PAGE) — 그쪽을 바꾸면 함께 바꾼다.
const QUARANTINE_READ = 500;

function time(iso) {
    return iso ? TimeText.html(iso) : '—';
}

function stateBadge(state) {
    if (!state) return `<span class="status-badge status-badge--neutral">${esc(I18n.t('pipeline.state.none'))}</span>`;
    return `<span class="status-badge status-badge--${STATE_TONE[state] || 'neutral'}">${esc(label('state', state))}</span>`;
}

// 도구가 싣지 않은 칸 — null(값이 없다)과 달리 있는지 모른다.
const unread = (o, key) => o[key] === undefined;

function count(n) {
    return n == null ? '—' : Number(n).toLocaleString();
}

function minutesText(m) {
    if (m == null) return '—';
    if (m < 60) return I18n.t('pipeline.minutes', m);
    if (m < 60 * 48) return I18n.t('pipeline.hours', Math.round(m / 60));
    return I18n.t('pipeline.days', Math.round(m / 1440));
}

function duration(r) {
    if (!r.startedAt || !r.endedAt) return '—';
    const s = Math.max(0, Math.round((QuviServerTime.instantOf(r.endedAt) - QuviServerTime.instantOf(r.startedAt)) / 1000));
    return s < 60 ? I18n.t('pipeline.seconds', s) : I18n.t('pipeline.minSec', Math.floor(s / 60), s % 60);
}

/** 무엇이 시작했나 — 일정 · 앞 Pipeline · 사람(누가) · 다시 싣기(어느 실행에서) · backfill(어느 기간). */
function startedBy(r, names) {
    const how = esc(label('trigger', r.trigger));
    const who = r.startedBy ? ' · ' + personHtml(names, r.startedBy) : '';
    if (r.trigger === 'DEPENDENCY') return how + (r.upstreamRunId != null ? ` <span class="settings-hint">#${esc(r.upstreamRunId)}</span>` : '');
    if (r.trigger === 'REPLAY') {
        return how + who + ` <span class="settings-hint">#${esc(r.replayOfRunId ?? '')}${r.targetStream ? ' · ' + esc(r.targetStream) : ''}</span>`;
    }
    if (r.trigger === 'BACKFILL') return how + who + ` <span class="settings-hint">${esc(r.periodFrom || '')} ~ ${esc(r.periodTo || '')}</span>`;
    if (r.trigger === 'RESET') return how + who + (r.targetStream ? ` <span class="settings-hint">${esc(r.targetStream)}</span>` : '');
    return how + who;
}

function kv(key, value, tip) {
    return `<div class="kv-list__row"><span class="kv-list__key">${esc(key)}${tip ? infoTip(tip) : ''}</span><span class="kv-list__value">${value}</span></div>`;
}

function card(title, actions, body, extra = '') {
    return `<section class="card pipeline-pane__card">
        <header class="card__header card__header--bar"><h3 class="card__title">${esc(title)}</h3>${extra}<span class="card__subtitle"></span>${
            actions ? `<div class="card__actions">${actions}</div>` : ''}</header>
        <div class="pipeline-pane__body">${body}</div></section>`;
}

function table(head, rows, opts = {}) {
    return `<div class="admin-table-wrapper"><div class="admin-table-scroll admin-table-scroll--edges">
        <table class="admin-table${opts.inert === false ? '' : ' admin-table--inert-rows'}"><thead><tr>${head}</tr></thead><tbody>${rows}</tbody></table>
    </div></div>`;
}

const th = (key, cls = '') => `<th${cls ? ` class="${cls}"` : ''}>${esc(I18n.t(key))}</th>`;
const button = (act, key, cls = 'button--secondary', extra = '') =>
    `<button type="button" class="button button--sm ${cls}" data-pl-act="${act}"${extra}>${esc(I18n.t(key))}</button>`;

/**
 * @param names     () → userId → 이름
 * @param pipelines () → 목록의 Pipeline 들(앞 Pipeline 고르기)
 * @param onChanged 상태가 바뀌었다(실행·켬/끔·저장) — 목록의 점을 다시 그린다
 * @param onGone    지웠다 — 목록에서 빼고 탭을 닫는다
 */
export function pipelinePane({ names, pipelines, onChanged = () => {}, onGone = () => {} }) {
    let pane = null;
    let id = null;
    let view = null;
    let tabs = null;
    let seq = 0;
    let poll = null;
    // 탭마다 읽은 것 — 판(Pipeline)이 바뀌면 통째로 버린다.
    let runs = null;
    let runFilter = { state: '', from: '', to: '' };
    let openRun = null;
    let objects = null;
    let quarantine = { runs: null, runId: null, stream: '', rows: null };
    let openStream = null;

    const q = sel => pane.querySelector(sel);

    async function render(itemId, host) {
        const mine = ++seq;
        clearTimeout(poll);
        if (Number(itemId) !== id || host !== pane) {
            Loading.into(host);
            runs = null;
            openRun = null;
            objects = null;
            quarantine = { runs: null, runId: null, stream: '', rows: null };
            openStream = null;
            runFilter = { state: '', from: '', to: '' };
        }
        pane = host;
        id = Number(itemId);
        const read = await guard(() => apiGet('/pipelines/' + id), I18n.t('pipeline.detail.loadFailed'));
        if (mine !== seq) return;
        if (!read) {
            pane.innerHTML = `<div class="empty-state">${esc(I18n.t('pipeline.detail.loadFailed'))}</div>`;
            return;
        }
        view = read;
        draw();
        schedulePoll(mine);
    }

    async function reload() {
        if (pane && id !== null) await render(id, pane);
        onChanged();
    }

    function schedulePoll(mine) {
        if (!view || !(view.running || view.state === 'WAITING' || view.state === 'RUNNING')) return;
        poll = setTimeout(async () => {
            if (mine !== seq || !pane || !document.contains(pane)) return;
            const root = pane.closest('.app-screen');
            if (document.hidden || (root && root.hidden)) {
                schedulePoll(mine);
                return;
            }
            const before = view.state;
            // 도는 실행의 줄도 결과로 바뀌어야 한다 — 실행 기록은 다시 읽는다.
            runs = null;
            await render(id, pane);
            if (view && view.state !== before) onChanged();
        }, RUNNING_POLL_MS);
    }

    // ── 틀 ──────────────────────────────────────────────────────────────────

    function tabCount(n, tone) {
        return n ? ` <span class="tabs__count${tone ? ' tabs__count--' + tone : ''}">${esc(n)}</span>` : '';
    }

    function draw() {
        document.title = view.name + ' — Pipelines';
        const quarantined = view.lastRun && view.lastRun.rowsQuarantined ? view.lastRun.rowsQuarantined : 0;
        const tabLabel = { overview: 'pipeline.tab.overview', definition: 'pipeline.tab.definition', runs: 'pipeline.tab.runs',
            quarantine: 'pipeline.tab.quarantine', objects: 'pipeline.tab.objects' };
        const extra = { quarantine: tabCount(quarantined) };
        pane.innerHTML = `<div class="pipeline-pane">
            <div class="pipeline-pane__head">${headHtml()}</div>
            <div class="tabs-head"><div class="tabs" role="tablist" translate="no" data-pl-tabs>${TABS.map((t, i) =>
                `<button type="button" class="tabs__tab${i === 0 ? ' tabs__tab--active' : ''}" role="tab" data-tab="${t}">${esc(I18n.t(tabLabel[t]))}${extra[t] || ''}</button>`).join('')}
            </div></div>
            ${TABS.map((t, i) => `<section class="pipeline-pane__panel" data-pl-panel="${t}" role="tabpanel"${i === 0 ? '' : ' hidden'}></section>`).join('')}
        </div>`;
        tabs = bindTabs(q('[data-pl-tabs]'), { panels: pane, storage: 'query', param: 'tab', panelAttr: 'data-pl-panel', onActivate: show });
        const from = tabs.fromAddress() || 'overview';
        tabs.paint(from);
        show(from);
    }

    function headHtml() {
        const source = `<span class="pill pill--neutral">${esc(label('sourceKind', view.sourceKind))}</span>`;
        const target = view.targetDbSourceName || (view.targetDbSourceId != null ? '#' + view.targetDbSourceId : '');
        const state = view.state === 'OFF' ? `<span class="status-badge status-badge--neutral">${esc(I18n.t('pipeline.state.OFF'))}</span>`
            : stateBadge(view.state);
        return `${state}${source}${target ? `<span class="pill pill--blue">→ ${esc(target)}</span>` : ''}`;
    }

    async function show(tab) {
        const panel = q(`[data-pl-panel="${tab}"]`);
        if (!panel) return;
        if (tab === 'overview') panel.innerHTML = overviewHtml();
        else if (tab === 'definition') panel.innerHTML = definitionHtml();
        else if (tab === 'runs') return showRuns(panel);
        else if (tab === 'quarantine') return showQuarantine(panel);
        else if (tab === 'objects') return showObjects(panel);
        wire(panel);
        return undefined;
    }

    function openTab(tab) {
        return tabs && tabs.activate(tab);
    }

    // ── 1 개요 ──────────────────────────────────────────────────────────────

    function alertLine(type, text, act, actKey) {
        return `<div class="alert alert--${type} pipeline-pane__alert" role="status"><div class="alert__message">${text}</div>${
            act ? `<button type="button" class="button button--xs button--secondary" data-pl-act="${act}">${esc(I18n.t(actKey))}</button>` : ''}</div>`;
    }

    // 맨 위의 지금 상태와 해야 할 일 — 맞는 것을 다 세우되 무엇이 먼저인지(실패·신선도·멈춤) 순서로.
    function situationHtml() {
        const out = [];
        const last = view.lastRun;
        if (last && (last.state === 'FAILED' || last.state === 'UNKNOWN')) {
            out.push(alertLine('error', esc(I18n.t('pipeline.situation.failed', last.failureReason || label('state', last.state)))
                + (last.errorId ? ` <span class="settings-hint">${esc(I18n.t('pipeline.errorId', last.errorId))}</span>` : ''), 'tab:runs',
                'pipeline.situation.openRuns'));
        }
        if (view.stale) {
            out.push(alertLine('warning', esc(I18n.t('pipeline.situation.stale', minutesText(view.minutesSinceSuccess), minutesText(view.freshnessMinutes)))));
        }
        if (!view.enabled) out.push(alertLine('neutral', esc(I18n.t('pipeline.situation.off'))));
        if (view.skippedCount > 0) out.push(alertLine('neutral', esc(I18n.t('pipeline.situation.skipped', view.skippedCount))));
        return out.join('');
    }

    function actionsHtml() {
        const item = (act, key, danger) => `<button type="button" class="menu__item${danger ? ' menu__item--danger' : ''}" role="menuitem" data-pl-act="${act}">${esc(I18n.t(key))}</button>`;
        const more = I18n.t('pipeline.more');
        return `<div class="pipeline-pane__actions">
            ${button('run', 'pipeline.action.runNow', 'button--primary')}
            ${button(view.enabled ? 'pause' : 'resume', view.enabled ? 'pipeline.action.pause' : 'pipeline.action.resume')}
            <div class="menu">
                <button type="button" class="button button--sm button--ghost button--square menu__trigger menu__trigger--icon" aria-haspopup="true"
                        aria-expanded="false" aria-label="${esc(more)}" data-tooltip="${esc(more)}" data-pl-more>${MORE}</button>
                <div class="menu__list" role="menu" hidden>
                    ${item('reset', 'pipeline.action.reset')}${item('backfill', 'pipeline.action.backfill')}${item('revert', 'pipeline.action.revert')}
                    <div class="menu__divider" role="separator"></div>
                    ${item('delete', 'pipeline.action.delete', true)}
                </div>
            </div>
        </div>`;
    }

    function lastRunText() {
        const r = view.lastRun;
        if (!r) return `<span class="settings-hint">${esc(I18n.t('pipeline.detail.noRuns'))}</span>`;
        const rows = [r.rowsLoaded != null ? I18n.t('pipeline.rowsLoaded', count(r.rowsLoaded)) : '',
            r.rowsQuarantined ? I18n.t('pipeline.rowsQuarantined', count(r.rowsQuarantined)) : '',
            r.rowsFiltered ? I18n.t('pipeline.rowsFiltered', count(r.rowsFiltered)) : '',
            r.rowsRounded ? I18n.t('pipeline.rowsRounded', count(r.rowsRounded)) : '',
            r.rowsNulled ? I18n.t('pipeline.rowsNulled', count(r.rowsNulled)) : '',
            r.slicesEmpty ? I18n.t('pipeline.slicesEmpty', count(r.slicesEmpty)) : ''].filter(Boolean).join(' · ');
        return `${stateBadge(r.state)} ${time(r.startedAt)} · ${startedBy(r, names())}${rows ? ` <span class="settings-hint">${esc(rows)}</span>` : ''}`;
    }

    function nextRunText() {
        if (!view.enabled) return `<span class="settings-hint">${esc(I18n.t('pipeline.next.off'))}</span>`;
        if (view.upstreamPipelineId != null) return esc(I18n.t('pipeline.next.afterUpstream', view.upstreamPipelineName || '#' + view.upstreamPipelineId));
        if (!view.scheduleCron) return `<span class="settings-hint">${esc(I18n.t('pipeline.next.none'))}</span>`;
        return `${time(view.nextRunAt)} <span class="settings-hint"><code>${esc(view.scheduleCron)}</code> KST</span>`;
    }

    function freshnessText() {
        const since = view.minutesSinceSuccess != null ? I18n.t('pipeline.freshness.since', minutesText(view.minutesSinceSuccess))
            : I18n.t('pipeline.freshness.never');
        const limit = view.freshnessMinutes != null ? I18n.t('pipeline.freshness.limit', minutesText(view.freshnessMinutes))
            : I18n.t('pipeline.freshness.noLimit');
        const badge = view.stale ? ` <span class="status-badge status-badge--warning">${esc(I18n.t('pipeline.freshness.stale'))}</span>` : '';
        return `${esc(since)} · <span class="settings-hint">${esc(limit)}</span>${badge}`;
    }

    function notificationText() {
        const n = view.notification;
        if (!n || !n.recipient) return `<span class="settings-hint">${esc(I18n.t('pipeline.notify.none'))}</span>`;
        const events = [n.onFailure ? I18n.t('pipeline.notify.onFailure') : '',
            n.afterFailures ? I18n.t('pipeline.notify.afterFailures', n.afterFailures) : '',
            n.onStale ? I18n.t('pipeline.notify.onStale') : ''].filter(Boolean).join(' · ');
        return `${esc(n.recipient)} <span class="settings-hint">${esc(events)}</span>`;
    }

    // 저장이 곧 승인이라 마지막으로 저장한 사람과 시각이 지금 도는 정의를 들인 사람과 시각이다(DP-I1).
    function savedText() {
        if (!view.savedBy) return '—';
        return `${personHtml(names(), view.savedBy)} ${time(view.savedAt)}`;
    }

    function overviewHtml() {
        return `${situationHtml()}${actionsHtml()}
            <section class="card pipeline-pane__card"><div class="kv-list pipeline-pane__kv">
                ${kv(I18n.t('pipeline.col.lastRun'), lastRunText())}
                ${kv(I18n.t('pipeline.col.nextRun'), nextRunText())}
                ${kv(I18n.t('pipeline.col.freshness'), freshnessText(), I18n.t('pipeline.freshness.tip'))}
                ${kv(I18n.t('pipeline.col.notify'), notificationText())}
                ${kv('Operator', view.operatorUserId ? personHtml(names(), view.operatorUserId) : '—', I18n.t('pipeline.operator.tip'))}
                ${kv(I18n.t('pipeline.detail.saved'), savedText(), I18n.t('pipeline.detail.saved.tip'))}
            </div></section>`;
    }

    // ── 2 정의 ──────────────────────────────────────────────────────────────

    function sourceRows(def) {
        if (view.sourceKind === 'DB') {
            const db = def.db || {};
            return kv(I18n.t('pipeline.def.dbSource'), esc(db.dbSourceId != null ? '#' + db.dbSourceId : '—'))
                + kv(I18n.t('pipeline.def.statement'), db.statement ? `<code class="pipeline-pane__code">${clipCell(db.statement)}</code>` : '—');
        }
        if (view.sourceKind === 'FILE' || view.sourceKind === 'TABLE') {
            return kv(I18n.t('pipeline.def.' + (view.sourceKind === 'FILE' ? 'fileSource' : 'tableSource')),
                esc(I18n.t('pipeline.def.' + (view.sourceKind === 'FILE' ? 'fileSource.hint' : 'tableSource.hint'))));
        }
        const h = def.http || {};
        const key = h.keyIn && h.keyIn !== 'NONE'
            ? `${esc(label('keyIn', h.keyIn))}${h.keyName ? ` <code>${esc(h.keyName)}</code>` : ''} · ${
                view.sourceKeySet ? `<span class="status-badge status-badge--success">${esc(I18n.t('pipeline.detail.sourceKeySet'))}</span>`
                    : `<span class="status-badge status-badge--warning">${esc(I18n.t('pipeline.detail.sourceKeyNotSet'))}</span>`}`
            : esc(I18n.t('pipeline.keyIn.NONE'));
        const paging = h.paging && h.paging.kind && h.paging.kind !== 'NONE'
            ? esc(label('paging', h.paging.kind)) + (h.paging.size ? ' · ' + esc(I18n.t('pipeline.def.pageSize', h.paging.size)) : '') : '—';
        return kv(I18n.t('pipeline.def.url'), h.url ? `<code class="pipeline-pane__code">${esc((h.method || 'GET') + ' ' + h.url)}</code>` : '—')
            + kv(I18n.t('pipeline.def.auth'), key, I18n.t('pipeline.def.auth.tip'))
            + kv(I18n.t('pipeline.def.paging'), paging + (h.minIntervalMs ? ` <span class="settings-hint">${esc(I18n.t('pipeline.def.interval', h.minIntervalMs))}</span>` : '')
                + (h.windowCalls && h.windowSeconds ? ` <span class="settings-hint">${esc(I18n.t('pipeline.def.window', h.windowSeconds, h.windowCalls))}</span>` : '')
                + (h.callBudget ? ` <span class="settings-hint">${esc(I18n.t('pipeline.def.budget', h.callBudget))}</span>` : ''));
    }

    function columnsHtml(stream, sv) {
        const cols = (stream && stream.columns) || [];
        const rows = cols.map(c => {
            const type = (c.type || '') + (c.length ? '(' + c.length + ')' : c.precision ? '(' + c.precision + (c.scale != null ? ',' + c.scale : '') + ')' : '');
            const handling = c.handling || 'LOAD';
            const tone = { LOAD: 'neutral', NOT_LOADED: 'amber', ENCRYPTED: 'purple' }[handling];
            const enc = handling === 'ENCRYPTED' ? ` <span class="settings-hint">${esc(c.encryptionKeyName || '')}${c.gatewayDbSourceId != null ? ' · #' + esc(c.gatewayDbSourceId) : ''}</span>` : '';
            const widened = sv && sv.widened && sv.widened[c.name] ? ` <span class="status-badge status-badge--warning">${esc(I18n.t('pipeline.def.widened'))}</span>` : '';
            return `<tr><td><code>${esc(c.path || c.name)}</code></td><td><code>${esc(c.name)}</code>${widened}</td><td>${esc(type)}</td>
                <td><span class="pill pill--${tone}">${esc(label('handling', handling))}</span>${enc}</td></tr>`;
        }).join('');
        const added = sv && (sv.addedFields || []).length
            ? `<div class="alert alert--warning alert--compact pipeline-pane__alert">${esc(I18n.t('pipeline.def.added', sv.addedFields.join(', ')))}</div>` : '';
        const meta = [sv && sv.cursor ? I18n.t('pipeline.def.cursorNow', sv.cursor) : '',
            sv && (sv.generations || []).length ? I18n.t('pipeline.def.generations', sv.generations.length) : ''].filter(Boolean).join(' · ');
        const f = stream.file;
        const c = stream.constants;
        const origin = view.sourceKind === 'FILE'
            ? `<p class="settings-hint">${f && f.fileId ? esc(I18n.t('pipeline.def.file', f.name || f.fileId, f.bytes != null ? f.bytes : '—', (f.sha256 || '').slice(0, 12)))
                : esc(I18n.t('pipeline.def.fileNone'))}</p>`
            : view.sourceKind === 'TABLE' && c ? `<p class="settings-hint">${esc(I18n.t('pipeline.def.constants', (c.columns || []).length, (c.rows || []).length))}</p>` : '';
        return `${added}${meta ? `<p class="settings-hint">${esc(meta)}</p>` : ''}${origin}
            ${table(th('pipeline.col.sourcePath') + th('pipeline.col.targetColumn') + th('pipeline.col.type') + th('pipeline.col.handling'), rows)}
            <div class="pipeline-pane__row-actions">${button('handling', 'pipeline.action.handling', 'button--secondary', ` data-stream="${esc(stream.table)}"`)}</div>`;
    }

    function streamsHtml(def) {
        const defs = new Map((def.streams || []).map(s => [s.table, s]));
        const views = view.streams || [];
        const schema = view.targetSchema ? view.targetSchema + '.' : '';
        const rows = views.map(sv => {
            const keyCursor = [(sv.keyColumns || []).join(', '), sv.cursorColumn].filter(Boolean).join(' / ') || '—';
            const open = openStream === sv.table;
            return `<tr data-pl-stream="${esc(sv.table)}" aria-expanded="${open}" tabindex="0">
                <td><code>${esc(sv.table)}</code>${(sv.addedFields || []).length ? ` <span class="status-badge status-badge--warning">${esc(I18n.t('pipeline.def.addedShort'))}</span>` : ''}${
                    sv.adoptTable ? ` <span class="status-badge status-badge--neutral">${esc(I18n.t('pipeline.def.adopted'))}</span>` : ''}</td>
                <td class="cell-clip" title="${esc(schema + sv.table)}">${esc(schema + sv.table)}</td>
                <td><span class="pill pill--blue">${esc(label('syncMode', sv.syncMode))}</span></td>
                <td class="cell-clip" title="${esc(keyCursor)}">${esc(keyCursor)}</td>
                <td class="admin-table__num">${esc(sv.columnCount)}</td>
                <td class="admin-table__num">${sv.notLoadedCount || 0}</td>
                <td class="admin-table__num">${sv.encryptedCount || 0}</td>
            </tr>${open ? `<tr class="pipeline-pane__detail"><td colspan="7">${columnsHtml(defs.get(sv.table) || { table: sv.table }, sv)}</td></tr>` : ''}`;
        }).join('');
        if (!rows) return `<p class="pipeline-pane__empty">${esc(I18n.t('pipeline.def.noStreams'))}</p>`;
        return table(th('pipeline.col.stream') + th('pipeline.col.targetTable') + '<th>Sync Mode</th>' + th('pipeline.col.keyCursor')
            + th('pipeline.col.columns', 'admin-table__num') + th('pipeline.col.notLoaded', 'admin-table__num')
            + th('pipeline.col.encrypted', 'admin-table__num'), rows, { inert: false });
    }

    function checksHtml(def) {
        const rows = (def.streams || []).map(s => {
            const q = s.quarantineMaxCount != null || s.quarantineMaxPercent != null
                ? [s.quarantineMaxCount != null ? I18n.t('pipeline.def.records', s.quarantineMaxCount) : '',
                    s.quarantineMaxPercent != null ? s.quarantineMaxPercent + '%' : ''].filter(Boolean).join(' / ')
                : I18n.t('pipeline.def.zero');
            const slicing = [s.slicing].concat(s.alsoSlicing || []).filter(x => x && x.kind).map(x => label('slice', x.kind)
                + (x.days ? ' · ' + I18n.t('pipeline.def.days', x.days) : '')
                + (x.values ? ' · ' + I18n.t('pipeline.def.values', x.values.length) : '')
                + (x.valuesFrom ? ' · ' + I18n.t('pipeline.def.valuesFrom', x.valuesFrom.stream + '.'
                    + (x.valuesFrom.column || (x.valuesFrom.columns || []).join('+'))) : '')).join(' × ') || '—';
            return `<tr><td><code>${esc(s.table)}</code></td><td>${esc(q)}</td>
                <td>${s.rowDropLimitPercent != null ? esc(s.rowDropLimitPercent + '%') : '—'}</td>
                <td>${esc(label('policy', s.schemaChangePolicy || 'STOP'))}</td><td>${esc(slicing)}</td></tr>`;
        }).join('');
        const when = view.upstreamPipelineId != null
            ? esc(I18n.t('pipeline.next.afterUpstream', view.upstreamPipelineName || '#' + view.upstreamPipelineId))
            : view.scheduleCron ? `<code>${esc(view.scheduleCron)}</code> KST` : `<span class="settings-hint">${esc(I18n.t('pipeline.next.none'))}</span>`;
        return `<div class="kv-list pipeline-pane__kv">${kv(I18n.t('pipeline.field.when'), when)}
                ${kv(I18n.t('pipeline.col.freshness'), view.freshnessMinutes != null ? esc(minutesText(view.freshnessMinutes)) : '—')}</div>
            ${rows ? table(th('pipeline.col.stream') + `<th>${esc(I18n.t('pipeline.col.quarantineLimit'))}${infoTip(I18n.t('pipeline.def.quarantine.tip'))}</th>`
                + `<th>${esc(I18n.t('pipeline.col.rowDrop'))}${infoTip(I18n.t('pipeline.def.rowDrop.tip'))}</th>`
                + `<th>${esc(I18n.t('pipeline.col.policy'))}${infoTip(I18n.t('pipeline.def.policy.tip'))}</th>` + th('pipeline.col.slicing'), rows) : ''}`;
    }

    function definitionHtml() {
        const def = view.definition || {};
        const actions = button('preview', 'pipeline.action.preview') + button('edit', 'pipeline.action.edit', 'button--primary');
        return `${card(I18n.t('pipeline.def.source'), actions, `<div class="kv-list pipeline-pane__kv">${sourceRows(def)}</div>`,
                `<span class="pill pill--neutral">${esc(label('sourceKind', view.sourceKind))}</span>`)}
            ${card('Stream', '', streamsHtml(def), `<span class="pipeline-pane__count">${(view.streams || []).length}</span>`)}
            ${card(I18n.t('pipeline.def.whenChecks'), '', checksHtml(def))}
            <p class="settings-hint pipeline-pane__foot">${esc(I18n.t('pipeline.def.saveNote'))}</p>`;
    }

    // ── 3 실행 기록 ─────────────────────────────────────────────────────────

    function runsFilterHtml() {
        return `<div class="admin-filters pipeline-pane__filters">
            <span class="admin-filter-count"><strong data-pl-runs-total>${runs ? esc(runs.total) : '—'}</strong> ${esc(I18n.t('ops.count.total'))}</span>
            <div class="segmented segmented--sm segmented--wrap" role="group" aria-label="${esc(I18n.t('pipeline.col.result'))}">${RUN_STATES.map(s =>
                `<button type="button" class="segmented__option${s === runFilter.state ? ' segmented__option--active' : ''}" data-pl-run-state="${s}"
                    aria-pressed="${s === runFilter.state}">${esc(s ? label('state', s) : I18n.t('pipeline.filter.all'))}</button>`).join('')}</div>
            <label class="admin-filter-label" for="plRunFrom">${esc(I18n.t('pipeline.filter.period'))}</label>
            <input type="date" id="plRunFrom" class="admin-filter-input${runFilter.from ? ' admin-filter-input--set' : ''}" data-pl-run-from value="${esc(runFilter.from)}"
                   aria-label="${esc(I18n.t('pipeline.filter.from'))}">
            <span>~</span>
            <input type="date" class="admin-filter-input${runFilter.to ? ' admin-filter-input--set' : ''}" data-pl-run-to value="${esc(runFilter.to)}"
                   aria-label="${esc(I18n.t('pipeline.filter.to'))}">
            <div class="admin-filter-actions">
                <button type="button" class="button button--sm button--dark" data-pl-act="runs-reset">${esc(I18n.t('pipeline.filter.reset'))}</button>
            </div>
        </div>`;
    }

    function runDetailHtml(r) {
        const streams = (r.streams || []).map(s => `<tr>
            <td><code>${esc(s.table)}</code></td><td>${stateBadge(s.state)}</td>
            <td class="admin-table__num">${count(s.rowsFetched)}</td><td class="admin-table__num">${count(s.rowsLoaded)}</td>
            <td class="admin-table__num">${count(s.rowsQuarantined)}</td><td class="admin-table__num">${count(s.rowsFiltered)}</td>
            <td class="admin-table__num">${count(s.rowsRounded)}</td><td class="admin-table__num">${count(s.rowsNulled)}</td>
            <td class="cell-clip" title="${esc(s.cursorValue || '')}">${esc(s.cursorValue || '—')}</td>
            <td class="cell-wrap cell-wrap--min">${s.failureReason ? clipCell(s.failureReason) : ''}${s.slicesEmpty ? `<div class="settings-hint">${esc(I18n.t('pipeline.slicesEmpty', count(s.slicesEmpty)))}</div>` : ''}${s.errorId ? `<div class="settings-hint">${esc(I18n.t('pipeline.errorId', s.errorId))}</div>` : ''}</td>
            <td class="admin-table__actions">${r.replayable ? `<button type="button" class="button button--xs button--dark" data-pl-act="replay"
                data-run="${esc(r.id)}" data-stream="${esc(s.table)}">${esc(I18n.t('pipeline.action.replayStream'))}</button>` : ''}</td>
        </tr>`).join('');
        const failure = r.failureReason ? `<div class="alert alert--error alert--compact pipeline-pane__alert">${esc(r.failureReason)}${
            r.errorId ? ` <span class="settings-hint">${esc(I18n.t('pipeline.errorId', r.errorId))}</span>` : ''}</div>` : '';
        const replay = r.replayable ? `<div class="pipeline-pane__row-actions">${button('replay', 'pipeline.action.replay', 'button--secondary', ` data-run="${esc(r.id)}"`)}</div>`
            : `<p class="settings-hint">${esc(I18n.t('pipeline.run.notReplayable'))}</p>`;
        return `${failure}${streams ? table(th('pipeline.col.stream') + th('pipeline.col.result') + th('pipeline.col.fetched', 'admin-table__num')
            + th('pipeline.col.loaded', 'admin-table__num') + th('pipeline.col.quarantined', 'admin-table__num')
            + th('pipeline.col.filtered', 'admin-table__num') + th('pipeline.col.rounded', 'admin-table__num')
            + th('pipeline.col.nulled', 'admin-table__num') + '<th>cursor</th>'
            + th('pipeline.col.failure') + '<th class="admin-table__actions"></th>', streams) : ''}${replay}`;
    }

    function runsTableHtml() {
        if (!runs) return Loading.html();
        if (!runs.items.length) {
            const filtered = runFilter.state || runFilter.from || runFilter.to;
            return `<div class="admin-table-empty">${esc(I18n.t(filtered ? 'pipeline.runs.noMatch' : 'pipeline.detail.noRuns'))}</div>`;
        }
        const rows = runs.items.map(r => {
            const open = openRun === r.id;
            return `<tr data-pl-run="${esc(r.id)}" aria-expanded="${open}" tabindex="0">
                <td>${time(r.startedAt)}</td><td>${esc(duration(r))}</td><td>${stateBadge(r.state)}</td>
                <td class="admin-table__num">${count(r.rowsFetched)}</td><td class="admin-table__num">${count(r.rowsLoaded)}</td>
                <td class="admin-table__num">${count(r.rowsQuarantined)}</td><td class="admin-table__num">${count(r.rowsFiltered)}</td>
                <td class="cell-wrap cell-wrap--min">${startedBy(r, names())}</td>
            </tr>${open ? `<tr class="pipeline-pane__detail"><td colspan="8">${runDetailHtml(r)}</td></tr>` : ''}`;
        }).join('');
        const more = runs.items.length < runs.total
            ? `<div class="pipeline-pane__more"><button type="button" class="button button--sm button--dark" data-pl-act="runs-more">${
                esc(I18n.t('pipeline.runs.more', Math.min(RUN_PAGE, runs.total - runs.items.length)))}</button></div>` : '';
        return table(th('pipeline.col.started') + th('pipeline.col.duration') + th('pipeline.col.result')
            + th('pipeline.col.fetched', 'admin-table__num') + th('pipeline.col.loaded', 'admin-table__num')
            + th('pipeline.col.quarantined', 'admin-table__num') + th('pipeline.col.filtered', 'admin-table__num')
            + th('pipeline.col.trigger'), rows, { inert: false }) + more;
    }

    function runsQuery(page) {
        const p = new URLSearchParams({ page: String(page), size: String(RUN_PAGE) });
        if (runFilter.state) p.set('state', runFilter.state);
        if (runFilter.from) p.set('from', runFilter.from);
        if (runFilter.to) p.set('to', runFilter.to);
        return '/pipelines/' + id + '/runs?' + p.toString();
    }

    async function loadRuns(append) {
        const mine = seq;
        const page = append && runs ? runs.page + 1 : 0;
        const read = await guard(() => apiGet(runsQuery(page)), I18n.t('pipeline.runs.loadFailed'));
        if (mine !== seq) return false;
        if (read === undefined) {
            if (!runs) runs = { items: [], total: 0, page: 0, failed: true };
            return true;
        }
        runs = append && runs ? { ...read, items: runs.items.concat(read.items || []) } : { ...read, items: read.items || [] };
        return true;
    }

    async function showRuns(panel, refresh) {
        panel.innerHTML = runsFilterHtml() + `<div data-pl-runs>${runsTableHtml()}</div>`;
        wire(panel);
        if (!runs || refresh) {
            if (!await loadRuns(false)) return;
            panel.innerHTML = runsFilterHtml() + `<div data-pl-runs>${runs.failed ? Loading.failHtml() : runsTableHtml()}</div>`;
            wire(panel);
        }
    }

    // ── 4 격리된 행 ─────────────────────────────────────────────────────────

    async function showQuarantine(panel) {
        if (!quarantine.runs) {
            panel.innerHTML = Loading.html();
            const mine = seq;
            const read = await guard(() => apiGet('/pipelines/' + id + '/runs?size=50'), I18n.t('pipeline.runs.loadFailed'));
            if (mine !== seq) return;
            if (read === undefined) {
                panel.innerHTML = Loading.failHtml();
                return;
            }
            quarantine.runs = (read.items || []).filter(r => r.rowsQuarantined > 0);
            const first = quarantine.runs[0];
            quarantine.runId = first ? first.id : null;
            quarantine.stream = first ? firstQuarantinedStream(first) : '';
        }
        if (!quarantine.runs.length) {
            panel.innerHTML = `<div class="empty-state">${esc(I18n.t('pipeline.quarantine.none'))}</div>`;
            return;
        }
        // 읽기에 실패한 채로 탭에 돌아오면 다시 읽는다.
        if (quarantine.rows && quarantine.rows.failed) quarantine.rows = null;
        panel.innerHTML = quarantineHtml();
        wire(panel);
        if (quarantine.rows === null && !recordsRemoved(quarantineRun())) await loadQuarantine(panel);
    }

    function firstQuarantinedStream(r) {
        const hit = (r.streams || []).filter(s => s.rowsQuarantined > 0);
        return hit.length === 1 ? hit[0].table : '';
    }

    function quarantineRun() {
        return quarantine.runs.find(r => r.id === quarantine.runId) || quarantine.runs[0];
    }

    // 격리 레코드는 원본과 함께 지워진다 — 다시 실을 수 없게 된 끝난 실행에는 읽을 것이 없다. replay 실행은 원본을 남기지
    // 않으니 replayable 이 늘 false 지만 제 격리 레코드는 남는다.
    function recordsRemoved(r) {
        return !r.replayable && r.replayOfRunId == null && r.state !== 'WAITING' && r.state !== 'RUNNING';
    }

    function quarantineHtml() {
        const run = quarantineRun();
        const streams = (run.streams || []).filter(s => s.rowsQuarantined > 0);
        const runOptions = quarantine.runs.map(r => `<option value="${esc(r.id)}"${r.id === run.id ? ' selected' : ''}>${
            esc(TimeText.text(r.startedAt) + ' · ' + I18n.t('pipeline.rowsQuarantined', count(r.rowsQuarantined)))}</option>`).join('');
        const streamOptions = `<option value="">${esc(I18n.t('pipeline.quarantine.allStreams'))}</option>` + streams.map(s =>
            `<option value="${esc(s.table)}"${s.table === quarantine.stream ? ' selected' : ''}>${esc(s.table + ' · ' + count(s.rowsQuarantined))}</option>`).join('');
        const canReplay = run.replayable && !!quarantine.stream;
        const rows = quarantine.rows === null ? '' : quarantine.rows.map(x => `<tr>
            <td><code>${esc(x.streamTable)}</code></td>
            <td>${x.column ? `<code>${esc(x.column)}</code>` : '—'}</td>
            <td class="admin-table__num">${esc(I18n.t('pipeline.quarantine.position', x.page, x.recordNo))}</td>
            <td class="cell-wrap cell-wrap--min">${clipCell(x.reason || '')}</td>
            <td class="cell-fill" title="${esc(x.record || '')}">${unread(x, 'record') ? '—' : `<code>${esc(x.record || '')}</code>`}</td>
        </tr>`).join('');
        const removed = recordsRemoved(run);
        const body = removed ? `<div class="admin-table-empty">${esc(I18n.t('pipeline.quarantine.removed'))}</div>`
            : quarantine.rows === null ? Loading.html()
            : quarantine.rows.failed ? Loading.failHtml()
            : quarantine.rows.length ? table(th('pipeline.col.stream') + th('pipeline.col.column') + th('pipeline.col.position', 'admin-table__num')
                + th('pipeline.col.reason') + `<th>${esc(I18n.t('pipeline.col.raw'))}${infoTip(I18n.t('pipeline.quarantine.raw.tip'))}</th>`, rows)
            : `<div class="admin-table-empty">${esc(I18n.t('pipeline.quarantine.empty'))}</div>`;
        const counted = quarantine.stream ? (streams.find(s => s.table === quarantine.stream) || {}).rowsQuarantined : run.rowsQuarantined;
        const shown = removed || !quarantine.rows || quarantine.rows.failed ? null : quarantine.rows.length;
        // 한 번에 읽는 수에 닿았으면 모자란 것이 배포의 보관 한도 때문인지 알 수 없다 — 처음 몇 개만 보인다고만 한다.
        const note = shown === null ? ''
            : shown >= QUARANTINE_READ ? I18n.t('pipeline.quarantine.firstOnly', count(shown))
            : shown < counted ? I18n.t('pipeline.quarantine.bounded') : '';
        const kept = note ? `<p class="settings-hint">${esc(note)}</p>` : '';
        return `<div class="admin-filters pipeline-pane__filters">
                <label class="admin-filter-label" for="plQRun">${esc(I18n.t('pipeline.quarantine.run'))}</label>
                <select id="plQRun" class="admin-filter-input" data-pl-q-run>${runOptions}</select>
                <select class="admin-filter-input${quarantine.stream ? ' admin-filter-input--set' : ''}" data-pl-q-stream aria-label="Stream">${streamOptions}</select>
                <div class="admin-filter-actions">
                    <button type="button" class="button button--sm button--primary" data-pl-act="reexpand"${canReplay ? '' : ' disabled'}
                        data-tooltip="${esc(I18n.t(canReplay ? 'pipeline.quarantine.reexpand.tip' : run.replayable ? 'pipeline.quarantine.pickStream' : 'pipeline.run.notReplayable'))}">${
                        esc(I18n.t('pipeline.action.reexpand'))}</button>
                </div>
            </div>${kept}${body}`;
    }

    async function loadQuarantine(panel) {
        const mine = seq;
        const path = '/pipelines/' + id + '/runs/' + quarantine.runId + '/quarantine' + (quarantine.stream ? '?stream=' + encodeURIComponent(quarantine.stream) : '');
        const read = await guard(() => apiGet(path), I18n.t('pipeline.quarantine.loadFailed'));
        if (mine !== seq) return;
        quarantine.rows = read === undefined ? Object.assign([], { failed: true }) : read || [];
        panel.innerHTML = quarantineHtml();
        wire(panel);
    }

    // ── 5 만든 것 ───────────────────────────────────────────────────────────

    function objectState(o) {
        if (o.present === true) return `<span class="status-badge status-badge--success">${esc(I18n.t('pipeline.object.present'))}</span>`;
        if (o.present === false) return `<span class="status-badge status-badge--warning">${esc(I18n.t('pipeline.object.missing'))}</span>`;
        return `<span class="status-badge status-badge--neutral">${esc(I18n.t('pipeline.object.unread'))}</span>`;
    }

    function objectsHtml() {
        if (objects === null) return Loading.html();
        if (objects.failed) return Loading.failHtml();
        if (!objects.length) return `<div class="empty-state">${esc(I18n.t('pipeline.detail.noObjects'))}</div>`;
        const revertable = new Set((view.streams || []).filter(s => (s.generations || []).length).map(s => s.table));
        const rows = objects.map(o => {
            const name = [o.schemaName, o.objectName].filter(Boolean).join('.');
            const generation = o.setAsideAt ? `<div class="settings-hint">${esc(I18n.t('pipeline.object.generation'))} · ${time(o.setAsideAt)}</div>` : '';
            const main = o.kind === 'TABLE' && !o.setAsideAt && o.streamTable && o.objectName === o.streamTable;
            const acts = [];
            if (main && revertable.has(o.streamTable)) {
                acts.push(`<button type="button" class="button button--xs button--dark" data-pl-act="revert" data-stream="${esc(o.streamTable)}">${esc(I18n.t('pipeline.action.revert'))}</button>`);
            }
            if (o.present === false) {
                acts.push(`<button type="button" class="button button--xs button--dark" data-pl-act="remove" data-object="${esc(o.id)}">${esc(I18n.t('pipeline.action.remove'))}</button>`);
            } else {
                if (o.kind === 'TABLE' && !o.setAsideAt) {
                    acts.push(`<button type="button" class="button button--xs button--dark" data-pl-act="release" data-object="${esc(o.id)}">${esc(I18n.t('pipeline.action.release'))}</button>`);
                }
                acts.push(`<button type="button" class="button button--xs button--danger" data-pl-act="drop" data-object="${esc(o.id)}">${esc(I18n.t('pipeline.action.drop'))}</button>`);
            }
            return `<tr>
                <td><span class="pill pill--${o.kind === 'SCHEMA' ? 'indigo' : 'blue'}">${esc(label('kind', o.kind))}</span></td>
                <td class="cell-wrap cell-wrap--min">${clipCell(name)}${generation}</td>
                <td class="cell-clip" title="${esc(o.dbSourceName || '')}">${esc(o.dbSourceName || '#' + o.dbSourceId)}</td>
                <td>${o.streamTable ? `<code>${esc(o.streamTable)}</code>` : '—'}</td>
                <td>${objectState(o)}</td>
                <td class="admin-table__num">${count(o.rowCount)}</td>
                <td>${time(o.lastLoadAt)}</td>
                <td class="admin-table__actions">${acts.join(' ')}</td>
            </tr>`;
        }).join('');
        return table(th('ops.type') + th('pipeline.col.object') + '<th>DB Source</th>' + th('pipeline.col.stream') + th('ops.status')
            + th('pipeline.col.rowCount', 'admin-table__num') + th('pipeline.col.lastLoad') + '<th class="admin-table__actions"></th>', rows);
    }

    async function showObjects(panel, refresh) {
        const head = `<div class="admin-filters pipeline-pane__filters">
            <span class="admin-filter-count"><strong>${objects && !objects.failed ? objects.length : '—'}</strong> ${esc(I18n.t('ops.count.total'))}</span>
            ${infoTip(I18n.t('pipeline.objects.help'))}
            <div class="admin-filter-actions">
                <button type="button" class="button button--sm button--dark button--square" data-pl-act="objects-refresh" aria-label="${esc(I18n.t('ops.refresh'))}"
                    data-tooltip="${esc(I18n.t('ops.refresh'))}" data-tooltip-pos="bottom">${REFRESH}</button>
            </div></div>`;
        panel.innerHTML = head + objectsHtml();
        wire(panel);
        if (objects === null || refresh) {
            const mine = seq;
            const read = await guard(() => apiGet('/pipelines/objects'), I18n.t('pipeline.objects.loadFailed'));
            if (mine !== seq) return;
            if (read === undefined) {
                objects = Object.assign([], { failed: true });
            } else {
                objects = (read || []).filter(o => o.pipelineId === id);
            }
            await showObjects(panel, false);
        }
    }

    // ── 누름 ────────────────────────────────────────────────────────────────

    function wire(panel) {
        const more = panel.querySelector('[data-pl-more]');
        if (more) bindMenu(more);
        panel.querySelectorAll('[data-pl-act]').forEach(btn => btn.addEventListener('click', ev => {
            ev.stopPropagation();
            act(btn, btn.getAttribute('data-pl-act'));
        }));
        panel.querySelectorAll('[data-pl-stream]').forEach(tr => {
            const toggle = () => {
                openStream = openStream === tr.getAttribute('data-pl-stream') ? null : tr.getAttribute('data-pl-stream');
                show('definition');
            };
            tr.addEventListener('click', toggle);
            tr.addEventListener('keydown', ev => { if (ev.key === 'Enter' || ev.key === ' ') { ev.preventDefault(); toggle(); } });
        });
        panel.querySelectorAll('[data-pl-run]').forEach(tr => {
            const toggle = () => {
                const runId = Number(tr.getAttribute('data-pl-run'));
                openRun = openRun === runId ? null : runId;
                const box = panel.querySelector('[data-pl-runs]');
                box.innerHTML = runsTableHtml();
                wire(box);
            };
            tr.addEventListener('click', toggle);
            tr.addEventListener('keydown', ev => { if (ev.key === 'Enter' || ev.key === ' ') { ev.preventDefault(); toggle(); } });
        });
        panel.querySelectorAll('[data-pl-run-state]').forEach(b => b.addEventListener('click', () => {
            runFilter.state = b.getAttribute('data-pl-run-state');
            openRun = null;
            showRuns(panel, true);
        }));
        const from = panel.querySelector('[data-pl-run-from]');
        const to = panel.querySelector('[data-pl-run-to]');
        [from, to].forEach(input => input && input.addEventListener('change', () => {
            runFilter.from = from.value;
            runFilter.to = to.value;
            openRun = null;
            showRuns(panel, true);
        }));
        const qRun = panel.querySelector('[data-pl-q-run]');
        if (qRun) qRun.addEventListener('change', () => {
            quarantine.runId = Number(qRun.value);
            quarantine.stream = firstQuarantinedStream(quarantine.runs.find(r => r.id === quarantine.runId) || {});
            quarantine.rows = null;
            showQuarantine(panel);
        });
        const qStream = panel.querySelector('[data-pl-q-stream]');
        if (qStream) qStream.addEventListener('change', () => {
            quarantine.stream = qStream.value;
            quarantine.rows = null;
            showQuarantine(panel);
        });
    }

    async function act(btn, action) {
        if (action.startsWith('tab:')) return openTab(action.slice(4));
        if (action === 'run') return Loading.button(btn, press('/run', 'pipeline.run.failed', r => I18n.t('pipeline.run.started', r && r.runId != null ? r.runId : '')));
        if (action === 'pause' || action === 'resume') return Loading.button(btn, toggle(action === 'resume'));
        if (action === 'delete') return remove();
        if (action === 'reset') { if (await reset(view)) await reload(); return undefined; }
        if (action === 'backfill') { if (await backfill(view)) await reload(); return undefined; }
        if (action === 'revert') { if (await revert(view, btn.getAttribute('data-stream'))) { objects = null; await reload(); } return undefined; }
        if (action === 'edit') { if (await openDefinitionForm({ view, pipelines: pipelines() })) await reload(); return undefined; }
        if (action === 'handling') { if (await openHandlingForm({ view, table: btn.getAttribute('data-stream') })) await reload(); return undefined; }
        if (action === 'preview') return Loading.button(btn, guard(() => previewSource({ pipelineId: view.id, definition: currentDocument(view) }), I18n.t('pipeline.preview.failed')));
        if (action === 'replay') return replay(btn.getAttribute('data-run'), btn.getAttribute('data-stream'));
        if (action === 'reexpand') return replay(String(quarantine.runId), quarantine.stream);
        if (action === 'runs-more') return Loading.button(btn, (async () => {
            if (await loadRuns(true)) {
                const box = q('[data-pl-runs]');
                box.innerHTML = runsTableHtml();
                wire(box);
            }
        })());
        if (action === 'runs-reset') {
            runFilter = { state: '', from: '', to: '' };
            openRun = null;
            return showRuns(q('[data-pl-panel="runs"]'), true);
        }
        if (action === 'objects-refresh') return showObjects(q('[data-pl-panel="objects"]'), true);
        if (action === 'drop') return drop(Number(btn.getAttribute('data-object')));
        if (action === 'remove') return removeObject(Number(btn.getAttribute('data-object')));
        if (action === 'release') return releaseObject(Number(btn.getAttribute('data-object')));
        return undefined;
    }

    async function press(path, failKey, doneText) {
        const r = await guard(() => apiPost('/pipelines/' + id + path), I18n.t(failKey));
        if (r === undefined) return;
        notify(doneText(r), 'success');
        runs = null;
        await reload();
    }

    async function toggle(on) {
        if (await guard(() => apiPost('/pipelines/' + id + '/enabled?enabled=' + on), I18n.t('pipeline.toggle.failed')) === undefined) return;
        notify(I18n.t(on ? 'pipeline.resume.done' : 'pipeline.pause.done'), 'success');
        await reload();
    }

    async function remove() {
        if (!await confirmAction(I18n.t('pipeline.delete.confirm', view.name), { danger: true, confirmLabel: I18n.t('pipeline.action.delete') })) return;
        if (await guard(() => apiPost('/pipelines/' + id + '/delete'), I18n.t('pipeline.delete.failed')) === undefined) return;
        notify(I18n.t('pipeline.delete.done'), 'success');
        onGone(id);
    }

    async function replay(runId, stream) {
        const message = stream ? I18n.t('pipeline.replay.confirmStream', stream, runId) : I18n.t('pipeline.replay.confirm', runId);
        if (!await confirmAction(message, { confirmLabel: I18n.t('pipeline.action.replay') })) return;
        const r = await guard(() => apiPost('/pipelines/' + id + '/runs/' + runId + '/replay', { stream: stream || null }), I18n.t('pipeline.replay.failed'));
        if (r === undefined) return;
        notify(I18n.t('pipeline.run.started', r && r.runId != null ? r.runId : ''), 'success');
        runs = null;
        quarantine = { runs: null, runId: null, stream: '', rows: null };
        await reload();
    }

    async function drop(objectId) {
        const o = (objects || []).find(x => x.id === objectId);
        const name = o ? [o.schemaName, o.objectName].filter(Boolean).join('.') : '#' + objectId;
        if (!await confirmAction(I18n.t('pipeline.drop.confirm', name), { danger: true, confirmLabel: I18n.t('pipeline.action.drop') })) return;
        if (await guard(() => apiPost('/pipelines/objects/' + objectId + '/delete'), I18n.t('pipeline.drop.failed')) === undefined) return;
        notify(I18n.t('pipeline.drop.done'), 'success');
        objects = null;
        await showObjects(q('[data-pl-panel="objects"]'), true);
    }

    async function removeObject(objectId) {
        if (await guard(() => apiPost('/pipelines/objects/' + objectId + '/remove'), I18n.t('pipeline.remove.failed')) === undefined) return;
        notify(I18n.t('pipeline.remove.done'), 'success');
        objects = null;
        await showObjects(q('[data-pl-panel="objects"]'), true);
    }

    // 놓아주기 — 목록에서만 빼고 테이블과 데이터는 대상에 남긴다. 그 테이블을 싣는 Stream 이 있으면 quvi-data 가 거절한다.
    async function releaseObject(objectId) {
        const o = (objects || []).find(x => x.id === objectId);
        const name = o ? [o.schemaName, o.objectName].filter(Boolean).join('.') : '#' + objectId;
        if (!await confirmAction(I18n.t('pipeline.release.confirm', name), { confirmLabel: I18n.t('pipeline.action.release') })) return;
        if (await guard(() => apiPost('/pipelines/objects/' + objectId + '/release'), I18n.t('pipeline.release.failed')) === undefined) return;
        notify(I18n.t('pipeline.release.done'), 'success');
        objects = null;
        await showObjects(q('[data-pl-panel="objects"]'), true);
    }

    return { render, reload };
}
