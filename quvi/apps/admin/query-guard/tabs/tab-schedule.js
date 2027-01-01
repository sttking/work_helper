/**
 * Query Guard Schedule 탭 — 야간 사이클 카드(현재/지난: DB Source 별 이번 밤 + 접힌 단계 기록) + 단계 상세 + 사이클 단위 실행 이력.
 * 이력에서 고른 사이클은 주소(?tab=schedule&run=<runId>)에 산다 — 그날의 사이클을 남에게 가리킬 수 있다.
 */
import { fetchJson, escapeHtml } from '../core/query-guard-helpers.js';
import { renderStepMetricsChips } from '../shared/query-guard-step-metrics.js';
import { textModal, instantOf, clipCell } from '../../shared/ops-common.js';
import { loadConnectionLabels, connectionName, connectionOutOfView, connectionDbType } from '../core/query-guard-connection.js';
import { S, go, href, onScreen } from '../core/query-guard-nav.js';

function cyclePillClass(status) {
    const s = String(status || '').toLowerCase();
    const color = s === 'running' ? 'blue'
                : s === 'paused' ? 'amber'
                : s === 'partial' ? 'amber'
                : s === 'success' ? 'green'
                : s === 'failed' ? 'red'
                : 'neutral';
    return 'pill pill--' + color + ' pill--rounded';
}

let schedulePollHandle = null;
// 마지막으로 받은 /schedule 의 사이클이 진행 중이었는가 — 끝난 것을 처음 본 조회가 이력을 다시 읽는다.
let scheduleWasLive = false;
// 카드가 지금 무엇을 보여주는가. null = 현재(진행 중이거나 가장 최근) 사이클, 값 = 그 runId 의 지난 사이클.
let selectedRunId = null;
// /schedule 의 스케줄 메타(enabled·startTime·endTime) — 지난 사이클을 그릴 때 요약 문구가 다시 쓴다.
let scheduleMeta = {};
// 마지막으로 /schedule 을 받아 그린 시각 — 그 뒤 조회가 실패하면 카드가 언제 것인지 이것으로 적는다.
let lastRefreshAt = null;
// 단계 상세가 쓰는 step row 원본. 사이클 하나당 한 번만 당긴다.
let stepRowsCache = { runId: null, rows: null };
// 사람이 단계 기록을 직접 열거나 접은 사이클과 그 상태 — 폴링이 다시 그려도 그 손을 되돌리지 않는다.
let stepFoldChoice = { runId: null, open: false };

// quvi QueryGuardScheduleService.STEP_NAMES 와 순서까지 일치해야 한다 — 타임라인의 단계 번호와
// "다음 단계"가 이 배열의 인덱스로 계산되므로, 서버에 없는 이름이 섞이면 번호가 어긋난다.
const STEP_NAMES = ['revalidate', 'promote_candidate', 'tune_blocked', 'resync_pool', 'purge'];
// 단계는 화면의 말로 부르고, 로그·DB·API 와 되짚을 서버 이름은 tooltip 에 설명과 함께 둔다.
const STEP_SHORT = {
    revalidate:        I18n.t('query_guard.schedule.stepShort.revalidate'),
    promote_candidate: I18n.t('query_guard.schedule.stepShort.promoteCandidate'),
    tune_blocked:      I18n.t('query_guard.schedule.stepShort.tuneBlocked'),
    resync_pool:       I18n.t('query_guard.schedule.stepShort.resyncPool'),
    purge:             I18n.t('query_guard.schedule.stepShort.purge'),
};
const STEP_DESC = {
    revalidate:        I18n.t('query_guard.schedule.step.revalidate'),
    promote_candidate: I18n.t('query_guard.schedule.step.promoteCandidate'),
    tune_blocked:      I18n.t('query_guard.schedule.step.tuneBlocked'),
    resync_pool:       I18n.t('query_guard.schedule.step.resyncPool'),
    purge:             I18n.t('query_guard.schedule.step.purge'),
};
const STATUS_ICONS = {
    RUNNING:  '▶',
    PAUSED:   '⏸',
    SUCCESS:  '✓',
    FAILED:   '✗',
    PENDING:  '·',
    IDLE:     '·',
    DISABLED: '—',
    PARTIAL:  '◐',
};

/**
 * PARTIAL 만 서버 status 가 아니라 판정값이다("기록된 단계는 다 끝났지만 모든 단계를 다 돌지 않았다").
 * 나머지는 DB 값 그대로 — 화면의 말이 로그·DB 와 같아야 되짚을 수 있다.
 */
function cycleStatusLabel(status) {
    return status === 'PARTIAL' ? I18n.t('query_guard.schedule.partial') : (status || '');
}

/** status 를 cycle row 가 아니라 단계 기록에서 판정했으면 그렇다고 붙인다. */
function statusTitle(derived) {
    return derived ? ' title="' + escapeHtml(I18n.t('query_guard.schedule.derivedTitle')) + '"' : '';
}

export async function loadSchedule() {
    try {
        // 단계 metrics 는 연결별로 갈리므로 그리기 전에 라벨을 확보한다(캐시라 첫 호출만 나간다).
        await loadConnectionLabels();
        const data = await fetchJson('/api/query-guard/schedule');
        scheduleMeta = data;
        lastRefreshAt = new Date();
        // 지난 사이클을 보는 중이면 카드를 뺏지 않는다 — 폴링/탭 복귀가 선택을 지우면 상세를 읽는 중에 화면이 튄다.
        if (selectedRunId == null) renderCycleCard(data.currentCycle, data, false);
        const summaryEl = document.getElementById('sch-cycle-summary');
        if (summaryEl) summaryEl.dataset.live = '1';
        // 끝난 것을 본 이 조회가 폴링을 멈추므로 이력을 고칠 차례가 더 오지 않는다 — 지난 사이클을 보는 사이 끝났거나, 같은 폴링의
        // 이력 조회가 사이클이 닫히기 직전에 나갔으면 이력 첫 행이 RUNNING 으로 굳는다.
        const live = isLiveSchedule(data);
        if (scheduleWasLive && !live) loadCycleHistory();
        scheduleWasLive = live;
        schedulePoll(data);
    } catch (e) {
        console.error('[Query Guard] schedule failed', e);
        const summaryEl = document.getElementById('sch-cycle-summary');
        if (summaryEl && !summaryEl.dataset.live) {
            summaryEl.textContent = I18n.t('query_guard.schedule.lookupFailed', e.message);
            // 카드를 한 번도 그리지 못했다 — 읽는 동안 잡아 둔 자리와 Loading 줄을 걷는다(실패 문구는 머리 줄이 말한다).
            const card = document.getElementById('sch-cycle-card');
            if (card && selectedRunId == null) {
                releaseCycleLoading(card);
                const box = document.getElementById('sch-night');
                if (box) box.hidden = true;
            }
        } else if (summaryEl && selectedRunId == null) {
            // 카드는 마지막 응답 그대로 남는다 — RUNNING 과 경과 시간이 지금 것처럼 읽히지 않게 언제 것인지 적는다.
            summaryEl.textContent = I18n.t('query_guard.schedule.refreshFailed', fmtTime(lastRefreshAt), e.message);
        }
        // pollTick 이 handle 을 비우고 불렀다 — 여기서 다시 예약하지 않으면 일시 오류 한 번에 폴링이 영구히 멈춘다.
        // 마지막으로 받은 사이클이 진행 중이었을 때만 잰다(schedulePoll 이 판정).
        schedulePoll(scheduleMeta);
    }
}

const POLL_INTERVAL_MS = 10000;

function schedulePoll(data) {
    if (schedulePollHandle) {
        clearTimeout(schedulePollHandle);
        schedulePollHandle = null;
    }
    if (selectedRunId != null) return; // 지난 사이클은 변하지 않는다
    if (!isLiveSchedule(data)) return;
    schedulePollHandle = setTimeout(pollTick, POLL_INTERVAL_MS);
}

function isLiveSchedule(data) {
    const cycle = data.currentCycle;
    return !!(data.isRunning || (cycle && cycle.cycleStatus === 'RUNNING'));
}

/**
 * ⛔ 화면이 안 보인다고 여기서 그냥 return 하지 말 것 — 타이머가 재예약되지 않아 폴링이 <b>영구히</b>
 * 죽는다. 한 단계가 수 분씩 걸리는데, 그 사이 브라우저 탭을 잠깐만 옮겨도 카드가 "진행 중" 인 채로
 * 굳어 실패한 것처럼 보인다(야자 탭 전환만으로는 복구되지 않는다).
 * 보이지 않을 때는 요청만 건너뛰고 다시 잰다.
 */
function pollTick() {
    schedulePollHandle = null;
    const visible = S.tab === 'schedule' && !document.hidden && onScreen();
    if (visible) {
        loadSchedule(); // 살아 있으면 loadSchedule 이 schedulePoll 로 다시 예약한다
        loadCycleHistory();
        return;
    }
    schedulePollHandle = setTimeout(pollTick, POLL_INTERVAL_MS);
}

function renderCycleCard(cycle, data, historical) {
    const card = document.getElementById('sch-cycle-card');
    if (!card) return;
    releaseCycleLoading(card);

    const enabled = data && data.enabled;
    if (!cycle) {
        cycle = {
            cycleStatus: enabled ? 'IDLE' : 'DISABLED',
            steps: STEP_NAMES.map(function (n) { return { name: n, status: 'PENDING' }; }),
            currentStep: null,
            runId: null,
            startedAt: null,
            endedAt: null,
        };
    }
    const cs = cycle.cycleStatus || 'PENDING';
    const steps = cycle.steps || [];
    const isLiveCycle = cs === 'RUNNING' || cs === 'PAUSED';
    const nights = collectNights(steps, isLiveCycle);
    const unmeasured = nights.filter(function (n) { return n.unmeasured; }).length;
    // 단계가 다 SUCCESS 여도 DB Source 가 멈췄으면 그 밤은 성공이 아니다 — 초록 SUCCESS 가 운영자를 지나쳐 보내지 않게 고쳐 부른다.
    const partlyMeasured = cs === 'SUCCESS' && unmeasured > 0;

    const statusEl = document.getElementById('sch-cycle-status');
    if (statusEl) {
        statusEl.hidden = false;
        statusEl.textContent = partlyMeasured ? I18n.t('query_guard.schedule.partlyMeasured') : cycleStatusLabel(cs);
        statusEl.className = cyclePillClass(partlyMeasured ? 'PARTIAL' : cs);
        if (partlyMeasured) {
            statusEl.title = I18n.t('query_guard.schedule.partlyMeasuredTitle', cs);
        } else if (cycle.statusDerived) {
            statusEl.title = I18n.t('query_guard.schedule.derivedTitle');
        } else {
            statusEl.removeAttribute('title');
        }
    }
    const runIdEl = document.getElementById('sch-cycle-runid');
    if (runIdEl) {
        runIdEl.textContent = cycle.runId ? ('runId=' + String(cycle.runId).slice(0, 8) + '...') : '';
    }
    const summaryEl = document.getElementById('sch-cycle-summary');
    if (summaryEl) {
        const base = buildCycleSummary(cs, cycle, data || {}, historical);
        summaryEl.textContent = unmeasured > 0
            ? I18n.t('query_guard.schedule.summary.unmeasured', nights.length, unmeasured) + ' · ' + base
            : base;
    }
    renderCycleScope(historical, cycle);
    renderNights(nights, !!cycle.runId);
    renderStepFold(cycle, steps, cs, isLiveCycle);
    if (!historical) rememberCardHeight(card);
}

// 지난 화면에서 다 읽은 카드의 높이. 첫 읽기 동안 카드가 그 높이를 미리 잡는다 — 비어 섰다가 이번 밤 표가 들어서며
// 커지면 그 아래 실행 이력이 밀려 내려가 누르려던 행이 다른 행이 된다.
const CARD_HEIGHT_KEY = 'quvi.queryGuard.scheduleCardHeight';

// 첫 응답 전에는 아무 상태도 단정하지 않는다 — enabled 를 모르는 채 renderCycleCard 를 부르면
// DISABLED·설정 경고·PENDING 다섯이 응답까지 거짓으로 선다. 첫 응답이나 실패 문구가 이 자리를 덮는다.
function renderCycleLoading() {
    const statusEl = document.getElementById('sch-cycle-status');
    if (statusEl) statusEl.hidden = true;
    const summaryEl = document.getElementById('sch-cycle-summary');
    if (summaryEl) summaryEl.textContent = '';
    const fold = document.getElementById('sch-step-fold');
    if (fold) fold.hidden = true;
    const empty = document.getElementById('sch-night-empty');
    if (empty) empty.hidden = true;
    const box = document.getElementById('sch-night');
    const tbody = document.getElementById('sch-night-tbody');
    if (box && tbody) {
        box.hidden = false;
        tbody.innerHTML = Loading.rowHtml(4);
    }
    const card = document.getElementById('sch-cycle-card');
    if (!card) return;
    let remembered = 0;
    try { remembered = Number(localStorage.getItem(CARD_HEIGHT_KEY)) || 0; } catch (e) { /* 못 읽으면 기본 높이를 잡는다 */ }
    if (remembered > 0) card.style.setProperty('--query-guard-cycle-card-height', remembered + 'px');
    card.classList.add('query-guard__cycle-card--loading');
}

function releaseCycleLoading(card) {
    if (!card.classList.contains('query-guard__cycle-card--loading')) return;
    card.classList.remove('query-guard__cycle-card--loading');
    card.style.removeProperty('--query-guard-cycle-card-height');
}

function rememberCardHeight(card) {
    const height = Math.round(card.getBoundingClientRect().height);
    if (height <= 0) return;   // 다른 탭이 서 있어 판이 감춰졌다
    try { localStorage.setItem(CARD_HEIGHT_KEY, String(height)); } catch (e) { /* 저장 못 해도 지금 화면은 그대로 선다 */ }
}

// ── DB Source 별 이번 밤 ────────────────────────────────────────────────────────

function parseMetricRows(metricsJson) {
    if (!metricsJson) return [];
    try {
        const parsed = JSON.parse(metricsJson);
        return Array.isArray(parsed) ? parsed : [parsed];
    } catch (e) {
        return [];   // 원문은 단계 상세가 보인다
    }
}

const NIGHT_RANK = { error: 0, warning: 1, neutral: 2, success: 3 };

/**
 * 단계별 metrics 를 DB Source 하나당 한 줄로 접는다. 모양은 quvi QueryGuardScheduleService 가 단계마다 쓰는
 * 연결별 행 그대로다(dbConnectionId 없는 purge 행은 전역이라 빠진다). 문제 있는 DB Source 가 앞에 선다.
 */
function collectNights(steps, isLiveCycle) {
    const byId = new Map();
    steps.forEach(function (s) {
        parseMetricRows(s.metricsJson).forEach(function (m) {
            if (!m || typeof m !== 'object' || m.dbConnectionId == null) return;
            const id = String(m.dbConnectionId);
            let n = byId.get(id);
            if (!n) {
                n = { id: id, demoted: null, promoted: null, measured: null, skipped: 0, tuning: null,
                      resynced: false, resyncError: null, halt: null, unsupported: null, error: null, seen: {} };
                byId.set(id, n);
            }
            n.seen[s.name] = true;
            if (m.demoted != null) n.demoted = m.demoted;
            if (m.promoted != null) n.promoted = m.promoted;
            if (m.measured != null) n.measured = (n.measured || 0) + m.measured;
            if (m.skipped) n.skipped += m.skipped;
            if (m.tuningAttempts != null) n.tuning = m.tuningAttempts;
            if (m.poolResynced) n.resynced = true;
            if (m.haltReason && !n.halt) n.halt = m.haltReason;
            if (m.unsupportedReason && !n.unsupported) n.unsupported = m.unsupportedReason;
            if (m.error) {
                if (s.name === 'resync_pool') n.resyncError = m.error;
                else if (!n.error) n.error = m.error;
            }
        });
    });
    const nights = Array.from(byId.values());
    nights.forEach(function (n) {
        n.state = nightState(n, isLiveCycle);
        n.unmeasured = !!(n.error || n.halt || n.unsupported || n.skipped > 0);
        n.label = connectionName(n.id);
    });
    nights.sort(function (a, b) {
        return (NIGHT_RANK[a.state.kind] - NIGHT_RANK[b.state.kind]) || a.label.localeCompare(b.label) || (Number(a.id) - Number(b.id));
    });
    return nights;
}

// 순서가 곧 우선순위다 — 한 DB Source 에 여럿이 겹치면 사람이 먼저 손볼 것 하나만 말한다.
function nightState(n, isLiveCycle) {
    const t = function (k, ...args) { return I18n.t('query_guard.schedule.night.state.' + k, ...args); };
    if (n.error) return { kind: 'error', label: t('error'), reason: n.error };
    if (n.resyncError) return { kind: 'error', label: t('error'), reason: n.resyncError };
    if (n.halt) return { kind: 'warning', label: t('halted'), reason: n.halt, next: 'operator' };
    if (n.unsupported) return { kind: 'warning', label: t('unsupported'), reason: n.unsupported };
    // 실측 못 한 건의 사유는 단계 기록에 남지 않는다(건수뿐) — 사유 줄 없이 건수만 말한다.
    // groupLabel 은 DB Source 를 세는 묶음 줄용이다 — SQL 건수가 라벨에 섞이면 건수마다 다른 칩이 되어 합이 어긋난다.
    if (n.skipped > 0) return { kind: 'warning', label: t('skipped', n.skipped), groupLabel: I18n.t('query_guard.metrics.skipped') };
    if (isLiveCycle && !n.seen.promote_candidate) return { kind: 'neutral', label: t('pending') };
    if (n.measured > 0) return { kind: 'success', label: t('measured') };
    return { kind: 'neutral', label: t('nothing') };
}

// 단계 row 는 DB Source 하나가 멈추거나 재지 못해도 SUCCESS 로 끝난다 — 그 단계를 초록 ✓ 로 그리면 머리의 「일부만 실측」과
// 어긋난다. 기준은 DB Source 줄의 unmeasured 와 같다(Pool 재동기 실패는 실측 문제가 아니라 그 줄의 Pool 칸이 말한다).
// ⚠️ 실행 이력의 partlyMeasuredSteps 는 quvi QueryGuardRunService#measuredOnlyPartly 가 같은 기준으로 판정한다 — 함께 고친다.
function stepPartlyMeasured(stepName, status, metricsJson) {
    if (status !== 'SUCCESS') return false;
    return parseMetricRows(metricsJson).some(function (m) {
        return !!m && typeof m === 'object' && m.dbConnectionId != null
            && !!(m.haltReason || m.unsupportedReason || m.skipped > 0 || (m.error && stepName !== 'resync_pool'));
    });
}

function nightCounts(n) {
    const parts = [];
    if (n.demoted != null) parts.push(I18n.t('query_guard.metrics.demoted') + ' ' + n.demoted);
    if (n.promoted != null) parts.push(I18n.t('query_guard.metrics.promoted') + ' ' + n.promoted);
    if (n.measured != null) parts.push(I18n.t('query_guard.metrics.measured') + ' ' + n.measured);
    if (n.tuning != null) parts.push(I18n.t('query_guard.metrics.tuningAttempts') + ' ' + n.tuning);
    return parts.length ? parts.join(' · ') : '—';
}

function nightPoolCell(n) {
    let html = n.resyncError
        ? '<span class="query-guard__night-fail">' + escapeHtml(I18n.t('query_guard.schedule.night.poolFailed')) + '</span>'
        : n.resynced ? escapeHtml(I18n.t('query_guard.metrics.resynced')) : '—';
    // 담당자는 화면에서 고르지 않는다 — 그 DB Source 의 Pool 탭 경고가 누가 어떻게 맡는지 말한다.
    if (n.state.next === 'operator') {
        html += ' <a class="query-guard__night-next" href="' + escapeHtml(href({ tab: 'pool', db: Number(n.id), run: '', sql: null, page: 1 })) + '">'
            + escapeHtml(I18n.t('query_guard.schedule.night.next.operator')) + '</a>';
    }
    return html;
}

// 이 사람이 읽을 수 없는 DB Source 는 이름이 모두 같아 줄로 세우면 어느 줄이 무엇인지 가릴 수 없다 — 한 줄로 묶어 건수로 말한다.
// 칩의 수는 늘 DB Source 수라 칩을 더하면 묶음 줄의 건수와 같다(1개도 적는다). 번호는 로그와 대조할 때만 쓰므로 그 줄 이름의 title 에 둔다. Pool 탭도 열 수 없는 DB Source 라 담당자 링크는 달지 않는다.
function foldOutOfViewNights(nights) {
    const hidden = nights.filter(function (n) { return connectionOutOfView(n.id); });
    if (hidden.length < 2) return nights;
    const states = new Map();
    const group = { id: null, ids: [], count: hidden.length, demoted: null, promoted: null, measured: null, tuning: null,
                    resyncError: null, resynced: false, unmeasured: false, unmeasuredIds: [], states: states };
    hidden.forEach(function (n) {
        group.ids.push(n.id);
        ['demoted', 'promoted', 'measured', 'tuning'].forEach(function (k) {
            if (n[k] != null) group[k] = (group[k] || 0) + n[k];
        });
        if (n.resyncError) group.resyncError = n.resyncError;
        if (n.resynced) group.resynced = true;
        if (n.unmeasured) { group.unmeasured = true; group.unmeasuredIds.push(n.id); }
        const label = n.state.groupLabel || n.state.label;
        const key = n.state.kind + '|' + label;
        const entry = states.get(key);
        if (entry) entry.count++;
        else states.set(key, { kind: n.state.kind, label: label, count: 1 });
    });
    const worst = Math.min.apply(null, hidden.map(function (n) { return NIGHT_RANK[n.state.kind]; }));
    group.rank = worst;
    const rest = nights.filter(function (n) { return !connectionOutOfView(n.id); });
    let at = rest.findIndex(function (n) { return NIGHT_RANK[n.state.kind] > worst; });
    if (at < 0) at = rest.length;
    rest.splice(at, 0, group);
    return rest;
}

function nightGroupRow(g) {
    const badges = Array.from(g.states.values()).map(function (st) {
        return '<span class="status-badge status-badge--' + st.kind + '">' + escapeHtml(st.label)
            + ' ' + escapeHtml(I18n.t('query_guard.schedule.night.groupCount', st.count)) + '</span>';
    }).join(' ');
    const pool = g.resyncError
        ? '<span class="query-guard__night-fail">' + escapeHtml(I18n.t('query_guard.schedule.night.poolFailed')) + '</span>'
        : g.resynced ? escapeHtml(I18n.t('query_guard.metrics.resynced')) : '—';
    // 번호가 많은 묶음에서 로그와 맞댈 번호는 실측 못 한 것이라 맨 앞 줄에 따로 둔다.
    const title = (g.unmeasuredIds.length ? I18n.t('query_guard.schedule.night.groupUnmeasuredIds', g.unmeasuredIds.join(', ')) + '\n' : '')
        + I18n.t('query_guard.common.dbSourceOutOfViewTitle', g.ids.join(', '));
    return '<tr' + (g.unmeasured || g.rank === 0 ? ' class="query-guard__night-row--attention"' : '') + '>'
        + '<td class="cell-wrap"><div class="query-guard__night-name">'
        + clipCell(I18n.t('query_guard.schedule.night.outOfViewGroup', g.count), { title: title }) + '</div></td>'
        + '<td class="cell-wrap">' + badges + '</td>'
        + '<td>' + escapeHtml(nightCounts(g)) + '</td>'
        + '<td class="cell-wrap">' + pool + '</td>'
        + '</tr>';
}

function renderNights(nights, hasRun) {
    const box = document.getElementById('sch-night');
    const tbody = document.getElementById('sch-night-tbody');
    const empty = document.getElementById('sch-night-empty');
    if (!box || !tbody) return;
    box.hidden = nights.length === 0;
    // 아직 돌지 않은 사이클(IDLE·DISABLED)은 요약 문구가 말한다 — 빈 기록 안내는 돈 사이클에만.
    if (empty) empty.hidden = nights.length > 0 || !hasRun;
    tbody.innerHTML = foldOutOfViewNights(nights).map(function (n) {
        if (n.ids) return nightGroupRow(n);
        const st = n.state;
        const dbType = connectionDbType(n.id);
        // 내부 번호는 로그와 대조할 때만 쓰므로 이름의 title 에 둔다 — 이름 칸과 그 아래 줄에 되풀이하지 않는다.
        const nameTitle = connectionOutOfView(n.id)
            ? I18n.t('query_guard.common.dbSourceOutOfViewTitle', n.id)
            : n.label + ' · dbConnectionId=' + n.id;
        return '<tr' + (n.unmeasured || st.kind === 'error' ? ' class="query-guard__night-row--attention"' : '') + '>'
            + '<td class="cell-wrap"><div class="query-guard__night-name">' + clipCell(n.label, { title: nameTitle }) + '</div>'
            + (dbType ? '<div class="query-guard__muted">' + escapeHtml(dbType) + '</div>' : '') + '</td>'
            + '<td class="cell-wrap"><span class="status-badge status-badge--' + st.kind + '">' + escapeHtml(st.label) + '</span>'
            + (st.reason ? '<div class="query-guard__night-why">' + clipCell(st.reason) + '</div>' : '') + '</td>'
            + '<td>' + escapeHtml(nightCounts(n)) + '</td>'
            + '<td class="cell-wrap">' + nightPoolCell(n) + '</td>'
            + '</tr>';
    }).join('');
}

// ── 단계 기록(접힘) ────────────────────────────────────────────────────────────

function renderStepFold(cycle, steps, cs, isLiveCycle) {
    const fold = document.getElementById('sch-step-fold');
    const summary = document.getElementById('sch-step-fold-summary');
    const timeline = document.getElementById('sch-step-timeline');
    if (!fold || !timeline) return;
    fold.hidden = false;

    const done = steps.filter(function (s) { return s.status === 'SUCCESS'; }).length;
    const failed = steps.filter(function (s) { return s.status === 'FAILED'; }).length;
    if (summary) {
        const total = steps.length || STEP_NAMES.length;
        let tail = done === total
            ? I18n.t('query_guard.schedule.stepFold.allDone', total)
            : I18n.t('query_guard.schedule.stepsDone', done, total);
        steps.forEach(function (s) {
            if (s.status === 'FAILED') tail += ' · ' + I18n.t('query_guard.schedule.stepFailed', STEP_SHORT[s.name] || s.name);
            else if (stepPartlyMeasured(s.name, s.status, s.metricsJson)) {
                tail += ' · ' + I18n.t('query_guard.schedule.stepPartlyMeasured', STEP_SHORT[s.name] || s.name);
            }
        });
        summary.textContent = I18n.t('query_guard.schedule.stepFold.title') + ' (' + tail + ')';
    }
    // 도는 중이거나 실패한 단계가 있으면 단계가 곧 볼 것이라 펼쳐 둔다. 사람이 직접 연/접은 사이클은 그 손을 따른다.
    const runKey = cycle.runId || null;
    const open = stepFoldChoice.runId === runKey && runKey !== null
        ? stepFoldChoice.open
        : (isLiveCycle || failed > 0);
    if (fold.open !== open) fold.open = open;
    fold.dataset.runId = runKey || '';
    // toggle 이벤트는 코드가 연 것과 사람이 연 것을 가르지 못한다 — 사람의 손은 summary 의 click(키보드 포함)으로만 잰다.
    if (summary && !summary.dataset.bound) {
        summary.dataset.bound = '1';
        summary.addEventListener('click', function () {
            stepFoldChoice = { runId: fold.dataset.runId || null, open: !fold.open };
        });
    }

    const activeStep = cycle.currentStep;
    let nextStep = null;
    if (isLiveCycle && activeStep) {
        const activeIdx = STEP_NAMES.indexOf(activeStep);
        for (let i = activeIdx + 1; i < STEP_NAMES.length; i++) {
            const s = steps.find(function (x) { return x.name === STEP_NAMES[i]; });
            if (s && (s.status || 'PENDING') === 'PENDING') {
                nextStep = STEP_NAMES[i];
                break;
            }
        }
    }

    timeline.innerHTML = steps.map(function (s) {
        const status = s.status || 'PENDING';
        const partly = stepPartlyMeasured(s.name, status, s.metricsJson);
        const isActive = activeStep === s.name;
        const isNext = nextStep === s.name;
        const number = STEP_NAMES.indexOf(s.name) + 1;

        let detail = '';
        if (isNext) {
            detail = I18n.t('query_guard.schedule.next');
        } else if (s.endedAt) {
            detail = fmtTime(s.endedAt);
        } else if (s.startedAt) {
            detail = I18n.t('query_guard.schedule.startedAt', fmtTime(s.startedAt));
        }
        // 진행 중 단계는 완료 건수만으로 살아 있는지 알 수 없다 — 연결이 하나인 배포에서는 5분 내내
        // "0 / 1" 이라 멈춘 것과 구분이 안 된다. 10초마다 늘어나는 경과 시간이 그 신호다.
        if (status === 'RUNNING' && s.startedAt) {
            detail += (detail ? ' · ' : '') + I18n.t('query_guard.schedule.elapsedSuffix', fmtElapsed(s.startedAt));
        }
        if (status === 'FAILED' || status === 'PAUSED') detail += (detail ? ' · ' : '') + status;
        if (partly) detail += (detail ? ' · ' : '') + I18n.t('query_guard.schedule.partlyMeasured');

        const text = number + ' ' + (STEP_SHORT[s.name] || s.name) + (detail ? ' · ' + detail : '');
        const title = s.name + ' — ' + (STEP_DESC[s.name] || '') + ' · '
            + (partly ? I18n.t('query_guard.schedule.stepPartlyMeasuredTitle', status) : status);
        const iconStatus = partly ? 'PARTIAL' : status;
        const icon = '<span class="query-guard__step-icon query-guard__step-icon--' + iconStatus.toLowerCase() + '">'
            + (STATUS_ICONS[iconStatus] || '·') + '</span>';
        let cls = 'query-guard__step-chip';
        if (isActive) cls += ' query-guard__step-chip--active';
        else if (isNext) cls += ' query-guard__step-chip--next';
        // 실행 기록이 있는 단계만 상세를 연다 — 아직 안 돈 PENDING 단계는 열어봐야 빈 화면이다.
        const canOpen = cycle.runId && s.startedAt;
        return '<li class="' + cls + '">'
            + (canOpen
                ? '<button type="button" class="button button--dark button--xs" data-step-detail="' + escapeHtml(s.name) + '"'
                    + ' title="' + escapeHtml(title) + '">' + icon + escapeHtml(text) + '</button>'
                : '<span class="query-guard__step-chip-idle" title="' + escapeHtml(title) + '">' + icon + escapeHtml(text) + '</span>')
            + '</li>';
    }).join('');

    timeline.querySelectorAll('button[data-step-detail]').forEach(function (btn) {
        btn.addEventListener('click', function () {
            openStepDetail(cycle.runId, btn.getAttribute('data-step-detail'));
        });
    });
}

/** 카드가 지난 사이클을 보여주는 동안만 "지난 사이클" 표시 + 현재로 복귀 버튼. */
function renderCycleScope(historical, cycle) {
    const el = document.getElementById('sch-cycle-scope');
    if (!el) return;
    if (!historical) {
        el.innerHTML = '';
        return;
    }
    el.innerHTML = '<span class="pill pill--amber">'
        + escapeHtml(I18n.t('query_guard.schedule.pastCycle', fmtDate(cycle.startedAt))) + '</span>'
        + ' <button type="button" class="button button--dark button--xs" id="sch-back-to-current">'
        + escapeHtml(I18n.t('query_guard.schedule.backToCurrent')) + '</button>';
    const back = document.getElementById('sch-back-to-current');
    if (back) back.addEventListener('click', function () { go({ run: '' }, true); });
}

function buildCycleSummary(cs, cycle, data, historical) {
    const start = data.startTime || '—';
    const end = data.endTime || '—';
    const started = cycle.startedAt ? fmtDateTime(cycle.startedAt) : null;
    const ended = cycle.endedAt ? fmtDateTime(cycle.endedAt) : null;
    if (historical) {
        // 지난 사이클에 "다음 실행은 매일 02:00" 을 붙이면 그 날짜의 기록이 아니라 예보처럼 읽힌다.
        const span = I18n.t('query_guard.schedule.span',
            started || I18n.t('query_guard.schedule.startUnknown'), ended || I18n.t('query_guard.schedule.noEnd'),
            fmtDuration(cycle.startedAt, cycle.endedAt));
        return cycle.statusDerived
            ? I18n.t('query_guard.schedule.spanDerived', span)
            : span;
    }
    // enabled=false 는 야간 창이 잘못돼 야간 사이클이 서지 않는다는 뜻이다(꺼진 배포에는 이 탭의 API 가 없다).
    // 이때 "매일 … KST" 를 적으면 돌지 않는 일정이 도는 것처럼 읽힌다.
    if (!data.enabled) return I18n.t('query_guard.schedule.summary.windowInvalid');
    switch (cs) {
        case 'IDLE':
            return I18n.t('query_guard.schedule.summary.idle', start, end);
        case 'RUNNING':
            return I18n.t('query_guard.schedule.summary.running',
                started ? I18n.t('query_guard.schedule.startedAt', started) : I18n.t('query_guard.schedule.state.running'), end);
        case 'PAUSED':
            return I18n.t('query_guard.schedule.summary.paused',
                started ? I18n.t('query_guard.schedule.state.pausedAt', started) : I18n.t('query_guard.schedule.state.paused'), start);
        case 'SUCCESS':
            return I18n.t('query_guard.schedule.summary.nextRun',
                ended ? I18n.t('query_guard.schedule.state.completedAt', ended) : I18n.t('query_guard.schedule.state.completed'), start);
        case 'FAILED':
            return I18n.t('query_guard.schedule.summary.nextRun',
                ended ? I18n.t('query_guard.schedule.state.failedAt', ended) : I18n.t('query_guard.schedule.state.failed'), start);
        default:
            return I18n.t('query_guard.schedule.summary.daily', start, end);
    }
}

// ── 사이클(=하루) 단위 실행 이력 ──────────────────────────────────────────────

let historySeq = 0;

/**
 * 연결 필터는 걸지 않는다 — 자동 사이클의 step row 는 db_connection_id = null 이라 연결로
 * 스코프하면 전 단계가 사라져 "아무것도 안 돌았다"로 읽힌다.
 */
export async function loadCycleHistory() {
    const tbody = document.getElementById('query-guard-runs-tbody');
    if (!tbody) return;
    // 폴링의 조회와 사이클이 끝난 것을 본 조회가 겹친다 — 늦게 온 옛 응답이 새 이력을 덮지 않게 마지막 것만 그린다.
    const mine = ++historySeq;
    if (tbody.children.length === 0) showRunsStatus(Loading.html());
    try {
        const page = await fetchJson('/api/query-guard/schedule/cycles?page=0&size=30');
        if (mine !== historySeq) return;
        const items = (page && page.content) || [];
        // 고르는 손잡이는 첫 칸의 단추다 — 키보드로 닿는다. 행 아무 데나 눌러도 된다(마우스).
        tbody.innerHTML = items.map(function (c) {
            return '<tr data-cycle-run="' + escapeHtml(c.runId || '') + '">'
                + '<td><button type="button" class="button button--ghost button--sm" data-cycle-pick>'
                + escapeHtml(fmtDate(c.startedAt)) + '</button></td>'
                + '<td>' + cycleStatusPill(c) + '</td>'
                + '<td>' + escapeHtml(fmtTime(c.startedAt)) + '</td>'
                + '<td>' + escapeHtml(fmtTime(c.endedAt)) + '</td>'
                + '<td>' + escapeHtml(fmtDuration(c.startedAt, c.endedAt)) + '</td>'
                + '<td>' + cycleResultCell(c) + '</td>'
                + '</tr>';
        }).join('');
        if (!items.length) showRunsMessage(I18n.t('query_guard.schedule.noRuns'));
        else showRunsTable();
        markSelectedRow(selectedRunId);
    } catch (e) {
        if (mine !== historySeq) return;
        tbody.innerHTML = '';
        showRunsStatus(Loading.failHtml(e.message));
    }
}

function showRunsMessage(text) {
    document.getElementById('query-guard-runs-tbody').closest('.admin-table-wrapper').hidden = true;
    document.getElementById('query-guard-runs-empty').hidden = false;
    document.getElementById('query-guard-runs-empty-text').textContent = text;
}

// html 은 Loading 이 낸 markup 이다.
function showRunsStatus(html) {
    document.getElementById('query-guard-runs-tbody').closest('.admin-table-wrapper').hidden = true;
    document.getElementById('query-guard-runs-empty').hidden = false;
    document.getElementById('query-guard-runs-empty-text').innerHTML = html;
}

function showRunsTable() {
    document.getElementById('query-guard-runs-tbody').closest('.admin-table-wrapper').hidden = false;
    document.getElementById('query-guard-runs-empty').hidden = true;
}

// 카드 머리와 같은 판정이다 — 단계가 다 SUCCESS 여도 DB Source 를 재지 못한 단계가 있으면 그 밤을 초록 SUCCESS 로 부르지 않는다.
function cyclePartlyMeasured(c) {
    return c.status === 'SUCCESS' && (c.partlyMeasuredSteps || []).length > 0;
}

function cycleStatusPill(c) {
    if (cyclePartlyMeasured(c)) {
        return '<span class="' + cyclePillClass('PARTIAL') + '" title="'
            + escapeHtml(I18n.t('query_guard.schedule.partlyMeasuredTitle', c.status)) + '">'
            + escapeHtml(I18n.t('query_guard.schedule.partlyMeasured')) + '</span>';
    }
    return '<span class="' + cyclePillClass(c.status) + '"' + statusTitle(c.statusDerived) + '>'
        + escapeHtml(cycleStatusLabel(c.status)) + '</span>';
}

function cycleResultCell(c) {
    const total = c.stepsTotal != null ? c.stepsTotal : STEP_NAMES.length;
    const done = c.stepsCompleted != null ? c.stepsCompleted : 0;
    const allGood = done >= total && !cyclePartlyMeasured(c);
    const parts = ['<span class="pill pill--' + (allGood ? 'green' : 'neutral') + '">'
        + escapeHtml(I18n.t('query_guard.schedule.stepsDone', done, total)) + '</span>'];
    (c.failedSteps || []).forEach(function (n) {
        parts.push('<span class="pill pill--red">' + escapeHtml(I18n.t('query_guard.schedule.stepFailed', n)) + '</span>');
    });
    (c.partlyMeasuredSteps || []).forEach(function (n) {
        parts.push('<span class="pill pill--amber">'
            + escapeHtml(I18n.t('query_guard.schedule.stepPartlyMeasured', STEP_SHORT[n] || n)) + '</span>');
    });
    return '<div class="query-guard__step-metric-row">' + parts.join(' ') + '</div>';
}

async function selectCycle(runId) {
    if (!runId) return;
    selectedRunId = runId;
    stepRowsCache = { runId: null, rows: null };
    if (schedulePollHandle) {
        clearTimeout(schedulePollHandle);
        schedulePollHandle = null;
    }
    markSelectedRow(runId);
    try {
        await loadConnectionLabels();
        const cycle = await fetchJson('/api/query-guard/schedule/cycles/' + encodeURIComponent(runId));
        if (selectedRunId !== runId) return;   // 읽는 사이 다른 사이클로 옮겼다
        if (!cycle) {
            SemanticUtils.showAlert(I18n.t('query_guard.schedule.noSummary'), 'error');
            go({ run: '' }, false);
            return;
        }
        renderCycleCard(cycle, scheduleMeta, true);
    } catch (e) {
        SemanticUtils.showAlert(I18n.t('query_guard.schedule.cycleLookupFailed', e.message), 'error');
        go({ run: '' }, false);
    }
}

function clearCycleSelection() {
    selectedRunId = null;
    stepRowsCache = { runId: null, rows: null };
    markSelectedRow(null);
    loadSchedule();
}

function markSelectedRow(runId) {
    const tbody = document.getElementById('query-guard-runs-tbody');
    if (!tbody) return;
    tbody.querySelectorAll('tr[data-cycle-run]').forEach(function (tr) {
        const on = runId != null && tr.getAttribute('data-cycle-run') === runId;
        tr.classList.toggle('highlighted', on);
        const btn = tr.querySelector('[data-cycle-pick]');
        if (btn) btn.setAttribute('aria-pressed', on ? 'true' : 'false');
    });
}

let bound = false;
let shownRun = null;

/** 탭을 열 때와 주소의 run 이 바뀔 때 entry 가 부른다. run 만 바뀌었으면 카드만 다시 그린다. */
export function showSchedule() {
    if (!bound) {
        bound = true;
        renderCycleLoading();
        document.getElementById('query-guard-runs-tbody').addEventListener('click', function (e) {
            const tr = e.target.closest('tr[data-cycle-run]');
            const runId = tr && tr.getAttribute('data-cycle-run');
            if (!runId) return;
            go({ run: runId === S.run ? '' : runId }, true);
        });
    }
    const runChanged = shownRun !== null && S.run !== shownRun;
    shownRun = S.run;
    if (!runChanged) loadCycleHistory();
    if (S.run) {
        if (S.run !== selectedRunId) selectCycle(S.run);
        // 회차가 걸린 주소로 탭에 들어와도 현재 사이클의 상태는 읽는다 — Run Full Cycle 라벨·잠금과 Stop Measuring 이
        // 그 응답에서 나온다. 카드는 selectedRunId 가 지키고, 지난 회차를 보는 동안 폴링하지 않는 것은 schedulePoll 이 안다.
        if (!runChanged) loadSchedule();
    } else if (selectedRunId != null || !runChanged) {
        clearCycleSelection();
    }
}

// ── 단계 상세 모달 ────────────────────────────────────────────────────────────

/** 사이클 하나의 step row 전량. 같은 사이클 안에서 단계를 바꿔 열어도 재조회하지 않는다. */
async function loadStepRows(runId) {
    await loadConnectionLabels();
    if (stepRowsCache.runId === runId && stepRowsCache.rows) return stepRowsCache.rows;
    const rows = await fetchJson('/api/query-guard/schedule/runs/' + encodeURIComponent(runId));
    stepRowsCache = { runId: runId, rows: rows || [] };
    return stepRowsCache.rows;
}

async function openStepDetail(runId, stepName) {
    let rows;
    try {
        rows = (await loadStepRows(runId)).filter(function (r) { return r.stepName === stepName; });
    } catch (e) {
        SemanticUtils.showAlert(I18n.t('query_guard.common.loadFailed', e.message), 'error');
        return;
    }
    const html = rows.length
        ? renderStepRowsDetail(stepName, rows)
        : '<div class="empty-state">' + escapeHtml(I18n.t('query_guard.schedule.stepNotRun')) + '</div>';
    textModal({ title: STEP_SHORT[stepName] || stepName, sections: [{ html: '<div class="query-guard__step-detail">' + html + '</div>' }] });
    if (rows.length) await fillErrorMessages(rows);
}

function isEmptyMetrics(metricsJson) {
    return !!metricsJson && prettyJson(metricsJson) === '[]';
}

/**
 * 빈 목록의 뜻. SUCCESS 면 처리할 DB Source 가 없던 것이고, PAUSED 면 첫 DB Source 전에 야간 창이 닫힌 것이라 대상이 없었다고 하지 않는다.
 * 실측을 지원하지 않는 DB Source 는 사유 행으로 남아 빈 목록이 되지 않는다.
 */
function emptyMetricsText(stepName, status) {
    if (status !== 'SUCCESS') return I18n.t('query_guard.schedule.noMetrics');
    // Pool 재동기는 Query Guard 를 켰는지 보지 않는다(quvi QueryGuardScheduleService#runResyncPool).
    return I18n.t(stepName === 'resync_pool' ? 'query_guard.schedule.noTarget' : 'query_guard.schedule.noEnabledTarget');
}

/** 단계는 보통 row 1개지만, 운영자가 같은 사이클에서 수동 재실행하면 여러 개일 수 있다. */
function renderStepRowsDetail(stepName, rows) {
    return rows.map(function (r) {
        const partly = stepPartlyMeasured(stepName, r.status, r.metricsJson);
        const statusPill = partly
            ? '<span class="' + cyclePillClass('PARTIAL') + '" title="'
                + escapeHtml(I18n.t('query_guard.schedule.stepPartlyMeasuredTitle', r.status)) + '">'
                + escapeHtml(I18n.t('query_guard.schedule.partlyMeasured')) + '</span>'
            : '<span class="' + cyclePillClass(r.status) + '">' + escapeHtml(r.status || '') + '</span>';
        const meta = [
            [I18n.t('query_guard.common.status'), statusPill],
            [I18n.t('query_guard.common.started'), escapeHtml(fmtDateTime(r.startedAt))],
            [I18n.t('query_guard.common.ended'), escapeHtml(fmtDateTime(r.endedAt))],
            [I18n.t('query_guard.common.elapsed'), escapeHtml(fmtDuration(r.startedAt, r.endedAt))],
        ];
        let html = '<div class="query-guard__detail-meta">' + meta.map(function (m) {
            return '<div class="query-guard__detail-row"><span class="query-guard__detail-key">' + escapeHtml(m[0])
                + '</span><span class="query-guard__detail-val">' + m[1] + '</span></div>';
        }).join('') + '</div>';

        html += '<h4>' + escapeHtml(I18n.t('query_guard.schedule.metrics')) + '</h4>';
        if (stepName === 'tune_blocked') {
            html += '<p class="query-guard__muted">' + escapeHtml(I18n.t('query_guard.schedule.stepNote.tuneBlocked')) + '</p>';
        }
        if (isEmptyMetrics(r.metricsJson)) {
            html += '<div class="empty-state">' + escapeHtml(emptyMetricsText(stepName, r.status)) + '</div>';
        } else if (r.metricsJson) {
            const chips = renderStepMetricsChips(stepName, r.metricsJson);
            if (chips) html += '<div class="query-guard__step-metrics">' + chips + '</div>';
            // 칩은 알려진 키만 낸다 — 서버가 모양을 바꾸면 조용히 비므로 원문도 같이 둔다.
            html += '<pre class="code-preview code-preview--block"><code>' + escapeHtml(prettyJson(r.metricsJson)) + '</code></pre>';
        } else {
            html += '<div class="empty-state">' + escapeHtml(I18n.t('query_guard.schedule.noMetrics')) + '</div>';
        }

        if (r.status === 'FAILED') {
            html += '<h4>' + escapeHtml(I18n.t('query_guard.schedule.error')) + '</h4><div data-error-slot="'
                + escapeHtml(r.id) + '" data-error-pre>' + Loading.html() + '</div>';
        }
        return html;
    }).join('');
}

/** FAILED row 만 상세를 당겨 사유 slot 을 채운다. 한 건이 실패해도 나머지는 채운다. */
async function fillErrorMessages(rows) {
    const failed = rows.filter(function (r) { return r.status === 'FAILED'; });
    await Promise.all(failed.map(async function (r) {
        const slot = document.querySelector('[data-error-slot="' + r.id + '"]');
        if (!slot) return;
        try {
            const detail = await fetchJson('/api/query-guard/schedule/runs/' + r.id + '/detail');
            const msg = (detail && detail.errorMessage) || I18n.t('query_guard.schedule.noReasonRecorded');
            slot.innerHTML = slot.hasAttribute('data-error-pre')
                ? '<pre class="code-preview code-preview--block"><code>' + escapeHtml(msg) + '</code></pre>'
                : escapeHtml(msg);
        } catch (e) {
            slot.innerHTML = Loading.failHtml(e.message);
        }
    }));
}

// ── 포맷 헬퍼 ─────────────────────────────────────────────────────────────────

function prettyJson(s) {
    try {
        return JSON.stringify(JSON.parse(s), null, 2);
    } catch (e) {
        return s;
    }
}

// 이 탭의 시각은 "다음 실행은 매일 02:00 KST" 와 같은 시계(서버 KST)로 적는다 — 브라우저 시간대로 적으면 한 문장에서 시계가 둘이 된다.
const SERVER_ZONE = { zone: 'Asia/Seoul' };

function fmtDate(s) {
    return s ? (TimeText.date(s, SERVER_ZONE) || s) : '—';
}

function fmtTime(s) {
    if (!s) return '—';
    const p = TimeText.parts(s, SERVER_ZONE);
    return p ? p.time : s;
}

function fmtDateTime(s) {
    return s ? TimeText.text(s, SERVER_ZONE) : '—';
}

function fmtDuration(startedAt, endedAt) {
    if (!startedAt || !endedAt) return '—';
    return humanizeMs(instantOf(endedAt).getTime() - instantOf(startedAt).getTime());
}

// startedAt 은 zone 없는 서버 시각이라 브라우저 시간대로 읽으면 Date.now() 와 시계가 어긋난다 — KST 로 읽는다.
function fmtElapsed(startedAt) {
    return humanizeMs(Date.now() - instantOf(startedAt).getTime());
}

function humanizeMs(ms) {
    if (!isFinite(ms) || ms < 0) return '—';
    const sec = Math.round(ms / 1000);
    if (sec < 60) return I18n.t('query_guard.schedule.dur.sec', sec);
    const min = Math.floor(sec / 60);
    if (min < 60) return I18n.t('query_guard.schedule.dur.minSec', min, sec % 60);
    return I18n.t('query_guard.schedule.dur.hourMin', Math.floor(min / 60), min % 60);
}

// web_quvi 의 [전체 사이클 실행]·[실측 중지]는 앱에 없다 — 고객 DB 에 실측을 시작·중단하는 일은 채팅에서 agent 가 MCP 도구로 한다.
