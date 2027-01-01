// Verdict Log — 게이트가 판정할 때마다 한 행. SQL 단위로 dedup 되는 생명주기 행과 달리
// "누가 언제 무엇을 던졌나"를 갖는다. PASS 도 남으므로 "차단된 게 없다"와 "게이트가 안 돌았다"를
// 구분할 수 있다. 보존 기간이 지난 행은 야간 purge 가 지운다. 판정 filter·정렬·page 는 주소가 쥔다.
// 서버가 page 를 자르니 정렬도 서버가 한다.
import { fetchJson, escapeHtml, fmtDateTime } from '../core/query-guard-helpers.js';
import { PAGE_SIZE } from './pool-state.js';
import { workflowLink } from './cell-format.js';
import { verdictBadge, scoreVsThreshold } from './verdict-badges.js';
import { S, href } from '../core/query-guard-nav.js';
import { showListMessage, showListStatus, paintPager, syncSort } from './list.js';
import { sortSpec } from '../core/query-guard-address.js';
import { resolveDbConnectionId } from '../core/query-guard-connection.js';

let seq = 0;
let sorter = null;

export async function loadLogs() {
    const tbody = document.getElementById('pool-logs-tbody');
    if (!tbody) return;
    const mine = ++seq;
    document.querySelectorAll('#logVerdict [data-verdict]').forEach(function (a) {
        const on = a.getAttribute('data-verdict') === S.verdict;
        a.classList.toggle('segmented__option--active', on);
    });
    sorter = syncSort(tbody.closest('table'), sorter, sortSpec('log'));
    if (tbody.children.length === 0) showListStatus('log', Loading.html());
    try {
        const connId = await resolveDbConnectionId();
        const verdictQ = S.verdict ? '&verdict=' + S.verdict : '';
        const page = await fetchJson('/api/query-guard/gate/logs?page=' + (S.page - 1)
            + '&size=' + PAGE_SIZE + verdictQ
            + (connId != null ? '&dbConnectionId=' + connId : '')
            + (S.sort ? '&sort=' + S.sort : ''));
        if (mine !== seq) return;
        const items = (page && page.content) || [];
        document.getElementById('logTotal').textContent = Number((page && page.totalElements) || 0).toLocaleString();
        tbody.innerHTML = items.map(function (l) {
            // 판정 행에는 SQL 본문이 없다 — 본문은 yaja_sql 한 곳에만 있고 판정은 sql_id 로 가리킬 뿐이다.
            // 그래서 행이 그 SQL 의 page(전이·실행·판정 이력 전부)로 간다: 판정 행에서 알고 싶은 건 대개
            // "이 SQL 이 지금 어떤 상태인가"다. Workflow 칸만 그 발화의 Trace 로 간다.
            const to = l.sqlId != null ? href({ sql: l.sqlId }) : null;
            const cell = function (html) {
                return to
                    ? '<td class="row-link-cell"><a class="row-link" href="' + escapeHtml(to) + '" data-sql-link="' + l.sqlId + '">' + html + '</a></td>'
                    : '<td>' + html + '</td>';
            };
            return '<tr>'
                + cell(escapeHtml(fmtDateTime(l.judgedAt)))
                + cell(escapeHtml(l.userId || '—'))
                + cell(verdictBadge(l.verdict))
                + cell(scoreVsThreshold(l.topScore, l.appliedThreshold))
                + cell('<code class="query-guard__muted">' + escapeHtml(l.modelVersion || '—') + '</code>')
                + '<td>' + workflowLink(l.workflowId) + '</td>'
                + cell(l.sqlId != null ? '<span class="query-guard__id-link">#' + l.sqlId + '</span>' : '<span class="query-guard__muted">—</span>')
                + '</tr>';
        }).join('');
        if (items.length) {
            document.getElementById('logTableWrap').hidden = false;
            document.getElementById('logEmpty').hidden = true;
        } else {
            showListMessage('log', I18n.t('query_guard.pool.log.empty'));
        }
        paintPager('log', page);
    } catch (e) {
        if (mine !== seq) return;
        tbody.innerHTML = '';
        showListStatus('log', Loading.failHtml(e.message));
    }
}
