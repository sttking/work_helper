/**
 * Query Guard 화면의 주소 — DOM 없이 돈다.
 *
 * 탭과 그 탭의 조건(Pool 의 상태·정렬·page, Verdict Log 의 판정·정렬·page, Schedule 의 사이클)과 열어 둔
 * SQL 한 건, 고른 DB Source 가 주소(query)에 산다 — 새로고침·공유·새 탭이 같은 자리를 연다. 기본값은 적지 않는다: 같은
 * 자리는 같은 문자열이어야 공유한 링크끼리 비교된다. 탭에 딸린 값은 그 탭일 때만 적는다. DB Source 는 모든 탭에 걸리고,
 * 비어 있으면 Universe 의 기본 DB Source 다 — 기본이 무엇인지는 이 module 이 모르므로 비우는 일은 부르는 쪽이 한다.
 */
import { parseSort, formatSort } from '../../shared/table-sort.js';

// Bench·Rules 는 앱에 없다 — 실측·적재와 Guard Rule 편집은 채팅의 MCP 도구가 한다. 그 옛 주소(?tab=bench·?tab=rules)는 모르는
// 탭처럼 Pool 이다.
export const TABS = ['pool', 'probe', 'log', 'schedule'];
export const STATES = ['safe', 'candidate', 'blocked'];
export const VERDICTS = ['BLOCK', 'PASS', 'RULE_BLOCK'];
// rename 전에 공유된 링크의 탭 이름 — 읽을 때 새 탭으로 받는다. 지우면 그 링크가 사이클 대신 빈 Pool 을 연다.
const FORMER_TABS = new Map([['pipeline', 'schedule']]);

/**
 * 정렬할 수 있는 열과 기본 정렬 — 기본은 서버가 주는 순서다. Pool 은 상태마다 보이는 열이 달라 정렬할 수 있는 열도
 * 다르다(Safe 에는 상태가 바뀐 시각·만든 시각 칸이 없다). 그 상태에 없는 열의 정렬은 상태를 옮기면 걷힌다.
 */
export const SORTS = {
    pool: {
        columns: { safe: ['id'], candidate: ['id', 'changed', 'created'], blocked: ['id', 'changed'] },
        defaultSort: { col: 'changed', dir: 'desc' }
    },
    log: { columns: { '': ['time', 'verdict', 'sql'] }, defaultSort: { col: 'time', dir: 'desc' } }
};

/** 그 탭(·상태)의 열 이름들과 기본 정렬 — 정렬이 없는 탭이면 null. */
export function sortSpec(tab, state) {
    const spec = SORTS[tab];
    if (!spec) return null;
    return { columns: spec.columns[tab === 'pool' ? state : ''] || [], defaultSort: spec.defaultSort };
}

// 주소에 실을 정렬 값 — 모르는 열·기본 정렬은 '' 다.
function sortValue(raw, tab, state) {
    const spec = sortSpec(tab, state);
    if (!spec || !raw) return '';
    const sort = parseSort(raw, { columns: spec.columns });
    return sort ? formatSort(sort, spec.defaultSort) : '';
}

function oneOf(list, v, fallback) {
    return list.indexOf(v) >= 0 ? v : fallback;
}

export function parseAddress(search) {
    const p = new URLSearchParams(search || '');
    let page = parseInt(p.get('page') || '1', 10);
    if (!(page >= 1)) page = 1;
    const sql = p.get('sql');
    const db = p.get('db');
    const rawTab = p.get('tab');
    const tab = oneOf(TABS, FORMER_TABS.get(rawTab) || rawTab, 'pool');
    const state = oneOf(STATES, p.get('state'), 'safe');
    return {
        tab: tab,
        state: state,
        verdict: oneOf(VERDICTS, p.get('verdict'), ''),
        sort: sortValue(p.get('sort'), tab, state),
        page: page,
        run: (p.get('run') || '').trim(),
        sql: sql && /^\d+$/.test(sql) ? parseInt(sql, 10) : null,
        db: db && /^\d+$/.test(db) ? parseInt(db, 10) : null,
    };
}

/** 옛 탭 이름을 단 주소인가 — 그렇다면 부르는 쪽이 읽은 상태로 주소를 고쳐 적는다. */
export function hasFormerTab(search) {
    return FORMER_TABS.has(new URLSearchParams(search || '').get('tab'));
}

/** 주소 문자열. 전부 기본값이면 빈 문자열이다 — 부르는 쪽이 `location.pathname` 으로 바꾼다. */
export function address(state, patch) {
    const s = Object.assign({}, state, patch || {});
    const p = new URLSearchParams();
    const tab = oneOf(TABS, s.tab, 'pool');
    if (tab !== 'pool') p.set('tab', tab);
    if (tab === 'pool' && s.state && s.state !== 'safe') p.set('state', s.state);
    if (tab === 'log' && s.verdict) p.set('verdict', s.verdict);
    const sort = sortValue(s.sort, tab, s.state);
    if (sort) p.set('sort', sort);
    if ((tab === 'pool' || tab === 'log') && s.page > 1) p.set('page', String(s.page));
    if (tab === 'schedule' && s.run) p.set('run', s.run);
    if (s.sql != null) p.set('sql', String(s.sql));
    if (s.db != null) p.set('db', String(s.db));
    const qs = p.toString().replace(/%2C/gi, ',');
    return qs ? '?' + qs : '';
}

/** 서버 page(0 부터)를 화면 page(1 부터)로. 범위 밖이면 끝으로 붙는다 — 지운 뒤 마지막 page 가 비는 자리. */
export function clampPage(page, totalPages) {
    const last = Math.max(1, totalPages || 1);
    return Math.min(Math.max(1, page || 1), last);
}
