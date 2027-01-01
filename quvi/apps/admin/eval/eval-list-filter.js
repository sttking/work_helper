/**
 * 주소의 거르기 → 목록 읽기(ReadEval cases)의 인자. web_quvi 는 같은 낱값을 주소 꼴(`EvalFilters.getQueryString`·navigator 의
 * `indexQuery`)로 web_quvi 서버에 보냈고, 서버가 quvi-data `/sql` 에 그대로 넘겼다 — 도구는 그 낱값을 인자로 받는다.
 * `run`·`ofRun` 은 서버가 같은 좁히기(그 run 이 돌린 Eval Case)로 읽었다 — 도구는 `run` 하나다.
 */

/** 목록·「조건에 맞는 것 전부」 — 검색·번호·분류 묶음·바뀐 묶음·Element·run. 판정은 화면이 거른다. */
export function listFilter(a) {
    const f = {};
    if (a.q && a.q.trim() !== '') f.q = a.q;
    if (a.searchIn && a.searchIn !== 'question') f.searchIn = a.searchIn;
    const typed = (a.evalCaseIds || '').trim();
    if (typed) f.evalCaseIds = typed;
    if (a.by && a.by !== 'tables') f.by = a.by;
    if (a.by !== 'none') {
        if (a.groups && a.groups.length) f.group = a.groups.slice();
        if (a.changed) f.changed = true;
    }
    if (a.table && a.column) { f.table = a.table; f.column = a.column; }
    if (a.run) f.run = a.run;
    else if (a.ofRun) f.run = a.ofRun;
    return f;
}

/** navigator 의 색인 — 목록과 같은 검색·번호·run 만(분류 묶음은 색인을 묶는 쪽이라 싣지 않는다). */
export function indexFilter(a) {
    const f = {};
    if (a.q) f.q = a.q;
    if (a.searchIn && a.searchIn !== 'question') f.searchIn = a.searchIn;
    if (a.evalCaseIds) f.evalCaseIds = a.evalCaseIds;
    if (a.run) f.run = a.run;
    else if (a.ofRun) f.run = a.ofRun;
    return f;
}

/** 색인의 한 줄 — web_quvi EvalService.getCaseIndex 의 모양. */
export function indexRow(t) {
    return { id: t.id, displayNo: t.displayNo, inputQuestion: t.inputQuestion, followUps: (t.followUpTurns || []).length };
}

/** web_quvi EvalService.getTestsPaged — 거른 목록 전부를 page 로 자른다(page 는 0 부터, 범위 밖이면 끝 page). */
export function pageOf(items, page, size) {
    const total = items.length;
    const safeSize = Math.max(1, size);
    const totalPages = Math.ceil(total / safeSize);
    const safePage = Math.max(0, Math.min(page, Math.max(0, totalPages - 1)));
    const start = Math.min(safePage * safeSize, total);
    return { content: items.slice(start, Math.min(start + safeSize, total)), currentPage: safePage, totalPages, totalElements: total };
}
