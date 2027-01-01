// Purpose: invariant — Resources Version 기록의 조건·page 는 주소에 살아 새로 고침·공유로 되살아난다.
// 기본값은 적히지 않고 모르는 값은 기본값으로 떨어진다. 정렬과 누가 칸이 있던 때의 주소도 열린다.
// web_quvi src/test/js/checkpoint-versions-address.test.mjs 에서 옮김 — 같은 모듈의 사본(operations/checkpoint-versions-address.js)을 잰다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseLogAddress, logAddress, logQuery, parsePointAddress, pointAddress } from '../admin/operations/checkpoint-versions-address.js';

const GROUPS = ['universe', 'dbSource'];
const DEFAULT = { group: '', q: '', days: '', from: '', to: '', page: 0 };

test('조건·page 가 주소로 갔다 돌아오고 기본값은 주소에 적히지 않는다', () => {
    assert.equal(logQuery(logAddress(DEFAULT)), '');
    assert.deepEqual(parseLogAddress('', GROUPS), DEFAULT);
    const custom = { group: 'dbSource', q: 'orders', days: '', from: '2026-01-02', to: '2026-02-03', page: 2 };
    const query = logQuery(logAddress(custom));
    assert.equal(query, 'group=dbSource&q=orders&from=2026-01-02&to=2026-02-03&page=3');
    assert.deepEqual(parseLogAddress(query, GROUPS), custom);
    assert.deepEqual(parseLogAddress(new URLSearchParams(query), GROUPS), custom);
    const recent = { ...DEFAULT, days: '7' };
    assert.equal(logQuery(logAddress(recent)), 'days=7');
    assert.deepEqual(parseLogAddress('days=7', GROUPS), recent);
});

test('모르는 종류·일수·날짜·page 는 기본값으로 떨어지고, 날짜가 실려 오면 일수를 이긴다', () => {
    assert.deepEqual(parseLogAddress('group=nope&days=9&from=yesterday&to=2026-13&page=0', GROUPS), DEFAULT);
    assert.equal(parseLogAddress('page=abc', GROUPS).page, 0);
    assert.deepEqual(parseLogAddress('days=7&from=2026-01-02', GROUPS), { ...DEFAULT, from: '2026-01-02' });
});

test('옛 주소의 누가는 찾기 칸으로 오고 정렬은 읽지 않으며, 다시 적을 때 둘 다 지운다', () => {
    assert.deepEqual(parseLogAddress('actor=kim&sort=actor,asc', GROUPS), { ...DEFAULT, q: 'kim' });
    assert.equal(parseLogAddress('q=orders&actor=kim', GROUPS).q, 'orders');
    const address = logAddress(DEFAULT);
    assert.equal(address.actor, '');
    assert.equal(address.sort, '');
});

test('시점 보기는 tab·시각·종류를 주소에 싣고, 시각은 받은 문자열 그대로 되살아난다', () => {
    // 기록의 시각은 ms 아래까지 온다 — Date 를 거쳐 잘리면 그 기록 자신이 시점 밖으로 빠진다.
    const at = '2026-11-14T02:03:27.123456Z';
    const address = pointAddress({ open: true, at, group: 'universe' });
    assert.deepEqual(address, { tab: 'point', at, pointGroup: 'universe' });
    assert.deepEqual(parsePointAddress(new URLSearchParams(address), GROUPS), { open: true, at, group: 'universe' });
    assert.deepEqual(pointAddress({ open: false, at, group: 'universe' }), { tab: '', at: '', pointGroup: '' }, '기록 탭으로 돌아가면 시점 key 를 지운다');
});

test('시점 보기 주소의 모르는 시각·종류는 지금·전체로 떨어진다', () => {
    assert.deepEqual(parsePointAddress('tab=point&at=yesterday&pointGroup=nope', GROUPS), { open: true, at: '', group: '' });
    assert.deepEqual(parsePointAddress('', GROUPS), { open: false, at: '', group: '' });
});
