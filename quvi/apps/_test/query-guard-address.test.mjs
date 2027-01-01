// Purpose: invariant — Query Guard 화면의 탭·Pool 상태·Verdict Log 판정·정렬·page·Schedule 사이클·열어 둔 SQL·
// 고른 DB Source 는 주소에 산다. 같은 자리는 같은 문자열이고(기본값은 적지 않는다), 탭에 딸린 값은 그 탭에서만 적히며, 주소를 다시
// 읽으면 같은 상태가 나온다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 주소 모듈은 순수 함수라 부르는 길이 없고 그대로 돈다. 앱에는 Bench·Rules 탭이
// 없어(실측·적재와 Guard Rule 편집은 채팅의 MCP 도구) 그 부분(part)은 주소에 없고, 그 둘을 예로 든 자리는 다른 탭(Similarity Probe)으로
// 바꿨다. 옛 ?tab=bench·?tab=rules 는 모르는 탭이라 Pool 이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseAddress, address, clampPage, hasFormerTab } from '../admin/query-guard/core/query-guard-address.js';

const base = { tab: 'pool', state: 'safe', verdict: '', sort: '', page: 1, run: '', sql: null, db: null };

test('기본 자리는 빈 주소이고 다시 읽으면 기본 상태다', () => {
    assert.equal(address(base), '');
    assert.deepEqual(parseAddress(''), base);
});

test('주소 ↔ 상태가 왕복한다', () => {
    for (const s of [
        { ...base, state: 'blocked', page: 3, sql: 42 },
        { ...base, tab: 'log', verdict: 'BLOCK', page: 2 },
        { ...base, state: 'candidate', sort: 'created,asc', page: 2 },
        { ...base, tab: 'log', sort: 'verdict,desc' },
        { ...base, tab: 'probe' },
        { ...base, tab: 'schedule', run: 'a1b2c3' },
        { ...base, tab: 'probe', sql: 7 },
        { ...base, state: 'blocked', db: 12 },
    ]) {
        assert.deepEqual(parseAddress(address(s)), s);
    }
    assert.equal(address({ ...base, state: 'candidate', sql: 5 }), '?state=candidate&sql=5');
});

test('탭에 딸린 값은 그 탭에서만 적힌다', () => {
    assert.equal(address({ ...base, tab: 'probe', state: 'blocked', page: 4, verdict: 'PASS' }), '?tab=probe');
    assert.equal(address({ ...base, tab: 'log', state: 'blocked' }), '?tab=log');
    assert.equal(address({ ...base, run: 'x' }), '');
});

test('DB Source 는 탭에 딸리지 않고 어느 탭에서나 적힌다', () => {
    assert.equal(address({ ...base, db: 3 }), '?db=3');
    assert.equal(address({ ...base, tab: 'probe', db: 3 }), '?tab=probe&db=3');
    assert.equal(address({ ...base, tab: 'schedule', db: 3 }), '?tab=schedule&db=3');
});

test('모르는 값은 기본값으로 떨어진다', () => {
    const a = parseAddress('?tab=nope&state=gone&verdict=MAYBE&page=-1&part=x&sql=abc&db=x');
    assert.deepEqual(a, base);
    // 앱에 없는 Bench·Rules 의 옛 주소도 모르는 탭이다.
    assert.deepEqual(parseAddress('?tab=bench&part=query'), base);
    assert.deepEqual(parseAddress('?tab=rules'), base);
    assert.deepEqual(parseAddress('?tab=rules&db=3'), { ...base, db: 3 });
});

test('rename 전의 pipeline 탭 주소는 조건째 Schedule 로 읽히고 새 주소로 다시 적힌다', () => {
    const old = '?tab=pipeline&run=a1b2c3&db=3';
    assert.ok(hasFormerTab(old));
    assert.deepEqual(parseAddress(old), { ...base, tab: 'schedule', run: 'a1b2c3', db: 3 });
    assert.equal(address(parseAddress(old)), '?tab=schedule&run=a1b2c3&db=3');
    assert.ok(!hasFormerTab(address(parseAddress(old))));
    assert.ok(!hasFormerTab('?tab=schedule'));
});

test('정렬은 그 탭·상태에 있는 열만 적히고 기본 정렬은 적지 않는다', () => {
    assert.equal(address({ ...base, sort: 'id,asc' }), '?sort=id,asc');
    assert.equal(address({ ...base, sort: 'changed,desc' }), '');
    assert.equal(address({ ...base, tab: 'log', sort: 'time,desc' }), '?tab=log');
    // Safe 에는 만든 시각 칸이 없다 — 상태를 옮기면 걷힌다. 다른 탭의 열도 마찬가지다.
    assert.equal(address({ ...base, sort: 'created,asc' }), '');
    assert.equal(address({ ...base, tab: 'log', sort: 'id,asc' }), '?tab=log');
    assert.equal(address({ ...base, tab: 'probe', sort: 'id,asc' }), '?tab=probe');
    assert.equal(parseAddress('?state=blocked&sort=nope,asc').sort, '');
});

test('page 는 범위 밖이면 끝으로 붙고 빈 목록도 1 page 다', () => {
    assert.equal(clampPage(9, 3), 3);
    assert.equal(clampPage(0, 3), 1);
    assert.equal(clampPage(2, 0), 1);
});
