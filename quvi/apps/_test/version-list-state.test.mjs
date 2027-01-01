// Purpose: invariant — Version 화면의 탭·검색어·보기·정렬·page·열어 둔 항목은 주소에 산다. 같은 자리는 같은
// 문자열이고(기본값·기본 정렬은 적지 않는다), 주소를 다시 읽으면 같은 상태가 나온다. 정렬은 탭마다 자기 열을 갖는다.
// 거르기·정렬은 서버가 통째로 준 목록 위에서 돈다.
// web_quvi src/test/js/version-list-state.test.mjs 에서 그대로 옮김(경로만).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
    parseAddress, address, filterHistory, filterPulls, filterBranches, isBehindMain, SORTS, sortList
} from '../admin/version/version-list-state.js';

test('주소 ↔ 상태가 왕복하고 기본값은 주소에 적히지 않는다', () => {
    const base = { tab: 'history', q: '', view: '', sort: '', page: 1, open: null };
    assert.equal(address(base), '?tab=history');
    assert.deepEqual(parseAddress('?tab=history'), base);
    const full = { tab: 'branches', q: 'join', view: 'behind', sort: 'branch,asc', page: 3, open: 42 };
    assert.deepEqual(parseAddress(address(full)), full);
    assert.equal(address(full, { open: null, page: 1 }), '?tab=branches&q=join&view=behind&sort=branch,asc');
});

test('모르는 탭·page·open 은 기본값으로 떨어진다', () => {
    assert.equal(parseAddress('?tab=nope&page=0&open=abc').tab, 'history');
    assert.equal(parseAddress('?page=-2').page, 1);
    assert.equal(parseAddress('?open=abc').open, null);
    assert.equal(parseAddress('').tab, 'history');
});

const now = Date.parse('2026-10-18T00:00:00Z');
const day = 24 * 60 * 60 * 1000;
const history = [
    { versionId: 3, version: 3, message: 'merge: fix-join - orders ↔ customers', createdBy: 'hajkim', createdAt: new Date(now - 2 * day).toISOString(), provenance: { branchName: 'fix-join', prTitle: 'Fix join' } },
    { versionId: 2, version: 2, message: 'October import', createdBy: 'haerin', createdAt: new Date(now - 45 * day).toISOString() },
    { versionId: 1, version: 1, message: 'initial', createdBy: 'seungho', createdAt: null },
];

test('history 는 message·작성자·version·Branch 이름으로 찾고 기간은 날짜 없는 행을 거르지 않는다', () => {
    assert.deepEqual(filterHistory(history, 'HAERIN', '', now).map(c => c.versionId), [2]);
    assert.deepEqual(filterHistory(history, 'fix-join', '', now).map(c => c.versionId), [3]);
    assert.deepEqual(filterHistory(history, 'v2', '', now).map(c => c.versionId), [2]);
    assert.deepEqual(filterHistory(history, '', '30d', now).map(c => c.versionId), [3, 1]);
    assert.deepEqual(filterHistory(history, '', '90d', now).map(c => c.versionId), [3, 2, 1]);
});

test('Branch 는 내 것·main 보다 뒤로 좁히고, PR 은 Branch 이름·제목으로 찾는다', () => {
    const branches = [
        { versionId: 10, branchName: 'a/x', createdBy: 'me', sourceVersionId: 3, message: 'm' },
        { versionId: 11, branchName: 'b/y', createdBy: 'you', sourceVersionId: 2, message: 'join fix' },
    ];
    const ctx = { userId: 'me', mainVersionId: 3 };
    assert.deepEqual(filterBranches(branches, '', 'mine', ctx).map(b => b.versionId), [10]);
    assert.deepEqual(filterBranches(branches, '', 'behind', ctx).map(b => b.versionId), [11]);
    assert.deepEqual(filterBranches(branches, 'JOIN', '', ctx).map(b => b.versionId), [11]);
    assert.equal(isBehindMain(branches[0], 3), false);
    assert.equal(isBehindMain(branches[1], null), false, 'main 을 모르면 뒤처졌다고 말하지 않는다');
    const pulls = [{ versionId: 20, branchName: 'b/y', prTitle: 'Masking phone', createdBy: 'you' }];
    assert.deepEqual(filterPulls(pulls, 'mask').map(p => p.versionId), [20]);
    assert.deepEqual(filterPulls(pulls, 'zzz'), []);
});

test('정렬은 탭마다 자기 열을 갖고 기본 정렬·모르는 열은 주소에 적히지 않는다', () => {
    for (const tab of Object.keys(SORTS)) {
        const { col, dir } = SORTS[tab].defaultSort;
        assert.equal(parseAddress('?tab=' + tab + '&sort=' + col + ',' + dir).sort, '', tab + ' 의 기본 정렬');
    }
    assert.equal(parseAddress('?tab=pulls&sort=title,desc').sort, 'title,desc');
    assert.equal(parseAddress('?tab=pulls&sort=version,asc').sort, '', 'history 의 열은 PR 탭에서 모르는 열이다');
    assert.equal(parseAddress('?tab=history&sort=message,asc').sort, '');
    assert.equal(parseAddress('?tab=history&sort=by,asc').sort, '', '작성자·일시는 main 이력의 칸이 아니다');
});

test('정렬 기본값은 서버가 주는 순서이고, Branch 의 from 은 보이는 version 번호로 잰다', () => {
    assert.deepEqual(sortList('history', history, '').map(c => c.versionId), [3, 2, 1]);
    assert.deepEqual(sortList('history', history, 'version,asc').map(c => c.versionId), [1, 2, 3]);
    const branches = [
        { versionId: 10, branchName: 'b', sourceVersionId: 101, createdAt: '2026-10-02T00:00:00Z' },
        { versionId: 11, branchName: 'a', sourceVersionId: 103, createdAt: '2026-10-01T00:00:00Z' },
    ];
    const ctx = { versionNumById: { 101: 1, 103: 3 } };
    assert.deepEqual(sortList('branches', branches, 'from,desc', ctx).map(b => b.versionId), [11, 10]);
    assert.deepEqual(sortList('branches', branches, 'branch,asc', ctx).map(b => b.versionId), [11, 10]);
    assert.deepEqual(sortList('branches', branches, '', ctx).map(b => b.versionId), [10, 11]);
});
