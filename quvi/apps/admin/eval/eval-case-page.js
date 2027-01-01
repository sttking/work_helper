/**
 * Eval Case 하나의 페이지 — "왜 실패하나, 언제부터, Semantic Layer 의 무엇이 걸려 있나". web_quvi eval/eval/eval-case-page.js 와
 * templates/eval/fragments/eval-case.html 의 사본.
 *
 * 몸통은 web_quvi 서버가 그렸다(`/fragments/case` — 그 번호의 Eval Case 와 채점 적용값). 앱은 같은 Eval Case 를 목록 view(ReadEval cases)
 * 에서 번호로 찾아 같은 markup 을 여기서 그린다. 결과 칸의 id 가 목록 행과 같아 결과 그리기가 그대로 이 페이지에 선다. 그 위에 판정
 * 이력(run 마다 하나), 이 케이스가 쓰는 Semantic Layer, 선언한 Trajectory, 거의 같은 케이스를 얹는다. 주소에 `run=` 이 있으면 최신 결과
 * 대신 그 run 의 결과를 보인다.
 * `version=` 이 지금 Branch 가 아니면 그 Version(Eval Run 이 돈 Version)의 Eval Case 를 읽기만 한다 — 실행·쓰기는 지금 Branch 에서만 한다.
 *
 * 다른 것: Gold·예측 SQL 은 Monaco 대신 읽기 전용 SQL 칸(sql-view.js)이다. [Trace] 와 이력 칸의 Trace 링크는 앱 안의 발화 상세로 가고,
 * Trace 가 닫힌 사람에게는 서지 않는다. [편집]·[실행]·[삭제] 는 없다 — 채팅에서 에이전트가 한다(#10790). 머리의 단추 칸은 web_quvi 가
 * 그 권한 없는 사람에게 그리던 빈 칸 그대로 선다.
 */
import { bareTable } from './eval-address.js';
import { BUCKET_CLASS, BUCKET_KEY } from './eval-api.js';
import { versionLabel } from './eval-run-format.js';
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { EvalStore } from './eval-store.js';
import { EvalResultRenderer } from './eval-result-renderer.js';
import { EvalSqlLayers } from './eval-sql-layers.js';
import { EvalSlReferences, unreadableAt } from './eval-sl-references.js';
import { EvalFilters } from './eval-filters.js';
import { EvalCaseNav } from './eval-case-nav.js';
import { EvalCases, passLevelPill } from './eval-cases.js';
import { indexRow } from './eval-list-filter.js';
import { sqlBoxMarkup } from './sql-view.js';
import { EvalAPI } from '../core/eval-api.js';
import { SemanticLayerAPI } from '../core/sl-api.js';
import { holdsAny } from '../core/roles.js';
import { GATES } from '../registry.js';
import { frameLocation } from '../core/frame-history.js';

const HISTORY_LIMIT = 12;
// 문서 제목에 싣는 질문 길이 — 제목은 접히지 않는다.
const TAB_TITLE_CHARS = 60;

let current = { no: null, evalCaseId: null, seq: 0, showing: null, versionIndex: null };
// 케이스를 열기 전의 문서 제목 — 닫을 때 되돌린다. 케이스에서 케이스로 건너갈 때는 처음 것을 그대로 둔다.
let listTitle = null;
// 최신 결과를 다시 읽는 중이다(resultsLoading 부터 resultsArrived 까지) — 연 케이스와 무관하게 목록 전체의 상태다.
let resultsPending = false;

function esc(s) { return DOMUtils.escapeHtml(s == null ? '' : String(s)); }
function t(key, ...args) { return I18n.t(key, ...args); }
function base() { return EvalUIHelpers.getViewBasePath(); }

// 그 Workflow 의 발화 상세 — Trace 가 닫힌 사람에게는 null(링크를 세우지 않는다). web_quvi 는 이 화면과 Trace 의 문이 같은 사람이라
// 따로 재지 않았다.
function traceHref(workflowId) {
    return workflowId && holdsAny(GATES.TRACE) ? base() + '/trace/workflows/' + encodeURIComponent(workflowId) : null;
}
function F() { return EvalFilters; }

function root() { return document.querySelector('#evalCaseView [data-eval-case]'); }

// 연 케이스의 질문 앞부분 — 문서 제목이 그 케이스를 가리킨다.
function questionHead() {
    const r = root();
    const node = r && r.querySelector('[id^="eval-question-"]');
    const question = ((node && node.textContent) || '').replace(/\s+/g, ' ').trim();
    return question.length > TAB_TITLE_CHARS ? question.slice(0, TAB_TITLE_CHARS).trimEnd() + '…' : question;
}

function caseData() {
    const r = root();
    return r ? r.querySelector('[data-eval-case-data]') : null;
}

function bucketLabel(bucket) {
    const key = BUCKET_KEY[bucket] || 'notJudged';
    return key === 'notJudged' ? t('eval_explorer.verdict.notJudged') : EvalUIHelpers.verdictLabel(key);
}

function runHref(runId) {
    return base() + '/eval/runs/' + encodeURIComponent(runId);
}

// ── 몸통 — web_quvi fragments/eval-case.html ──

function attr(name, value) {
    return ' data-' + name + '="' + esc(value == null ? '' : value) + '"';
}

function json(value, fallback) {
    if (value == null || (Array.isArray(value) && !value.length)) return fallback;
    try { return JSON.stringify(value); } catch (e) { return fallback; }
}

/** 저장값 — Trajectory 칸·상한을 정한 곳이 읽는다(web_quvi eval-head :: caseData). 빈 값은 "전역 따름" 이다. */
function caseDataHtml(test) {
    return '<div class="hidden" data-eval-case-data' + attr('eval-case-id', test.id) + attr('display-no', test.displayNo)
        + attr('question', test.inputQuestion) + attr('gold-sql', test.goldSql) + attr('gold-source-id', test.goldSourceId)
        + attr('eval-profile', test.evalProfile) + attr('starter-draw', test.starterDraw) + attr('pass-level', test.passLevel)
        + attr('condition-cols', (test.conditionCols || []).join(',')) + attr('ignore-row-order', test.ignoreRowOrder)
        + attr('ignore-column-order', test.ignoreColumnOrder) + attr('allow-extra-column', test.allowExtraColumn)
        + attr('allow-wider-range', test.allowWiderRange) + attr('code-label-equivalent', test.codeLabelEquivalent)
        + attr('tolerance', test.tolerance) + attr('max-nl2sql-time-ms', test.maxNl2sqlTimeMs)
        + attr('max-sql-exec-time-ms', test.maxSqlExecTimeMs) + attr('max-total-tool-calls', test.maxTotalToolCalls)
        + attr('tool-limits', json(test.toolLimits, '[]')) + attr('description', test.description)
        + attr('follow-up-turns', json(test.followUpTurns, '[]')) + attr('alt-gold-sqls', json(test.altGoldSqls, '[]'))
        + attr('outcome-type', test.outcomeType) + attr('trajectory', test.trajectory == null ? 'null' : json(test.trajectory, 'null'))
        + '></div>';
}

function fmt(v) {
    if (v == null) return t('web.eval.applied.none');
    if (typeof v === 'boolean') return v ? t('eval.form.on') : t('eval.form.off');
    return String(v);
}

function inherited(value) {
    return t('web.eval.applied.inherited', value);
}

function applied(labelKey, caseValue, globalValue) {
    return [t(labelKey), caseValue != null ? fmt(caseValue) : inherited(fmt(globalValue))];
}

/**
 * 이 케이스에 실제로 적용되는 채점 설정 9항목 — web_quvi EvalCaseListResponseDto.GlobalEvalSettings#appliedRows. 상속 중인 항목은
 * 전역값에 "(전역)" 을 붙여 값 자체가 보이게 한다.
 */
export function appliedRows(test, g) {
    const rows = [];
    // 전역도 비면 gold 의 컬럼 종류가 기본을 정한다 — '없음' 은 허용 오차 0 으로 읽힌다.
    rows.push(test.tolerance == null && g.tolerance == null
        ? [t('eval.form.tolerance'), inherited(t('eval_case.eval.toleranceByKind'))]
        : applied('eval.form.tolerance', test.tolerance, g.tolerance));
    rows.push(applied('eval.form.ignoreRowOrder', test.ignoreRowOrder, g.ignoreRowOrder));
    rows.push(applied('eval.form.ignoreColumnOrder', test.ignoreColumnOrder, g.ignoreColumnOrder));
    rows.push(applied('eval.form.allowExtraColumn', test.allowExtraColumn, g.allowExtraColumn));
    // 전역도 비면 '없음' 이 아니라 Range 로 남는다는 뜻이라 그 말로 적는다.
    rows.push(test.allowWiderRange == null && g.allowWiderRange == null
        ? [t('eval.form.allowWiderRange'), inherited('Range')]
        : applied('eval.form.allowWiderRange', test.allowWiderRange, g.allowWiderRange));
    // 전역도 비면 제품 기본(끔)이 적용된다.
    rows.push(test.codeLabelEquivalent == null && g.codeLabelEquivalent == null
        ? [t('eval.form.codeLabelEquivalent'), inherited(fmt(false))]
        : applied('eval.form.codeLabelEquivalent', test.codeLabelEquivalent, g.codeLabelEquivalent));
    rows.push(applied('eval.form.maxNl2sqlTime', test.maxNl2sqlTimeMs, g.maxNl2sqlTimeMs));
    rows.push(applied('eval.form.maxSqlExecTime', test.maxSqlExecTimeMs, g.maxSqlExecTimeMs));
    rows.push(applied('eval.form.maxTotalToolCalls', test.maxTotalToolCalls, g.maxTotalToolCalls));
    return rows;
}

function cardHead(title, hint) {
    return '<div class="card__header card__header--bar">' + (hint
        ? '<div class="info-tip-head"><h3 class="card__title">' + title + '</h3>' + InfoTip.html(hint) + '</div>'
        : '<h3 class="card__title">' + title + '</h3>') + '</div>';
}

function loadingStatus() {
    return Loading.html();
}

function caseBodyHtml(test, g) {
    const id = esc(test.id);
    const drawn = test.starterDraw == null || test.starterDraw;
    const authoredLabel = '<div class="eval__sql-layer-label" data-sql-layer="authored"><span class="eval__sql-layer-name">'
        + esc(t('eval_result.sqlView.layer.authored')) + '</span></div>';
    const pendingCaption = (cid) => '<div id="' + cid + '" class="asql-sem-caption asql-sem-caption--pending" aria-hidden="true"><span class="asql-sem-legend">&nbsp;</span></div>';
    let html = caseDataHtml(test)
        + '<div class="eval__page-head"><span class="eval__glyph" aria-hidden="true"></span>'
        + '<div class="eval__page-title-wrap"><h2 class="eval__page-title" data-case-title>'
        + '<span class="eval__page-no">#' + esc(test.displayNo) + '</span>'
        + '<span id="eval-question-' + id + '">' + esc(test.inputQuestion) + '</span></h2>'
        + '<button type="button" class="link-button eval__page-title-toggle" data-case-title-toggle aria-expanded="false" hidden>'
        + esc(t('eval_explorer.case.titleExpand')) + '</button></div>'
        + '<div class="test__badge-group" id="eval-status-slot-' + id + '"></div>'
        + '<div class="test__time-display" id="eval-time-slot-' + id + '"></div>'
        + '<div class="eval__page-actions"></div></div>';
    if (test.description) html += '<p class="eval__sub">' + esc(test.description) + '</p>';
    html += '<div class="eval__sub pill-row">' + passLevelPill(test.passLevel)
        + '<span id="evalCaseProfile" class="pill pill--purple" hidden></span>'
        + '<span class="pill ' + (drawn ? 'pill--blue' : 'pill--neutral') + '" data-tooltip="' + esc(t('eval.form.starterDraw.desc')) + '">'
        + esc(t(drawn ? 'eval_explorer.case.starterDrawOn' : 'eval_explorer.case.starterDrawOff')) + '</span></div>';
    html += '<div id="eval-detail-' + id + '" class="eval__case-body">'
        + '<section class="card eval__card">' + cardHead(esc(t('eval_explorer.case.strip')), t('eval_explorer.case.strip.hint'))
        + '<div class="card__body" id="evalCaseStrip">' + loadingStatus() + '</div></section>'
        + '<div class="eval__cols"><div class="eval__cols-main">'
        + '<div class="eval__sqlview" id="evalCaseSqlView" role="group" aria-label="' + esc(t('eval_result.sqlView.label')) + '">'
        + '<span class="eval__sqlview-label">' + esc(t('eval_result.sqlView.label')) + '</span><div class="segmented segmented--sm">'
        + '<button type="button" class="segmented__option segmented__option--active" data-sql-view-mode="authored">' + esc(t('eval_result.sqlView.authored')) + '</button>'
        + '<button type="button" class="segmented__option" data-sql-view-mode="executed">' + esc(t('eval_result.sqlView.executed')) + '</button>'
        + '<button type="button" class="segmented__option" data-sql-view-mode="both">' + esc(t('eval_result.sqlView.both')) + '</button>'
        + '</div></div>'
        // Gold SQL
        + '<section class="card eval__card">' + cardHead('Gold SQL', t('eval_explorer.case.gold.hint')) + '<div class="card__body">'
        + authoredLabel
        + '<div data-sql-layer="authored" class="eval__editor-host">' + pendingCaption('eval-sl-caption-' + id)
        + sqlBoxMarkup('eval-gold-sql-' + test.id, '220px')
        + '<textarea id="eval-gold-sql-data-' + id + '" class="hidden">' + esc(test.goldSql) + '</textarea></div>'
        + '<div id="eval-gold-changes-' + id + '" data-sql-layer="authored"></div>'
        + '<div id="eval-gold-exec-' + id + '"></div>'
        + '</div></section>'
        // Predicted SQL — 칸 끝의 [Trace] 자리(evalCaseTraceSlot)는 보이는 결과의 Workflow 로 간다.
        + '<section class="card eval__card"><div class="card__header card__header--bar">'
        + '<h3 class="card__title" id="evalCasePredTitle">' + esc(t('eval.list.predictedSql')) + '</h3>'
        + '<span class="card__subtitle" id="evalCasePredHint"></span><div class="card__actions" id="evalCaseTraceSlot"></div></div>'
        + '<div class="card__body">' + authoredLabel + pendingCaption('eval-sl-caption-mirror-' + id)
        + '<div id="eval-pred-slot-' + id + '" class="eval__pred-slot"><div class="test__placeholder eval__pred-placeholder" data-sql-layer="authored">'
        + '<span class="test__placeholder-text">' + esc(t('eval.list.predPlaceholder')) + '</span></div></div>'
        + '<div id="eval-pred-exec-' + id + '"></div><div id="eval-pred-error-' + id + '"></div></div></section>'
        // Result
        + '<section class="card eval__card">' + cardHead(esc(t('eval_explorer.case.result'))) + '<div class="card__body">'
        + '<div id="eval-eval-slot-' + id + '" class="eval__eval-slot"></div>'
        + '<p class="eval__muted" id="evalCaseNoResult" hidden>' + esc(t('eval_explorer.case.noResult')) + '</p>'
        + '</div></section>'
        + '</div><div class="eval__cols-side">'
        + '<section class="card eval__card"><div class="card__header card__header--bar eval__card-head--count">'
        + '<h3 class="card__title">' + esc(t('eval_explorer.case.uses')) + '</h3>'
        + '<span class="pill pill--neutral pill--rounded" id="evalCaseUsesCount" hidden></span></div>'
        + '<div id="evalCaseUses">' + loadingStatus() + '</div></section>'
        + '<section class="card eval__card">' + cardHead('Trajectory', t('eval_explorer.case.trajectory.hint'))
        + '<div id="evalCaseTrajectory">' + loadingStatus() + '</div></section>'
        + '<section class="card eval__card"><div class="card__header card__header--bar eval__card-head--count">'
        + '<h3 class="card__title">' + esc(t('eval_explorer.case.twins')) + '</h3>'
        + '<span class="pill pill--neutral pill--rounded" id="evalCaseTwinsCount" hidden></span></div>'
        + '<div id="evalCaseTwins">' + loadingStatus() + '</div></section>';
    // 이 케이스가 실제로 채점되는 값. 비운 항목은 전역값을 물려받으므로 "(전역)" 을 붙여 값 자체를 보인다.
    if (g) {
        html += '<section class="card eval__card"><div class="card__header card__header--bar"><h3 class="card__title">Eval Settings</h3></div>'
            + '<ul class="eval__refs">' + appliedRows(test, g).map(row => '<li class="eval__refs-item"><div class="eval__refs-main">'
                + '<span>' + esc(row[0]) + '</span><div class="eval__refs-via">' + esc(row[1]) + '</div></div></li>').join('')
            + '</ul></section>';
    }
    return html + '</div></div></div>';
}

// 빼놓은 Held-out Eval Case 가 있으면 그 번호가 없는 것인지 가린 것인지 화면은 모른다 — 없다고 잘라 말하지 않는다.
function missingText(no, list) {
    return list && list.heldOutNotShown ? t('eval_explorer.case.missingOrHeldOut', no, list.heldOutNotShown)
        : t('eval_explorer.case.missing', no);
}

/** 페이지 몸통 — `caseItem` 이 없으면 빈 상태, `error` 면 못 읽은 까닭. 결과 칸 id 는 목록 행과 같다. */
function caseFragmentHtml(no, caseItem, list, error) {
    return '<div data-eval-case data-eval-scope' + attr('version-id', list && list.versionId)
        + attr('eval-case-id', caseItem ? caseItem.id : '') + attr('display-no', no) + '>'
        + '<div class="eval__crumb"><a href="' + esc(F().casesRoot()) + '" data-case-back>' + esc(t('eval.tab.cases')) + '</a>'
        + '<span id="evalCaseCrumbGroup"></span></div>'
        + (error != null ? '<div class="alert alert--error alert--compact"><div class="alert__content"><p class="alert__message">' + esc(error) + '</p></div></div>' : '')
        + (!caseItem && error == null ? '<div class="empty-state"><p>' + esc(missingText(no, list)) + '</p></div>' : '')
        + (caseItem ? caseBodyHtml(caseItem, list && list.globalEvalSettings) : '')
        + '</div>';
}

// web_quvi 의 `/fragments/case` — 지금 version 에서 그 번호의 Eval Case(번호 거르기는 DB id 도 맞춰 주므로 쓰지 않는다). Eval Run 의
// 결과를 그 run 의 Version 에서 열었으면 그 Version 의 것이다.
async function loadFragment(no) {
    const view = document.getElementById('evalCaseView');
    if (!view) return false;
    const seq = ++current.seq;
    Loading.into(view);
    let list = null;
    let error = null;
    try {
        list = await EvalAPI.evalCases({ versionId: EvalUIHelpers.viewVersionId() });
    } catch (e) {
        error = e.message;
    }
    if (seq !== current.seq) return false;
    const caseItem = list ? (list.tests || []).find(x => x.displayNo === no) || null : null;
    view.innerHTML = caseFragmentHtml(no, caseItem, list, error);
    current.versionIndex = list ? { rows: Promise.resolve((list.tests || []).map(indexRow)) } : null;
    return true;
}

async function open(no) {
    current.no = no;
    current.versionIndex = null;
    if (!(await loadFragment(no))) return;
    const r = root();
    if (!r) return;
    current.evalCaseId = r.dataset.evalCaseId ? parseInt(r.dataset.evalCaseId, 10) : null;
    nameViewVersion();
    EvalSqlLayers.sync();
    EvalCaseNav.render();
    if (current.evalCaseId == null) return;
    const id = current.evalCaseId;
    if (listTitle == null) listTitle = document.title;
    document.title = '#' + no + ' · ' + questionHead();
    watchTitle(r);
    // 칸을 칠하고 Semantic Layer 색을 건다.
    EvalResultRenderer.mountEditors(id);
    renderTrajectory();
    // 판정 이력은 최신 결과와 무관한 요청이라 기다리지 않는다. 쓰는 Semantic Layer·거의 같은 케이스는 결과가 store 에 들어온 뒤에
    // 그린다(참조는 결과의 pred SQL 로 뽑는다) — 기다리는 동안 그 두 칸은 불러오는 중으로 선다.
    renderHistory();
    Loading.update(document.getElementById('evalCaseUses'));
    Loading.update(document.getElementById('evalCaseTwins'));
    current.showing = id;
    await showResult();
    if (current.showing === id) current.showing = null;
    renderUses();
    renderTwins();
}

// 다른 Version 의 Eval Case 를 보는 중이면 그 Version 을 읽기 전용 안내 줄에 이름(versionPill 의 글자)으로 적는다. 화면이 설 때 한 번.
let viewVersionNamed = null;
async function nameViewVersion() {
    const v = EvalUIHelpers.viewVersionId();
    if (!v || viewVersionNamed === v) return;
    viewVersionNamed = v;
    let label;
    try {
        const versions = await SemanticLayerAPI.listVersions();
        const row = (Array.isArray(versions) ? versions : []).find(x => String(x.versionId) === String(v));
        label = versionLabel(row || { versionId: v });
    } catch (e) {
        // 이름을 못 읽어도 안내 줄은 id 로 선다.
        return;
    }
    EvalUIHelpers.setViewVersionLabel(v, label);
}

// 제목이 잘렸을 때만 [전체 보기] 를 세운다 — 잘리는지는 폭이 정하므로 폭이 바뀔 때마다 다시 잰다.
let titleObserver = null;
function watchTitle(r) {
    if (titleObserver) titleObserver.disconnect();
    const title = r.querySelector('[data-case-title]');
    const toggle = r.querySelector('[data-case-title-toggle]');
    if (!title || !toggle || !window.ResizeObserver) return;
    titleObserver = new ResizeObserver(() => {
        if (!title.classList.contains('eval__page-title--open')) toggle.hidden = title.scrollHeight <= title.clientHeight + 1;
    });
    titleObserver.observe(title);
}

function close() {
    if (listTitle != null) { document.title = listTitle; listTitle = null; }
    current = { no: null, evalCaseId: null, seq: current.seq + 1, showing: null, versionIndex: null };
}

// ── 결과 — 최신 또는 주소의 run ──

async function showResult() {
    const id = current.evalCaseId;
    const runId = F().getAddress().run;
    if (runId) {
        await showRunResult(id, runId);
    } else {
        if (!EvalStore.has(id)) {
            paintResultLoading(id);
            await EvalCases.ensureLatestResults();
        }
        // 아직 store 에 없으면(진입 직후) 최신 결과 응답에서 바로 꺼낸다.
        if (!EvalStore.has(id)) {
            const latest = EvalCases.latestResult(id);
            if (latest) EvalStore.set(id, latest);
        }
    }
    if (id !== current.evalCaseId) return;
    paintResult();
    EvalCases.ensureResultDetail(id);
}

/** 그 run 이 이 케이스를 돌렸으면 그 결과를, 아니면 결과 칸이 그렇다고 말한다. 결과는 case_key 로 짝지은 것이다. */
async function showRunResult(id, runId) {
    const empty = document.getElementById('evalCaseNoResult');
    // 받지 못한 것은 받지 못했다고 말한다 — "돌리지 않았다" 로 적으면 run 이력에 대한 거짓말이 된다.
    const failed = (e) => { if (empty) empty.textContent = t('eval_explorer.case.resultFailed', e.message); };
    let resultId = null;
    let heldOut = 0;
    try {
        const v = EvalUIHelpers.getVersionId();
        const data = await EvalAPI.runCases(runId, v ? { viewVersionId: Number(v) } : {});
        const row = ((data && data.rows) || []).find(r => r.viewEvalCaseId === id && r.now);
        resultId = row ? row.now.resultId : null;
        heldOut = (data && data.heldOutNotShown) || 0;
    } catch (e) {
        EvalStore.clearForTest(id);
        failed(e);
        return;
    }
    if (empty) empty.textContent = resultId ? t('eval_explorer.case.noResult') : t(heldOut ? 'eval_explorer.case.runNoteMissingOrHeldOut' : 'eval_explorer.case.runNoteMissing', runId);
    if (!resultId) {
        EvalStore.clearForTest(id);
        return;
    }
    // 받은 것이 결과 상세다 — 상세까지 얹어 두면 결과 칸을 한 번만 그리고 상세를 다시 받지 않는다.
    try {
        const dto = await EvalCases.resultDetail(resultId);
        const existing = EvalStore.get(id);
        if (existing && existing._detailLoaded && String(existing.resultId) === String(resultId)) return;
        if (dto) EvalStore.set(id, EvalCases.applyResultDetail(EvalCases.mapResult(dto), dto));
        else EvalStore.clearForTest(id);
    } catch (e) {
        EvalStore.clearForTest(id);
        failed(e);
    }
}

function paintResult() {
    const id = current.evalCaseId;
    const result = EvalStore.get(id);
    // 지금 Branch 가 정해지기 전에는 최신 결과를 묻지 않는다 — 결과가 없다고 적지 않고 불러오는 중으로 둔다.
    if (!result && awaitingBranch()) { paintResultLoading(id); return; }
    if (result) EvalResultRenderer.renderRow(id, result);
    else EvalResultRenderer.clearRow(id);
    paintResultOrigin(result);
}

function awaitingBranch() {
    return !F().getAddress().run && EvalCases.awaitingBranch();
}

// 결과를 받기 전 — 결과 칸·실행문 칸이 "돌리지 않았다" 고 적으면 위의 카드는 읽는 중이라는데 아래는 결과가 없다고 한다.
function paintResultLoading(id) {
    Loading.into(document.getElementById('eval-eval-slot-' + id));
    EvalSqlLayers.renderLoading(id);
    paintResultOrigin(null, true);
    const empty = document.getElementById('evalCaseNoResult');
    if (empty) empty.hidden = true;
}

/** 결과 칸 둘레 — 결과가 없다는 문장, 어느 Eval Run 의 것인지, 그 Trace, 그 Eval Profile. */
function paintResultOrigin(result, loading) {
    paintProfile(result, loading);
    const empty = document.getElementById('evalCaseNoResult');
    if (empty) empty.hidden = !!result;
    const slot = document.getElementById('evalCaseTraceSlot');
    const hint = document.getElementById('evalCasePredHint');
    if (slot) {
        const trace = result ? traceHref(result.workflowId) : null;
        slot.innerHTML = trace ? '<a class="button button--dark button--xs" href="' + esc(trace) + '">Trace</a>' : '';
    }
    if (hint) hint.textContent = result && result.runId ? t('eval_explorer.case.fromRun', result.runId) : '';
}

// 칩은 보이는 결과가 쓴 Eval Profile 이다 — 결과가 없을 때만 케이스의 것(다음 실행이 쓸 것)이고, 받는 중에는 세우지 않는다.
function paintProfile(result, loading) {
    const pill = document.getElementById('evalCaseProfile');
    if (!pill) return;
    const data = caseData();
    const caseProfile = (data && data.dataset.evalProfile) || '';
    const profile = loading ? '' : result ? (result.evalProfile || '') : caseProfile;
    pill.hidden = !profile;
    if (!profile) return;
    pill.textContent = t('eval_explorer.case.profile', profile);
    let tip = result ? t('eval_explorer.case.profileOfResult') : t('eval_explorer.case.profileOfCase');
    if (result && caseProfile !== profile) {
        tip += ' ' + (caseProfile ? t('eval_explorer.case.profileNow', caseProfile) : t('eval_explorer.case.profileNowNone'));
    }
    pill.setAttribute('data-tooltip', tip);
}

// ── 판정 이력 ──

async function renderHistory() {
    const box = document.getElementById('evalCaseStrip');
    if (!box || current.evalCaseId == null) return;
    const id = current.evalCaseId;
    Loading.update(box);
    let rows;
    try {
        rows = await EvalAPI.caseHistory(id, HISTORY_LIMIT);
    } catch (e) {
        if (id === current.evalCaseId) box.innerHTML = Loading.failHtml(e.message);
        return;
    }
    if (id !== current.evalCaseId) return;
    rows = Array.isArray(rows) ? rows : [];
    if (!rows.length) {
        box.innerHTML = '<p class="eval__muted">' + esc(t('eval_explorer.case.historyEmpty')) + '</p>';
        return;
    }
    const pinned = F().getAddress().run;
    const cells = rows.map(r => {
        const cls = BUCKET_CLASS[r.bucket] || 'neutral';
        const when = TimeText.text(r.runStartedAt, { zone: globalThis.QuviServerTime.zone });
        const version = r.branchName ? (r.branchName + (r.versionNumber != null && r.branchName === 'main' ? ' v' + r.versionNumber : '')) : '';
        const tip = t('eval_explorer.case.stripCell', r.runId, version, bucketLabel(r.bucket), when);
        const pinnedHere = String(pinned) === String(r.runId);
        const attrs = ' class="eval__strip-cell eval__strip-cell--' + cls + (pinnedHere ? ' eval__strip-cell--pinned' : '')
            + '" data-tooltip="' + esc(tip) + '" aria-label="' + esc(tip) + '"';
        const label = '<span>#' + esc(r.runId) + '</span>';
        const trace = traceHref(r.workflowId);
        return trace ? '<a' + attrs + ' href="' + esc(trace) + '">' + label + '</a>' : '<span' + attrs + '>' + label + '</span>';
    }).join('');
    box.innerHTML = '<div class="eval__strip">' + cells + '</div>' + historySentence(rows);
}

/** 맨 끝에서 이어진 같은 판정이 몇 번인지, 그 앞에서 무엇이었는지 — "언제부터" 의 답. */
function historySentence(rows) {
    const judged = rows.filter(r => r.bucket && r.bucket !== 'NOT_JUDGED');
    if (!judged.length) return '';
    const last = judged[judged.length - 1];
    let streak = 0;
    for (let i = judged.length - 1; i >= 0 && judged[i].bucket === last.bucket; i--) streak++;
    const prev = judged.length > streak ? judged[judged.length - streak - 1] : null;
    const first = judged[judged.length - streak];
    let text;
    if (!prev) text = judged.length === 1 ? t('eval_explorer.case.historyOne', bucketLabel(last.bucket))
        : t('eval_explorer.case.historyAll', streak, bucketLabel(last.bucket));
    else text = t('eval_explorer.case.historySince', bucketLabel(last.bucket), first.runId, bucketLabel(prev.bucket));
    return '<p class="eval__muted eval__strip-note">' + esc(text)
        + (prev ? ' <a href="' + esc(runHref(first.runId) + '?compare=' + prev.runId) + '">'
            + esc(t('eval_explorer.case.compareRuns', prev.runId, first.runId)) + '</a>' : '') + '</p>';
}

// ── 이 케이스가 쓰는 Semantic Layer ──

let modelCache = { versionId: null, byTable: null };

async function modelsByTable() {
    const v = EvalUIHelpers.getVersionId();
    if (!v) return null;
    if (modelCache.versionId === v && modelCache.byTable) return modelCache.byTable;
    try {
        const models = await SemanticLayerAPI.getSemanticTables();
        const map = new Map();
        (models || []).forEach(m => {
            if (m.tableName) map.set(bareTable(m.tableName), m);
            if (m.name && !map.has(String(m.name).toLowerCase())) map.set(String(m.name).toLowerCase(), m);
        });
        modelCache = { versionId: v, byTable: map };
        return map;
    } catch (e) {
        return null;
    }
}

function slHref(params) {
    const p = new URLSearchParams(params);
    return base() + '/semantic-layer?' + p.toString();
}

async function renderUses() {
    const box = document.getElementById('evalCaseUses');
    const count = document.getElementById('evalCaseUsesCount');
    if (!box || current.evalCaseId == null) return;
    const id = current.evalCaseId;
    Loading.update(box);
    // 결과가 아직 오지 않았으면 agent 가 무엇을 읽었는지 모른다 — Gold SQL 몫만으로 "없다" 고 적지 않는다.
    if (!EvalStore.has(id) && (resultsPending || awaitingBranch())) return;
    await EvalSlReferences.fetchForEvalCaseIds([id]);
    if (id !== current.evalCaseId) return;
    const refs = EvalSlReferences.get(id);
    const models = await modelsByTable();
    if (id !== current.evalCaseId) return;
    if (!refs) {
        box.innerHTML = '<p class="eval__refs-empty">' + esc(t('eval_explorer.case.usesUnavailable')) + '</p>';
        return;
    }
    if (refs.error) {
        const at = unreadableAt(refs.error);
        box.innerHTML = at
            ? '<p class="eval__refs-empty" title="' + esc(refs.error) + '">' + esc(at) + '</p>'
            : '<p class="eval__refs-empty">' + esc(t('eval_case.slRefs.analysisFailed')) + ' — ' + esc(refs.error) + '</p>';
        return;
    }
    const goldTables = (refs.tables || []).map(bareTable);
    const predTables = ((refs.predRefs && refs.predRefs.tables) || []).map(bareTable);
    const tables = Array.from(new Set(goldTables.concat(predTables)));
    // table 이 빈 열은 그 열이 든 묶음(Gold 또는 agent)이 테이블 하나만 읽었을 때만 그 테이블 몫이다.
    const columnsOf = (refSet, ownTables, table) => (refSet && refSet.columns || [])
        .filter(c => c.column && (c.table ? bareTable(c.table) === table : ownTables.length === 1 && ownTables[0] === table))
        .map(c => c.column);
    const items = tables.map(table => {
        const m = models ? models.get(table) : null;
        const name = m ? m.name : table;
        const goldCols = Array.from(new Set(columnsOf(refs, goldTables, table)));
        const predCols = Array.from(new Set(columnsOf(refs.predRefs, predTables, table))).filter(c => goldCols.indexOf(c) < 0);
        const colLinks = cols => cols.map(c => m
            ? '<a href="' + esc(slHref({ model: m.name, element: c })) + '">' + esc(c) + '</a>' : esc(c)).join(' · ');
        let via = colLinks(goldCols);
        if (goldTables.indexOf(table) < 0) {
            via = colLinks(predCols);
            via += (via ? ' · ' : '') + esc(t('eval_explorer.case.usesPredOnly'));
        } else if (predCols.length) via += (via ? ' · ' : '') + '<span class="eval__muted">' + esc(t('eval_explorer.case.usesPredAlso', predCols.join(', '))) + '</span>';
        return '<li class="eval__refs-item"><span class="eval__kind" aria-hidden="true"></span>'
            + '<div class="eval__refs-main">' + (m ? '<a href="' + esc(slHref({ model: m.name })) + '">' + esc(name) + '</a>' : '<span>' + esc(name) + '</span>')
            + (via ? '<div class="eval__refs-via">' + via + '</div>' : '') + '</div>'
            + (m ? '' : '<span class="status-badge status-badge--warning" data-tooltip="' + esc(t('eval_explorer.case.noModel.tooltip')) + '">'
                + esc(t('eval_explorer.case.noModel')) + '</span>')
            + '</li>';
    });
    if (count) { count.hidden = !items.length; count.textContent = String(items.length); }
    box.innerHTML = items.length ? '<ul class="eval__refs">' + items.join('') + '</ul>'
        : '<p class="eval__refs-empty">' + esc(t('eval_explorer.case.usesNone')) + '</p>';
}

// ── 선언한 Trajectory ──

function renderTrajectory() {
    const box = document.getElementById('evalCaseTrajectory');
    const data = caseData();
    if (!box || !data) return;
    let decl = null;
    try { decl = JSON.parse(data.dataset.trajectory || 'null'); } catch (e) { decl = null; }
    const expected = (decl && decl.expectedCalls) || [];
    const prohibited = (decl && decl.prohibitedCalls) || [];
    if (!expected.length && !prohibited.length) {
        box.innerHTML = '<p class="eval__refs-empty">' + esc(t('eval_explorer.case.trajectoryNone')) + '</p>';
        return;
    }
    const callText = c => c.tool + ((c.arguments || []).length
        ? '(' + c.arguments.map(a => (a.polarity === 'MUST_NOT_CONTAIN' ? '¬' : '') + (a.aliases || []).join('|')).join(', ') + ')' : '');
    const li = (kind, c, i) => '<li class="eval__refs-item">'
        + '<span class="pill ' + (kind === 'expected' ? 'pill--green' : 'pill--red') + '">' + (kind === 'expected' ? 'Expected Call' : 'Prohibited Call') + '</span>'
        + '<div class="eval__refs-main"><span class="eval__mono">' + esc(callText(c)) + '</span>'
        + (kind === 'expected' ? '<div class="eval__refs-via">' + esc(t('eval_explorer.case.trajectoryOrder', i + 1)) + '</div>' : '')
        + '</div></li>';
    box.innerHTML = '<ul class="eval__refs">' + expected.map((c, i) => li('expected', c, i)).join('')
        + prohibited.map(c => li('prohibited', c, 0)).join('') + '</ul>';
}

// ── 거의 같은 케이스 ──

async function renderTwins() {
    const box = document.getElementById('evalCaseTwins');
    const count = document.getElementById('evalCaseTwinsCount');
    if (!box || current.evalCaseId == null) return;
    const id = current.evalCaseId;
    const cls = await EvalCaseNav.classification('duplicates');
    if (id !== current.evalCaseId) return;
    const key = cls && cls.evalCaseIdToGroupKey ? cls.evalCaseIdToGroupKey[id] : null;
    const group = key && key !== 'unclassified' ? (cls.groups || []).find(g => g.groupKey === key) : null;
    const others = group ? (group.evalCaseIds || []).filter(x => x !== id) : [];
    if (count) { count.hidden = !others.length; count.textContent = String(others.length); }
    if (!others.length) {
        box.innerHTML = cls ? '<p class="eval__refs-empty">' + esc(t(cls.heldOutNotShown ? 'eval_explorer.case.twinsNoneShown' : 'eval_explorer.case.twinsNone')) + '</p>' : Loading.html();
        return;
    }
    const rows = new Map();
    others.forEach(other => {
        const no = EvalCaseNav.displayNoOf(other);
        const row = no != null ? EvalCaseNav.indexRow(no) : null;
        if (row) rows.set(other, row);
    });
    // navigator 색인은 목록의 거르기를 따르고 늦게도 온다 — 거기 없는 것은 거르기 없는 이 version 의 색인에서 찾는다.
    if (others.some(other => !rows.has(other))) {
        let all;
        try {
            all = await versionIndex();
        } catch (e) {
            if (id === current.evalCaseId) box.innerHTML = Loading.failHtml(e.message);
            return;
        }
        if (id !== current.evalCaseId) return;
        (Array.isArray(all) ? all : []).forEach(r => { if (!rows.has(r.id) && others.indexOf(r.id) >= 0) rows.set(r.id, r); });
    }
    box.innerHTML = '<ul class="eval__refs">' + others.map(other => {
        const row = rows.get(other);
        const result = EvalStore.get(other);
        const badge = result ? '<span class="status-badge status-badge--' + (BUCKET_CLASS[result.bucket || 'NOT_JUDGED'] || 'neutral') + '">'
            + esc(EvalUIHelpers.verdictLabel(EvalUIHelpers.verdictBucket(result), result.verdictDetail)) + '</span>' : '';
        // 색인에도 없으면 내부 id 는 사람이 아는 번호가 아니고 열 주소도 없다 — 링크가 아닌 글로 선다.
        const name = row
            ? '<a href="' + esc(F().casesRoot() + '/' + row.displayNo + frameLocation.search) + '" data-case-open="' + esc(row.displayNo) + '">'
                + esc('#' + row.displayNo + ' ' + (row.inputQuestion || '')) + '</a>'
            : '<span class="eval__muted">' + esc(t('eval_explorer.case.twinsMissing')) + '</span>';
        return '<li class="eval__refs-item"><span class="eval__kind eval__kind--case" aria-hidden="true"></span>'
            + '<div class="eval__refs-main">' + name
            + '<div class="eval__refs-via">' + esc(t('eval_explorer.case.twinsVia')) + '</div></div>'
            + (badge ? '<span class="eval__refs-badge">' + badge + '</span>' : '') + '</li>';
    }).join('') + '</ul>';
}

// 몸통을 그릴 때 받은 그 version 의 Eval Case 전부가 색인이다(web_quvi 는 `/case-index` 를 한 번 더 물었다). 못 받았으면 다시 묻는다.
function versionIndex() {
    if (current.versionIndex) return current.versionIndex.rows;
    const rows = EvalAPI.evalCases({ versionId: EvalUIHelpers.viewVersionId() }).then(list => (list.tests || []).map(indexRow));
    const entry = { rows };
    current.versionIndex = entry;
    rows.catch(() => { if (current.versionIndex === entry) current.versionIndex = null; });
    return rows;
}

// ── 손잡이 ──

function onClick(e) {
    const titleToggle = e.target.closest('[data-case-title-toggle]');
    if (titleToggle) {
        const opened = titleToggle.parentElement.querySelector('[data-case-title]').classList.toggle('eval__page-title--open');
        titleToggle.setAttribute('aria-expanded', String(opened));
        titleToggle.textContent = t(opened ? 'eval_explorer.case.titleCollapse' : 'eval_explorer.case.titleExpand');
    }
}

let bound = false;

export const EvalCasePage = {
    open: (no) => {
        if (!bound) {
            const view = document.getElementById('evalCaseView');
            if (view) { view.addEventListener('click', onClick); bound = true; }
        }
        return open(no);
    },
    close,
    /** 최신 결과를 다시 읽기 시작했다 — 연 케이스에 아직 결과가 없으면 칸을 불러오는 중으로 둔다. */
    resultsLoading: () => {
        resultsPending = true;
        if (current.evalCaseId == null || F().getAddress().run || EvalStore.has(current.evalCaseId)) return;
        paintResultLoading(current.evalCaseId);
    },
    /** 최신 결과가 도착했다 — 연 케이스의 칸·이력을 다시 맞춘다. */
    resultsArrived: () => {
        resultsPending = false;
        if (current.evalCaseId == null) return;
        if (!F().getAddress().run) {
            const empty = document.getElementById('evalCaseNoResult');
            if (empty) empty.textContent = t('eval_explorer.case.noResult');
            // 이미 그려진 칸은 다시 그리지 않는다 — 둘레만 결과와 맞춘다.
            const slot = document.getElementById('eval-status-slot-' + current.evalCaseId);
            if (!slot || !slot.innerHTML.trim()) paintResult();
            else paintResultOrigin(EvalStore.get(current.evalCaseId));
        }
        // 늦게 온 결과는 열 때 받은 상세가 없는 새 엔트리다 — 결과표를 다시 받는다. 여는 중이면 열기가 맞춘다.
        if (current.showing !== current.evalCaseId) EvalCases.ensureResultDetail(current.evalCaseId);
        if (current.showing !== current.evalCaseId) renderUses();
        renderTwins();
    },
    /** 결과가 바뀌었다(web_quvi 의 `eval:results-changed`). 실행 driver 가 없으니 판정 이력은 열 때 읽은 그대로다. */
    resultsChanged: () => {},
    /** 참조·거의 같은 케이스는 version 이 정해져야 읽힌다 — version 줄이 다시 읽은 뒤 다시 그린다. */
    versionLoaded: () => {
        if (current.evalCaseId == null) return;
        renderUses();
        renderTwins();
    },
    /** 다시 보이면 참조 캐시가 비워졌다 — 다른 탭·agent 가 고친 Semantic Layer 로 "쓰는 것" 과 칸의 색을 다시 뽑는다. */
    onVisible: () => {
        if (current.evalCaseId == null) return;
        renderUses();
        EvalSlReferences.decorateRow(current.evalCaseId);
    },
    currentEvalCaseId: () => current.evalCaseId,
    currentQuestionHead: questionHead
};
