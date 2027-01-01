// Purpose: invariant — web_quvi EvalOldAddressesTest(Java view 시험) 이식. 한 장이던 Eval 화면의 주소(콘솔 대화 화면의 열기 링크·
// Suggestion 카드의 번호 링크·공유한 주소)는 지금 화면에서 같은 자리를 연다: 고른 run 은 그 run 의 페이지, Eval Run 목록 탭은 그
// 화면, 거르기는 Eval Cases 의 같은 거르기다. 모르는 값은 집인 Eval Runs 로 간다. web_quvi 의 편집·새 Eval Case·업로드 화면은 앱에
// 없어(쓰기는 채팅에서 에이전트가 한다) 그 주소는 편집이면 그 Eval Case 의 페이지, 새 Eval Case·업로드면 Eval Cases 목록을 연다.
// 앱에서는 web_quvi 서버의 redirect 대신 순수 함수(legacyEvalAddress)가 옮길 주소를 낸다 — `redirect:` 머리가 없다. query 는
// URLSearchParams 가 적어 쉼표가 `%2C` 다(앱의 Eval Cases 주소가 늘 그렇게 적는다 — 같은 주소다).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { legacyEvalAddress, legacyCaseWriteAddress } from '../admin/eval/eval-address.js';

const open = (query) => legacyEvalAddress(query);

test('콘솔 대화 화면의 열기와 Eval Run 상세는 그 run 의 페이지다', () => {
    assert.equal(open('?hydrateRunId=899&evalCaseIds=1,2'), '/admin/eval/runs/899');
    assert.equal(open('?tab=runs&run=901'), '/admin/eval/runs/901');
});

test('탭은 그 화면이다', () => {
    assert.equal(open(''), '/admin/eval/runs');
    assert.equal(open('?tab=runs'), '/admin/eval/runs');
    assert.equal(open('?tab=runs&page=3'), '/admin/eval/runs?page=3');
});

test('거르기는 Eval Cases 의 같은 거르기다', () => {
    assert.equal(open('?evalCaseIds=9'), '/admin/eval/cases?evalCaseIds=9');
    assert.equal(open('?q=VIP&status=success&page=2'), '/admin/eval/cases?q=VIP&status=success&page=2');
    assert.equal(open('?pin=900&evalCaseIds=1-12'), '/admin/eval/cases?evalCaseIds=1-12&run=900');
    assert.equal(open('?group=HOMOGENEOUS&groups=A&groups=B'), '/admin/eval/cases?by=duplicates&group=A&group=B');
    assert.equal(open('?group=HETEROGENEOUS&groups=orders,stores'), '/admin/eval/cases?group=orders%2Cstores');
});

test('모르는 값은 집으로 간다', () => {
    assert.equal(open('?tab=nope'), '/admin/eval/runs');
    assert.equal(open('?hydrateRunId=abc'), '/admin/eval/runs');
    assert.equal(open('?group=NOPE&groups=A'), '/admin/eval/runs');
});

test('옮기지 않은 쓰기 화면의 주소 — 편집은 그 Eval Case 의 페이지, 새 Eval Case·업로드는 Eval Cases 목록이다', () => {
    assert.equal(legacyCaseWriteAddress('/admin/eval/cases/7/edit'), '/admin/eval/cases/7');
    assert.equal(legacyCaseWriteAddress('/admin/eval/cases/new'), '/admin/eval/cases');
    assert.equal(legacyCaseWriteAddress('/admin/eval/cases/upload'), '/admin/eval/cases');
    assert.equal(legacyCaseWriteAddress('/admin/eval/cases/0/edit'), '/admin/eval/cases', '없는 번호의 편집은 목록이다');
});

test('그 밖의 주소는 옮기지 않는다', () => {
    for (const path of ['/admin/eval/cases', '/admin/eval/cases/7', '/admin/eval/cases/7/edit/x', '/admin/eval/runs/7']) {
        assert.equal(legacyCaseWriteAddress(path), null, path);
    }
});
