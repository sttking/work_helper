// web_quvi eval/eval/eval-sql-layers.js 의 사본 — Eval Case 페이지의 gold/pred SQL 을 두 층(작성 원문 · 실행문)으로 보인다.
//
// 작성 원문은 읽기 전용 SQL 칸(sql-view.js)이 맡고, 실행문은 이 모듈이 읽기 전용 <pre> 로 그린다. 어느 층이 보이는지는 케이스 본문
// (#eval-detail-{id})의 data-sql-view 와 CSS 가 정한다 — 나중에 그려지는 칸도 마크업에 data-sql-layer 만 달면 같은 선택을 따른다.
// 속성이 없으면(목록 행) 작성 원문만 보인다. 실행문의 [복사] 는 없다 — frame 은 클립보드에 쓸 수 없다(version 줄의 복사 단추와 같다).

const MODES = ['authored', 'executed', 'both'];
// 변형 종류 → 칩 라벨 키. 순서가 칩의 순서다. Access Rule 은 없다 — 실행문은 권한 셰이핑 전 본문이라 주입이 들어 있지 않다
// (변형 내역의 ACCESS_RULE 은 작성 원문 쪽 꼬리 주석에만 선다).
const KINDS = [
    ['SL', 'eval_result.sqlView.kind.sl'],
    ['CODE', 'eval_result.sqlView.kind.code'],
    ['DATE', 'eval_result.sqlView.kind.date']
];

// 편집기 아래 칩 줄의 이름표. 실행문 층의 칩과 달리 Access Rule 주입도 싣는다 — 주입은 작성 원문에 자리가 없어 이 줄이 말하는 유일한 곳이다.
const CHANGE_KINDS = {
    SL: 'eval_result.sqlView.kind.sl',
    CODE: 'eval_result.sqlView.kind.code',
    DATE: 'eval_result.sqlView.kind.date',
    ACCESS_RULE: 'eval_result.sqlView.kind.access'
};

function escape(value) {
    return DOMUtils.escapeHtml(value);
}

// 고른 보기 — web_quvi 는 localStorage 에 두어 다음 방문에도 남았다. 앱 문서는 저장소가 없어(sandbox) 이 문서가 사는 동안만 남는다.
let chosenMode = 'authored';

function storedMode() {
    return MODES.includes(chosenMode) ? chosenMode : 'authored';
}

function chips(rewrites) {
    if (!Array.isArray(rewrites) || rewrites.length === 0) return '';
    const counts = {};
    rewrites.forEach(r => { if (r && r.kind) counts[r.kind] = (counts[r.kind] || 0) + 1; });
    return KINDS.filter(([kind]) => counts[kind])
        .map(([kind, key]) => `<span class="eval__sql-chip">${escape(I18n.t(key))} ${counts[kind]}</span>`)
        .join('');
}

function oneLine(value) {
    return String(value).replace(/\s*\r?\n\s*/g, ' ');
}

function changeChip(r) {
    const key = r && CHANGE_KINDS[r.kind];
    if (!key || !r.to) return '';
    // 치환은 `from → to`, 주입은 원문에 자리가 없어 `+ to`(대상 표는 그 뒤).
    const text = r.from
        ? `${oneLine(r.from)} → ${oneLine(r.to)}`
        : `+ ${oneLine(r.to)}` + (r.target ? ` (${oneLine(r.target)})` : '');
    return `<span class="eval__change" title="${escape(text)}">` +
        `<span class="eval__change-kind">${escape(I18n.t(key))}</span>` +
        `<code class="eval__change-text">${escape(text)}</code></span>`;
}

/**
 * Gold SQL 편집기 아래 「이 Eval Run 에서 바뀐 것」 줄. 편집기는 쓴 그대로이고, 실행 때 바뀐 것은 여기에 칩으로 선다.
 * 바뀐 것이 없으면 줄 자체가 없다.
 */
function changesMarkup(runId, rewrites) {
    const chipsHtml = (Array.isArray(rewrites) ? rewrites : []).map(changeChip).filter(Boolean);
    if (chipsHtml.length === 0) return '';
    const title = runId != null
        ? I18n.t('eval_result.sqlView.changes.title', runId, chipsHtml.length)
        : I18n.t('eval_result.sqlView.changes.titleNoRun', chipsHtml.length);
    return `<div class="eval__changes">` +
        `<div class="info-tip-head"><span class="eval__sql-layer-name">${escape(title)}</span>` +
        window.InfoTip.html(I18n.t('eval_result.sqlView.changes.hint')) + `</div>` +
        `<div class="eval__changes-list">${chipsHtml.join('')}</div></div>`;
}

function setGoldChanges(evalCaseId, html) {
    const slot = document.getElementById(`eval-gold-changes-${evalCaseId}`);
    if (slot) slot.innerHTML = html;
}

/**
 * 실행문 칸 하나의 마크업. 실행문이 없으면 이유 문구만 선다 — 칸 자체를 없애면 "아직 안 그려졌다"와
 * "없다"가 구별되지 않는다.
 *
 * @param sql      실행된 문장. null 이면 없음(실행되지 않았거나 이 기능 이전에 돌린 run, 조각으로 나뉘어 돈 gold, 조립 문장으로 끝난 pred)
 * @param rewrites 같은 쪽(gold/pred)의 변형 내역 — 칩의 재료
 */
function blockMarkup(sql, rewrites) {
    const head = headMarkup(rewrites, !!sql);
    if (!sql) return reasonMarkup(head, 'eval_result.sqlView.none');
    const text = window.SqlFormat ? window.SqlFormat.format(sql) : sql;
    return `<div class="eval__sql-exec" data-sql-layer="executed">${head}` +
        `<pre class="eval__sql-exec-code">${escape(text)}</pre></div>`;
}

function headMarkup(rewrites, copyable) {
    return `<div class="eval__sql-exec-head">` +
            `<span class="eval__sql-layer-name">${escape(I18n.t('eval_result.sqlView.layer.executed'))}</span>` +
            (copyable ? window.InfoTip.html(I18n.t('eval_result.sqlView.hint')) : '') +
            chips(rewrites) +
        `</div>`;
}

function reasonMarkup(head, key) {
    return `<div class="eval__sql-exec" data-sql-layer="executed">${head}` +
        `<div class="eval__sql-exec-none">${escape(I18n.t(key))}</div></div>`;
}

/** 작성 원문 층 위의 이름표 — 「둘 다」일 때만 CSS 가 보인다. */
function authoredLabelMarkup() {
    return `<div class="eval__sql-layer-label" data-sql-layer="authored">` +
        `<span class="eval__sql-layer-name">${escape(I18n.t('eval_result.sqlView.layer.authored'))}</span></div>`;
}

/** turn-0(또는 단일 턴)의 실행문 칸 — 템플릿이 자리를 깔아 둔 케이스 페이지에서만 그린다. */
function renderTurn0(evalCaseId, result) {
    const goldSlot = document.getElementById(`eval-gold-exec-${evalCaseId}`);
    const predSlot = document.getElementById(`eval-pred-exec-${evalCaseId}`);
    if (!goldSlot && !predSlot) return;
    // 멀티턴이면 상단 칸은 turn-0 이다 — top-level 필드는 마지막 턴이라 어긋난다.
    const turns = Array.isArray(result.turnResults) ? result.turnResults : [];
    const src = turns.length > 0 ? (turns[0] || {}) : result;
    if (goldSlot) goldSlot.innerHTML = blockMarkup(src.goldUnshapedSql, src.goldRewrites);
    setGoldChanges(evalCaseId, changesMarkup(result.runId, src.goldRewrites));
    if (predSlot) predSlot.innerHTML = blockMarkup(src.predUnshapedSql, src.predRewrites);
}

/** 아직 돌리지 않은(또는 결과를 비운) 케이스 — 실행문 층도 그렇다고 말한다. 비워 두면 「실행문」 보기에서 카드 본문이 빈다. */
function renderNotRun(evalCaseId) {
    setGoldChanges(evalCaseId, '');
    ['gold', 'pred'].forEach(side => {
        const slot = document.getElementById(`eval-${side}-exec-${evalCaseId}`);
        if (slot) slot.innerHTML = reasonMarkup(headMarkup(null, false), 'eval_explorer.case.noResult');
    });
}

/** 결과를 받는 중 — 실행문 층도 불러오는 중이다. */
function renderLoading(evalCaseId) {
    setGoldChanges(evalCaseId, '');
    ['gold', 'pred'].forEach(side => {
        const slot = document.getElementById(`eval-${side}-exec-${evalCaseId}`);
        if (slot) slot.innerHTML = `<div class="eval__sql-exec" data-sql-layer="executed">${headMarkup(null, false)}${Loading.html()}</div>`;
    });
}

function apply(root, mode) {
    root.setAttribute('data-sql-view', mode);
    document.querySelectorAll('[data-sql-view-mode]').forEach(b => {
        b.classList.toggle('segmented__option--active', b.dataset.sqlViewMode === mode);
        b.setAttribute('aria-pressed', String(b.dataset.sqlViewMode === mode));
    });
}

/**
 * 지금 문서의 케이스 본문에 저장된 선택을 건다. 케이스 본문은 첫 진입에만 서버가 그리고, 탐색기 안에서 열거나 옮겨 가면
 * fragment 로 갈아 끼워진다(EvalCasePage.open) — 갈아 끼울 때마다 불러야 새 본문이 선택을 따른다.
 */
function sync() {
    const root = document.querySelector('.eval__case-body');
    if (root) apply(root, storedMode());
}

// 단추는 화면 뿌리에서 위임으로 받는다 — 본문이 나중에 끼워지거나 갈아 끼워져도 손잡이가 남는다. 화면이 처음 설 때 한 번 부른다.
function bind(screenRoot) {
    screenRoot.addEventListener('click', e => {
        const btn = e.target.closest('#evalCaseSqlView [data-sql-view-mode]');
        if (!btn) return;
        const root = document.querySelector('.eval__case-body');
        if (!root) return;
        chosenMode = btn.dataset.sqlViewMode;
        apply(root, chosenMode);
    });
}

export const EvalSqlLayers = { blockMarkup, authoredLabelMarkup, renderTurn0, renderNotRun, renderLoading, sync, bind };
