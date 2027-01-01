/**
 * Slow Log 펼친 행의 "같은 요청 구간의 다른 신호" — 받아 둔 이벤트 목록 안에서 찾는다. DOM 없이 돈다. web_quvi
 * observability/slow-related.js 의 사본.
 *
 * 함정: trace 칸으로 읽는 괄호는 sessionId/workflowId 뿐이다(quvi-data 의 requestId 는 그다음 괄호라 원문에만 있다).
 * 그래서 잇는 키는 <b>스레드 이름 + 시각 구간</b>이다 — 요청 신호는 처리가 끝난 시점에 찍히므로
 * 그 구간은 [찍힌 시각 − 소요시간, 찍힌 시각] 이다.
 */
const REQUEST_KIND = 'SLOW REQUEST';

/** 요청 신호면 그 구간 안의 다른 신호, 다른 신호면 그것을 감싸는 요청 신호. */
export function relatedOf(e, events) {
    if (!e.thread || !e.time) return [];
    const end = toMillis(e.time);
    if (end === null) return [];

    if (e.kind === REQUEST_KIND) {
        const start = end - (e.elapsedMs || 0);
        return events.filter(function (o) {
            if (o === e || o.source !== e.source || o.thread !== e.thread) return false;
            if (o.kind === REQUEST_KIND) return false;
            const t = toMillis(o.time);
            return t !== null && t >= start && t <= end;
        });
    }

    return events.filter(function (o) {
        if (o === e || o.kind !== REQUEST_KIND) return false;
        if (o.source !== e.source || o.thread !== e.thread) return false;
        const oEnd = toMillis(o.time);
        return oEnd !== null && end >= oEnd - (o.elapsedMs || 0) && end <= oEnd;
    });
}

/** 'yyyy-MM-dd HH:mm:ss.SSS' → epoch ms, 형식이 다르면 null. Date 파서에 형식 추측을 맡기지 않는다. */
export function toMillis(time) {
    const m = /^(\d{4})-(\d{2})-(\d{2}) (\d{2}):(\d{2}):(\d{2})\.(\d{3})$/.exec(time || '');
    if (!m) return null;
    return new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +m[6], +m[7]).getTime();
}
