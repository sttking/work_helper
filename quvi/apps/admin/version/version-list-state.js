/**
 * Version 화면의 주소·목록 계산 — DOM 없이 돈다. web_quvi version/version-list-state.js 의 사본.
 *
 * 탭·검색어·보기·정렬·page·열어 둔 항목은 전부 주소(query)에 산다 — 앱에서는 frame-history 의 주소다.
 * 목록은 서버가 통째로 주므로 거르기·정렬·자르기는 여기서 한다.
 */
import '../shared/server-time.js';
import { parseSort, formatSort, sortRows } from '../shared/table-sort.js';

export const TABS = ['history', 'pulls', 'branches'];
export const PAGE_SIZE = 20;
const DAY_MS = 24 * 60 * 60 * 1000;

/**
 * 탭마다 정렬할 수 있는 열·처음 누르면 내림차순인 열·기본 정렬. 기본은 서버가 주는 순서다 — history 는 version
 * 역순(첫 줄이 main), PR 은 연 시각 역순, Branch 는 만든 시각 역순.
 */
export const SORTS = {
    history: { columns: ['version'], descFirst: ['version'], defaultSort: { col: 'version', dir: 'desc' } },
    pulls: { columns: ['branch', 'title', 'by', 'opened'], descFirst: ['opened'], defaultSort: { col: 'opened', dir: 'desc' } },
    branches: { columns: ['branch', 'from', 'by', 'date'], descFirst: ['from', 'date'], defaultSort: { col: 'date', dir: 'desc' } }
};

function when(s) {
    return s ? globalThis.QuviServerTime.instantOf(s) : null;
}

var SORT_BY = {
    history: {
        version: function (c) { return c.version == null ? null : Number(c.version); }
    },
    pulls: {
        branch: function (pr) { return pr.branchName || null; },
        title: function (pr) { return pr.prTitle || null; },
        by: function (pr) { return pr.createdBy || null; },
        opened: function (pr) { return when(pr.prCreatedAt); }
    },
    branches: {
        branch: function (b) { return b.branchName || null; },
        by: function (b) { return b.createdBy || null; },
        date: function (b) { return when(b.createdAt); }
    }
};

/** 주소 값('col,dir', 기본이면 '')을 그 탭의 `{ col, dir }` 로. 모르는 열이면 그 탭의 기본 정렬이다. */
export function sortOf(tab, value) {
    return parseSort(value, SORTS[tab] || SORTS.history);
}

/** `{ col, dir }` 를 주소 값으로 — 그 탭의 기본 정렬이면 ''. */
export function sortValue(tab, sort) {
    return formatSort(sort, (SORTS[tab] || SORTS.history).defaultSort);
}

/** 정렬한 새 배열. Branch 의 `from` 은 화면이 보이는 version 번호로 잰다 — `ctx.versionNumById`. */
export function sortList(tab, rows, value, ctx) {
    var by = Object.assign({}, SORT_BY[tab] || SORT_BY.history);
    if (tab === 'branches') {
        var nums = (ctx && ctx.versionNumById) || {};
        by.from = function (b) { var n = nums[b.sourceVersionId]; return n == null ? null : Number(n); };
    }
    return sortRows(rows, sortOf(tab, value), by);
}

export function parseAddress(search) {
    var p = new URLSearchParams(search || '');
    var tab = p.get('tab');
    if (TABS.indexOf(tab) < 0) tab = 'history';
    var page = parseInt(p.get('page') || '1', 10);
    if (!(page >= 1)) page = 1;
    var open = p.get('open');
    open = open && /^\d+$/.test(open) ? parseInt(open, 10) : null;
    return {
        tab: tab, q: (p.get('q') || '').trim(), view: p.get('view') || '', sort: sortValue(tab, sortOf(tab, p.get('sort'))),
        page: page, open: open
    };
}

/** 기본값은 주소에 적지 않는다 — 같은 자리는 같은 문자열이어야 공유한 링크끼리 비교된다. */
export function address(state, patch) {
    var s = Object.assign({}, state, patch || {});
    var p = new URLSearchParams();
    p.set('tab', TABS.indexOf(s.tab) < 0 ? 'history' : s.tab);
    if (s.q) p.set('q', s.q);
    if (s.view) p.set('view', s.view);
    if (s.sort) p.set('sort', s.sort);
    if (s.page > 1) p.set('page', String(s.page));
    if (s.open != null) p.set('open', String(s.open));
    return '?' + p.toString().replace(/%2C/gi, ',');
}

function has(text, q) {
    return text != null && String(text).toLowerCase().indexOf(q) >= 0;
}

/** view: '' | '30d' | '90d' — 기간은 createdAt 기준, 날짜가 없는 행은 거르지 않는다. */
export function filterHistory(rows, q, view, now) {
    q = (q || '').toLowerCase();
    var days = view === '30d' ? 30 : view === '90d' ? 90 : 0;
    var cutoff = days ? now - days * DAY_MS : null;
    return (rows || []).filter(function (c) {
        if (cutoff && c.createdAt && when(c.createdAt).getTime() < cutoff) return false;
        if (!q) return true;
        return has(c.message, q) || has(c.createdBy, q) || has('v' + c.version, q)
            || has(c.provenance && c.provenance.branchName, q) || has(c.provenance && c.provenance.prTitle, q);
    });
}

export function filterPulls(rows, q) {
    q = (q || '').toLowerCase();
    return (rows || []).filter(function (pr) {
        if (!q) return true;
        return has(pr.branchName, q) || has(pr.prTitle, q) || has(pr.prDescription, q) || has(pr.createdBy, q);
    });
}

/** main 이 branch 를 판 뒤 더 나아갔는가. */
export function isBehindMain(branch, mainVersionId) {
    return mainVersionId != null && branch.sourceVersionId != null && branch.sourceVersionId !== mainVersionId;
}

/** view: '' | 'mine' | 'behind' */
export function filterBranches(rows, q, view, ctx) {
    q = (q || '').toLowerCase();
    return (rows || []).filter(function (b) {
        if (view === 'mine' && !(ctx.userId && b.createdBy === ctx.userId)) return false;
        if (view === 'behind' && !isBehindMain(b, ctx.mainVersionId)) return false;
        if (!q) return true;
        return has(b.branchName, q) || has(b.message, q) || has(b.createdBy, q);
    });
}
