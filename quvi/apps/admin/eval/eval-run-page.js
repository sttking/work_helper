/**
 * Run 하나 — "고치고 돌렸더니 무엇이 나아지고 무엇이 깨졌나".
 *
 * 머리는 그 run 이 스스로 남긴 실행 조건(settingsSnapshot)과 판정 다섯·판정 없음의 수다. 점수의 분모는 대상 전부다.
 * 행은 base 와 case_key 로 짝지은 것을 서버가 준다(`runs/{id}/cases`) — 여기서 짝을 다시 짓지 않는다. 기본 base 는
 * 직전 run(같은 version, 없으면 갈라져 나온 version)이고, main 의 최신 결과나 아무 run 이든 고를 수 있다.
 * 실행 중이면 진행을 보이며 다시 읽는다. "다시 실행"·중지·지우기는 없다 — 채팅에서 에이전트가 한다(#10790·#10859). 그래서 행을
 * 고르는 칸과 고른 것 줄도 없다.
 *
 * web_quvi eval/eval/eval-run-page.js 의 사본. 다른 것: 읽기는 도구(core/eval-api.js), 주소는
 * frame-history, 지금 Branch 는 version 줄(VersionBar). 앱 밖 화면(콘솔 대화 화면)으로 가는 손잡이와 내려받기는 없다 — frame 밖에 그 화면이
 * 없고 sandbox 가 내려받기를 막는다. 줄 끝의 [Trace] 는 앱 안의 발화 상세로 간다. 손잡이는 이 화면의 뿌리에만 건다.
 */
import { parseRunAddress, runAddress, casesAddress, effectiveShow, rowMatchesShow, showCounts, rowMatchesQuery, rowNo, isUnidentifiedRow } from './eval-address.js';
import { duration, timeLabel, versionPill, versionLabel, statusBadge } from './eval-run-format.js';
import { clipCell, infoTip } from '../shared/ops-common.js';
import { parseLimitReason, limitSource, limitValue, sourceLabel, limitHitHtml } from './eval-limit-hits.js';
import { BUCKET_CLASS, BUCKET_KEY } from './eval-api.js';
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { restoreCasesTabLink } from './cases-tab-link.js';
import { EvalAPI } from '../core/eval-api.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { holdsAny } from '../core/roles.js';
import { GATES } from '../registry.js';
import { frameHistory, frameLocation } from '../core/frame-history.js';
import { VersionBar } from '../version/version-bar.js';
import { CommitDiffModal } from '../version/diff-modal.js';
import '../shared/time-text.js';

const POLL_MS = 5000;
const ROOT = 'evalRun-content';
// 시각은 Trace 와 같은 서버 시계(KST)로 적는다 — 화면 머리의 시각 KST 칩이 그 말을 한다.
const SERVER_CLOCK = { zone: globalThis.QuviServerTime.zone };

let state = parseRunAddress('', '');
let summary = null;
let pairing = null;
let pollTimer = null;
let mainVersionId = null;
let settingsDiff = null;
let settingsDiffKey = '';
let loadSeq = 0;
let showCasesTooltip = null;

function esc(s) { return DOMUtils.escapeHtml(s == null ? '' : String(s)); }
function t(key, ...args) { return I18n.t(key, ...args); }
function el(id) { return document.getElementById(id); }
function base() { return EvalUIHelpers.getViewBasePath(); }
// 다른 화면이 서 있으면 이 화면은 숨어 있다 — 그동안은 다시 읽지 않는다(다시 설 때 open 이 읽는다).
function shown() { const root = el(ROOT); return !root || !root.hidden; }

function bucketLabel(bucket, detail) {
    if (!bucket || bucket === 'NOT_JUDGED') return t('eval_explorer.verdict.notJudged');
    return EvalUIHelpers.verdictLabel(BUCKET_KEY[bucket], detail);
}

function badge(side) {
    if (!side) return '<span class="eval__muted" data-tooltip="' + esc(t('eval_run.page.notInRun')) + '">—</span>';
    const tip = side.verdictDetail && (side.bucket === 'GRAIN' || side.bucket === 'UNDECIDABLE') ? ' data-tooltip="' + esc(side.verdictDetail) + '"' : '';
    return '<span class="status-badge status-badge--' + (BUCKET_CLASS[side.bucket] || 'neutral') + '"' + tip + '>' + esc(bucketLabel(side.bucket, side.verdictDetail)) + '</span>'
        + altGoldBadge(side);
}

// 대체 gold 로 통과한 판정은 주 gold 통과와 같은 배지로 접히지 않는다 — Eval Case 화면의 배지와 같은 표시.
function altGoldBadge(side) {
    if (side.matchedGoldVariant == null) return '';
    const reason = side.matchedGoldReason || t('eval_result.altGold.noReason');
    return ' <span class="status-badge status-badge--neutral" data-tooltip="' + esc(reason) + '">'
        + esc(t('eval_result.altGold.badge', side.matchedGoldVariant)) + '</span>';
}

// 실패 원인 표기의 단일 규칙 — 표와 다운로드가 같은 문자열을 쓴다. 한쪽이 다른 쪽을 통째로 포함하면 같은 사실의
// 요약/상세라 긴 쪽만 남긴다(서버가 "<축 라벨>: <상세>" 로 조립하는 경우가 있다).
export function joinFailReasons(...parts) {
    const kept = [];
    parts.filter(s => s).forEach(s => {
        const i = kept.findIndex(x => x.includes(s) || s.includes(x));
        if (i < 0) kept.push(s);
        else if (s.length > kept[i].length) kept[i] = s;
    });
    return kept.join(' | ');
}

// ===== 머리 =====

function renderHead() {
    const s = summary || {};
    el('evalRunStatus').innerHTML = statusBadge(s.status);
    const meta = el('evalRunMeta');
    meta.textContent = s.label || '';
    meta.title = meta.textContent;
    const total = s.totalCount || 0;
    const pass = s.passCount || 0;
    const parts = [
        ['PASS', pass], ['GRAIN', s.grainMismatchCount || 0], ['RANGE', s.rangeWiderCount || 0],
        ['UNDECIDABLE', s.undecidableCount || 0], ['FAIL', s.failCount || 0]
    ];
    const judged = parts.reduce((n, p) => n + p[1], 0);
    const notJudged = Math.max(0, total - judged);
    el('evalRunScore').innerHTML = pass + ' <span>/ ' + total + '</span>';
    el('evalRunBar').innerHTML = parts.concat([['NOT_JUDGED', notJudged]]).map(([b, n]) => total && n
        ? '<i class="eval__seg eval__seg--' + (BUCKET_CLASS[b] || 'neutral') + '" style="width:' + (n / total * 100).toFixed(1) + '%"></i>' : '').join('');
    el('evalRunLegend').innerHTML = parts.map(([b, n]) => '<span class="eval__nowrap">' + badge({ bucket: b }) + ' ' + n + '</span>').join(' ')
        + ' <span class="eval__nowrap" data-tooltip="' + esc(t('eval_result.history.passRate.missing')) + '">' + badge({ bucket: 'NOT_JUDGED' }) + ' ' + notJudged + '</span>';
    renderCond(s);
    renderLive(s, judged, total);
}

function setting(label, value) {
    const text = value === null || value === undefined ? t('eval_result.settings.none')
        : typeof value === 'boolean' ? t(value ? 'eval_result.settings.on' : 'eval_result.settings.off') : String(value);
    return esc(label) + ' ' + esc(text);
}

/** 이 run 이 어떤 조건으로 돌았는지 — 실행 방식은 결과 해석을 가른다(병렬은 Time 축에 대기가 섞이고, 답변 생성이 꺼지면 답 문장이 없다). */
function renderCond(s) {
    const box = el('evalRunCond');
    const snap = s.settingsSnapshot;
    // 시작 시각·걸린 시간·실행한 사람은 button 줄과 나눠 서는 이 띠에 둔다 — 머리 줄에 두면 노트북 폭에서 말줄임으로 잘린다.
    // 걸린 시간은 Eval Run 을 시작해서 끝낼 때까지다 — 아래 표의 Eval Case 별 '답' 시간과 잰 범위가 달라 '전체' 라고 적고, 같은 자릿수로 맞춘다.
    const dur = duration(s.startedAt, s.finishedAt, true);
    const started = [TimeText.text(s.startedAt, SERVER_CLOCK) && esc(TimeText.text(s.startedAt, SERVER_CLOCK)),
        dur && timeLabel('total', t('eval_run.list.durationTooltip')) + esc(dur)].filter(Boolean).join(' · ');
    const run = (started ? '<div><dt>' + esc(t('eval.runs.col.started')) + '</dt><dd>' + started + '</dd></div>' : '')
        + (s.triggeredBy ? '<div><dt>' + esc(t('eval_run.list.col.by')) + '</dt><dd>' + esc(s.triggeredBy) + '</dd></div>' : '')
        + '<div><dt>' + esc(t('eval_run.list.col.version')) + '</dt><dd>' + versionPill(s) + '</dd></div>';
    if (!snap) {
        box.innerHTML = run + '<div><dt>' + esc(t('eval_run.list.col.model')) + '</dt><dd>'
            + esc(t('eval_result.settings.noSnapshot')) + '</dd></div>';
        return;
    }
    const g = snap.globalEvalSettings || {};
    const grading = [
        // 비어 있으면 값이 없는 게 아니라 gold 의 열 종류가 정한다 — '없음' 으로 그리면 오차가 없다는 말로 읽힌다.
        setting(t('eval_result.settings.tolerance'), g.tolerance ?? t('eval_result.settings.toleranceByKind')),
        setting(t('eval_result.settings.ignoreRowOrder'), g.ignoreRowOrder),
        setting(t('eval_result.settings.ignoreColOrder'), g.ignoreColumnOrder),
        setting(t('eval_result.settings.allowExtraCol'), g.allowExtraColumn),
        setting(t('eval_result.settings.allowWiderRange'), g.allowWiderRange),
        setting(t('eval_result.settings.codeLabelEquivalent'), g.codeLabelEquivalent)
    ].join(' · ');
    const limits = [
        setting(t('eval_result.settings.maxNl2sql'), snap.globalMaxNl2sqlTimeMs),
        setting(t('eval_result.settings.maxSqlExec'), snap.globalMaxSqlExecTimeMs),
        setting(t('eval_result.settings.maxToolCalls'), snap.globalMaxTotalToolCalls)
    ].join(' · ');
    // 판정에 쓴 상한은 Eval Case 마다 다르다 — 여기 선 것은 비어 있는 항목만 채우는 전역 값이다.
    const hitCount = ((pairing && pairing.rows) || []).filter(r => r.now && limitHitsOf(r.now).length).length;
    const limitsDd = '<span class="eval__cond-lead">' + esc(t('eval_run.page.limits.lead')) + '</span> '
        + '<span class="eval__muted">' + esc(t('eval_run.page.limits.inherit')) + '</span> ' + limits
        + (hitCount ? ' <span class="eval__muted">·</span> <span class="eval__nowrap">'
            + esc(t('eval_run.page.limits.hitCount', '{n}')).replace('{n}', '<b>' + hitCount + '</b>') + '</span>' : '');
    const mode = t(snap.mode === 'sequential' ? 'eval_result.settings.sequential' : 'eval_result.settings.parallel')
        // 답변까지 생성한 옛 run 만 표시한다 — 그 run 의 Time 축에는 답 작성 시간이 들어 있다.
        + (snap.includeFinalAnswer === true ? ' · ' + t('eval_result.settings.finalAnswerOn') : '');
    const model = [snap.llmModelName, snap.llmModelType].filter(Boolean).join(' · ');
    box.innerHTML = run
        + '<div><dt>' + esc(t('eval_run.list.col.model')) + '</dt><dd class="eval__mono">' + esc(model || t('eval_result.settings.none')) + '</dd></div>'
        + '<div><dt>' + esc(t('eval_run.page.grading')) + '</dt><dd>' + grading + '</dd></div>'
        + '<div><dt><span class="info-tip-head">' + esc(t('eval_run.page.limits')) + infoTip(t('eval_run.page.limits.hint')) + '</span></dt>'
        + '<dd>' + limitsDd + '</dd></div>'
        + '<div><dt>' + esc(t('eval_run.page.mode')) + '</dt><dd>' + esc(mode) + '</dd></div>'
        + '<div><dt>' + esc(t('eval_run.page.effortPreset')) + '</dt><dd>'
        + (s.effortPreset ? esc(t('common.effortPreset.' + s.effortPreset))
            : '<span class="info-tip-head">' + esc(t('eval_run.page.effortPreset.none')) + infoTip(t('eval_run.page.effortPreset.none.hint')) + '</span>')
        + (s.effortPreset ? nodeEffortsHtml(snap.nodeEfforts) : '') + '</dd></div>';
}

/**
 * run level 로 node 마다 건 생각 수준. 단계 이름만으로는 그 단계가 아무 node 도 바꾸지 않았는지 모른다 — 그런 run 은 단계별로
 * 돌려도 모두 같은 effort 로 돈다. 기록 전의 run 이면 빈 글이다.
 */
function nodeEffortsHtml(efforts) {
    if (!Array.isArray(efforts)) return '';
    const noNode = !efforts.some(e => e.byPreset);
    const line = efforts.map(e => esc(e.node) + ': ' + esc(e.effort || t('eval_run.page.nodeEffort.modelDefault'))
        + (e.byPreset ? '' : ' ' + esc(t('eval_run.page.nodeEffort.own')))).join(' · ');
    return (noNode ? ' <span class="status-badge status-badge--warning" title="' + esc(t('eval_run.page.effortPreset.noNode.title'))
            + '">' + esc(t('eval_run.page.effortPreset.noNode')) + '</span>' : '')
        + (line ? '<div class="eval__muted eval__small">' + line + '</div>' : '');
}

function renderLive(s, judged, total) {
    const box = el('evalRunLive');
    if (!box) return;
    box.hidden = s.status !== 'RUNNING';
    if (s.status === 'RUNNING') el('evalRunLiveText').textContent = t('eval_run.page.live', judged, total);
}

// ===== base 고르기 =====

async function renderBaseOptions() {
    const sel = el('evalRunBase');
    if (!sel) return;
    const opts = [];
    const def = pairing && !state.compare && !state.base ? pairing.baseRunId : null;
    opts.push('<option value="">' + esc(def ? t('eval_run.page.base.previous', def) : t('eval_run.page.base.previousNone')) + '</option>');
    opts.push('<option value="main">' + esc(t('eval_run.page.base.main')) + '</option>');
    try {
        const list = await EvalAPI.runPage({ size: 50 });
        const runs = ((list && list.content) || []).filter(r => r.id !== state.runId);
        if (state.compare && !runs.some(r => r.id === state.compare)) runs.unshift({ id: state.compare });
        runs.forEach(r => {
            const label = r.startedAt
                ? t('eval_run.page.base.run', r.id, r.branchName === 'main' && r.versionNumber != null ? 'main v' + r.versionNumber : (r.branchName || '—'),
                    TimeText.text(r.startedAt, SERVER_CLOCK), r.passCount || 0, r.totalCount || 0)
                : '#' + r.id;
            opts.push('<option value="' + r.id + '">' + esc(label) + '</option>');
        });
    } catch (e) { /* 다른 run 을 못 받아도 기본 base 와 main 은 고를 수 있다 */ }
    sel.innerHTML = opts.join('');
    sel.value = state.compare ? String(state.compare) : (state.base === 'main' ? 'main' : '');
    sel.classList.toggle('admin-filter-input--set', !!(state.compare || state.base));
}

// ===== 행 =====

function hasBase() {
    return !!(pairing && (pairing.baseRunId || pairing.baseVersionId));
}

function verdictHead() {
    const head = el('evalRunVerdictHead');
    if (!head) return;
    const left = pairing && pairing.baseRunId ? '#' + pairing.baseRunId : pairing && pairing.baseVersionId ? 'main' : null;
    head.textContent = left ? t('eval_run.page.col.verdictPair', left, '#' + state.runId) : t('eval_run.page.col.verdict');
}

function renderShows() {
    const box = el('evalRunShows');
    const rows = (pairing && pairing.rows) || [];
    const counts = showCounts(rows);
    const show = effectiveShow(state, hasBase(), rows);
    const def = effectiveShow({ show: '' }, hasBase(), rows);
    const items = hasBase() ? ['changed', 'worse', 'better', 'still', 'all'] : ['all'];
    if (counts.gone > 0) items.push('gone');
    box.innerHTML = items.map(s => {
        const href = frameLocation.pathname + runAddress(Object.assign({}, state, { show: s === def ? '' : s }));
        const active = s === show;
        return '<a class="segmented__option' + (active ? ' segmented__option--active' : '') + '" data-show="' + s + '" href="' + esc(href) + '"'
            + (active ? ' aria-current="true"' : '') + '>' + esc(t('eval_run.page.show.' + s)) + '&nbsp;<b>' + counts[s] + '</b></a>';
    }).join('');
}

// Eval Run 은 끝난 기록이라 지금 Branch 와 상관없이 그 run 의 Version 에서 연다 — 서버가 그 Version 의 행(없으면 결과가 지금
// 가리키는 행)을 짚어 준다. version= 을 늘 적는다: 지금 Branch 가 그 Version 이어도 주소가 어느 Version 의 결과인지 말한다.
function caseLink(row) {
    if (row.openDisplayNo != null && row.openVersionId != null) {
        return { no: row.openDisplayNo, href: base() + '/eval/cases/' + row.openDisplayNo + '?run=' + state.runId
            + '&version=' + encodeURIComponent(row.openVersionId) };
    }
    if (row.viewDisplayNo != null) return { no: row.viewDisplayNo, href: base() + '/eval/cases/' + row.viewDisplayNo + '?run=' + state.runId };
    return null;
}

// 같은 케이스의 run 들은 Eval Profile 로만 갈리기도 한다(Access Rule 시연) — 이 run 이 쓴 이름을 행에 달고, 기준 Run 과 다르면 둘 다 단다.
function profileTag(row) {
    const now = row.now;
    if (!now) return '';
    const before = hasBase() ? row.before : null;
    const nowName = now.evalProfile || '';
    const changed = !!before && (before.evalProfile || '') !== nowName;
    if (!nowName && !changed) return '';
    const name = v => v || t('eval_run.page.profileNone');
    const text = changed ? t('eval_run.page.profileChanged', name(before.evalProfile), name(nowName)) : t('eval_run.page.profile', nowName);
    const tip = changed ? t('eval_run.page.profileChanged.tooltip', before.runId) : t('eval_run.page.profile.tooltip');
    return ' <span class="pill pill--purple" data-tooltip="' + esc(tip) + '">' + esc(text) + '</span>';
}

function rowHtml(row) {
    const now = row.now;
    const link = caseLink(row);
    const href = link ? link.href : null;
    const no = link ? link.no : rowNo(row);
    const noText = '#' + (no != null ? no : '—');
    const noCell = href ? '<a class="row-link" href="' + esc(href) + '">' + esc(noText) + '</a>'
        : '<span data-tooltip="' + esc(t('eval_run.page.caseGone')) + '">' + esc(noText) + '</span>';
    // 번호도 질문도 없는 행 — 지워졌거나 옮겨 간 Eval Case 라, 단서가 되는 기준 Run 의 결과로 보낸다.
    const unidentified = isUnidentifiedRow(row)
        ? '<span class="eval__muted">' + esc(t('eval_run.page.unidentified')) + '</span>'
            + (pairing && pairing.baseRunId ? ' <a class="row-link" href="' + esc(base() + '/eval/runs/' + encodeURIComponent(pairing.baseRunId)) + '">'
                + esc(t('eval_run.page.unidentifiedBase', pairing.baseRunId)) + '</a>' : '')
        : '';
    const turns = now && now.turnCount > 1
        ? ' <span class="eval__turns-tag" data-tooltip="' + esc(t('eval_result.detail.turnsTag.title', now.turnCount - 1)) + '">'
            + esc(t('eval_result.detail.turnsTag', now.turnCount - 1)) + '</span>' : '';
    const arrow = row.change === 'WORSE' ? ' <span class="eval__arrow eval__arrow--worse" aria-label="' + esc(t('eval_run.page.show.worse')) + '">▼</span>'
        : row.change === 'BETTER' ? ' <span class="eval__arrow eval__arrow--better" aria-label="' + esc(t('eval_run.page.show.better')) + '">▲</span>' : '';
    const flips = row.flips ? ' <span class="status-badge status-badge--neutral" data-tooltip="' + esc(t('eval_run.page.flips.tooltip',
        (row.recentBuckets || []).map(b => bucketLabel(b)).join(' → '))) + '">' + esc(t('eval_run.page.flips')) + '</span>' : '';
    const pair = hasBase() ? badge(row.before) + ' <span class="eval__to">→</span> ' + badge(now) + arrow : badge(now);
    // 이 run 에 없는 행은 기준 쪽 사유를 보인다 — 서버가 그 행에만 기준 쪽 사유를 싣는다.
    const told = now || row.before;
    const timeReason = told ? parseLimitReason(told.timeFailReason) : null;
    const trajReason = told ? parseLimitReason(told.trajectoryFailReason) : null;
    const hits = told ? timeReason.hits.concat(trajReason.hits) : [];
    // 기준 쪽 행의 상한은 그 run 의 스냅샷으로 가려야 하는데 이 화면에는 이 run 의 것만 있다.
    const snap = now && summary ? summary.settingsSnapshot : null;
    const why = told ? joinFailReasons(told.resultFailReason, timeReason.rest, trajReason.rest, told.errorMessage) : '';
    const whyText = why ? '<span class="eval__clamp" data-tooltip="' + esc(why) + '">' + esc(why) + '</span>' : '';
    const whyCell = hits.length ? '<span class="eval__why-lines">' + hits.map(h => limitHitHtml(h, limitSource(h, snap))).join('') + whyText + '</span>'
        : whyText || '<span class="eval__muted">' + (now && now.bucket === 'FAIL' ? esc(t('eval_run.page.noReason')) : '—') + '</span>';
    // Expected Call 을 어긴 것과 호출 상한을 넘은 것은 고칠 자리가 다르다 — 상한만 넘었으면 그렇게 말한다.
    const trajOver = now && trajReason && trajReason.hits.length && !trajReason.rest;
    const traj = !now || now.trajectoryPassed == null ? '<span class="eval__muted">—</span>'
        : now.trajectoryPassed ? '<span class="status-badge status-badge--success">' + esc(t('eval_run.page.trajectoryOk')) + '</span>'
        : '<span class="status-badge status-badge--error"' + (now.trajectoryFailReason ? ' data-tooltip="' + esc(now.trajectoryFailReason) + '"' : '') + '>'
            + esc(t(trajOver ? 'eval_run.page.trajectoryOver' : 'eval_run.page.trajectoryOff')) + '</span>';
    // 한 행의 시간은 '답' 하나다 — Time 축이 재는 NL2SQL 시간. 그 안의 SQL 실행·Tool 호출은 이름을 단 채 둘째 줄에 둔다.
    // 칸의 값은 케이스 전체(턴 합계·마지막 턴)라 턴마다 걸리는 상한과는 단일 턴일 때만 견줄 수 있다. Tool 별 한도는 전체 호출 수와 견줄 수 없다.
    const over = kind => {
        const h = now && hits.find(x => x.kind === kind && x.turn == null);
        return h ? t('eval_run.page.limitHit.max', limitValue(h, h.max)) + (limitSource(h, snap) ? ' · ' + sourceLabel(limitSource(h, snap)) : '') : null;
    };
    const mark = (text, tip) => tip ? '<span class="eval__over" data-tooltip="' + esc(tip) + '">' + esc(text) + '</span>' : esc(text);
    const time = !now || now.nl2sqlTimeMs == null ? '—' : timeLabel('answer') + mark(secs(now.nl2sqlTimeMs), over('nl2sql'));
    // SQL 실행은 SQL 마다 잰 시간의 합이라, 한 번에 여러 SQL 이 겹쳐 돌면 벽시계로 잰 답 시간보다 클 수 있다 — 칸에 그 기준을 단다.
    // 툴팁은 한 곳에만 단다 — 안팎에 둘을 겹쳐 달면 :hover::after 가 둘 다 켜져 한 자리에 포개 뜬다. 상한을 넘었으면 그 사유 뒤에 합계 기준을 잇는다.
    const sqlExecPart = () => {
        const text = t('eval_run.page.sqlExecTime', secs(now.sqlExecTimeMs));
        const basis = t('eval_run.page.sqlExecTime.tooltip');
        const hit = over('sqlExec');
        return '<span' + (hit ? ' class="eval__over"' : '') + ' data-tooltip="' + esc(hit ? hit + ' — ' + basis : basis) + '">' + esc(text) + '</span>';
    };
    // 부분은 답 시간 아래 둘째 줄이다 — 한 칸을 따로 세우면 노트북 폭에서 표가 판 밖으로 넘쳐 그 칸이 잘린다.
    const breakdown = !now || (now.sqlExecTimeMs == null && now.totalToolCalls == null) ? ''
        : '<span class="eval__time-parts">' + [
            now.sqlExecTimeMs == null ? '' : sqlExecPart(),
            now.totalToolCalls == null ? '' : '<span>' + mark(t('eval_run.page.toolCallsNamed', now.totalToolCalls), over('total')) + '</span>'].join('') + '</span>';
    // workflowId 가 없으면 Agent 를 돌기 전에 끝난 결과다(못 돈 gold 등) — 빈 칸 대신 Trace 가 왜 없는지 말한다. Trace 가 닫힌 사람에게는
    // 서지 않는다(web_quvi 는 이 화면과 Trace 의 문이 같은 사람이라 따로 재지 않았다).
    const trace = !now || !holdsAny(GATES.TRACE) ? ''
        : now.workflowId ? '<a class="button button--dark button--xs" href="' + esc(base() + '/trace/workflows/' + encodeURIComponent(now.workflowId)) + '">Trace</a>'
        : '<button type="button" class="button button--dark button--xs" disabled data-tooltip-pos="left" data-tooltip="' + esc(t('eval_run.page.noTrace')) + '">Trace</button>';
    return '<tr>'
        + '<td class="' + (href ? 'row-link-cell ' : '') + 'eval__nowrap">' + noCell + '</td>'
        + '<td class="cell-wrap eval__question">' + (row.questionFromCase ? '<span class="eval__muted" data-tooltip="' + esc(t('eval_run.page.questionFromCase')) + '">' : '')
            + (href ? '<a class="eval__qlink" href="' + esc(href) + '">' + clipCell(row.question || '') + '</a>' : clipCell(row.question || ''))
            + unidentified
            + (row.questionFromCase ? '</span>' : '') + turns + profileTag(row) + '</td>'
        + '<td class="cell-wrap">' + pair + flips + '</td>'
        + '<td class="cell-wrap eval__why">' + whyCell + '</td>'
        + '<td>' + traj + '</td>'
        + '<td class="admin-table__num">' + time + breakdown + '</td>'
        + '<td class="admin-table__actions">' + trace + '</td>'
        + '</tr>';
}

function secs(ms) { return ms == null ? '—' : (ms / 1000).toFixed(1) + 's'; }

function limitHitsOf(side) {
    return parseLimitReason(side.timeFailReason).hits.concat(parseLimitReason(side.trajectoryFailReason).hits);
}

function visibleRows() {
    const rows = (pairing && pairing.rows) || [];
    const show = effectiveShow(state, hasBase(), rows);
    return rows.filter(r => rowMatchesShow(r, show) && rowMatchesQuery(r, state.q));
}

function renderRows() {
    const body = el('evalRunBody');
    const empty = el('evalRunEmpty');
    const emptyText = el('evalRunEmptyText');
    const rows = visibleRows();
    body.innerHTML = rows.map(rowHtml).join('');
    const wrapper = body.closest('.admin-table-wrapper');
    if (wrapper) wrapper.hidden = rows.length === 0;
    empty.hidden = rows.length > 0;
    if (!rows.length) {
        const all = (pairing && pairing.rows) || [];
        emptyText.textContent = all.length ? t('eval_run.page.emptyFiltered')
            : heldOutNotShown() ? t('eval.heldOut.empty')
            : (summary && summary.totalCount > 0 && summary.status !== 'RUNNING' ? t('eval_result.detail.persistFailed') : t('eval_result.detail.noResults'));
    }
    renderFlips();
}

// 표가 빼놓은 행의 수. 머리의 점수는 이 행들까지 센 것이라 표와 수가 다르다.
function heldOutNotShown() {
    return (pairing && pairing.heldOutNotShown) || 0;
}

function renderHeldOut() {
    const n = heldOutNotShown();
    el('evalRunHeldOutNote').hidden = !n;
    if (n) el('evalRunHeldOutText').textContent = t('eval.heldOut.notShown', n);
}

function renderFlips() {
    const box = el('evalRunFlipsNote');
    const n = ((pairing && pairing.rows) || []).filter(r => r.flips).length;
    box.hidden = n === 0;
    if (n) el('evalRunFlipsText').textContent = t('eval_run.page.flipsNote', n, (pairing && pairing.flipWindow) || 5);
}

function renderAll() {
    verdictHead();
    // 머리의 「상한에 걸린 Eval Case」 수는 행을 받아야 센다.
    if (summary) renderCond(summary);
    renderShows();
    renderHeldOut();
    renderRows();
    const q = el('evalRunQ');
    if (q && document.activeElement !== q) q.value = state.q;
    const rows = (pairing && pairing.rows) || [];
    // 행이 모두 Held-out 이라 빠졌으면 지금 version 에 있는지 모른다 — 없다고 말하지 않는다.
    const anyOnVersion = rows.some(r => r.now && r.viewEvalCaseId != null) || (!rows.length && heldOutNotShown() > 0);
    // Eval Case 목록은 지금 version 에 있는 Eval Case 만 그리므로, 하나도 없으면 까닭 없는 빈 목록이 된다.
    const showCases = el('evalRunShowCases');
    if (showCases) {
        if (showCasesTooltip == null) showCasesTooltip = showCases.dataset.tooltip || '';
        if (anyOnVersion) showCases.removeAttribute('aria-disabled');
        else showCases.setAttribute('aria-disabled', 'true');
        showCases.dataset.tooltip = anyOnVersion ? showCasesTooltip : t('eval_run.page.runAgainNone');
    }
    renderNotOnVersion(anyOnVersion);
}

// 지금 Version 의 이름 — version 줄(VersionBar)이 읽은 것. 모르면 null.
function currentVersionLabel() {
    const v = VersionBar.current();
    if (!v || v.versionId == null) return null;
    return v.isMain ? 'main' : (v.branchName || null);
}

// 꺼진 두 단추는 스스로 까닭을 말하지 못한다 — 둘 다 지금 Version 의 Eval Case 에 거는 것이라, 이 run 의 Version 과 지금 Version 을
// 이름으로 적어 둔다. 행을 받기 전이나 지금 Version 을 아직 모르면 세우지 않는다.
function renderNotOnVersion(anyOnVersion) {
    const box = el('evalRunNotOnVersion');
    if (!box) return;
    const current = currentVersionLabel();
    const show = !anyOnVersion && !!pairing && ((pairing.rows || []).length > 0) && !!summary && !!current;
    box.hidden = !show;
    if (show) box.querySelector('.alert__message').textContent = t('eval_run.page.notOnVersionNote', versionLabel(summary), current);
}

// ===== 읽기 =====

async function loadMainVersion() {
    if (mainVersionId) return mainVersionId;
    const main = await SemanticLayerAPI.getMainVersion();
    mainVersionId = main && main.versionId;
    return mainVersionId;
}

// 짝의 지금 version 번호(케이스 페이지 링크)는 지금 Branch 의 것이다 — web_quvi 의 #evalVersionSelect(active branch). 모르면 싣지 않는다.
async function viewVersionId() {
    const active = await VersionBar.load().catch(() => null);
    return active && active.versionId != null ? active.versionId : null;
}

// 처음 읽는 동안 점수와 표 자리에 불러오는 중을 세운다 — 머리만 있는 빈 표는 결과가 없다는 말로 읽힌다.
function showLoading() {
    const score = el('evalRunScore');
    if (score) score.innerHTML = Loading.html({ inline: true });
    const body = el('evalRunBody');
    if (body) body.innerHTML = Loading.rowHtml(body.closest('table').querySelectorAll('thead th').length);
}

// 읽지 못하면 불러오는 중이던 자리를 비우고 까닭을 말한다.
function showLoadFailed(e) {
    const score = el('evalRunScore');
    if (score && !summary) score.textContent = '–';
    const body = el('evalRunBody');
    if (body) {
        body.innerHTML = '';
        body.closest('.admin-table-wrapper').hidden = true;
    }
    el('evalRunEmptyText').textContent = t('eval_result.detail.failed', e.message);
    el('evalRunEmpty').hidden = false;
}

async function load() {
    const seq = ++loadSeq;
    try {
        summary = await EvalAPI.runSummary(state.runId);
    } catch (e) {
        if (seq !== loadSeq) return;
        showLoadFailed(e);
        return;
    }
    if (seq !== loadSeq) return;
    renderHead();
    renderPresetVerdict();
    const p = {};
    try {
        const view = await viewVersionId();
        if (view != null) p.viewVersionId = view;
        if (state.compare) p.base = state.compare;
        else if (state.base === 'main') p.baseVersion = await loadMainVersion();
        if (seq !== loadSeq) return;
        pairing = await EvalAPI.runCases(state.runId, p);
    } catch (e) {
        if (seq !== loadSeq) return;
        pairing = null;
        showLoadFailed(e);
        return;
    }
    if (seq !== loadSeq) return;
    renderAll();
    renderBaseOptions();
    renderSettingsDiff();
    schedulePoll();
}

// ===== 두 run 사이에 바뀐 설정 =====

// 비교 기준은 행을 짝지을 때와 같다(base run → main 의 최신 → 직전 run). 기록이 없는 run 이 끼면 "바뀐 것 없음" 이 아니라
// 기록이 없다고 말한다 — 눌리지 않는 버튼의 툴팁이 그 이유다.
async function renderSettingsDiff() {
    const btn = el('evalRunSettingsDiff');
    if (!btn) return;
    const p = {};
    try {
        if (state.compare) p.base = state.compare;
        else if (state.base === 'main') p.baseVersion = await loadMainVersion();
        const key = state.runId + '|' + JSON.stringify(p);
        if (key !== settingsDiffKey) {
            settingsDiff = await EvalAPI.settingsDiff(state.runId, p);
            settingsDiffKey = key;
        }
    } catch (e) {
        settingsDiffKey = '';
        settingsDiffUnknown(btn);
        btn.setAttribute('data-tooltip', t('eval_run.settingsDiff.failed', e.message));
        return;
    }
    const d = settingsDiff || {};
    btn.hidden = false;
    btn.removeAttribute('data-tooltip');
    if (d.status === 'AVAILABLE') {
        const sum = (d.diff && d.diff.summary) || {};
        const count = (sum.added || 0) + (sum.modified || 0) + (sum.deleted || 0);
        btn.disabled = count === 0;
        // 빼놓은 Held-out 변경만 있으면 "변경 내역 없음" 이 아니다 — 0 과 뺀 수를 말한다.
        const onlyHeldOut = count === 0 && d.heldOutNotShown > 0;
        btn.textContent = count === 0 && !onlyHeldOut ? t('eval_run.settingsDiff.none') : t('eval_run.settingsDiff.button', count);
        if (onlyHeldOut) btn.setAttribute('data-tooltip', t('eval.heldOut.notShown', d.heldOutNotShown));
        return;
    }
    settingsDiffUnknown(btn);
    const reason = { NO_BASE: 'noBase', NO_RECORD_RUN: 'noRecordRun', NO_RECORD_BASE: 'noRecordBase' }[d.status];
    if (reason) btn.setAttribute('data-tooltip', t('eval_run.settingsDiff.' + reason));
}

function settingsDiffUnknown(btn) {
    btn.hidden = false;
    btn.disabled = true;
    btn.textContent = t('eval_run.settingsDiff.button', '–');
}

// ----- 어디서 돌았나 — diff 위에 얹는 안내 -----

const ORIGIN_STATE = {
    OPEN: ['open', 'green'], PR_OPEN: ['prOpen', 'amber'], MERGED: ['merged', 'blue'],
    CLOSED: ['closed', 'neutral'], DELETED: ['deleted', 'red']
};

function originHasBase(o) {
    return !!(o && o.baseVersionId != null && o.baseVersionNumber != null);
}

function originBaseLabel(o) {
    return (o.baseBranchName && o.baseBranchName !== 'main' ? o.baseBranchName : 'main') + ' v' + o.baseVersionNumber;
}

// 이력 화면은 main 의 commit 만 연다 — 다른 Branch 의 commit 은 링크 없이 글로 둔다.
function historyHref(versionId) {
    return base() + '/versions?tab=history&open=' + encodeURIComponent(versionId);
}

function originRow(sideKey, runText, o) {
    let where;
    let statePill = '';
    if (!o || o.kind === 'UNKNOWN') {
        where = esc(t('eval_run.origin.unknown'));
    } else if (o.kind === 'MAIN_COMMIT') {
        where = esc(t('eval_run.origin.mainCommit', originHasBase(o) ? originBaseLabel(o) : 'main'));
        statePill = '<span class="pill pill--neutral">' + esc(t('eval_run.origin.state.main')) + '</span>';
    } else {
        where = t('eval_run.origin.branch', '<code>' + esc(o.branchName || '?') + '</code>', esc(o.branchVersion != null ? o.branchVersion : '?'));
        if (originHasBase(o)) where += ' · ' + esc(t('eval_run.origin.forkedFrom', originBaseLabel(o)));
        const st = ORIGIN_STATE[o.branchState];
        if (st) {
            statePill = '<span class="pill pill--' + st[1] + '">' + esc(t('eval_run.origin.state.' + st[0])) + '</span>';
            if (o.branchState === 'MERGED' && o.mergedIntoVersionNumber != null) {
                statePill += ' ' + esc(t('eval_run.origin.mergedInto', 'main v' + o.mergedIntoVersionNumber));
            }
        }
    }
    const unsure = o && o.kind !== 'UNKNOWN' && !o.recorded
        ? ' <span class="eval__muted" data-tooltip="' + esc(t('eval_run.origin.notRecorded')) + '">ⓘ</span>' : '';
    return '<div class="eval__origin-row">'
        + '<span class="eval__origin-side">' + esc(t('eval_run.origin.side.' + sideKey)) + '</span>'
        + '<span class="eval__origin-run">' + esc(runText) + '</span>'
        + '<span class="eval__origin-where">' + where + unsure + '</span>'
        + '<span>' + statePill + '</span></div>';
}

function originBlock(d) {
    const b = d.baseOrigin;
    const r = d.runOrigin;
    let html = originRow('base', d.baseRunId ? 'run #' + d.baseRunId : t('eval_run.origin.versionBase'), b)
        + originRow('run', 'run #' + d.runId, r);
    // 두 쪽의 분기점이 다르면 그 사이 main 쪽 변경이 diff 에 섞인다 — 모르고 읽으면 내 편집으로 오해한다.
    if (originHasBase(b) && originHasBase(r) && b.baseVersionId !== r.baseVersionId) {
        html += '<div class="eval__origin-warn">' + esc(t('eval_run.origin.baseDiffers', originBaseLabel(b), originBaseLabel(r))) + '</div>';
    }
    return '<div class="eval__origin">' + html + '</div>';
}

function backGuide(d) {
    const origins = [d.baseOrigin, d.runOrigin].filter(o => o && o.kind !== 'UNKNOWN');
    const items = [];
    const seenBase = new Set();
    const seenMerged = new Set();
    origins.forEach(o => {
        if (originHasBase(o) && !seenBase.has(o.baseVersionId)) {
            seenBase.add(o.baseVersionId);
            const link = o.baseBranchName === 'main'
                ? ' <a href="' + esc(historyHref(o.baseVersionId)) + '">' + esc(t('eval_run.origin.back.openCommit', originBaseLabel(o))) + '</a> — ' : ' ';
            items.push('<li>' + esc(t('eval_run.origin.back.toCommit', originBaseLabel(o))) + link
                + esc(t('eval_run.origin.back.inCommit')) + '</li>');
        }
        if (o.branchState === 'MERGED' && o.mergedIntoVersionId != null && !seenMerged.has(o.mergedIntoVersionId)) {
            seenMerged.add(o.mergedIntoVersionId);
            const label = 'main v' + o.mergedIntoVersionNumber;
            items.push('<li>' + esc(t('eval_run.origin.back.merged', label)) + ' <a href="'
                + esc(historyHref(o.mergedIntoVersionId)) + '">' + esc(t('eval_run.origin.back.openCommit', label)) + '</a></li>');
        }
    });
    if (origins.some(o => o.branchState === 'OPEN')) {
        items.push('<li>' + esc(t('eval_run.origin.back.discard')) + '</li>');
    }
    if (!items.length) return '';
    return '<details class="eval__back" open><summary>' + esc(t('eval_run.origin.back.title')) + '</summary>'
        + '<div class="eval__back-body"><ul>' + items.join('') + '</ul>'
        + '<div class="eval__back-hint">' + esc(t('eval_run.origin.back.hint')) + '</div></div></details>';
}

function diffHeldOutNote(d) {
    if (!d.heldOutNotShown) return '';
    return '<div class="eval__origin"><span class="admin-filter-count"><span class="info-tip-head"><span>'
        + esc(t('eval.heldOut.notShown', d.heldOutNotShown)) + '</span>' + InfoTip.html(t('eval.heldOut.hint')) + '</span></span></div>';
}

function openSettingsDiff() {
    const d = settingsDiff;
    if (!d || d.status !== 'AVAILABLE') return;
    const title = d.baseRunId
        ? t('eval_run.settingsDiff.title', d.baseRunId, d.runId)
        : t('eval_run.settingsDiff.titleVersion', d.runId);
    // 같은 Branch diff 화면이다. 두 version 으로 다시 읽지 않는다 — 버튼이 센 diff 와 달리 Held-out Eval Case 의 질문과 Gold 가 든다.
    CommitDiffModal.showResult(d.diff, d.toVersionId, title, originBlock(d) + backGuide(d) + diffHeldOutNote(d));
    // 안내의 이력 링크는 앱 안의 Version 화면으로 간다 — web_quvi 는 페이지가 바뀌며 창이 사라졌다. 같은 문서라 창을 닫고 간다.
    const intros = document.querySelectorAll('.modal--app .diff__intro');
    const intro = intros[intros.length - 1];
    if (intro) intro.addEventListener('click', (e) => {
        const link = e.target.closest && e.target.closest('a[href^="/admin/"]');
        const modal = link && link.closest('.modal');
        if (modal && modal.parentNode) modal.parentNode.removeChild(modal);
    });
}

function schedulePoll() {
    if (pollTimer) { clearTimeout(pollTimer); pollTimer = null; }
    if (!summary || summary.status !== 'RUNNING' || !shown()) return;
    const runId = state.runId;
    pollTimer = setTimeout(async () => {
        pollTimer = null;
        // 보이는 동안만 다시 읽는다 — 다시 보이면 visibilitychange 가 다시 건다. 다른 화면·다른 run 으로 옮겼으면 그만 본다.
        if (document.visibilityState !== 'visible' || !shown() || runId !== state.runId) return;
        try {
            const next = await EvalAPI.runSummary(runId);
            if (runId !== state.runId) return;
            const finished = next && next.status !== 'RUNNING';
            summary = next;
            renderHead();
            if (finished) load(); else schedulePoll();
        } catch (e) { schedulePoll(); }
    }, POLL_MS);
}

function go(patch, push) {
    state = Object.assign({}, state, patch);
    const url = frameLocation.pathname + runAddress(state);
    if (push) frameHistory.pushState(null, '', url); else frameHistory.replaceState(null, '', url);
}

// ===== 단계 판정 =====

const LEVELS = ['none', 'low', 'medium', 'high'];
const VERDICT_BADGE = { PASS: 'success', REVIEW: 'warning', FAIL: 'error', NO_CASES: 'neutral' };

function levelCell(row, level, numbersHidden) {
    const c = row.byLevel && row.byLevel[level];
    if (!c || !c.total) return '<span class="eval__muted">—</span>';
    const judged = (row.judged || []).indexOf(level) >= 0;
    const missed = (c.notPassed || []).concat(c.toReview || []);
    const said = missed.length ? t('eval_run.preset.missed', missed.map(n => '#' + n).join(' '))
        : numbersHidden && c.passed < c.total ? t('eval_run.preset.numbersNotShown') : '';
    const tip = said ? ' data-tooltip="' + esc(said) + '"' : '';
    return '<span class="' + (judged ? '' : 'eval__muted') + '"' + tip + '>' + c.passed + ' / ' + c.total + '</span>';
}

function verdictCell(row) {
    if (!row.runId) return '<span class="eval__muted">' + esc(t('eval_run.preset.notRun')) + '</span>';
    const v = row.verdict || 'NO_CASES';
    // 회색 '없음' 만 서면 그 run 의 결과가 사라졌거나 돌지 않은 줄로 읽힌다 — 셀 것이 없는 까닭을 칸에 적고, Pass 단계를
    // 정하는 Eval Case 로 가는 길을 곁에 둔다. 위 단계의 Eval Case 만 있으면 Pass 단계를 정한 Eval Case 는 있는 것이다.
    const onlyAbove = v === 'NO_CASES' && row.byLevel && Object.keys(row.byLevel).length > 0;
    const badge = '<span class="status-badge status-badge--' + VERDICT_BADGE[v] + '">'
        + esc(t('eval_run.preset.verdict.' + v + (onlyAbove ? '.onlyAbove' : ''))) + '</span>';
    if (v !== 'NO_CASES') return badge;
    const href = casesAddress(base() + '/eval/cases', { by: 'levels', ofRun: row.runId });
    return badge + ' <a href="' + esc(href) + '">' + esc(t('eval_run.preset.byPassLevel')) + '</a>';
}

function seconds(ms) {
    if (ms == null) return '<span class="eval__muted">—</span>';
    const s = Math.round(ms / 1000);
    return esc(s >= 60 ? Math.floor(s / 60) + 'm ' + (s % 60) + 's' : s + 's');
}

/** 판정 표 — Pass 단계를 정한 Eval Case 도, 단계로 돈 run 도 없으면 서지 않는다. */
async function renderPresetVerdict() {
    const card = el('evalPresetVerdict');
    if (!card) return;
    let table = null;
    try {
        table = await EvalAPI.presetVerdict(state.runId);
    } catch (e) {
        card.hidden = true;
        return;
    }
    const rows = (table && table.rows) || [];
    const anyLevel = rows.some(r => r.byLevel && Object.keys(r.byLevel).length);
    card.hidden = !table || (!table.runPreset && !anyLevel);
    if (card.hidden) return;
    el('evalPresetVerdictBody').innerHTML = rows.map(r => {
        const mine = r.preset === table.runPreset;
        // 줄은 그 단계의 가장 최근 완료 run 이다 — 이 run 이 아직 돌거나 더 최근 run 이 있으면 다른 run 이 선다.
        const thisRun = mine && r.runId === table.runId;
        const runLink = r.runId
            ? '<a href="' + esc(base() + '/eval/runs/' + r.runId) + '">#' + r.runId + '</a>'
            : '<span class="eval__muted">—</span>';
        return '<tr>'
            + '<td class="eval__nowrap">' + (mine ? '<b>' : '') + esc(t('common.effortPreset.' + r.preset)) + (mine ? '</b>' : '') + (thisRun ? ' <span class="pill pill--neutral">' + esc(t('eval_run.preset.thisRun')) + '</span>' : '') + '</td>'
            + '<td>' + runLink + '</td>'
            + LEVELS.map(level => '<td class="eval__num">' + levelCell(r, level, table.caseNumbersNotShown) + '</td>').join('')
            + '<td class="eval__num">' + seconds(r.avgTimeMs) + '</td>'
            + '<td class="cell-wrap">' + verdictCell(r) + '</td>'
            // 그 단계로 다시 돌리던 단추의 칸 — 실행은 채팅으로 갔다. 칸은 web_quvi 가 실행 권한 없는 사람에게 그리던 빈 칸이다.
            + '<td class="admin-table__actions"></td>'
            + '</tr>';
    }).join('');
}

// 주소의 run 과 조건을 처음부터 읽는다 — web_quvi 가 페이지를 열 때 하던 것.
function openAddress() {
    state = parseRunAddress(frameLocation.pathname, frameLocation.search);
    summary = null;
    pairing = null;
    settingsDiff = null;
    settingsDiffKey = '';
    if (pollTimer) { clearTimeout(pollTimer); pollTimer = null; }
    const title = el('evalRunTitle');
    if (title) title.textContent = t('eval_run.page.title', String(state.runId));
    const showCases = el('evalRunShowCases');
    if (showCases) {
        showCases.setAttribute('href', base() + '/eval/cases?run=' + state.runId);
        showCases.setAttribute('aria-disabled', 'true');
    }
    ['evalRunStatus', 'evalRunLegend', 'evalRunBar', 'evalRunCond'].forEach(id => { if (el(id)) el(id).innerHTML = ''; });
    if (el('evalRunMeta')) el('evalRunMeta').textContent = '';
    if (el('evalRunShows')) el('evalRunShows').innerHTML = '';
    if (el('evalRunBase')) el('evalRunBase').innerHTML = '';
    ['evalRunLive', 'evalPresetVerdict', 'evalRunFlipsNote', 'evalRunHeldOutNote', 'evalRunEmpty'].forEach(id => { if (el(id)) el(id).hidden = true; });
    const wrapper = el('evalRunBody') && el('evalRunBody').closest('.admin-table-wrapper');
    if (wrapper) wrapper.hidden = false;
    // 비교 줄의 단추 자리는 처음부터 세운다 — 응답 뒤에 끼어들면 먼저 그린 칩 줄이 밀려 누르려던 것과 다른 칩이 눌린다.
    const diffBtn = el('evalRunSettingsDiff');
    if (diffBtn) settingsDiffUnknown(diffBtn);
    showLoading();
}

export const EvalRun = {
    /** 한 번만 부른다 — web_quvi 의 init 이 하던 것 가운데 듣기를 건다. */
    mount() {
        const root = el(ROOT);
        root.addEventListener('click', (e) => {
            const show = e.target.closest('#evalRunShows [data-show]');
            if (show && !e.metaKey && !e.ctrlKey && e.button === 0) {
                e.preventDefault();
                const def = effectiveShow({ show: '' }, hasBase(), (pairing && pairing.rows) || []);
                go({ show: show.dataset.show === def ? '' : show.dataset.show }, true);
                renderAll();
                return;
            }
            if (e.target.closest('#evalRunShowCases[aria-disabled="true"]')) {
                e.preventDefault();
                // 행이 오기 전에는 '없다' 고 말할 근거가 없다.
                if (pairing) EvalUIHelpers.showAlert(t('eval_run.page.runAgainNone'), 'warning');
                return;
            }
            if (e.target.closest('#evalRunSettingsDiff')) openSettingsDiff();
        });
        root.addEventListener('change', (e) => {
            if (e.target.id === 'evalRunBase') {
                const v = e.target.value;
                go({ compare: v && v !== 'main' ? parseInt(v, 10) : null, base: v === 'main' ? 'main' : '', show: '' }, true);
                load();
            }
        });
        let typing = null;
        root.addEventListener('input', (e) => {
            if (e.target.id !== 'evalRunQ') return;
            clearTimeout(typing);
            typing = setTimeout(() => { go({ q: e.target.value.trim() }, false); renderRows(); renderShows(); }, 200);
        });
        // 짝의 지금 version 번호(케이스 페이지 링크)는 지금 Branch 의 것이다 — version 줄이 다시 읽으면 따라간다.
        VersionBar.onChange(() => { if (pairing && shown()) load(); });
        document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') schedulePoll(); });
    },

    /** 화면이 설 때마다 — 새로 연 페이지처럼 주소의 run 을 읽는다. */
    open() {
        restoreCasesTabLink(el(ROOT));
        openAddress();
        if (!state.runId) return Promise.resolve();
        return load();
    },

    /** 같은 화면 안의 뒤로 가기 — web_quvi 의 popstate. 다른 run 이면 처음부터 연다. */
    pop() {
        const before = state;
        const next = parseRunAddress(frameLocation.pathname, frameLocation.search);
        if (next.runId !== before.runId) return EvalRun.open();
        state = next;
        if (before.compare !== state.compare || before.base !== state.base) return load();
        renderAll();
        return Promise.resolve();
    }
};
