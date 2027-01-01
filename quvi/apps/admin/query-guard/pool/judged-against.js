/**
 * 게이트 판정이 견준 이웃 SQL — 판정의 사유 문장(rationaleJson)에서 읽는다. DOM 없이 돈다.
 *
 * 판정 행은 이웃의 id 를 컬럼으로 들지 않고, quvi 게이트가 쓴 사유 문장 안에만 남긴다
 * (`wlknn BLOCK: nearest slow 0.9123 (sql 45) >= nearest fast 0.8800 (sql 12)`). 문장 꼴이 바뀌면 id 를 못 찾고
 * 사유가 글자 그대로 보일 뿐이다 — 화면이 깨지지는 않는다.
 */
const REF = /nearest (slow|fast) (\d+(?:\.\d+)?) \(sql (\d+)\)/g;
const SQL_ID = /\(sql (\d+)\)/g;

/** @return 사유 문장들. 비었거나 JSON 이 아니면 그 원문 한 줄(없으면 빈 배열). */
export function rationaleLines(rationaleJson) {
    if (rationaleJson == null || rationaleJson === '') return [];
    try {
        const v = JSON.parse(rationaleJson);
        if (Array.isArray(v)) return v.filter(function (s) { return s != null; }).map(String);
        return [String(v)];
    } catch (e) {
        return [String(rationaleJson)];
    }
}

/** 한 판정이 견준 이웃 — 문장에 나온 순서대로. role 은 'slow' | 'fast'. */
export function refsOf(rationaleJson) {
    const out = [];
    rationaleLines(rationaleJson).forEach(function (line) {
        REF.lastIndex = 0;
        let m;
        while ((m = REF.exec(line)) !== null) {
            out.push({ role: m[1], score: Number(m[2]), sqlId: Number(m[3]) });
        }
    });
    return out;
}

/**
 * 판정 여럿(최근 것이 앞)이 견준 이웃을 SQL 하나에 한 줄로 접는다. 줄은 처음 나온 순서이고, 역할·점수는 그 SQL 이
 * 나온 가장 최근 판정의 것이다. `self` 는 뺀다 — 정확히 같은 SQL 은 자기 자신을 이웃으로 가질 수 있다.
 */
export function judgedAgainst(verdicts, self) {
    const byId = new Map();
    (verdicts || []).forEach(function (v) {
        refsOf(v && v.rationaleJson).forEach(function (r) {
            if (r.sqlId === self) return;
            const seen = byId.get(r.sqlId);
            if (seen) {
                seen.times++;
                return;
            }
            byId.set(r.sqlId, { sqlId: r.sqlId, role: r.role, score: r.score, judgedAt: v.judgedAt || null, times: 1 });
        });
    });
    return Array.from(byId.values());
}

/** 사유 한 줄을 글자 조각과 SQL id 조각으로 — 부르는 쪽이 id 조각을 그 SQL 의 링크로 그린다. */
export function rationaleParts(line) {
    const parts = [];
    let at = 0;
    SQL_ID.lastIndex = 0;
    let m;
    while ((m = SQL_ID.exec(line)) !== null) {
        if (m.index > at) parts.push({ text: line.slice(at, m.index) });
        parts.push({ text: m[0], sqlId: Number(m[1]) });
        at = m.index + m[0].length;
    }
    if (at < line.length) parts.push({ text: line.slice(at) });
    return parts;
}
