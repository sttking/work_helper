// web_quvi eval/eval/eval-result-renderer.js 의 사본 — EvalStore 의 결과를 목록 행과 Eval Case 페이지의 칸에 그린다.
// 칸의 markup 은 자리만 갖고, 결과 UI 는 모두 여기서 짓는다. 다른 것은 둘이다: Gold·예측 SQL 칸은 Monaco 대신 읽기 전용 SQL 칸
// (sql-view.js)이고, 되물음 카드(AskQuestion)는 없다 — 되물음은 실행 중에만 서고 실행은 이 화면에 아직 잇지 않았다.
//
// 그려야 하는 요소:
//   #eval-status-slot-{id} → 판정 배지
//   #eval-time-slot-{id}   → 답 시간
//   #eval-pred-slot-{id}   → 예측 SQL 칸 (+ hidden textarea + 에러)
//   #eval-pred-error-{id}  → 케이스 페이지의 예측 에러 — 있으면 에러는 pred-slot 이 아니라 여기(층 밖)에 선다
//   #eval-eval-slot-{id}   → 평가 상세 (행 수, Gold/Pred 미리보기, 열 대조, 이유)
import { EvalUIHelpers } from './eval-ui-helpers.js';
import { EvalStore } from './eval-store.js';
import { EvalSqlLayers } from './eval-sql-layers.js';
import { EvalSlReferences, unreadableAt } from './eval-sl-references.js';
import { parseLimitReason, limitSource, caseLimitSource, limitHitHtml } from './eval-limit-hits.js';
import { sqlBoxMarkup, mount } from './sql-view.js';
import { colorizeCode } from '../shared/code-field.js';

function escape(value) {
    return DOMUtils.escapeHtml(value);
}

function setHtml(id, html) {
    const el = document.getElementById(id);
    if (!el) return;
    el.innerHTML = html;
}

// 둘레 문구는 줄지도 줄을 바꾸지도 않는다 — 결과 칸이 좁아 배지 안에서 줄을 바꾸는 규칙(eval-grid.css)을 받으면 "에서" 가 글자마다 세로로 쌓인다.
function fixedText(text) {
    return text && text.trim() ? `<span class="status-badge__fixed">${escape(text.trim())}</span>` : '';
}

/**
 * 이번(가장 최근) run 의 결과가 아니면 그 사실을 행에 붙인다. 진입 화면은 케이스마다 출처 run 이
 * 다른 latest-per-test 라, 표식이 없으면 방금 돌린 결과와 지난 결과가 같은 모양으로 섞인다.
 */
function renderOriginBadge(result) {
    if (result.origin === 'baseline') {
        const branch = result.originBranch || 'base';
        // 긴 Branch 이름은 이름만 줄인다 — 문구째 자르면 "에서"/"from" 이 잘려 무슨 배지인지 모른다.
        const [before, after] = I18n.t('eval_result.badge.inherited', '\u0000').split('\u0000');
        return `<span class="test__status-badge status-badge status-badge--neutral"`
            + ` title="${escape(I18n.t('eval_result.badge.inherited.title', branch))}">`
            + `${fixedText(before)}<span class="status-badge__clip">${escape(branch)}</span>${fixedText(after)}</span>`;
    }
    if (result.stale) {
        return `<span class="test__status-badge status-badge status-badge--neutral"`
            + ` title="${escape(I18n.t('eval_result.badge.earlierRun.title', runLabel(result)))}">${escape(I18n.t('eval_result.badge.earlierRun'))}</span>`;
    }
    return '';
}

// 이전 실행 배지가 가리키는 run — "#6884 (10. 15. 22:07:00)". 실행 이력 목록과 같은 시각 표기다.
function runLabel(result) {
    if (result.runId == null) return '';
    const at = TimeText.text(result.runStartedAt, { zone: globalThis.QuviServerTime.zone });
    return '#' + result.runId + (at ? ' (' + at + ')' : '');
}

// 다섯 판정 → 배지. 접지 않는다 — Grain·Range·Undecidable는 실패와 다른 색·다른 이름으로 나간다.
const BUCKET_CLASS = {
    pass: 'status-badge--success', grain: 'status-badge--warning', range: 'status-badge--warning',
    undecidable: 'status-badge--neutral', fail: 'status-badge--error', pending: 'status-badge--warning',
    notJudged: 'status-badge--neutral'
};
function verdictBadge(r) {
    const bucket = EvalUIHelpers.verdictBucket(r);
    const label = EvalUIHelpers.verdictLabel(bucket, r && r.verdictDetail);
    const title = (bucket === 'undecidable' || bucket === 'grain') && r.verdictDetail
        ? ` title="${escape(r.verdictDetail)}"` : '';
    return `<span class="test__status-badge status-badge ${BUCKET_CLASS[bucket] || 'status-badge--error'}"${title}>${escape(label)}</span>`;
}
// 대체 gold 로 통과한 사실은 배지 옆에 보인다 — 안 보이면 이유를 저작할 동기가 안 생긴다.
function altGoldBadge(r) {
    if (!r || r.matchedGoldVariant == null) return '';
    const reason = r.matchedGoldReason || I18n.t('eval_result.altGold.noReason');
    return `<span class="test__status-badge status-badge status-badge--neutral" title="${escape(reason)}">${I18n.t('eval_result.altGold.badge', escape(r.matchedGoldVariant))}</span>`;
}

function renderBadge(evalCaseId, result) {
    setHtml(`eval-status-slot-${evalCaseId}`,
        verdictBadge(result) + altGoldBadge(result) + renderOriginBadge(result));
}

// Eval Case 페이지 머리에는 목록의 열 이름이 없다 — 결과가 없으면 칸을 비운다
// (이름 없는 '-' 는 무엇이 없는지 말하지 못하고, 없다는 것은 아래 판정 카드가 이미 말한다).
function onCasePage(evalCaseId) {
    return !!document.querySelector(`[data-eval-case][data-eval-case-id="${evalCaseId}"]`);
}

// '답' 시간 — Eval Run 페이지의 행과 같은 값·같은 자릿수·같은 이름이다(Time 축이 재는 NL2SQL 시간).
function renderTime(evalCaseId, result) {
    const ms = result.nl2sqlTimeMs;
    if (ms == null) {
        setHtml(`eval-time-slot-${evalCaseId}`, onCasePage(evalCaseId) ? '' : '<span class="test__time--muted">-</span>');
        return;
    }
    setHtml(`eval-time-slot-${evalCaseId}`,
        `<span class="eval__time-label">${escape(I18n.t('eval_run.time.label.answer'))}</span>` +
        `<span class="test__time--exec">${escape((ms / 1000).toFixed(1))}s</span>`);
}

// web_quvi 는 shared/fragments/code-editor 의 Monaco 칸을 그렸다 — 앱은 읽기 전용 SQL 칸(sql-view.js)이고 mountEditors 가 칠한다.
function buildCodeEditorMarkup(editorId, height) {
    return sqlBoxMarkup(editorId, height);
}

function renderPredSlot(evalCaseId, result) {
    const editorId = `eval-pred-sql-${evalCaseId}`;
    const dataId = `eval-pred-sql-data-${evalCaseId}`;
    // 멀티턴이면 상단 Predicted SQL = turn-0(초기 질문). top-level(result.predSql)은 마지막 턴이라
    // turn-0 을 대표하도록 turnResults[0] 를 소스로 쓴다. 단일 턴이면 result 그대로.
    const turns = Array.isArray(result.turnResults) ? result.turnResults : [];
    const src = turns.length > 0 ? (turns[0] || {}) : result;
    // 결과 칸 '이유' 가 같은 문장을 이미 싣는다 — 두 상자에 되풀이하면 서로 다른 실패인지 맞대 보게 된다.
    const errorHtml = (src.error && src.error !== resultCardReason(result))
        ? `<div class="test__error-message">${escape(src.error)}</div>`
        : '';
    // 케이스 페이지는 에러를 층 밖 칸(실행문 아래)에 둔다 — 편집기는 작성 원문 층이라 「실행문」 보기에서 숨는다(후속 턴과 같은 자리).
    const errorSlot = document.getElementById(`eval-pred-error-${evalCaseId}`);
    if (errorSlot) errorSlot.innerHTML = errorHtml;
    // 빈 편집기는 Agent 가 SQL 을 못 낸 것인지 아직 안 그려진 것인지 말하지 않는다.
    const body = (src.predSql && src.predSql.trim())
        ? `<div data-sql-layer="authored">` +
            buildCodeEditorMarkup(editorId, '200px') +
            `<textarea id="${dataId}" class="hidden">${escape(fmtSql(src.predSql))}</textarea>` +
          `</div>`
        : `<div class="eval__sql-exec-none" data-sql-layer="authored">${escape(I18n.t('eval_result.pred.none'))}</div>`;
    setHtml(`eval-pred-slot-${evalCaseId}`, body + (errorSlot ? '' : errorHtml));
}

// 결과 칸이 turn-0(단일 턴이면 그 결과)의 '이유' 로 싣는 글 — 예측 SQL 칸은 이 글과 같은 에러를 되풀이하지 않는다.
function resultCardReason(result) {
    const turns = Array.isArray(result.turnResults) ? result.turnResults : [];
    if (turns.length > 0) {
        const t0 = turns[0] || {};
        return t0.resultFailReason || t0.error || null;
    }
    return result.evalResult ? result.evalResult.reason : (result.resultFailReason || result.error);
}

// 결과표 한 개가 DOM 에 그리는 최대 행 수. 표는 진단용 sample 이고 wrapper 는 200px 스크롤
// 박스라, 이 위로는 그려도 읽히지 않고 재렌더 비용만 낸다. 넘치는 만큼은 표 안에 문구로 알린다.
//
// ⚠️ 서버 전송 상한(detail-max-rows)과 같은 수라고 지우지 말 것 — 그건 다른 계층의 값이고,
// 이 표는 그 값을 모르는 payload(옛 version 배열 preview·다른 배포의 quvi)도 받는다. 여기서 묶여
// 있어야 결과 크기와 무관하게 재렌더 비용이 상수로 남는다.
const DISPLAY_MAX_ROWS = 200;

/**
 * 비교에 쓰인 열 표시 — 표마다 {tags: 열 이름 → 머리 말, rest: 나머지 열에 붙일 말|null}. 칠하는 것은 정답 기준 열을
 * 일부만 골라 <b>gold 열 일부만</b> 비교했을 때뿐이다: 전부 비교했으면 칠할 것이 없다. pred 의 짝 없는 열은 비교한
 * gold 열이 전부 짝을 찾았을 때만 "비교 안 함" 이다 — 짝을 못 찾은 gold 열이 있으면 그 열과 견줘 안 맞은 것이다.
 * 비교한 gold 열 이름이 보이는 표에 없으면(정규화가 모양을 바꿔 비교한 표와 보이는 표가 다르다) 칠하지 않는다.
 */
function comparedMarks(goldPreview, compared) {
    const goldCols = previewColumns(goldPreview);
    if (!goldCols || !Array.isArray(compared) || compared.length === 0) return null;
    const goldNames = new Set(compared.map(c => String(c.gold)));
    if (![...goldNames].every(n => goldCols.includes(n)) || goldNames.size >= new Set(goldCols).size) return null;
    const notCompared = I18n.t('eval_result.col.notCompared');
    const gold = {
        tags: new Map([...goldNames].map(n => [n, I18n.t('eval_result.col.compared')])),
        rest: notCompared
    };
    const pred = {
        tags: new Map(compared.filter(c => c.pred != null)
            .map(c => [String(c.pred), I18n.t('eval_result.col.pairedWith', c.gold)])),
        rest: compared.every(c => c.pred != null) ? notCompared : null
    };
    const skipped = goldCols.filter(n => !goldNames.has(n));
    return { gold, pred, skipped, goldCount: goldCols.length };
}

function previewColumns(preview) {
    return preview && !Array.isArray(preview) && Array.isArray(preview.columns) ? preview.columns.map(String) : null;
}

/** `marks` 는 {@link comparedMarks} 의 한쪽 표 — 없으면 칠하지 않는다. */
function renderResultPreviewTable(label, preview, rowCount, marks, comparedCount) {
    // preview: { totalRows, columns[], head[], tail[] } — 상위 5 + (중략) + 하위 5.
    //   columns = 헤더 순서 컬럼명(문자열), head/tail = positional 행 배열(Object[]) — SQL 결과 캐리어.
    // 옛 version 호환: preview 가 배열이면 head 로 취급(그 경우 행은 row-object, columns 없음).
    let head = [];
    let tail = [];
    let colNames = null;   // 캐리어 헤더(컬럼명 문자열). 없으면 첫 행 keys 로 폴백.
    let total;
    if (Array.isArray(preview)) {
        head = preview;
        total = (rowCount != null) ? rowCount : preview.length;
    } else if (preview && typeof preview === 'object') {
        head = Array.isArray(preview.head) ? preview.head : [];
        tail = Array.isArray(preview.tail) ? preview.tail : [];
        colNames = Array.isArray(preview.columns) ? preview.columns : null;
        total = (preview.totalRows != null) ? preview.totalRows
            : ((rowCount != null) ? rowCount : head.length + tail.length);
    } else {
        total = (rowCount != null) ? rowCount : 0;
    }
    // 그리는 행은 전송된 행과 별개로 묶는다 — 이 DOM 은 fragment swap(페이지 이동·필터 타이핑)
    // 마다 renderAllVisible 이 통째로 다시 만들므로, 비용이 결과 크기를 따라 자라면 안 된다.
    if (head.length > DISPLAY_MAX_ROWS) head = head.slice(0, DISPLAY_MAX_ROWS);

    const hasData = head.length > 0 || tail.length > 0;
    let headerLabel = I18n.t('eval_result.preview.header', escape(label), total);

    let body;
    if (hasData) {
        const sample = head[0] || tail[0];
        // 캐리어: preview.columns(이름) + positional 행 배열(r[i]). 옛 version: row-object(Object.keys/r[c]).
        const positional = Array.isArray(colNames) && Array.isArray(sample);
        const cols = positional ? colNames : Object.keys(sample);
        const cellOf = positional ? (r, i, c) => r[i] : (r, i, c) => r[c];
        const markOf = (c) => {
            if (!marks) return null;
            if (marks.tags.has(String(c))) return { cls: 'result-preview__col--compared', tag: marks.tags.get(String(c)) };
            return marks.rest ? { cls: 'result-preview__col--skipped', tag: marks.rest } : null;
        };
        const colCls = (c) => { const m = markOf(c); return m ? ` class="${m.cls}"` : ''; };
        const colTag = (c) => { const m = markOf(c); return m ? `<span class="result-preview__col-tag">${escape(m.tag)}</span>` : ''; };
        if (marks && comparedCount) headerLabel += ' · ' + comparedCount;
        const thead = `<thead><tr>${cols.map(c => `<th${colCls(c)}>${escape(c)}${colTag(c)}</th>`).join('')}</tr></thead>`;
        const renderRows = (arr) => arr.map(r =>
            '<tr>' + cols.map((c, i) => `<td${colCls(c)}>${escape(cellOf(r, i, c))}</td>`).join('') + '</tr>'
        ).join('');
        const omitted = total - head.length - tail.length;
        let tbody = '<tbody>' + renderRows(head);
        if (omitted > 0) {
            // tail 이 있으면 head+tail 사이 '중략'(5/5 preview). tail 이 없는데 생략이 있으면
            // head-only 표시 상한 — 문구로 구분해 "왜 전체를 요청했는데 잘렸나" 를 명시한다
            // (표시/전송 cap 이지 preview 가 아니다).
            const note = tail.length > 0
                ? I18n.t('eval_result.preview.omitted', omitted)
                : I18n.t('eval_result.preview.cap', head.length, omitted);
            tbody += `<tr class="result-preview__ellipsis"><td colspan="${cols.length}">${note}</td></tr>`;
        }
        if (tail.length > 0) {
            tbody += renderRows(tail);
        }
        tbody += '</tbody>';
        body = `<div class="result-preview__table-wrapper"><table class="result-preview__table">${thead}${tbody}</table></div>`;
    } else {
        body = `<div class="result-preview__empty">${I18n.t('eval_result.preview.empty')}</div>`;
    }
    return (
        `<div class="result-preview">` +
            `<div class="result-preview__header"><span class="result-preview__label">${headerLabel}</span></div>` +
            body +
        `</div>`
    );
}

function renderColumnMatches(matches, marks) {
    if (!Array.isArray(matches) || matches.length === 0) return '';
    // 고르지 않아 비교하지 않은 gold 열도 줄로 남긴다 — 빠진 줄은 "빠뜨렸다" 로 읽힌다.
    const skippedRows = (marks ? marks.skipped : []).map(n =>
        `<tr class="eval__col-match-row--skipped">` +
            `<td>${escape(n)}</td><td>-</td>` +
            `<td><span class="pill pill--neutral">${I18n.t('eval_result.col.notCompared')}</span></td><td></td>` +
        `</tr>`).join('');
    const rows = matches.map(m => {
        const matchSpan = m.matched
            ? `<span class="eval__col-match--pass">${I18n.t('eval_result.colMatch.pass')}</span>`
            : `<span class="eval__col-match--fail">${I18n.t('eval_result.colMatch.fail')}</span>`;
        // 실패 사유(누락 / 순서 / 값 다름 유형·예시) — Fail 만으로는 무엇이 틀렸는지 알 수 없다
        return (
            `<tr>` +
                `<td>${escape(m.goldColumn)}</td>` +
                `<td>${escape(m.predColumn != null ? m.predColumn : '-')}</td>` +
                `<td>${matchSpan}</td>` +
                `<td>${escape(!m.matched && m.detail ? m.detail : '')}</td>` +
            `</tr>`
        );
    }).join('');
    return (
        `<table class="eval__col-match-table">` +
            `<thead><tr><th>${I18n.t('eval_result.colMatch.goldColumn')}</th>` +
                `<th>${I18n.t('eval_result.colMatch.predColumn')}</th>` +
                `<th>${I18n.t('eval_result.colMatch.match')}</th>` +
                `<th>${I18n.t('eval_result.colMatch.detail')}</th></tr></thead>` +
            `<tbody>${rows}${skippedRows}</tbody>` +
        `</table>`
    );
}

/**
 * 이 턴이 실제로 부른 도구를 순서대로. 인자는 단건 상세(FULL)에만 실려오므로 없으면 이름만 그린다
 * — 실행 직후(진행 이벤트)에는 이름뿐이고, 아코디언을 펼쳐 상세를 받으면 인자가 채워진다.
 * Trajectory 축은 아직 총량·도구별 한도만 판정하므로 이 블록은 판정이 아니라 사람이 읽는 근거다.
 */
function trajectoryBlock(steps) {
    if (!Array.isArray(steps) || steps.length === 0) return '';
    const items = steps.map(s => {
        const args = s.arguments
            ? `<pre class="eval__trajectory-args" data-code-lang="json">${escape(s.arguments)}</pre>` : '';
        // 막힌 시도는 실행된 호출과 구분해 보여준다 — 둘이 같아 보이면 Prohibited Call가 왜 통과/실패
        // 했는지 화면에서 읽을 수 없다.
        const refused = s.refused
            ? `<span class="eval__trajectory-refused" title="${escape(I18n.t('eval_result.trajectory.blocked.title'))}">${I18n.t('eval_result.trajectory.blocked')}</span>`
            : '';
        return `<li class="eval__trajectory-step${s.refused ? ' eval__trajectory-step--refused' : ''}">` +
                   `<span class="eval__trajectory-tool">` +
                       `${escape(EvalUIHelpers.toolCallName(s))}</span>` +
                   refused +
                   args +
               `</li>`;
    }).join('');
    return (
        `<div class="eval__trajectory">` +
            `<div class="eval__trajectory-title">${I18n.t('eval_result.trajectory.title', steps.length)}</div>` +
            `<ol class="eval__trajectory-list">${items}</ol>` +
        `</div>`
    );
}

// 도구 인자(JSON)에 문법 강조만 건다 — 앱의 칠하기(shared/code-field.js)는 JSON 을 칠하지 않아 글자 그대로 남는다.
function colorizeArgs(root) {
    if (!root) return;
    root.querySelectorAll('.eval__trajectory-args[data-code-lang]:not([data-colorized])').forEach(node => {
        node.setAttribute('data-colorized', 'true');
        colorizeCode(node, node.textContent, node.dataset.codeLang);
    });
}

const UNDECIDABLE_KINDS = ['SHAPE', 'MEASURE', 'BASE_ROWSET', 'KEYS', 'ADDITIVITY', 'NON_SUMMABLE'];

// 사유 산문 끝의 "…: gold[식, …] vs pred[식, …]" 는 식 전문이라 몇 줄씩 된다 — 앞 문장 한 줄만 보이고 전문은 접는다.
const FOLD_OVER = 80;
function undecidableItem(kind, text) {
    const at = text.indexOf(': ');
    if (at < 0 || (text.length <= FOLD_OVER && text.indexOf('\n') < 0)) return escape(text);
    const label = I18n.t(kind === 'KEYS' ? 'eval_result.verdict.undecidable.expand.keys'
        : 'eval_result.verdict.undecidable.expand');
    return `${escape(text.slice(0, at))}` +
           `<details class="eval__eval-fold"><summary>${label}</summary>` +
           `<div class="eval__eval-fold-body">${escape(text.slice(at + 2))}</div></details>`;
}

// Undecidable의 이유는 접어두지 않고 펴서 보인다 — 이 목록이 가산성 저작 우선순위다.
function verdictBlock(verdict, detail) {
    if (verdict === 'GRAIN_MISMATCH') {
        const dir = detail === 'PRED_COARSER' ? I18n.t('eval_result.verdict.grain.coarser')
            : detail === 'PRED_FINER' ? I18n.t('eval_result.verdict.grain.finer')
            : I18n.t('eval_result.verdict.grain.differs');
        return `<div class="eval__eval-reason eval__eval-reason--grain">` +
                   `<span class="eval__eval-reason-label">${I18n.t('eval_result.verdict.label')}</span>` +
                   `<span>${I18n.t('eval_result.verdict.grain.text', escape(dir))}</span>` +
               `</div>`;
    }
    if (verdict === 'RANGE_WIDER') {
        const text = detail
            ? I18n.t('eval_result.verdict.range.textColumn', escape(detail))
            : I18n.t('eval_result.verdict.range.text');
        return `<div class="eval__eval-reason eval__eval-reason--grain">` +
                   `<span class="eval__eval-reason-label">${I18n.t('eval_result.verdict.label')}</span>` +
                   `<span>${text}</span>` +
               `</div>`;
    }
    if (verdict === 'UNDECIDABLE') {
        // 사유는 "[종류] 산문 / [종류] 산문" 한 줄 — 종류 글자는 화면에 내지 않고, 종류마다 한 번 고칠 곳을 말로 푼다.
        const kinds = [];
        const items = (detail || '').split(/\s\/\s(?=\[[A-Z_]+]\s)/).map(s => s.trim()).filter(s => s).map(s => {
            const m = /^\[([A-Z_]+)]\s*([\s\S]*)$/.exec(s);
            if (m && UNDECIDABLE_KINDS.indexOf(m[1]) >= 0 && kinds.indexOf(m[1]) < 0) kinds.push(m[1]);
            return `<li>${undecidableItem(m && m[1], m ? m[2] : s)}</li>`;
        }).join('');
        const hints = kinds.map(k => `<li>${I18n.t('eval_result.verdict.undecidable.todo.' + k)}</li>`).join('');
        return `<div class="eval__eval-reason eval__eval-reason--undecidable">` +
                   `<span class="eval__eval-reason-label">${I18n.t('eval_result.verdict.label')}</span>` +
                   `<span>${I18n.t('eval_result.verdict.undecidable.text')}` +
                   (items ? `<ul class="eval__eval-undecidable-list">${items}</ul>` : '') +
                   (hints ? `<ul class="eval__eval-undecidable-list">${hints}</ul>` : '') +
                   `</span>` +
               `</div>`;
    }
    return '';
}
// 정규화가 돌았으면 한 줄 — 운영자가 자기가 쓴 gold 와 다른 모양의 표를 보고 당황하지 않게.
function normalizationBlock(notes) {
    if (!Array.isArray(notes) || notes.length === 0) return '';
    return `<div class="eval__eval-reason eval__eval-reason--info">` +
               `<span class="eval__eval-reason-label">${I18n.t('eval_result.normalized.label')}</span>` +
               `<span>${escape(notes.join('; '))}</span>` +
           `</div>`;
}
function altGoldBlock(altGold) {
    if (!altGold || altGold.variant == null) return '';
    return `<div class="eval__eval-reason eval__eval-reason--info">` +
               `<span class="eval__eval-reason-label">${I18n.t('eval_result.altGold.passed', escape(altGold.variant))}</span>` +
               `<span>${escape(altGold.reason || I18n.t('eval_result.altGold.noReasonParen'))}</span>` +
           `</div>`;
}

// 결과 비교 이유에 Time·Trajectory 축 사유를 더한다 — 상한에 걸린 조각은 Eval Run 상세와 같은 줄(무엇이 · 잰 값 > 상한 ·
// 정한 곳)로, 나머지는 이유 글에 잇는다. 정한 곳은 Eval Case 페이지만 그 Eval Case 의 저장값으로 안다.
// ⚠️ quvi ResultComparison 이 Undecidable 의 이유 끝에 붙이는 구절이다 — 판정 줄이 이미 말하는 것이라 이유에서는 걷는다(저장된 옛 결과에도 붙어 있다).
const UNDECIDABLE_REASON_TAIL = ' — roll-up 이 성립하지 않아 판정할 수 없음';
function withoutVerdictTail(reason, verdict) {
    return verdict === 'UNDECIDABLE' && reason && reason.endsWith(UNDECIDABLE_REASON_TAIL)
        ? reason.slice(0, -UNDECIDABLE_REASON_TAIL.length) : reason;
}

function reasonBlock(evalCaseId, opts) {
    const time = parseLimitReason(opts.timeFailReason);
    const traj = parseLimitReason(opts.trajectoryFailReason);
    const reason = withoutVerdictTail(opts.reason, opts.verdict);
    const unreadable = unreadableReason(reason);
    const text = [unreadable || reason, time.rest, traj.rest].filter(s => s).join(' | ');
    const hits = time.hits.concat(traj.hits);
    if (!text && !hits.length) return '';
    const caseData = evalCaseId != null
        ? document.querySelector(`[data-eval-case-data][data-eval-case-id="${evalCaseId}"]`) : null;
    const lines = hits.map(h => limitHitHtml(h, caseData ? caseLimitSource(h, caseData.dataset) : limitSource(h, null)));
    const textSpan = `<span${unreadable ? ` title="${escape(reason)}"` : ''}>${escape(text)}</span>`;
    const body = hits.length
        ? `<span class="eval__why-lines">${lines.join('')}${text ? textSpan : ''}</span>`
        : textSpan;
    return `<div class="eval__eval-reason${reasonTone(opts, time, traj)}">` +
               `<span class="eval__eval-reason-label">${I18n.t('eval_result.reason.label')}</span>` +
               body +
           `</div>`;
}
// 이유 상자의 색은 판정 줄과 같은 뜻을 따른다 — Time·Trajectory 축이 걸렸으면 판정과 무관하게 Fail(빨강)이다(quvi-data 의 통 가르기와 같은 순서).
function reasonTone(opts, time, traj) {
    if (time.hits.length || time.rest || traj.hits.length || traj.rest) return '';
    if (opts.verdict === 'GRAIN_MISMATCH' || opts.verdict === 'RANGE_WIDER') return ' eval__eval-reason--grain';
    if (opts.verdict === 'UNDECIDABLE' || opts.notJudged) return ' eval__eval-reason--undecidable';
    return '';
}

// 파서가 못 읽은 SQL 의 사유는 파서 꼬리만 Gold SQL 위 줄과 같은 문장(자리만)으로 바꾼다 — 한 화면에서 같은 실패의 말투가 갈리지 않게.
// 앞부분(어느 SQL 인가, 멀티턴 턴의 종류 구절)은 서버가 붙인 대로 남긴다: 사유 전체를 바꾸면 무엇이 못 돌았는지가 화면에서 사라진다.
// 꼬리가 없으면 null — 자리가 붙었어도 파서 문구가 아닌 사유는 그대로 보인다. 원문은 호출자가 title 로 돌린다.
// ⚠️ quvi SqlFailures.parseFailure 의 첫 구절이다 — 그쪽 문구를 바꾸면 여기도 함께 바꾼다(아니면 사유가 원문 그대로 보인다).
const PARSE_FAILURE_HEAD = 'SQL 을 구문 트리로 분해하지 못했습니다';
function unreadableReason(reason) {
    if (!reason) return null;
    const at = reason.lastIndexOf(PARSE_FAILURE_HEAD);
    const line = at >= 0 ? unreadableAt(reason) : null;
    if (!line) return null;
    const head = reason.slice(0, at).replace(/[\s:\-—]+$/, '');
    return head ? `${head}: ${line}` : line;
}

function evalTitle(title) {
    return title ? `<div class="eval__eval-result-title">${escape(title)}</div>` : '';
}

/**
 * row-count 요약 + gold/pred 결과표(+columnMatches) + Trajectory + 판정·정규화·reason 을 묶은 공통 eval body.
 * 단일 턴(evalResult), 멀티턴 turn-0, 후속 턴이 모두 같은 포맷으로 재사용한다.
 * opts: {evalCaseId, title?, goldRowCount, predRowCount, goldPreview, predPreview, columnMatches?, comparedColumns?,
 *        steps?, reason?, timeFailReason?, trajectoryFailReason?, verdict?, verdictDetail?, normalizations?,
 *        altGold?: {variant, reason}}
 */
function buildEvalBody(opts) {
    const goldRows = opts.goldRowCount != null ? opts.goldRowCount : 0;
    const predRows = opts.predRowCount != null ? opts.predRowCount : 0;
    const reasonHtml = reasonBlock(opts.evalCaseId, opts);
    const titleHtml = evalTitle(opts.title);
    // 실행 직후에는 열 대조 전체(columnMatches)가, 저장된 결과에는 이름 쌍만(comparedColumns) 온다.
    const marks = comparedMarks(opts.goldPreview, opts.comparedColumns
        || (Array.isArray(opts.columnMatches)
            ? opts.columnMatches.map(m => ({ gold: m.goldColumn, pred: m.predColumn })) : null));
    return (
        `<div class="eval__eval-result">` +
            titleHtml +
            `<div class="eval__row-count">` +
                `<span class="eval__row-count-label">${I18n.t('eval_result.rows.gold')}</span>` +
                `<span class="eval__row-count-value">${goldRows}</span>` +
                `<span class="eval__row-count-separator">|</span>` +
                `<span class="eval__row-count-label">${I18n.t('eval_result.rows.pred')}</span>` +
                `<span class="eval__row-count-value">${predRows}</span>` +
            `</div>` +
            renderResultPreviewTable(I18n.t('eval_result.preview.gold'), opts.goldPreview, opts.goldRowCount,
                marks && marks.gold,
                marks && I18n.t('eval_result.preview.comparedCount', marks.gold.tags.size, marks.goldCount)) +
            renderResultPreviewTable(I18n.t('eval_result.preview.pred'), opts.predPreview, opts.predRowCount,
                marks && marks.pred) +
            renderColumnMatches(opts.columnMatches, marks) +
            // Trajectory은 근거, reason 은 결론 — 읽는 순서를 그렇게 둔다.
            trajectoryBlock(opts.steps) +
            normalizationBlock(opts.normalizations) +
            verdictBlock(opts.verdict, opts.verdictDetail) +
            altGoldBlock(opts.altGold) +
            reasonHtml +
        `</div>`
    );
}

// 저장된 결과는 결과표·행 수 없이 오고 ensureResultDetail 이 채운다 — 그 전에 그리면 0행·결과 없음이라 결과가 비어 실패한 것으로 읽힌다.
function detailNotice(result) {
    if (result.resultId == null || result._detailLoaded || result.goldResultPreview || result.predResultPreview) return null;
    return result._detailError != null ? Loading.failHtml(result._detailError) : Loading.html();
}

function renderEvalSlot(evalCaseId, result) {
    const slot = document.getElementById(`eval-eval-slot-${evalCaseId}`);
    if (!slot) return;
    const notice = detailNotice(result);
    if (notice) {
        slot.innerHTML = `<div class="eval__eval-result">${notice}</div>`;
        return;
    }
    const turns = Array.isArray(result.turnResults) ? result.turnResults : [];
    if (turns.length > 0) {
        // 멀티턴: 상단 = turn-0(초기 질문). 후속 턴은 renderTurnResults 가 아래 섹션으로 append.
        const t0 = turns[0] || {};
        slot.innerHTML = buildEvalBody({
            evalCaseId,
            title: I18n.t('eval_result.eval.title.turn0'),
            goldRowCount: t0.goldRowCount,
            predRowCount: t0.predRowCount,
            goldPreview: t0.goldResultPreview,
            predPreview: t0.predResultPreview,
            columnMatches: null,   // 턴별 columnMatches 는 persist 안 됨
            comparedColumns: t0.comparedColumns,
            steps: EvalUIHelpers.toolCallStepsOfTurn(result.toolCallSteps, 0),
            reason: resultCardReason(result),
            timeFailReason: t0.timeFailReason,
            trajectoryFailReason: t0.trajectoryFailReason,
            verdict: t0.resultVerdict,
            verdictDetail: t0.verdictDetail,
            altGold: result.matchedGoldVariant != null
                ? { variant: result.matchedGoldVariant, reason: result.matchedGoldReason } : null
        });
        colorizeArgs(slot);
        return;
    }
    const eval_ = result.evalResult;
    if (!eval_) {
        // 견주지 못하고 끝난 실행(Gold 가 못 돌았다 등)은 대조가 없다 — 비워 두면 결과 칸만 본 사람은 돌지 않은 줄 안다.
        const reasonHtml = reasonBlock(evalCaseId, {
            reason: resultCardReason(result),
            timeFailReason: result.timeFailReason,
            trajectoryFailReason: result.trajectoryFailReason,
            verdict: result.resultVerdict,
            notJudged: result.bucket === 'NOT_JUDGED',
        });
        slot.innerHTML = reasonHtml
            ? `<div class="eval__eval-result">${evalTitle(I18n.t('eval_result.eval.title'))}${reasonHtml}</div>`
            : '';
        return;
    }
    slot.innerHTML = buildEvalBody({
        evalCaseId,
        title: I18n.t('eval_result.eval.title'),
        goldRowCount: eval_.goldRowCount,
        predRowCount: eval_.predRowCount,
        goldPreview: result.goldResultPreview,
        predPreview: result.predResultPreview,
        columnMatches: eval_.columnMatches,
        comparedColumns: eval_.comparedColumns,
        // 단일 턴이면 모든 호출이 턴 0 에 귀속된다.
        steps: EvalUIHelpers.toolCallStepsOfTurn(result.toolCallSteps, 0),
        reason: resultCardReason(result),
        timeFailReason: result.timeFailReason,
        trajectoryFailReason: result.trajectoryFailReason,
        verdict: eval_.verdict || result.resultVerdict,
        verdictDetail: eval_.verdictDetail || result.verdictDetail,
        normalizations: eval_.normalizations,
        altGold: result.matchedGoldVariant != null
            ? { variant: result.matchedGoldVariant, reason: result.matchedGoldReason } : null
    });
    colorizeArgs(slot);
}

function renderPendingBadge(evalCaseId) {
    setHtml(`eval-status-slot-${evalCaseId}`,
        `<span class="test__status-badge status-badge status-badge--warning">${I18n.t('eval_result.badge.pendingQuestion')}</span>`);
}

/**
 * 되물음 입력 UI. workflowId TTL 안에 사용자가 답변을 입력해 resume API를 호출하도록 한다.
 * 응답이 또 pending이면 동일 영역에 다시 그려진다.
 */
function renderPendingSlot(evalCaseId, result) {
    const workflowId = result.workflowId || '';
    const msg = result.finalAnswer || I18n.t('eval_result.pendingQuestion.defaultMessage');
    const expiresAt = result._expiresAt || 0;
    // 선택지가 있는 질문은 카드가 선택지를 세운다. 카드를 거치지 않고 글로 답하는 길(아래 입력칸)도 그대로 둔다 —
    // 카드에서 고른 답은 이 입력칸에 담겨 같은 제출 버튼이 보낸다.
    const questions = Array.isArray(result.questions) && result.questions.length > 0 && window.AskQuestion
        ? result.questions : null;
    setHtml(`eval-pred-slot-${evalCaseId}`,
        `<div class="eval__pending-question">` +
            `<div class="eval__pending-question-label">${I18n.t('eval_result.pendingQuestion.label')}</div>` +
            (questions
                ? `<div class="eval__pending-question-card" id="eval-pending-question-card-${evalCaseId}"></div>` +
                  `<div class="eval__pending-question-or">${I18n.t('eval_result.pendingQuestion.orMessage')}</div>`
                : `<div class="eval__pending-question-message">${escape(msg)}</div>`) +
            `<textarea id="eval-pending-question-input-${evalCaseId}" ` +
                `class="eval__pending-question-input form__textarea" rows="3" ` +
                `placeholder="${escape(I18n.t('eval_result.pendingQuestion.placeholder'))}"></textarea>` +
            `<div class="eval__pending-question-footer">` +
                `<span class="eval__pending-question-countdown" data-eval-case-id="${escape(evalCaseId)}" ` +
                    `data-expires-at="${escape(expiresAt)}">${I18n.t('eval_result.pendingQuestion.timeLeftUnknown')}</span>` +
                `<button type="button" ` +
                    `class="button button--dark-primary button--sm eval__pending-question-submit" ` +
                    `data-eval-case-id="${escape(evalCaseId)}" ` +
                    `data-workflow-id="${escape(workflowId)}">${I18n.t('eval_result.pendingQuestion.submit')}</button>` +
            `</div>` +
        `</div>`);
    if (questions) {
        const card = document.getElementById(`eval-pending-question-card-${evalCaseId}`);
        const input = document.getElementById(`eval-pending-question-input-${evalCaseId}`);
        const submit = document.querySelector(`.eval__pending-question-submit[data-eval-case-id="${evalCaseId}"]`);
        if (card && input && submit) {
            card.appendChild(window.AskQuestion.render(questions, {
                onAnswer: text => { input.value = text; submit.click(); return true; }
            }));
        }
    }
    ensureCountdownInterval();
    updateCountdownEl(document.querySelector(
        `.eval__pending-question-countdown[data-eval-case-id="${evalCaseId}"]`));
}

/**
 * 상단(turn-0 / 단일 턴) 자연어 응답. ⛔ 후속 턴과 같은 블록(`turnAnswerBlock`)을 써야 한다 — 여기만 자체
 * 마크업으로 갈라놓으면 turn-0 과 후속 턴의 답이 다르게 보인다.
 */
function renderFinalAnswer(evalCaseId, result) {
    const slot = document.getElementById(`eval-eval-slot-${evalCaseId}`);
    if (!slot) return;
    if (!result.finalAnswer) return;
    slot.insertAdjacentHTML('afterbegin', turnAnswerBlock(result.finalAnswer));
}

// ── 멀티턴 턴별 결과 ──
// turnResults: List<TurnOutcome> {turnIndex, question, predSql, goldSql, finalAnswer,
// overallPassed, resultPassed, resultFailReason, pending, error}. eval 슬롯 최상단에 턴 카드로
// 그린다 — 단일 턴(turnResults 없음)은 이 함수를 안 탄다.
function turnLabel(turnIndex) {
    return turnIndex === 0 ? I18n.t('eval_result.turn.initial')
        : I18n.t('eval_result.turn.followUp', turnIndex);
}

function turnBadge(t) {
    if (t.pending) return `<span class="test__status-badge status-badge status-badge--warning">${I18n.t('eval_result.badge.pendingQuestion')}</span>`;
    if (t.error) return `<span class="test__status-badge status-badge status-badge--error">${I18n.t('eval_result.badge.error')}</span>`;
    return verdictBadge(t);
}

// ── Outcome-type 축 (멀티턴 trajectory 종류) ──
// 편집 화면 카드와 같은 문구로 적는다 — 결과의 기대 종류를 작성자가 고른 카드와 바로 맞대어 읽게 한다.
// ERROR 는 실제 전용이라 카드가 없다. 모르는 값(옛 데이터)은 그대로 둔다.
const OUTCOME_LABEL_KEYS = {
    PRODUCES_SQL: 'eval_case.edit.kind.sql',
    ASKS_CLARIFICATION: 'eval_case.edit.kind.ask',
    ERROR: 'eval_result.outcome.error',
};
function outcomeLabel(v) {
    if (!v) return '-';
    return OUTCOME_LABEL_KEYS[v] ? I18n.t(OUTCOME_LABEL_KEYS[v]) : v;
}
// gold/pred SQL + 결과표를 그리는 턴인가 — 구 데이터/단일턴은 outcomeExpected 없음 → SQL 턴으로
// 취급(하위호환).
function isSqlTurn(t) {
    return !t.outcomeExpected || t.outcomeExpected === 'PRODUCES_SQL';
}
// 기대는 비-SQL 인데 실제로 SQL 이 나온 턴 — 종류 불일치의 원인을 보려면 그 SQL 을 봐야 한다.
// isSqlTurn 은 '기대' 기준이라 이 경우 에디터가 안 그려져 pred 를 확인할 방법이 없었다.
function hasUnexpectedSql(t) {
    return !isSqlTurn(t) && !!t.predSql;
}
// 기대/실제 종류 chip — 일치면 종류만, 불일치면 '기대 → 실제' 로 강조.
function outcomeTypeChip(t) {
    if (!t.outcomeExpected) return '';
    const exp = escape(outcomeLabel(t.outcomeExpected));
    if (t.outcomeExpected === t.outcomeActual) {
        const cls = t.outcomeTypePassed === true ? 'status-badge--success' : 'status-badge--neutral';
        return `<span class="test__status-badge status-badge ${cls}">${I18n.t('eval_result.outcome.chip', exp)}</span>`;
    }
    return `<span class="test__status-badge status-badge status-badge--error">${I18n.t('eval_result.outcome.chipMismatch', exp, escape(outcomeLabel(t.outcomeActual)))}</span>`;
}

function fmtSql(sql) {
    return window.SqlFormat ? window.SqlFormat.format(sql) : (sql || '');
}

// 실행문 층 — 케이스 페이지가 고른 「SQL 보기」를 CSS 가 따르고, 목록 행에서는 숨은 채로 남는다.
function execBlock(sql, rewrites) {
    return EvalSqlLayers.blockMarkup(sql, rewrites);
}
function authoredLabel() {
    return EvalSqlLayers.authoredLabelMarkup();
}

// 답 문장은 채점하지 않는다 — 답은 orchestrator 의 것이고 Eval 는 데이터 레시피를 잠근다. 되묻는 글 등을
// 읽어 보는 참고로만 싣는다.
function turnAnswerBlock(finalAnswer) {
    if (!finalAnswer) return '';
    return (
        `<div class="eval__final-answer">` +
            `<div class="eval__final-answer-title">${I18n.t('eval_result.finalAnswer.title')}` +
                `<span class="eval__muted">${I18n.t('eval_result.finalAnswer.ungraded')}</span></div>` +
            answerBody(finalAnswer) +
        `</div>`
    );
}

// 채팅이 그린 답과 같은 모양이어야 같은 답으로 읽힌다 — chat part 와 같은 marked 설정(줄바꿈 유지, ~ 취소선 끔)이다.
let markedConfigured = false;
function configureMarked() {
    if (markedConfigured) return true;
    if (!window.marked || !window.QuviMarkdown || !window.QuviMarkdown.secure(window.marked)) return false;
    window.marked.use({ breaks: true, gfm: true, tokenizer: { del: function () { return undefined; } } });
    markedConfigured = true;
    return true;
}

// 공용 안전 설정을 못 걸면 markdown 으로 그리지 않고 글자로 둔다.
function answerBody(text) {
    if (configureMarked()) {
        try {
            return `<div class="eval__final-answer-body">${window.marked.parse(text)}</div>`;
        } catch (e) { /* 글자로 둔다 */ }
    }
    return `<div class="eval__final-answer-body eval__final-answer-body--plain">${escape(text)}</div>`;
}

// 후속 턴의 gold/pred 를 turn-0 상단 2단과 동일한 CodeEditor(Monaco) 마크업으로 만든다.
// editor id 에 turn 인덱스를 넣어 add/edit 모달·turn-0 에디터와 네임스페이스 충돌을 피한다.
// gold 는 포맷하지 않는다 — 운영자가 잡은 줄바꿈을 재포맷이 뭉갠다.
function turnEditorMarkup(evalCaseId, turnIndex, goldSql, predSql, error, turn) {
    const goldId = `eval-turn${turnIndex}-gold-sql-${evalCaseId}`;
    const predId = `eval-turn${turnIndex}-pred-sql-${evalCaseId}`;
    const errorHtml = error ? `<div class="test__error-message">${escape(error)}</div>` : '';
    const t = turn || {};
    return (
        `<div class="eval__two-column">` +
            `<div class="eval__column">` +
                `<div class="test__section-header"><span class="test__section-label">${I18n.t('eval_result.sql.gold')}</span></div>` +
                authoredLabel() +
                `<div data-sql-layer="authored">` +
                    buildCodeEditorMarkup(goldId, '200px') +
                    `<textarea id="${goldId}-data" class="hidden">${escape(goldSql || '')}</textarea>` +
                `</div>` +
                execBlock(t.goldUnshapedSql, t.goldRewrites) +
            `</div>` +
            `<div class="eval__column">` +
                `<div class="test__section-header"><span class="test__section-label">${I18n.t('eval_result.sql.pred')}</span></div>` +
                authoredLabel() +
                `<div data-sql-layer="authored">` +
                    buildCodeEditorMarkup(predId, '200px') +
                    `<textarea id="${predId}-data" class="hidden">${escape(fmtSql(predSql))}</textarea>` +
                `</div>` +
                execBlock(t.predUnshapedSql, t.predRewrites) +
                errorHtml +
            `</div>` +
        `</div>`
    );
}

/**
 * 기대는 비-SQL 인데 실제로 SQL 이 나온 턴 — gold 가 없으므로 pred 한 칸만 그린다.
 * editor id 규약은 turnEditorMarkup 과 같아 DOM-scan mount(initEditorsForEval)가 그대로 잡는다.
 */
function turnPredOnlyMarkup(evalCaseId, turnIndex, predSql, turn) {
    const predId = `eval-turn${turnIndex}-pred-sql-${evalCaseId}`;
    const t = turn || {};
    return (
        `<div class="eval__column">` +
            `<div class="test__section-header">` +
                `<span class="test__section-label">${I18n.t('eval_result.sql.predUnexpected')}</span>` +
            `</div>` +
            authoredLabel() +
            `<div data-sql-layer="authored">` +
                buildCodeEditorMarkup(predId, '160px') +
                `<textarea id="${predId}-data" class="hidden">${escape(fmtSql(predSql))}</textarea>` +
            `</div>` +
            execBlock(t.predUnshapedSql, t.predRewrites) +
        `</div>`
    );
}

// 후속 턴(turnIndex>=1)만 turn-0 과 동일한 2단 에디터 + 결과표 섹션으로 아래에 스택.
// turn-0 은 상단 2단(server-rendered gold + renderPredSlot) + renderEvalSlot 이 담당하므로 여기서
// 제외한다(중복 방지). eval-slot 최하단에 append 하여 위→아래로 turn0 → 후속턴 순으로 읽힌다.
function renderTurnResults(evalCaseId, result) {
    const slot = document.getElementById(`eval-eval-slot-${evalCaseId}`);
    const turnResults = result.turnResults;
    if (!slot || !Array.isArray(turnResults) || turnResults.length === 0) return;
    // 저장된 결과의 턴 요약은 행 수만 싣고 결과표는 상세에만 있다 — 상세 전에 그리면 후속 턴이 결과 없음으로 읽힌다.
    if (detailNotice(result)) return;
    const followUps = turnResults.filter(t => t && t.turnIndex >= 1);
    if (followUps.length === 0) return;

    const sections = followUps.map(t => {
        const steps = EvalUIHelpers.toolCallStepsOfTurn(result.toolCallSteps, t.turnIndex);
        const stateCls = t.pending ? 'eval__turn-section--pending'
            : (t.overallPassed === true ? 'eval__turn-section--pass' : 'eval__turn-section--fail');
        const header =
            `<div class="eval__turn-section-header">` +
                `<span class="eval__turn-index">${escape(turnLabel(t.turnIndex))}</span>` +
                turnBadge(t) +
                outcomeTypeChip(t) +
                `<span class="eval__turn-question">${escape(t.question || '')}</span>` +
            `</div>`;
        // ASKS_CLARIFICATION 기대 턴 — gold/pred SQL 없음. 종류 판정 + 되묻는 글만.
        if (!isSqlTurn(t)) {
            const note = t.outcomeTypePassed === true
                ? I18n.t('eval_result.outcome.asExpected', escape(outcomeLabel(t.outcomeExpected)))
                : I18n.t('eval_result.outcome.mismatch',
                    escape(outcomeLabel(t.outcomeExpected)), escape(outcomeLabel(t.outcomeActual)));
            return (
                `<div class="eval__turn-section ${stateCls}">` +
                    header +
                    `<div class="eval__turn-outcome-note">${note}</div>` +
                    // 기대와 달리 SQL 이 나왔으면 그 SQL 을 보여준다 — 왜 어긋났는지 진단 소스.
                    (hasUnexpectedSql(t) ? turnPredOnlyMarkup(evalCaseId, t.turnIndex, t.predSql, t) : '') +
                    turnAnswerBlock(t.finalAnswer) +
                    trajectoryBlock(steps) +
                `</div>`
            );
        }
        if (t.pending) {
            const msg = t.resultFailReason
                || I18n.t('eval_result.pending.stopped');
            return (
                `<div class="eval__turn-section ${stateCls}">` +
                    header +
                    `<div class="eval__turn-pending-note">${escape(msg)}</div>` +
                    trajectoryBlock(steps) +
                `</div>`
            );
        }
        const evalBody = buildEvalBody({
            evalCaseId,
            goldRowCount: t.goldRowCount,
            predRowCount: t.predRowCount,
            goldPreview: t.goldResultPreview,
            predPreview: t.predResultPreview,
            columnMatches: null,   // 턴별 columnMatches 는 persist 안 됨
            comparedColumns: t.comparedColumns,
            steps,
            reason: t.resultFailReason || t.error || null,
            timeFailReason: t.timeFailReason,
            trajectoryFailReason: t.trajectoryFailReason,
            verdict: t.resultVerdict,
            verdictDetail: t.verdictDetail
        });
        return (
            `<div class="eval__turn-section ${stateCls}">` +
                header +
                turnEditorMarkup(evalCaseId, t.turnIndex, t.goldSql, t.predSql, t.error, t) +
                turnAnswerBlock(t.finalAnswer) +
                evalBody +
            `</div>`
        );
    }).join('');

    const block =
        `<div class="eval__turns">` +
            `<div class="eval__turns-title">${I18n.t('eval_result.turn.followUps')}</div>` +
            sections +
        `</div>`;
    slot.insertAdjacentHTML('beforeend', block);
    colorizeArgs(slot);

    // 후속 턴 gold/pred Monaco mount — 숨김 상태면 펼침 시 renderEvalArea → 여기 재실행으로 mount 된다.
    mountEditorsIfExpanded(evalCaseId);
}

// 케이스 본문이 선 자리에서만 칠한다 — 목록 행에는 SQL 칸이 없다. 칠하기는 멱등이다(turn-0 을 다시 칠해도 같은 글).
function mountEditorsIfExpanded(evalCaseId) {
    const detail = document.getElementById(`eval-detail-${evalCaseId}`);
    if (detail && !detail.classList.contains('hidden')) mountEditors(evalCaseId);
}

/**
 * web_quvi initEditorsForEval — turn-0 의 Gold·예측 SQL 과 후속 턴의 SQL 칸을 칠하고, 그 위에 Semantic Layer 참조 색을 다시
 * 건다(예측 SQL 이 새로 생겼거나 바뀌었으면 참조를 다시 뽑는다).
 */
export function mountEditors(evalCaseId) {
    mount(`eval-gold-sql-${evalCaseId}`, `eval-gold-sql-data-${evalCaseId}`);
    mount(`eval-pred-sql-${evalCaseId}`, `eval-pred-sql-data-${evalCaseId}`);
    const detail = document.getElementById(`eval-detail-${evalCaseId}`);
    (detail || document).querySelectorAll(`[id^="eval-turn"][id$="-sql-${evalCaseId}"]`).forEach(el => {
        mount(el.id, `${el.id}-data`);
    });
    EvalSlReferences.decorateRow(evalCaseId);
}

// 멀티턴이면 상단 자연어 응답은 turn-0(초기 질문) 것으로 — top-level finalAnswer 는 마지막 턴이라
// 상단(turn-0)과 어긋난다. 후속 턴 응답은 각 섹션이 담는다.
function renderAnswersAndTurns(evalCaseId, result) {
    const isMultiTurn = Array.isArray(result.turnResults) && result.turnResults.length > 0;
    if (isMultiTurn) {
        const t0 = result.turnResults[0];
        if (t0) renderFinalAnswer(evalCaseId, { finalAnswer: t0.finalAnswer });
        renderTurnResults(evalCaseId, result);
    } else {
        renderFinalAnswer(evalCaseId, result);
    }
}

function renderRow(evalCaseId, result) {
    if (!result) return;

    if (result.pending) {
        renderPendingBadge(evalCaseId);
        renderTime(evalCaseId, result);
        renderPendingSlot(evalCaseId, result);
        setHtml(`eval-pred-error-${evalCaseId}`, '');
        // 되묻는 중엔 실행문이 아직 없다 — 앞 결과의 것이 남지 않게 다시 그린다.
        EvalSqlLayers.renderTurn0(evalCaseId, result);
        setHtml(`eval-eval-slot-${evalCaseId}`, '');
        return;
    }

    renderBadge(evalCaseId, result);
    renderTime(evalCaseId, result);
    // turn-0 Gold SQL 편집기는 작성 원문 층이라 서버가 그린 케이스 정의를 그대로 둔다 — 결과의 goldSql 은 날짜 토큰이
    // 그날 값으로 풀리고 변형 주석이 붙은 꼴이라, 덮으면 저장 때 토큰이 굳은 것으로 읽힌다. 실행된 문장은 실행문 층이,
    // 바뀐 것은 편집기 아래 칩 줄(EvalSqlLayers.renderTurn0)이 싣는다.
    renderPredSlot(evalCaseId, result);
    EvalSqlLayers.renderTurn0(evalCaseId, result);
    renderEvalSlot(evalCaseId, result);
    renderAnswersAndTurns(evalCaseId, result);
    // 이미 펼쳐진 row의 editor 라면 새 markup에 맞춰 mount
    mountEditorsIfExpanded(evalCaseId);
}

/**
 * eval 영역(결과 표 + 자연어 응답)만 다시 그린다. Eval Case 페이지가 full 결과를 on-demand 로
 * 받았을 때 pred Monaco 를 재mount 하지 않고 결과 표만 갱신하는 용도.
 */
function renderEvalArea(evalCaseId, result) {
    // 상세를 받은 뒤에야 오는 필드(실행문)가 있다 — 결과 표와 같은 시점에 다시 그린다.
    EvalSqlLayers.renderTurn0(evalCaseId, result);
    renderEvalSlot(evalCaseId, result);
    renderAnswersAndTurns(evalCaseId, result);
}

function clearRow(evalCaseId) {
    setHtml(`eval-status-slot-${evalCaseId}`, '');
    setHtml(`eval-time-slot-${evalCaseId}`, onCasePage(evalCaseId) ? '' : '<span class="test__time--muted">-</span>');
    setHtml(`eval-pred-slot-${evalCaseId}`,
        `<div class="test__placeholder eval__pred-placeholder" data-sql-layer="authored">` +
            `<span class="test__placeholder-text">${I18n.t('eval_result.placeholder.empty')}</span>` +
        `</div>`);
    setHtml(`eval-pred-error-${evalCaseId}`, '');
    EvalSqlLayers.renderNotRun(evalCaseId);
    setHtml(`eval-eval-slot-${evalCaseId}`, '');
}

// ── TTL 카운트다운 ──
// pending 상태가 화면에 있는 동안만 1초 간격 tick. 만료 시 입력 비활성.
let _countdownInterval = null;

function updateCountdownEl(el) {
    if (!el) return;
    const expiresAt = parseInt(el.dataset.expiresAt, 10);
    if (!expiresAt) {
        el.textContent = I18n.t('eval_result.pendingQuestion.timeLeftUnknown');
        return;
    }
    const remainMs = expiresAt - Date.now();
    if (remainMs <= 0) {
        el.textContent = I18n.t('eval_result.pendingQuestion.expired');
        el.classList.add('eval__pending-question-countdown--expired');
        const evalCaseId = el.dataset.evalCaseId;
        const input = document.getElementById(`eval-pending-question-input-${evalCaseId}`);
        if (input) input.disabled = true;
        const btn = document.querySelector(
            `.eval__pending-question-submit[data-eval-case-id="${evalCaseId}"]`);
        if (btn) btn.disabled = true;
        if (window.AskQuestion) {
            window.AskQuestion.lock(document.querySelector(
                `#eval-pending-question-card-${evalCaseId} .ask-question`));
        }
        return;
    }
    const totalSec = Math.floor(remainMs / 1000);
    const m = Math.floor(totalSec / 60).toString().padStart(2, '0');
    const s = (totalSec % 60).toString().padStart(2, '0');
    el.textContent = I18n.t('eval_result.pendingQuestion.timeLeft', m, s);
}

function tickAllCountdowns() {
    const els = document.querySelectorAll('.eval__pending-question-countdown');
    if (els.length === 0) {
        clearInterval(_countdownInterval);
        _countdownInterval = null;
        return;
    }
    els.forEach(updateCountdownEl);
}

function ensureCountdownInterval() {
    if (_countdownInterval) return;
    _countdownInterval = setInterval(tickAllCountdowns, 1000);
}

/**
 * 현재 페이지의 모든 row 에 대해 store 를 조회해 결과를 그림.
 * fragment swap 직후, 페이지 변경 후, 초기 로드 시 호출.
 */
function renderAllVisible() {
    document.querySelectorAll('#evalListContainer .data-grid__row[data-eval-case-id]').forEach(row => {
        const evalCaseId = parseInt(row.dataset.evalCaseId, 10);
        if (isNaN(evalCaseId)) return;
        if (EvalStore.has(evalCaseId)) {
            renderRow(evalCaseId, EvalStore.get(evalCaseId));
        }
    });
}

export const EvalResultRenderer = { renderRow, clearRow, renderAllVisible, renderEvalArea, mountEditors };
