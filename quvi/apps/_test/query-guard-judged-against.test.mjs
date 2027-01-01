// Purpose: boundary — quvi 게이트가 판정 사유(rationaleJson)에 적는 문장 꼴이 SQL page 의 "견준 이웃" 링크가 읽는
// 꼴이다. 게이트 문장에 `nearest slow|fast <점수> (sql <id>)` 로 적힌 SQL 이 그 판정이 견준 이웃이고, 꼴이 다르거나
// 깨진 사유는 링크 없이 글자로 남을 뿐 화면을 깨지 않는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 사유 읽기는 조회가 없어 도구가 답할 것이 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { rationaleLines, refsOf, judgedAgainst, rationaleParts }
    from '../admin/query-guard/pool/judged-against.js';

// quvi QueryGuardGateService.buildAdvisoryRationale 이 쓰는 꼴 그대로.
const BLOCK = JSON.stringify(['wlknn BLOCK: nearest slow 0.9123 (sql 45) >= nearest fast 0.8800 (sql 12); rule=slow-closer']);
const PASS = JSON.stringify(['wlknn PASS: nearest fast 0.9700 (sql 12) > nearest slow 0.4000 (sql 77)']);
const REVIEW = JSON.stringify(['wlknn REVIEW->BLOCK: nothing familiar (best 0.3100)']);
const NO_ID = JSON.stringify(['wlknn PASS: nearest fast 0.9700 > nearest slow 0.4000']);

test('게이트 사유에 적힌 느린·빠른 이웃이 견준 SQL 이다', () => {
    assert.deepEqual(refsOf(BLOCK), [
        { role: 'slow', score: 0.9123, sqlId: 45 },
        { role: 'fast', score: 0.88, sqlId: 12 },
    ]);
    assert.deepEqual(refsOf(REVIEW), []);
    assert.deepEqual(refsOf(NO_ID), []);
});

test('판정 여럿의 이웃은 SQL 하나에 한 줄 — 가장 최근 판정의 역할·점수로, 자기 자신은 빼고', () => {
    const list = judgedAgainst([
        { judgedAt: '2026-10-18T09:00:00', rationaleJson: PASS },
        { judgedAt: '2026-10-17T09:00:00', rationaleJson: BLOCK },
        { judgedAt: '2026-10-16T09:00:00', rationaleJson: REVIEW },
    ], 77);
    assert.deepEqual(list.map(n => [n.sqlId, n.role, n.score, n.times]), [
        [12, 'fast', 0.97, 2],
        [45, 'slow', 0.9123, 1],
    ]);
});

test('비었거나 JSON 이 아닌 사유도 화면을 깨지 않는다', () => {
    assert.deepEqual(rationaleLines(null), []);
    assert.deepEqual(rationaleLines(''), []);
    assert.deepEqual(rationaleLines('not json (sql 3)'), ['not json (sql 3)']);
    assert.deepEqual(judgedAgainst(null, 1), []);
    assert.deepEqual(judgedAgainst([{ rationaleJson: '[broken' }], 1), []);
});

test('사유 한 줄은 글자와 SQL id 조각으로 갈리고 이어 붙이면 원문이다', () => {
    const line = rationaleLines(BLOCK)[0];
    const parts = rationaleParts(line);
    assert.equal(parts.map(p => p.text).join(''), line);
    assert.deepEqual(parts.filter(p => p.sqlId != null).map(p => p.sqlId), [45, 12]);
    assert.deepEqual(rationaleParts('no ids'), [{ text: 'no ids' }]);
});
