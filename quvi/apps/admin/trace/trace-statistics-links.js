/**
 * Trace 의 Statistics 탭이 다른 화면으로 넘어가는 주소 규칙 — 숫자와 넘어간 목록의 행 수가 같아야 한다. DOM 없이 돈다.
 * web_quvi trace/trace-statistics-links.js 의 사본 — 주소 모양이 같아 고칠 것이 없다.
 */

// 이 화면이 세지 않는 목록 조건 — 탭을 오가며 주소에 남아 있어도 숫자는 이것으로 걸러지지 않았다. 실어 넘기면 목록이
// 숫자보다 좁아진다. 묶음은 누른 행의 것만 `extra` 로 다시 싣는다.
const NOT_COUNTED = ['question', 'status', 'hasSignal', 'workflowType', 'group', 'groupLabel'];

/**
 * Workflow 탭으로 — `search`(지금 주소의 조건) 중 이 화면이 센 조건만 싣고, 고른 계정은 정확히 그 id 하나로 건다.
 * `period` 는 서버가 푼 날짜 `{from, to}` 다(비면 '').
 */
export function traceHref(search, period, extra) {
    const params = new URLSearchParams(search);
    params.set('view', 'workflow');
    params.delete('page');
    params.delete('statsTab');
    NOT_COUNTED.forEach(k => params.delete(k));
    // 이 화면은 날짜로 센다 — 시각이 든 [직접] 기간이면 숫자가 연 목록도 센 날짜의 처음과 끝으로 맞춘다. 시각 그대로 넘기면 목록이
    // 센 것보다 좁은 창을 걸러 숫자와 행 수가 갈린다. 끝은 분까지만 싣는다 — 목록이 끝 분을 통째로 포함한다.
    if (params.get('startFrom') || params.get('startTo')) {
        if (period.from) params.set('startFrom', period.from + 'T00:00');
        if (period.to) params.set('startTo', period.to + 'T23:59');
    }
    // 비워 둔 종류는 이 화면에서 사용자 질문이다 — 넘어가서도 같은 것을 센다.
    if (!params.get('channel')) params.set('channel', 'QUESTIONS');
    if (params.get('userId')) params.set('exactUser', 'true');
    Object.entries(extra).forEach(([k, v]) => params.set(k, v));
    return `/admin/trace?${params}`;
}

// 묶음 하나 — 묶음 키가 있으면 그 키로(값만 다른 질문까지 함께), 문장으로 묶인 것(키가 없던 답·기록 이전)은
// 그 문장으로 찾는다.
export function groupHref(search, period, q) {
    return q.key && !q.key.startsWith('q:')
        ? traceHref(search, period, { group: q.key, groupLabel: q.question || '' })
        : traceHref(search, period, { question: q.question || '' });
}

export function percent(part, whole, digits) {
    if (!whole) return '0%';
    return (part / whole * 100).toFixed(digits) + '%';
}
