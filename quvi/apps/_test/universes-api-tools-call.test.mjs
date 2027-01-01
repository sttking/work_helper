// Purpose: boundary — the Universes screen's way out (core/universes-api.js): each web_quvi `/api/admin/universes…` request the copied
// screen and its two windows still make goes to the operator tool that answers it, with that tool's arguments, and comes back in the
// shape web_quvi's REST gave. Writes are EditUniverses / EditResources cards: the answer is what the person's Apply returned; a
// refusal comes back as an Error carrying the server's words. Dissolving passes no name — the card asks the person for it.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { universesTools, refuse, callsOf, host } from './universes-tools.mjs';

globalThis.window = globalThis;
let refuseRename = false;
await universesTools({
    views: {
        universes: [{ universeId: 1, name: 'Sales' }],
        assignmentConditions: { 1: "{{deptCd}} = '0215'" },
        dbSources: [{ dbSourceId: 5, label: 'warehouse', dbType: 'POSTGRESQL', connectionType: 'JDBC' }],
        sources: [{ universeSourceId: 9, dbConnectionId: 5, label: 'warehouse' }]
    },
    areas: {
        approvalRules: {
            externalAvailable: true,
            rules: [{ id: 'MASKING_RELEASE', set: true, source: 'BUILT_IN', approverKind: 'CUSTOM_ROLE', customRoleId: 7,
                customRoleName: 'Reviewers', maxDays: 14 }, { id: 'OTHER', set: false }],
            customRoles: [{ id: 7, name: 'Reviewers' }]
        },
        tableOwners: [{ id: '9||public|orders', semanticTableName: 'Orders', universeSourceId: 9, dbName: null, schemaName: 'public',
            tableName: 'orders', owners: [] }],
        users: { users: [{ id: 'user1', userNm: 'User One' }, { id: 'user2' }] }
    },
    edits: {
        'EditUniverses:rename': () => {
            if (refuseRename) throw refuse('Refused: that name is taken.');
            return { message: 'renamed' };
        }
    }
});
const api = await import('../admin/core/universes-api.js');

function lastCall() {
    return host.calls[host.calls.length - 1];
}

test('읽기는 ReadUniverses 의 view 이고 web_quvi 의 모양으로 온다', async () => {
    assert.deepEqual(await api.apiGet('/universes'), [{ universeId: 1, name: 'Sales' }]);
    assert.deepEqual(lastCall(), { name: 'ReadUniverses', arguments: { view: 'universes' } });
    assert.deepEqual(await api.apiGet('/universes/assignment-conditions'), { 1: "{{deptCd}} = '0215'" });
    assert.deepEqual(lastCall().arguments, { view: 'assignmentConditions' });
    assert.deepEqual(await api.apiGet('/universes/3/sources'), { dbSources: [{ universeSourceId: 9, dbConnectionId: 5, label: 'warehouse' }] });
    assert.deepEqual(lastCall().arguments, { view: 'sources', universeId: 3 });
    // 조립에 고를 DB Source — web_quvi 의 활성 목록과 같은 칸 이름(id)으로.
    assert.deepEqual(await api.apiGet('/db-sources?includeInactive=false'),
        [{ id: 5, label: 'warehouse', dbType: 'POSTGRESQL', connectionType: 'JDBC' }]);
    assert.deepEqual(lastCall().arguments, { view: 'dbSources' });
});

test('Approval Rule·Semantic Table Owner·사람·Custom Role 은 ReadResources 의 영역이고 web_quvi 의 모양으로 온다', async () => {
    assert.deepEqual(await api.apiGet('/universes/1/approval-rules'), {
        actions: ['MASKING_RELEASE', 'OTHER'],
        rules: [{ action: 'MASKING_RELEASE', source: 'BUILT_IN', approverKind: 'CUSTOM_ROLE', customRoleId: 7, customRoleName: 'Reviewers', maxDays: 14 }],
        externalAvailable: true,
        customRoles: [{ id: 7, name: 'Reviewers' }]
    });
    assert.deepEqual(lastCall(), { name: 'ReadResources', arguments: { area: 'approvalRules' } });
    assert.deepEqual(await api.apiGet('/api/custom-roles'), [{ id: 7, name: 'Reviewers' }]);
    assert.deepEqual(await api.apiGet('/universes/1/sl-governance'), { tables: [{ id: '9||public|orders', semanticTableName: 'Orders',
        sourceId: 9, dbName: null, schemaName: 'public', tableName: 'orders', owners: [] }] });
    assert.deepEqual(lastCall().arguments, { area: 'tableOwners' });
    assert.deepEqual(await api.apiGet('/api/users'), [{ userId: 'user1', userNm: 'User One' }, { userId: 'user2', userNm: undefined }]);
    assert.deepEqual(lastCall().arguments, { area: 'users' });
});

test('조립·이름 바꾸기·해체는 EditUniverses 카드다 — 해체는 이름을 싣지 않는다', async () => {
    await api.apiPost('/universes', { name: 'Ops', dbConnectionIds: [5, 6] });
    assert.deepEqual(lastCall(), { name: 'EditUniverses', arguments: { op: 'assemble', name: 'Ops', dbSourceIds: [5, 6] } });
    await api.apiPost('/universes/3/rename', { name: 'Ops 2' });
    assert.deepEqual(lastCall().arguments, { op: 'rename', universeId: 3, name: 'Ops 2' });
    await api.apiPost('/universes/3/delete', { name: 'Ops 2' });
    assert.deepEqual(lastCall().arguments, { op: 'dissolve', universeId: 3 });
});

test('Approval Rule 저장은 바뀐 칸만, 지우기는 동작을 id 로 — Semantic Table Owner 는 그 줄 id 로 오너 전부를', async () => {
    host.calls.length = 0;
    await api.apiPost('/universes/1/approval-rules',
        { action: 'MASKING_RELEASE', source: 'BUILT_IN', approverKind: 'UNIVERSE_ADMIN', customRoleId: null, maxDays: 14 });
    assert.deepEqual(callsOf('EditResources'), [{ area: 'approvalRules', op: 'update', id: 'MASKING_RELEASE',
        values: { approverKind: 'UNIVERSE_ADMIN', customRoleId: null } }]);
    host.calls.length = 0;
    assert.equal(await api.apiPost('/universes/1/approval-rules',
        { action: 'MASKING_RELEASE', source: 'BUILT_IN', approverKind: 'CUSTOM_ROLE', customRoleId: 7, maxDays: 14 }), null);
    assert.deepEqual(callsOf('EditResources'), [], 'nothing changed — no card');
    await api.apiPost('/universes/1/approval-rules/MASKING_RELEASE/delete', {});
    assert.deepEqual(lastCall().arguments, { area: 'approvalRules', op: 'delete', id: 'MASKING_RELEASE' });
    host.calls.length = 0;
    const gov = await api.apiPost('/universes/1/table-owners', { sourceId: 9, dbName: null, schemaName: 'public', tableName: 'orders',
        owners: [{ userId: 'user1', kind: 'IT' }] });
    assert.deepEqual(callsOf('EditResources'), [{ area: 'tableOwners', op: 'update', id: '9||public|orders',
        values: { owners: [{ userId: 'user1', kind: 'IT' }] } }]);
    assert.ok(Array.isArray(gov.tables), 'the window gets the governance back, read again');
});

test('도구의 거절은 그 말을 단 Error 이고, 도구가 없는 주소는 거절한다', async () => {
    refuseRename = true;
    await assert.rejects(api.apiPost('/universes/3/rename', { name: 'Sales' }), /that name is taken/);
    await assert.rejects(api.apiGet('/universes/3/delete-preview'), /No tool answers GET/);
});
