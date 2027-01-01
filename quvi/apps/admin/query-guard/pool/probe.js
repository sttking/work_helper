// 유사도 검색 프로브 — 조회와 변경 사이의 경첩. 목록을 훑다가 행동하는 게 아니라,
// SQL 을 날려보고 그 판정 결과에서 등록/제외로 넘어간다.
import { fetchJson, escapeHtml } from '../core/query-guard-helpers.js';
import { resolveDbConnectionId, noConnectionMessage } from '../core/query-guard-connection.js';
import { sqlCell, sqlLink } from './cell-format.js';
import { probeEl } from './probe-dom.js';

/** 마지막 검색 결과(서버 판정 포함). */
let lastProbe = null;
let probeSeq = 0;

/** 재판정을 걸어도 되는 상태인가 — 한 번이라도 검색한 뒤라야 의미가 있다. */
export function hasProbe() { return !!lastProbe; }

// 도는 검색도 무효로 만든다 — 늦게 온 답이 비운 결과를 되살리면 hasProbe() 까지 다시 참이 된다.
export function clearProbe() { lastProbe = null; probeSeq++; }

/** Pool 의 상세에서 "Search with this SQL" 로 실어 온 SQL. */
export function prefillProbe(sql) {
    const ta = probeEl('probe-sql');
    if (!ta) return;
    ta.value = sql || '';
    ta.focus();
    runProbeSearch();
}

/** 결과 자리를 비운다 — 판정 전에는 안내 한 줄이 그 자리에 선다. */
export function showProbeResult(on) {
    probeEl('probe-result').hidden = !on;
    probeEl('probe-idle').hidden = on;
}

/**
 * @param thresholdOverride 임계 실험값. 넘기면 서버가 <b>그 값으로</b> 판정해 돌려준다(미저장).
 *        판정 규칙을 클라이언트에서 재현하지 않는 이유: 규칙이 두 곳에 있으면 조용히 갈라지고,
 *        그때 화면이 게이트와 다른 답을 보여준다. 판정 권위는 서버 하나다.
 *        넘기지 않으면 저장값이다 — 슬라이더를 저장값으로 되맞추는 호출(되돌리기·저장·탭 열기)이 이쪽을 쓴다.
 * @param keepVerdict 임계만 바꾼 재판정 — 보이던 판정을 든 채 다시 받는다. 슬라이더를 끄는 동안 칸이 비었다 찼다 하지 않게.
 */
export async function runProbeSearch(thresholdOverride, { keepVerdict = false } = {}) {
    const sql = (probeEl('probe-sql').value || '').trim();
    if (!sql) {
        SemanticUtils.showAlert(I18n.t('query_guard.pool.probe.enterSql'), 'error');
        return;
    }
    const mine = ++probeSeq;
    const connId = await resolveDbConnectionId();
    if (mine !== probeSeq) return;
    if (connId == null) {
        SemanticUtils.showAlert(noConnectionMessage('query_guard.common.noConnection'), 'error');
        return;
    }
    const k = parseInt(probeEl('probe-k').value, 10);
    const verdictEl = probeEl('probe-verdict');
    showProbeResult(true);
    if (!keepVerdict || !lastProbe) verdictEl.innerHTML = Loading.html({ running: true });
    try {
        const body = { dbConnectionId: connId, sql: sql, k: k };
        if (thresholdOverride != null) body.threshold = thresholdOverride;
        const res = await fetchJson('/api/query-guard/similarity/search', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });
        // 슬라이더·k 를 잇달아 바꾸면 요청이 겹친다 — 늦게 온 옛 판정이 지금 컨트롤과 다른 답을 덮지 않게.
        if (mine !== probeSeq) return;
        lastProbe = res;
        // 슬라이더의 "저장값"은 loadOperatingPoint 가 단독 소유한다 — 판정 응답으로도 덮으면
        // 저장 전 실험값이 조용히 되돌아가 dirty 판정이 어긋난다.
        renderProbeVerdict();
        renderProbeNeighbors();
    } catch (e) {
        if (mine !== probeSeq) return;
        verdictEl.innerHTML = '<span class="pill pill--amber pill--rounded">' + escapeHtml(I18n.t('query_guard.pool.probe.searchFailed')) + '</span> '
            + escapeHtml(e.message);
    }
}

// 목록의 verdictBadge() 와 같은 원칙 — 서버 verdict enum 을 그대로 쓰고 뜻은 tooltip 으로 준다.
const VERDICT_VIEW = {
    PASS:             { badge: 'pill--green', text: '✔ PASS',             desc: I18n.t('query_guard.pool.verdict.pass') },
    BLOCK:            { badge: 'pill--red',   text: '✕ BLOCK',            desc: I18n.t('query_guard.pool.verdict.block') },
    PASS_IMMATURE:    { badge: 'pill--amber', text: '▲ PASS_IMMATURE',    desc: I18n.t('query_guard.pool.verdict.passImmature') },
    PASS_NO_BASELINE: { badge: 'pill--amber', text: '▲ PASS_NO_BASELINE', desc: I18n.t('query_guard.pool.verdict.passNoBaseline') },
    RULE_BLOCK:       { badge: 'pill--purple', text: '✕ RULE_BLOCK',      desc: I18n.t('query_guard.pool.verdict.ruleBlock') },
    BLOCK_INFRA:      { badge: 'pill--red',   text: '✕ BLOCK_INFRA',      desc: I18n.t('query_guard.pool.verdict.blockInfra') }
};

// 유사도에 묻기 전에 Guard Rule 이 정한 판정 — 점수·이웃이 없고, 사유가 그 자리에 선다.
function ruledBeforeSimilarity(p) {
    return !!p && (p.verdict === 'RULE_BLOCK' || p.verdict === 'BLOCK_INFRA');
}

function ruleVerdictHtml(p) {
    if (p.verdict === 'BLOCK_INFRA') {
        return '<div class="alert alert--error alert--compact query-guard__probe-notice"><div class="alert__message">'
            + escapeHtml(I18n.t('query_guard.pool.probe.rulesUnavailable')) + '</div></div>';
    }
    const lines = (p.ruleViolations || []).map(function (m) { return '<li>' + escapeHtml(m) + '</li>'; }).join('');
    return '<div class="alert alert--error alert--compact query-guard__probe-notice"><div class="alert__message">'
        + escapeHtml(I18n.t('query_guard.pool.probe.ruleBlocked')) + '<ul>' + lines + '</ul></div></div>';
}

function renderProbeVerdict() {
    if (!lastProbe) return;
    // verdict·threshold 모두 서버가 준 값 그대로 — 화면은 판정하지 않고 표시만 한다.
    const view = VERDICT_VIEW[lastProbe.verdict] || VERDICT_VIEW.PASS_NO_BASELINE;
    const threshold = Number(lastProbe.threshold);

    let html = '<span class="pill pill--rounded ' + view.badge + '"'
        + ' title="' + escapeHtml(view.desc) + '">' + view.text + '</span>';
    if (ruledBeforeSimilarity(lastProbe)) {
        probeEl('probe-verdict').innerHTML = html + ruleVerdictHtml(lastProbe);
        return;
    }
    html += '<span class="query-guard__probe-detail">'
        + escapeHtml(I18n.t('query_guard.pool.probe.scoreLine',
            lastProbe.topScore != null ? Number(lastProbe.topScore).toFixed(4) : '—', threshold.toFixed(2)))
        + (lastProbe.thresholdOverridden
            ? ' <em class="query-guard__muted">' + escapeHtml(I18n.t('query_guard.pool.probe.trialNotSaved')) + '</em>' : '')
        + '</span>';
    html += '<span class="query-guard__probe-detail query-guard__muted">'
        + escapeHtml(I18n.t('query_guard.pool.probe.modelLine', lastProbe.modelVersion || '—',
            lastProbe.safePoolSize, lastProbe.minSafePoolSize)) + '</span>';
    if (lastProbe.verdict === 'PASS_IMMATURE') {
        // 굵은 구절은 우리가 쓴 고정 문장이다 — 서버 값(minSafePoolSize)은 escape 해서 넣는다.
        html += '<div class="alert alert--info alert--compact query-guard__probe-notice"><div class="alert__message">'
            + I18n.t('query_guard.pool.probe.immature', escapeHtml(lastProbe.minSafePoolSize),
                '<strong>' + escapeHtml(I18n.t('query_guard.pool.probe.immatureStrong')) + '</strong>')
            + '</div></div>';
    }
    probeEl('probe-verdict').innerHTML = html;
}

/**
 * 이웃 0건의 원인은 둘이고 고칠 곳이 완전히 다르다 — 등록의 문제냐, 적재의 문제냐.
 *
 * <p><b>이 연결에 SAFE 가 없다</b>: 더 등록해야 한다. <b>SAFE 는 있는데 엔진이 이웃을 안 준다</b>:
 * 판정측 pool 이 엔진에 안 올라가 있다(bank 는 엔진 <b>프로세스 메모리</b>라 재시작하면 사라지는데,
 * quvi-data 는 그 사실을 모르므로 다음 야간 resync_pool 이나 pool 변경 전까지 그대로다).</p>
 *
 * <p>둘을 같은 문구로 뭉치면 — 종전이 그랬다 — SAFE 가 100건 있는데도 "Safe pool 이 비어 있다"고
 * 읽혀 운영자가 엉뚱하게 등록을 더 하러 간다. 그래서 서버가 준 {@code safePoolSize}(quvi DB 의 SAFE
 * 건수)로 갈라 말한다.</p>
 */
function emptyNeighborsReason() {
    const n = lastProbe ? Number(lastProbe.safePoolSize || 0) : 0;
    if (n === 0) {
        return escapeHtml(I18n.t('query_guard.pool.probe.emptyPool'));
    }
    // 문장은 우리가 쓴 고정 문장이고 n 은 Number 라 그대로 굵게 끼운다.
    return I18n.t('query_guard.pool.probe.notLoaded', '<strong>' + n + '</strong>')
        + ' <strong class="query-guard__danger">' + escapeHtml(I18n.t('query_guard.pool.probe.notLoadedWarn')) + '</strong> '
        + escapeHtml(I18n.t('query_guard.pool.probe.notLoadedFix'));
}

function renderProbeNeighbors() {
    const tbody = probeEl('probe-neighbors-tbody');
    const neighbors = (lastProbe && lastProbe.neighbors) || [];
    if (!neighbors.length) {
        tbody.innerHTML = '<tr><td colspan="5" class="admin-table-empty">'
            + (ruledBeforeSimilarity(lastProbe)
                ? escapeHtml(I18n.t('query_guard.pool.probe.notCompared'))
                : emptyNeighborsReason()) + '</td></tr>';
        return;
    }
    const max = Math.max.apply(null, neighbors.map(function (n) { return n.score; }).concat([1e-9]));
    tbody.innerHTML = neighbors.map(function (n, i) {
        const pct = Math.round((n.score / max) * 100);
        return '<tr>'
            + '<td>' + (i + 1) + '</td>'
            + '<td>' + Number(n.score).toFixed(4) + '</td>'
            + '<td>' + n.sqlId + '</td>'
            // 막대 길이는 값이라 칸마다 다르다 — 이 화면에서 인라인 style 이 남는 유일한 자리다.
            + '<td class="cell-wrap"><div class="query-guard__score-bar"><span style="width:' + pct + '%"></span></div>'
            +     sqlCell(n.safeSql) + '</td>'
            + '<td class="admin-table__actions">' + sqlLink(n.sqlId, window.ICONS.eye, 'button button--ghost button--xs') + '</td>'
            + '</tr>';
    }).join('');
}
