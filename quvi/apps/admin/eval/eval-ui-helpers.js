/**
 * web_quvi eval/eval/eval-ui-helpers.js 의 사본 — Eval 화면들이 함께 쓰는 주소 뿌리·판정 이름·알림·다른 Version 안내·
 * Trajectory 묶기. 다른 것은 넷이다.
 *  - Universe·active branch 를 hidden input(`#universeIdInput`·`#evalVersionSelect`)에서 읽던 것: 도구는 부른 사람의 Universe 를 읽고,
 *    지금 Branch 는 version 줄(version/version-bar.js)이 안다.
 *  - Monaco 편집기를 띄우던 것(initEditorsForEval): 앱은 Monaco 를 싣지 않는다 — Eval Case 페이지가 읽기 전용 SQL 칸을 그린다.
 *  - 다른 화면으로 넘기는 것(콘솔 대화 화면의 작성기·flash·sessionStorage): 앱 문서는 저장소가 없고 콘솔 대화 화면은 앱 밖이다.
 *  - 쓰기 잠금·고른 것 줄: 앱에는 쓰는 손잡이도 고른 것에 거는 조작도 없다 — 채팅에서 에이전트가 한다.
 */
import { VersionBar } from '../version/version-bar.js';

/** 앱 안 화면의 주소 뿌리 — web_quvi 의 `API_BASE_URL + '/admin'`. 앱의 주소는 frame-history 에 산다(core/screens.js). */
function getViewBasePath() {
    return '/admin';
}

// 목록이 없는 자리(연 Eval Case)는 같은 값을 `[data-eval-scope]` 에 싣는다.
function listFragment() {
    return document.querySelector('#evalListContainer .eval__list-fragment')
        || document.querySelector('[data-eval-scope]');
}

/** version 줄이 읽은 지금 Branch — web_quvi 의 `#evalVersionSelect`. 아직 모르면 null. */
function activeVersion() {
    const v = VersionBar.current();
    return v && v.versionId != null ? v : null;
}

// Eval Cases 화면의 주소 — 거르기 모듈이 실린 화면에서만 있다(그 모듈이 이 모듈을 import 하므로 거꾸로 import 하지 않고 건네받는다).
let casesAddress = () => null;
function readCasesAddressWith(read) { casesAddress = read; }

// Eval Run 의 결과를 그 run 의 Version 에서 연 Eval Case(주소의 version=)를 보는 중이면 그 Version — 지금 Branch 와 같으면 null.
// 지금 Branch 를 아직 모르면 주소의 Version 이다: 다르다고 판명될 수 있어 그동안도 그 Version 을 읽는다.
function viewVersionId() {
    const a = casesAddress();
    if (!a || a.no == null || !a.version) return null;
    const active = activeVersion();
    return active && String(active.versionId) === String(a.version) ? null : String(a.version);
}

// 그 Version 의 이름(versionPill 의 글자) — 화면이 Version 목록을 읽어 채운다. 채우기 전에는 id 로 적는다.
let viewVersionName = null;
function setViewVersionLabel(versionId, label) {
    viewVersionName = { versionId: String(versionId), label };
    showReadOnlyNotice();
}

// Eval Case 는 version 마다 따로 있다. 지금 Branch 를 아직 모르면 보이는 목록의 version 을 쓴다.
function getVersionId() {
    const view = viewVersionId();
    if (view) return view;
    const v = activeVersion();
    if (v) return String(v.versionId);
    const frag = listFragment();
    return frag && frag.dataset.versionId ? frag.dataset.versionId : null;
}

// run 의 Version 을 보는 중이면 그 Version 의 이름과 어느 Eval Run 의 결과인지 — 아니면 null.
function viewVersionNotice() {
    const view = viewVersionId();
    if (!view) return null;
    const run = casesAddress().run;
    const label = viewVersionName && viewVersionName.versionId === view ? viewVersionName.label : '#' + view;
    return run ? I18n.t('eval.readOnly.runVersion', label, run) : I18n.t('eval.readOnly.viewVersion', label);
}

/**
 * 다른 Version 안내 — run 의 Version 에서 연 Eval Case 면 그 Version 과 Eval Run 을 화면 머리에 적는다. version 이 정해지거나 목록이
 * 갈릴 때마다 부른다.
 */
function showReadOnlyNotice() {
    const reason = viewVersionNotice();
    const notice = document.getElementById('evalReadOnlyNotice');
    if (!notice) return;
    notice.hidden = !reason;
    const message = notice.querySelector('.alert__message');
    if (message && reason) message.textContent = reason;
}

function showAlert(message, type = 'success') {
    if (typeof SemanticUtils !== 'undefined' && SemanticUtils.showAlert) {
        SemanticUtils.showAlert(message, type);
    }
}

/**
 * Trajectory(toolCallSteps: [{turnIndex, seq, tool, arguments}])을 턴별로 묶고 각 턴 안에서 seq 로 정렬해 [{turnIndex, steps}] 로
 * 돌려준다. 두 화면(케이스·run 상세)이 같은 순서를 보게 하려고 여기 하나로 둔다.
 */
function groupToolCallSteps(steps) {
    if (!Array.isArray(steps) || steps.length === 0) return [];
    const byTurn = new Map();
    steps.forEach(s => {
        if (!s) return;
        const turn = s.turnIndex || 0;
        if (!byTurn.has(turn)) byTurn.set(turn, []);
        byTurn.get(turn).push(s);
    });
    return Array.from(byTurn.keys()).sort((a, b) => a - b).map(turnIndex => ({
        turnIndex,
        steps: byTurn.get(turnIndex).slice().sort((a, b) => (a.seq || 0) - (b.seq || 0))
    }));
}

function toolCallStepsOfTurn(steps, turnIndex) {
    const group = groupToolCallSteps(steps).find(g => g.turnIndex === turnIndex);
    return group ? group.steps : [];
}

// 파싱 실패로 도구 이름이 없는 호출도 자리를 지킨다 — 빼면 그 뒤 호출의 순번이 밀린다.
function toolCallName(step) {
    return (step && step.tool) || I18n.t('eval_main.toolCall.unnamed');
}

// 통은 quvi-data 가 가른다(콘솔·agent 와 한 판정) — 여기서는 결과에 실린 값을 화면 말로 옮기기만 한다.
const BUCKET_TOKEN = {
    PASS: 'pass', GRAIN: 'grain', RANGE: 'range', UNDECIDABLE: 'undecidable', FAIL: 'fail', NOT_JUDGED: 'notJudged'
};

/** 결과 하나를 pass / grain / range / undecidable / fail / notJudged / pending 중 하나로 — 배지·거르기·이력이 같은 값을 쓴다. */
function verdictBucket(r) {
    if (!r) return 'notRun';
    if (r.pending) return 'pending';
    return BUCKET_TOKEN[r.bucket] || 'notJudged';
}

/** 운영자 콘솔은 영어 — 번역하지 않는다. */
function verdictLabel(bucket, detail) {
    switch (bucket) {
        case 'pass': return I18n.t('eval_main.verdict.pass');
        case 'grain': return detail === 'PRED_COARSER' ? I18n.t('eval_main.verdict.grainCoarser')
            : detail === 'PRED_FINER' ? I18n.t('eval_main.verdict.grainFiner')
            : I18n.t('eval_main.verdict.grain');
        case 'range': return detail ? I18n.t('eval_main.verdict.rangeDetail', detail)
            : I18n.t('eval_main.verdict.range');
        case 'undecidable': return I18n.t('eval_main.verdict.undecidable');
        case 'pending': return I18n.t('eval_main.verdict.pending');
        case 'notJudged': return I18n.t('eval_main.verdict.notJudged');
        case 'fail': return I18n.t('eval_main.verdict.fail');
        default: return '';
    }
}

export const EvalUIHelpers = {
    getViewBasePath, getVersionId, viewVersionId, setViewVersionLabel, readCasesAddressWith, activeVersion, showReadOnlyNotice, showAlert,
    groupToolCallSteps, toolCallStepsOfTurn, toolCallName, verdictBucket, verdictLabel
};
