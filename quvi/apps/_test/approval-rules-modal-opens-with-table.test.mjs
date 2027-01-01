// Purpose: incident — 2026-12-10 (#9860, UX-1210-44) Universes 화면의 Approval Rule 창이 규칙을 읽고 열린 뒤 한 번 더 읽어,
// 그동안 본문이 비어 규칙 없는 Universe 처럼 보였고 표가 오면 창이 커지며 위로 옮겨 갔다. 창은 열리는 그때 이미 표를 싣고,
// 다시 읽는 것은 쓴 뒤뿐이다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 규칙은 fetch 대신 호스트의 도구(ReadResources area approvalRules)가 답하고, 지우기는
// 사람이 카드에서 정한 EditResources 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { curationPage } from './curation-page.mjs';
import { universesTools, callsOf, tick, host } from './universes-tools.mjs';

const doc = await curationPage('');
globalThis.ConfirmDialog = { show: async () => true };

const RULE = { id: 'MASKING_RELEASE', set: true, source: 'BUILT_IN', approverKind: 'UNIVERSE_ADMIN', customRoleId: null, maxDays: 7 };
// 첫 읽기 뒤의 읽기는 끝나지 않는다 — 창이 그 읽기를 기다려 그린다면 본문이 비어 선다.
let holdLaterReads = true;
await universesTools({
    areas: {
        approvalRules: () => {
            if (callsOf('ReadResources').length > 1 && holdLaterReads) return host.pending();
            return { externalAvailable: false, rules: [RULE], customRoles: [] };
        }
    }
}, { connect: false });
const reads = () => callsOf('ReadResources').length;

const { openApprovalRules } = await import('../admin/operations/approval-rules.js');
const lists = () => doc.body.children.filter(n => n.querySelector('[data-list]'));

test('창은 열릴 때 이미 읽은 규칙의 표를 싣고 다시 읽지 않으며, 쓴 뒤에는 다시 읽는다', async () => {
    const opened = openApprovalRules(1, 'Sales');
    await tick();
    const [list] = lists();
    assert.ok(list, 'the list opens');
    assert.equal(reads(), 1, 'opening reads once');
    assert.ok(list.querySelector('[data-list] table'), 'the table is there on open');
    assert.equal(list.querySelector('[data-list] .loading-status'), null);

    holdLaterReads = false;
    doc.dispatch('click', list.querySelector('[data-act="delete"]'));
    await tick();
    assert.deepEqual(callsOf('EditResources'), [{ area: 'approvalRules', op: 'delete', id: 'MASKING_RELEASE' }]);
    assert.equal(reads(), 2, 'a write is followed by a read');

    await doc.dispatch('click', list.querySelector('.modal__header [data-act="close"]'));
    await opened;
});
