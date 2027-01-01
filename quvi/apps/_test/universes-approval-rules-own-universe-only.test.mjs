// Purpose: invariant — Approval Rule 은 Semantic Layer 승인처럼 자기가 선 Universe 의 것만 고친다. 자기 행에서는 단추가 서고, 다른 행의 메뉴에는
// 잠근 채 이유가 달린다(지우면 열자마자 거절되고 그 거절이 권한 문제로 읽힌다).
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 선 범위는 web_quvi 의 data-own-universe-id 대신 연결이 선 Universe(ReadVersions)다.
// 그것을 못 읽으면 어느 행도 내 것으로 그리지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { universesPage } from './universes-page.mjs';
import { universesTools } from './universes-tools.mjs';

const spec = {
    own: 1,
    views: {
        universes: [{ universeId: 1, name: 'Sales' }, { universeId: 2, name: 'Support' }],
        sources: [],
        assignmentConditions: {}
    }
};
const doc = await universesPage(spec);
const row = id => doc.querySelector(`tr[data-id="${id}"]`);

test('자기 Universe 의 행에는 Approval Rule 단추가 서고 메뉴에는 잠긴 항목이 없다', () => {
    const own = row(1);
    assert.ok(own.querySelector('button[data-act="approval"]'), own.outerHTML);
    assert.equal(own.querySelector('.menu__item[disabled][data-tooltip]'), null, own.outerHTML);
});

test('다른 Universe 의 행에는 단추가 없고 메뉴에 이유를 단 잠긴 항목이 선다', () => {
    const other = row(2);
    assert.equal(other.querySelector('button.button[data-act="approval"]'), null, other.outerHTML);
    const locked = other.querySelectorAll('.menu__item[disabled]').find(b => b.getAttribute('data-tooltip') === 'resources.approval.notOwn');
    assert.ok(locked, other.outerHTML);
});

test('선 Universe 를 못 읽으면 어느 행에도 승인 단추가 서지 않는다', async () => {
    await universesTools({ ...spec, own: null }, { connect: false });
    const { Universes } = await import('../admin/operations/universes.js');
    await Universes.open();
    for (let i = 0; i < 12; i++) await new Promise(r => setTimeout(r, 0));
    assert.equal(doc.querySelector('button.button[data-act="approval"]'), null);
    assert.ok(row(1).querySelectorAll('.menu__item[disabled]').some(b => b.getAttribute('data-tooltip') === 'resources.approval.notOwn'));
});
