/**
 * Semantic Layer 화면의 주소 — 고른 탭, 지금 연 것 하나, navigator 의 검색어·거르기, Semantic Table 의 Semantic Column 거르기,
 * Drift 목록의 상태·종류 거르기.
 *
 * Semantic Table·Semantic Column·Expression·Join 은 이름으로 짚는다(한 version 안에서 유일하고, 같은 주소가 Branch 를 옮겨도 같은
 * 것을 연다). Semantic Context 의 항목도 이름으로 짚는다 — custom context 행은 Branch 로 복사될 때 id 가 바뀌어 id 주소는
 * Branch 를 옮기면 끊긴다. 이름은 Universe 안에서 유일하다.
 * 기본값(Semantic 탭·아무것도 안 연 상태·빈 검색어·전체·기본 정렬·열린 Drift)은 주소에 적지 않는다.
 */
var TABS = ['semantic', 'context', 'document', 'drift'];
var KINDS = { semantic: ['all', 'table', 'expression', 'join'], context: ['all'], document: ['all'],
    drift: ['all', 'TABLE_GONE', 'COLUMN_GONE', 'COMMENT_CHANGED'] };
var VIS = ['all', 'INCLUDED', 'EXCLUDED', 'DEPRECATED'];
var DRIFT_STATUS = ['OPEN', 'RESOLVED'];

export function parseSlAddress(search) {
    var p = new URLSearchParams(search || '');
    var tab = TABS.indexOf(p.get('tab')) >= 0 ? p.get('tab') : 'semantic';
    var state = { tab: tab, table: '', column: '', expression: '', join: '', item: '', sort: '', q: '', kind: 'all', vis: 'all', status: 'OPEN' };
    if (KINDS[tab].indexOf(p.get('kind')) >= 0) state.kind = p.get('kind');
    if (tab !== 'document' && tab !== 'drift') state.q = p.get('q') || '';
    if (tab === 'semantic') {
        // 하나만 연다 — 여럿이 적혀 있으면 Semantic Table 이 이긴다(Semantic Column 은 그 부분이라 함께 온다).
        if (p.get('table')) {
            state.table = p.get('table');
            state.column = p.get('column') || '';
            if (!state.column && VIS.indexOf(p.get('vis')) >= 0) state.vis = p.get('vis');
        } else if (p.get('expression')) {
            state.expression = p.get('expression');
        } else if (p.get('join')) {
            state.join = p.get('join');
        }
    } else if (tab === 'context') {
        state.item = p.get('item') || '';
        // 정렬은 Semantic Context 전체(두 표)의 것이다 — 열이 맞는지는 표가 parseSort 로 가린다.
        if (!state.item) state.sort = p.get('sort') || '';
    } else if (tab === 'drift') {
        if (DRIFT_STATUS.indexOf(p.get('status')) >= 0) state.status = p.get('status');
    }
    return state;
}

export function slAddress(state) {
    var p = new URLSearchParams();
    var tab = TABS.indexOf(state.tab) >= 0 ? state.tab : 'semantic';
    if (tab !== 'semantic') p.set('tab', tab);
    if (tab === 'semantic') {
        if (state.table) {
            p.set('table', state.table);
            if (state.column) p.set('column', state.column);
            else if (state.vis && state.vis !== 'all' && VIS.indexOf(state.vis) >= 0) p.set('vis', state.vis);
        } else if (state.expression) {
            p.set('expression', state.expression);
        } else if (state.join) {
            p.set('join', state.join);
        }
    }
    if (tab === 'context') {
        if (state.item) p.set('item', state.item);
        else if (state.sort) p.set('sort', state.sort);
    }
    if (tab === 'drift' && state.status && state.status !== 'OPEN' && DRIFT_STATUS.indexOf(state.status) >= 0) {
        p.set('status', state.status);
    }
    if (tab !== 'document') {
        if (state.kind && state.kind !== 'all' && KINDS[tab].indexOf(state.kind) >= 0) p.set('kind', state.kind);
        if (state.q && tab !== 'drift') p.set('q', state.q);
    }
    var s = p.toString();
    return s ? '?' + s : '';
}

/** 지금 연 것의 종류 — 아무것도 안 열었으면 그 탭의 첫 화면(overview). */
export function openedKind(state) {
    if (state.tab === 'context') return state.item ? 'context' : 'overview';
    if (state.tab !== 'semantic') return 'overview';
    if (state.table) return state.column ? 'column' : 'table';
    if (state.expression) return 'expression';
    if (state.join) return 'join';
    return 'overview';
}

/** 지금 상태에서 다른 것을 연 주소 — 탭 안의 검색어·거르기는 들고 간다. */
export function openAddress(state, target) {
    var next = { tab: target.tab || state.tab, q: state.q, kind: state.kind, vis: 'all',
        table: '', column: '', expression: '', join: '', item: '', sort: '' };
    if (next.tab !== state.tab) { next.q = ''; next.kind = 'all'; }
    Object.keys(target).forEach(function (k) { next[k] = target[k]; });
    return slAddress(next);
}
