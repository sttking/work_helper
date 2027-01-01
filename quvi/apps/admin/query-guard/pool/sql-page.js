// 한 SQL 의 page — "왜 지금 이 상태인가"의 답. 주소(?sql=<id>)가 열고, 목록 판 자리에 선다.
//
// 상세는 상태별로 다른 화면이 아니라 같은 이력의 같은 뷰다 — 종전에는 pool 이 3개 테이블이라
// safe 는 재검증 이력, blocked 는 튜닝 시도만 볼 수 있었다. 이제 한 SQL 에 판정·실행·전이가 모두
// 매달려 있으므로 상태와 무관하게 다 낸다. 그 답은 세 이력을 겹쳐 봐야 나온다.
//
// 주소는 탭·조건(state·verdict·page)을 그대로 든 채 sql 만 더한다 — 그래서 뒤로 가면 보던 목록이 그 조건 그대로 있고,
// 목록은 다시 읽지 않는다(고른 것·스크롤이 남는다). 이웃 SQL 도 같은 주소꼴이라 page 에서 page 로 건너간다.
import { fetchJson, escapeHtml, fmtDateTime } from '../core/query-guard-helpers.js';
import { S, go, href, plainClick, onScreen } from '../core/query-guard-nav.js';
import { SQL_API } from './pool-state.js';
import { descriptorOfState } from './descriptors.js';
import { addedViaBadge, verifiedCell, sqlCell, sqlLink, workflowLink, ms } from './cell-format.js';
import { stateBadge, blockCauseBadge, verdictBadge, scoreVsThreshold, executionLabelBadge } from './verdict-badges.js';
import { demoteSafe, requeueBlocked, deleteSql } from './sql-actions.js';
import { infoTip } from '../../shared/ops-common.js';
import { judgedAgainst, rationaleLines, rationaleParts } from './judged-against.js';
import { registerConnectionReset } from '../core/query-guard-state.js';

// 이웃마다 그 SQL 의 상세를 한 번씩 읽는다(상태·본문). 판정 20건이 견준 이웃은 보통 몇 개지만 위를 막아 둔다.
const NEIGHBOR_LOOKUP_MAX = 10;

const BACK_LABEL = {
    pool: 'query_guard.tab.pool', probe: 'query_guard.pool.probe.title', log: 'query_guard.tab.verdictLog',
    schedule: 'query_guard.tab.schedule',
};

/** 지금 그린(또는 읽는 중인) SQL. 주소가 바뀌면 이것과 맞춘다. */
let shown = null;
let bound = false;

function el(id) { return document.getElementById(id); }

/** 주소의 sql 과 page 를 맞춘다. 주소가 정본이다 — 판을 보이고 감추는 것은 entry 의 render 가 한다. */
export function syncSqlPage() {
    bind();
    if (S.sql == null) {
        if (shown) leftPage(shown.id);
        shown = null;
        return;
    }
    if (shown && shown.id === S.sql) return;
    load(S.sql);
}

/** page 를 떠나 다른 자리로(push). */
export function leaveDetail(patch) {
    go(Object.assign({ sql: null }, patch || {}), true);
}

function bind() {
    if (bound) return;
    bound = true;
    el('sqlPageBack').addEventListener('click', function (e) {
        if (!plainClick(e)) return;
        e.preventDefault();
        leaveDetail();
    });
    // 종전 상세 창의 ESC 닫기를 page 에서도 — 입력 중이거나 확인창·모달이 떠 있으면 그쪽 몫이다.
    document.addEventListener('keydown', function (e) {
        if (e.key !== 'Escape' || e.defaultPrevented || S.sql == null || !onScreen()) return;
        if (overlayOpen()) return;
        const t = e.target;
        if (t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName))) return;
        e.preventDefault();
        leaveDetail();
    });
}

// 감춘 채 DOM 에 남는 모달도 있다 — 보이는 것만 센다.
function overlayOpen() {
    return Array.prototype.some.call(document.querySelectorAll('.confirm-dialog, .modal'), function (m) {
        return m.getClientRects().length > 0;
    });
}

/** 목록으로 돌아왔을 때 — 이 page 를 연 링크로 focus 를 돌린다(종전 창이 닫히며 하던 일). */
function leftPage(id) {
    const panel = document.querySelector('#query-guard-pool-content > [data-panel="' + S.tab + '"]');
    const link = panel && panel.querySelector('a[data-sql-link="' + id + '"]');
    if (link) link.focus();
}

async function load(id) {
    const token = { id: id };
    shown = token;
    paintHeader(id, null);
    Loading.into(el('sqlPageBody'), { center: true });
    el('sqlPageTitle').focus();
    let detail;
    try {
        detail = await fetchJson(SQL_API + '/' + id);
    } catch (e) {
        if (shown !== token) return;
        failed(I18n.t('query_guard.common.loadFailed', e.message));
        return;
    }
    if (shown !== token) return;   // 읽는 사이 주소가 다른 자리로 갔다
    // quvi-data 는 없는 id 에 빈 객체를 준다 — 지워졌거나 옛 링크다.
    if (!detail || detail.id == null) {
        failed(I18n.t('query_guard.pool.sqlPage.notFound', id));
        return;
    }
    paintHeader(id, detail);
    el('sqlPageBody').innerHTML = renderBody(detail);
    loadNeighbors(token, detail);
}

/** 읽지 못하면 종전처럼 알리고 목록으로 — 주소에서 sql 을 걷는다(뒤로 가기에 남기지 않는다). */
function failed(message) {
    shown = null;
    SemanticUtils.showAlert(message, 'error');
    go({ sql: null }, false);
}

function paintHeader(id, detail) {
    const back = el('sqlPageBack');
    back.setAttribute('href', href({ sql: null }));
    el('sqlPageBackLabel').textContent = I18n.t(BACK_LABEL[S.tab] || BACK_LABEL.pool);
    el('sqlPageTitle').textContent = I18n.t('query_guard.pool.log.sqlTitle', id);
    el('sqlPageState').innerHTML = detail ? stateBadge(detail.state) : '';
    const actions = el('sqlPageActions');
    actions.innerHTML = '';
    if (!detail) return;
    detailActions(descriptorOfState(detail.state), detail).forEach(function (a) {
        const b = document.createElement('button');
        b.type = 'button';
        b.className = 'button button--sm ' + (a.danger ? 'button--danger' : 'button--dark');
        b.textContent = a.label;
        if (a.title) b.title = a.title;
        b.addEventListener('click', a.run);
        actions.appendChild(b);
    });
}

function section(title, html, id, tip) {
    return '<h3 class="query-guard__section-title"' + (id ? ' id="' + id + '"' : '') + '>' + escapeHtml(title) + (tip ? infoTip(tip) : '') + '</h3>' + html;
}

function renderBody(detail) {
    // Guard Rule 이 막은 SQL 은 막은 규칙이 그 page 를 연 까닭이다 — 판정 표(사유 칸에 규칙 이름과 걸린 것)를 SQL 바로 아래에 세운다.
    // 규칙 판정은 이웃과 견주지 않으므로, 견준 이웃이 없으면 그 칸은 세우지 않는다(빈 칸이 규칙 이름을 첫 화면 밖으로 민다).
    const ruled = (detail.verdicts || []).some(function (v) { return v && v.verdict === 'RULE_BLOCK'; });
    const neighbors = judgedAgainst(detail.verdicts, detail.id);
    const verdicts = section(I18n.t('query_guard.pool.detail.gateVerdicts'), verdictTable(detail.verdicts));
    return '<div class="query-guard__detail-meta">' + metaRows(detail) + '</div>'
        + section('SQL', '<pre class="code-preview code-preview--block code-preview--fill" data-copyable="sql">' + escapeHtml(detail.sqlText || '') + '</pre>')
        + (ruled ? verdicts : '')
        + (ruled && !neighbors.length ? '' : section(I18n.t('query_guard.pool.sqlPage.judgedAgainst'),
            '<div id="sqlPageNeighbors">' + neighborTable(neighbors, null) + '</div>',
            undefined, I18n.t('query_guard.pool.sqlPage.judgedAgainstHint')))
        + section(I18n.t('query_guard.pool.detail.stateChanges'), stateChangeTable(detail.stateChanges))
        + section(I18n.t('query_guard.pool.detail.executions'), executionTable(detail.executions))
        + (ruled ? '' : verdicts);
}

function metaRows(detail) {
    // 상태는 머리 줄(제목 옆)에 선다.
    const rows = [];
    rows.push([I18n.t('query_guard.common.source'), addedViaBadge(detail.addedVia)]);
    if (detail.state === 'SAFE') {
        rows.push([I18n.t('query_guard.pool.col.lastVerified'), verifiedCell(detail.lastVerifiedAt, detail.verifiedStale)]);
    }
    if (detail.state === 'BLOCKED') {
        rows.push([I18n.t('query_guard.pool.col.blocks'), String(detail.blockCount != null ? detail.blockCount : '—')]);
    }
    rows.push([I18n.t('query_guard.pool.detail.stateChanged'), escapeHtml(fmtDateTime(detail.stateChangedAt))]);
    rows.push([I18n.t('query_guard.common.created'), escapeHtml(fmtDateTime(detail.createdAt))]);
    rows.push(['sql_hash', '<code class="query-guard__muted">' + escapeHtml(detail.sqlHash || '') + '</code>']);
    return rows.map(function (r) {
        return '<div class="query-guard__detail-row"><span class="query-guard__detail-key">' + escapeHtml(r[0])
            + '</span><span class="query-guard__detail-val">' + r[1] + '</span></div>';
    }).join('');
}

function table(heads, rows) {
    return '<div class="admin-table-wrapper"><div class="admin-table-scroll"><table class="admin-table admin-table--inert-rows"><thead><tr>'
        + heads.map(function (h) { return '<th>' + escapeHtml(h) + '</th>'; }).join('')
        + '</tr></thead><tbody>' + rows + '</tbody></table></div></div>';
}

function empty(key) {
    return '<div class="empty-state">' + escapeHtml(I18n.t(key)) + '</div>';
}

/**
 * 판정이 견준 이웃 — 각 SQL 의 page 로 가는 링크. `lookups` 는 id → 그 SQL 의 상세(없으면 아직 안 읽음,
 * {} 면 pool 에 없음)라, 읽기 전에도 id 링크와 역할·점수는 먼저 선다.
 */
function neighborTable(list, lookups) {
    if (!list.length) return empty('query_guard.pool.sqlPage.noNeighbors');
    return table([
        'ID', I18n.t('query_guard.pool.sqlPage.role'), I18n.t('query_guard.pool.sqlPage.similarity'),
        I18n.t('query_guard.common.status'), 'SQL', I18n.t('query_guard.pool.sqlPage.seen'),
    ], list.map(function (n) {
        const d = lookups ? lookups.get(n.sqlId) : undefined;
        const gone = d && d.id == null;
        const role = n.role === 'slow'
            ? '<span class="pill pill--red pill--rounded" title="' + escapeHtml(I18n.t('query_guard.pool.sqlPage.roleSlowTitle')) + '">' + escapeHtml(I18n.t('query_guard.pool.sqlPage.roleSlow')) + '</span>'
            : '<span class="pill pill--green pill--rounded" title="' + escapeHtml(I18n.t('query_guard.pool.sqlPage.roleFastTitle')) + '">' + escapeHtml(I18n.t('query_guard.pool.sqlPage.roleFast')) + '</span>';
        return '<tr>'
            + '<td>' + (gone ? '<span class="query-guard__muted">#' + n.sqlId + '</span>' : sqlLink(n.sqlId, '#' + n.sqlId)) + '</td>'
            + '<td>' + role + '</td>'
            + '<td><code>' + Number(n.score).toFixed(4) + '</code></td>'
            + '<td>' + (gone ? '<span class="query-guard__muted">' + escapeHtml(I18n.t('query_guard.pool.sqlPage.notInPool')) + '</span>'
                : d ? stateBadge(d.state) : '<span class="query-guard__muted">—</span>') + '</td>'
            + '<td class="cell-wrap">' + (d && !gone ? sqlLink(n.sqlId, sqlCell(d.sqlText), 'query-guard__sql-link') : '<span class="query-guard__muted">—</span>') + '</td>'
            + '<td>' + n.times + '</td>'
            + '</tr>';
    }).join(''));
}

/** 이웃의 상태·본문 — 실패한 것은 "—" 로 남고 링크는 그대로다(그 page 가 직접 실패를 말한다). */
async function loadNeighbors(token, detail) {
    const list = judgedAgainst(detail.verdicts, detail.id);
    if (!list.length) return;
    const lookups = new Map();
    await Promise.all(list.slice(0, NEIGHBOR_LOOKUP_MAX).map(function (n) {
        return fetchJson(SQL_API + '/' + n.sqlId)
            .then(function (d) { lookups.set(n.sqlId, d || {}); })
            .catch(function () { /* 링크만 남긴다 */ });
    }));
    if (shown !== token) return;
    const box = el('sqlPageNeighbors');
    if (box) box.innerHTML = neighborTable(list, lookups);
}

function stateChangeTable(list) {
    if (!list || !list.length) return empty('query_guard.pool.detail.noTransitions');
    return table([I18n.t('query_guard.common.time'), I18n.t('query_guard.pool.detail.transition'),
        I18n.t('query_guard.pool.detail.reason'), I18n.t('query_guard.pool.detail.note')],
        list.map(function (c) {
            return '<tr><td>' + escapeHtml(fmtDateTime(c.changedAt)) + '</td>'
                + '<td>' + escapeHtml(c.fromState || '—') + ' → ' + escapeHtml(c.toState || '—') + '</td>'
                + '<td>' + blockCauseBadge(c.reason) + '</td>'
                + '<td>' + escapeHtml(c.note || '—') + '</td></tr>';
        }).join(''));
}

function executionTable(list) {
    if (!list || !list.length) return empty('query_guard.pool.detail.noExecutions');
    return table([I18n.t('query_guard.common.time'), I18n.t('query_guard.common.source'),
        I18n.t('query_guard.pool.detail.execMs'), I18n.t('query_guard.pool.detail.label')],
        list.map(function (e) {
            const label = executionLabelBadge(e.label, e.timedOut);
            return '<tr><td>' + escapeHtml(fmtDateTime(e.observedAt)) + '</td>'
                + '<td>' + escapeHtml(e.source || '—') + '</td>'
                + '<td>' + ms(e.executionTimeMs) + '</td>'
                + '<td>' + label + '</td></tr>';
        }).join(''));
}

/** 사유 문장 — 그 안의 `(sql N)` 은 그 SQL 의 page 로 간다. */
function rationaleCell(json) {
    const lines = rationaleLines(json);
    if (!lines.length) return '<span class="query-guard__muted">—</span>';
    return lines.map(function (line) {
        return rationaleParts(line).map(function (p) {
            return p.sqlId != null ? sqlLink(p.sqlId, escapeHtml(p.text)) : escapeHtml(p.text);
        }).join('');
    }).join('<br>');
}

/** 게이트가 이 SQL 을 만날 때마다 남긴 판정. 보존 기간이 지난 건은 야간 purge 가 지운다. */
function verdictTable(list) {
    if (!list || !list.length) return empty('query_guard.pool.detail.noVerdicts');
    return table([I18n.t('query_guard.common.time'), I18n.t('query_guard.common.verdict'), I18n.t('query_guard.common.scoreVsThreshold'),
        I18n.t('query_guard.pool.sqlPage.rationale'), I18n.t('query_guard.common.model'), I18n.t('query_guard.common.workflow')],
        list.map(function (v) {
            return '<tr><td>' + escapeHtml(fmtDateTime(v.judgedAt)) + '</td>'
                + '<td>' + verdictBadge(v.verdict) + '</td>'
                + '<td>' + scoreVsThreshold(v.topScore, v.appliedThreshold) + '</td>'
                + '<td class="cell-wrap query-guard__rationale">' + rationaleCell(v.rationaleJson) + '</td>'
                + '<td><code class="query-guard__muted">' + escapeHtml(v.modelVersion || '—') + '</code></td>'
                + '<td>' + workflowLink(v.workflowId) + '</td></tr>';
        }).join(''));
}

/** 상태가 정하는 조작. 확인을 취소하면 page 에 그대로 남는다 — 바뀐 뒤에는 목록으로 간다(sql-actions afterChange). */
function detailActions(d, detail) {
    const key = d ? d.key : '';
    const actions = [{
        label: I18n.t('query_guard.pool.action.searchWithSql'),
        run: function () { searchInProbe(detail.sqlText); }
    }];
    if (key === 'safe') {
        actions.push({
            label: I18n.t('query_guard.pool.action.demote'), title: I18n.t('query_guard.pool.action.demoteTitle'),
            run: function () { demoteSafe(detail.id); }
        });
    }
    if (key === 'blocked') {
        actions.push({
            label: I18n.t('query_guard.pool.action.requeue'), title: I18n.t('query_guard.pool.action.requeueTitle'),
            run: function () { requeueBlocked(detail.id); }
        });
    }
    // 완전 삭제는 상태와 무관하게 낸다 — demote/requeue 로 고칠 수 있는 건 "상태가 틀린" 경우이고,
    // 오등록·본문 유실은 행 자체가 쓰레기라 고칠 상태가 없다. page 에서 SQL·이력을 본 뒤에도
    // 누를 수 있게 여기 둔다.
    actions.push({
        label: I18n.t('query_guard.common.delete'), title: I18n.t('query_guard.pool.action.deleteTitle'), danger: true,
        run: function () { deleteSql(key, detail.id); }
    });
    return actions;
}

function searchInProbe(sql) {
    leaveDetail({ tab: 'probe' });
    window.dispatchEvent(new CustomEvent('query-guard:probe', { detail: { sql: sql || '' } }));
}

// 앱은 문서를 다시 열지 않는다 — DB Source 를 바꾸면 web_quvi 가 새로 연 page 처럼 이 모듈의 것을 비운다(query-guard.js).
registerConnectionReset(function () { shown = null; });
