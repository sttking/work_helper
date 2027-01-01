/**
 * Resources Version 기록의 주소 값 — 조건(group·q·기간)·page 를 query 로 옮긴다. 기간은 오늘까지의 일수(days)이거나 직접 고른
 * 날짜(from·to)이고, 둘 다 실려 오면 날짜가 이긴다.
 * Resources 의 시점 보기는 `tab=point` 와 그 시점(at)·종류(pointGroup)를 따로 싣는다.
 * 기본값(전체·1 page·지금)은 적지 않는다. DOM 없이 돈다.
 *
 * 계약: `page` 는 주소에서 1부터, 상태에서 0부터다.
 *
 * web_quvi operations/checkpoint-versions-address.js 의 사본이었다. 기록을 날짜로 묶어 늘 최신순이고 찾는 칸이 하나라, 옛 주소의
 * sort 는 읽지 않고 actor 는 q 가 비었을 때 q 로 읽는다.
 */
export const PERIOD_DAYS = ['1', '7', '30'];
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const KEYS = ['group', 'q', 'days', 'from', 'to', 'page'];

/** `query` 는 `URLSearchParams` 나 그 문자열. 모르는 group·일수·날짜·page 는 기본값으로 떨어진다. */
export function parseLogAddress(query, groups) {
    const p = query instanceof URLSearchParams ? query : new URLSearchParams(query || '');
    const group = p.get('group') || '';
    const from = DATE.test(p.get('from') || '') ? p.get('from') : '';
    const to = DATE.test(p.get('to') || '') ? p.get('to') : '';
    const days = p.get('days') || '';
    const page = parseInt(p.get('page') || '1', 10);
    return {
        group: groups.includes(group) ? group : '',
        q: (p.get('q') || '').trim() || (p.get('actor') || '').trim(),
        days: !from && !to && PERIOD_DAYS.includes(days) ? days : '',
        from,
        to,
        page: page >= 1 ? page - 1 : 0
    };
}

/** 주소에 실을 key → 값. 기본값이면 '' — `setQuery` 가 그 key 를 지운다. */
export function logAddress(state) {
    return {
        group: state.group || '', q: state.q || '', days: state.days || '', from: state.from || '', to: state.to || '',
        page: state.page > 0 ? String(state.page + 1) : '',
        // 옛 주소의 key 를 지운다 — 남으면 새로 고칠 때 비운 찾기 칸이 다시 찬다.
        actor: '', sort: ''
    };
}

/** `logAddress` 를 query 문자열로. */
export function logQuery(address) {
    const p = new URLSearchParams();
    KEYS.forEach(k => { if (address[k]) p.set(k, address[k]); });
    return p.toString();
}

/** 시점 보기 주소. `at` 은 받은 문자열 그대로다 — `Date` 를 거치면 ms 아래가 잘려 그 기록 자신이 시점 밖으로 빠진다. */
export function parsePointAddress(query, groups) {
    const p = query instanceof URLSearchParams ? query : new URLSearchParams(query || '');
    const at = p.get('at') || '';
    const group = p.get('pointGroup') || '';
    return {
        open: p.get('tab') === 'point',
        at: at && !isNaN(Date.parse(at)) ? at : '',
        group: groups.includes(group) ? group : ''
    };
}

/** `setQuery` 에 넘길 key → 값. 기록 탭으로 돌아가면 시점 보기 key 를 다 지운다. */
export function pointAddress(state) {
    return state.open
        ? { tab: 'point', at: state.at || '', pointGroup: state.group || '' }
        : { tab: '', at: '', pointGroup: '' };
}
