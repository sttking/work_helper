// Purpose: incident — 2026-11-01 사용자 목록을 못 읽으면 빈 목록이 화면 수명 내내 담겨, Semantic Table Owner 편집 창이 지금 오너를
// 그리지 못한 채 열리고 저장하면 오너가 지워졌다(목록에 없는 비활성·범위 밖 오너도 같았다, #2644). 못 읽으면 편집 창을 열지 않고,
// 다시 누르면 다시 읽으며, 목록에 없는 지금 오너도 체크된 채 남아 저장에 실린다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 오너는 fetch 대신 호스트의 도구(ReadResources area tableOwners)가, 사람은 users
// 영역이 답하고, 저장은 그 Semantic Table 의 줄 id 를 겨눈 EditResources area tableOwners op update 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { curationPage } from './curation-page.mjs';
import { universesTools, refuse, callsOf, tick } from './universes-tools.mjs';
import { domUtils } from './query-guard-tools.mjs';

const doc = await curationPage('');
globalThis.DOMUtils = domUtils();
const alerts = [];
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push({ message, type }) };

const ROW = {
    id: '1||public|orders', semanticTableName: 'Orders', universeSourceId: 1, dbName: null, schemaName: 'public', tableName: 'orders',
    owners: [{ userId: 'user9', userNm: 'Former', kind: 'BUSINESS' }, { userId: 'user1', userNm: 'User One', kind: 'IT' }]
};
let usersFail = true;
await universesTools({
    areas: {
        tableOwners: [ROW],
        users: () => {
            if (usersFail) throw refuse('503');
            return { users: [{ id: 'user1', userNm: 'User One' }, { id: 'user2', userNm: 'User Two' }] };
        }
    }
}, { connect: false });
const usersReads = () => callsOf('ReadResources').filter(a => a.area === 'users').length;

const { openSlGovernance } = await import('../admin/operations/sl-governance.js');
const formOverlays = () => doc.body.children.filter(n => n.querySelector('[data-act="submit"]'));

await openSlGovernance(1, 'Sales');
const editButton = () => doc.querySelector('[data-edit="0"]');

test('사용자 목록을 못 읽으면 편집 창을 열지 않고 실패를 보인다 — 저장할 길이 없다', async () => {
    // 기다리지 않는다 — 창이 잘못 열리면 닫힐 때까지 끝나지 않는다.
    doc.dispatch('click', editButton());
    await tick();
    assert.equal(formOverlays().length, 0, 'no owner form without the user list');
    assert.ok(alerts.some(a => a.type === 'error' && a.message.includes('resources.gov.usersLoadFailed')));
    assert.equal(callsOf('EditResources').length, 0);
});

test('못 읽은 목록은 담아 두지 않는다 — 다시 누르면 다시 읽고, 목록에 없는 지금 오너도 체크된 채 저장에 실린다', async () => {
    usersFail = false;
    const readsBefore = usersReads();
    // 기다리지 않는다 — 편집은 창이 닫힐 때 끝난다.
    const editing = doc.dispatch('click', editButton());
    await tick();
    assert.equal(usersReads(), readsBefore + 1, 'the failed lookup was read again');
    const [form] = formOverlays();
    assert.ok(form, 'owner form opens once the list is read');

    const checked = key => form.querySelectorAll(`[data-field="${key}"] input:checked`).map(n => n.value);
    assert.deepEqual(checked('business'), ['user9'], 'an owner missing from the list is still a checked option');
    assert.deepEqual(checked('it'), ['user1']);

    await doc.dispatch('click', form.querySelector('[data-act="submit"]'));
    await editing;
    await tick();
    assert.deepEqual(callsOf('EditResources'), [{ area: 'tableOwners', op: 'update', id: '1||public|orders',
        values: { owners: [{ userId: 'user9', kind: 'BUSINESS' }, { userId: 'user1', kind: 'IT' }] } }]);
});
