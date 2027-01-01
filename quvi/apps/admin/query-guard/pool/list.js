// Pool 목록 — safe/candidate/blocked 가 같은 코드를 쓴다(descriptor 차이만). 상태·정렬·page 는 주소가 쥔다.
// 서버가 page 를 자르니 정렬도 서버가 한다.
import { fetchJson, escapeHtml } from '../core/query-guard-helpers.js';
import { resolveDbConnectionId } from '../core/query-guard-connection.js';
import { S, go, setAddress } from '../core/query-guard-nav.js';
import { clampPage, sortSpec } from '../core/query-guard-address.js';
import { parseSort, formatSort, bindSort } from '../../shared/table-sort.js';
import { PAGE_SIZE, SQL_API, selected } from './pool-state.js';
import { POOL_DESCRIPTORS } from './descriptors.js';
import { pickCell } from './cell-format.js';
import { syncBulkControls } from './row-select.js';

function el(id) { return document.getElementById(id); }

function headHtml(d) {
    return '<tr><th class="admin-table__pick"><input type="checkbox" id="poolAll" aria-label="'
        + escapeHtml(I18n.t('query_guard.pool.action.selectAll')) + '"></th>'
        + d.cols.map(function (c) {
            const label = c.key ? I18n.t(c.key) : c.label;
            return '<th' + (c.titleKey ? ' title="' + escapeHtml(I18n.t(c.titleKey)) + '"' : '')
                + (c.sort ? ' data-sort="' + escapeHtml(c.sort) + '"' : '')
                + (c.sortDefault ? ' data-sort-default="' + escapeHtml(c.sortDefault) + '"' : '')
                + '>' + escapeHtml(label) + '</th>';
        }).join('') + '</tr>';
}

/** 표 대신 빈 상태를 세운다. */
export function showListMessage(prefix, text) {
    el(prefix + 'TableWrap').hidden = true;
    el(prefix + 'Empty').hidden = false;
    el(prefix + 'EmptyText').textContent = text;
}

/** 표 대신 읽는 중·실패를 세운다 — html 은 Loading 이 낸 markup 이다. */
export function showListStatus(prefix, html) {
    el(prefix + 'TableWrap').hidden = true;
    el(prefix + 'Empty').hidden = false;
    el(prefix + 'EmptyText').innerHTML = html;
}

/** page 바 — 서버 Page(JSON)의 number 는 0 부터, 화면과 주소는 1 부터다. */
export function paintPager(prefix, page) {
    const pages = Math.max(1, (page && page.totalPages) || 1);
    el(prefix + 'PageInfo').textContent = I18n.t('query_guard.common.pageInfo', S.page, pages);
    el(prefix + 'Prev').disabled = S.page <= 1;
    el(prefix + 'Next').disabled = S.page >= pages;
}

/**
 * 표 머리의 정렬 손잡이 — 처음 부를 때 한 번 걸고, 머리를 다시 그린 뒤에는 주소의 정렬로 다시 맞춘다.
 * 누르면 주소에 정렬을 적고 1 page 로 간다(옛 page 번호는 다른 행을 가리킨다).
 */
export function syncSort(table, sorter, spec) {
    const sort = parseSort(S.sort, spec);
    if (sorter) {
        sorter.set(sort);
        return sorter;
    }
    return bindSort(table, { sort, defaultSort: spec.defaultSort, onChange: function (next) {
        go({ sort: formatSort(next, spec.defaultSort), page: 1, sql: null }, true);
    } });
}

export function bindPager(prefix) {
    el(prefix + 'Prev').addEventListener('click', function () { go({ page: S.page - 1, sql: null }, true); });
    el(prefix + 'Next').addEventListener('click', function () { go({ page: S.page + 1, sql: null }, true); });
}

let seq = 0;
let sorter = null;

export async function loadPool() {
    const d = POOL_DESCRIPTORS[S.state];
    const mine = ++seq;
    el('poolHead').innerHTML = headHtml(d);
    // 정렬할 수 있는 열은 상태마다 다르다 — 표 머리를 다시 그릴 때마다 그 상태의 표로 다시 맞춘다.
    const spec = sortSpec('pool', S.state);
    sorter = syncSort(el('poolHead').closest('table'), sorter, spec);
    el('poolStateHint').textContent = I18n.t(d.hint);
    document.querySelectorAll('#poolState [data-state]').forEach(function (a) {
        const on = a.getAttribute('data-state') === S.state;
        a.classList.toggle('segmented__option--active', on);
    });
    selected.clear();
    syncBulkControls();
    if (el('poolRows').children.length === 0) showListStatus('pool', Loading.html());
    try {
        const connId = await resolveDbConnectionId();
        const q = '?state=' + d.state + '&page=' + (S.page - 1) + '&size=' + PAGE_SIZE
            + (connId != null ? '&dbConnectionId=' + connId : '')
            + (S.sort ? '&sort=' + S.sort : '');
        const page = await fetchJson(SQL_API + q);
        if (mine !== seq) return;   // 그 사이 상태·page 를 바꿨다 — 늦게 온 답이 새 목록을 덮지 않게
        const items = (page && page.content) || [];
        const last = clampPage(S.page, page && page.totalPages);
        if (items.length === 0 && S.page > last) {
            // 지우고 나면 마지막 page 가 빌 수 있다 — 빈 page 대신 끝 page 로 붙인다.
            setAddress({ page: last });
            return loadPool();
        }
        el('poolRows').innerHTML = items.map(function (r) {
            return '<tr data-id="' + r.id + '">' + pickCell(r.id, false) + d.row(r) + '</tr>';
        }).join('');
        if (items.length) {
            el('poolTableWrap').hidden = false;
            el('poolEmpty').hidden = true;
        } else {
            showListMessage('pool', I18n.t(d.empty));
        }
        paintPager('pool', page);
        syncBulkControls();
    } catch (e) {
        if (mine !== seq) return;
        el('poolRows').innerHTML = '';
        showListStatus('pool', Loading.failHtml(e.message));
    }
}

/** 조작 뒤에 부른다 — Pool 탭이 아니면 다시 읽지 않는다(탭을 열 때 읽는다). */
export function reloadPoolIfShown() {
    if (S.tab === 'pool') loadPool();
}
