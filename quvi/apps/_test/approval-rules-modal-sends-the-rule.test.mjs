// Purpose: boundary — Universes 화면의 Approval Rule 창이 quvi-data 로 보내는 규칙의 꼴. 규칙이 없는 동작은 "신청할 수 없음" 으로 보이고, External 은 배포가
// 승인 endpoint 를 정했을 때만 고를 수 있고, Custom Role 이 하나도 없으면 그 까닭을 단 채 잠기며, Custom Role 을 고르면 그 id 가 숫자로 실리고, Custom Role 목록을 못 읽으면 창을 열지 않는다 —
// 빈 목록으로 열면 지금 Custom Role 인 승인할 사람이 저장하는 순간 Universe Admin 으로 바뀐다. 1~90 밖의 Permit 최장 기간은 보내지 않고 칸을 짚는다 —
// 2026-12 비운 칸이 0 으로 실려 quvi-data 의 거절만 바닥에 서고 어느 칸인지는 보이지 않았다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 보내는 곳은 REST 대신 EditResources area approvalRules(op update·delete, id 는 동작)이고,
// 그 도구는 지금 값과 같은 칸을 받지 않아 바뀐 칸만 실린다. Custom Role 목록은 그 영역의 값이 함께 싣는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { curationPage } from './curation-page.mjs';
import { universesTools, refuse, callsOf, tick, host } from './universes-tools.mjs';

const doc = await curationPage('');
const alerts = [];
globalThis.SemanticUtils = { showAlert: (message, type) => alerts.push({ message, type }) };
globalThis.ConfirmDialog = { show: async () => true };

let externalAvailable = false;
let rules = [];
let customRolesFail = false;
let customRoles = [{ id: 7, name: 'Reviewers' }];
// 화면은 창을 열 때 한 번, Custom Role 목록으로 한 번 읽는다 — 둘째 읽기만 실패시킨다.
let reads = 0;
await universesTools({
    areas: {
        approvalRules: () => {
            reads++;
            if (customRolesFail && reads % 2 === 0) throw refuse('503');
            return {
                externalAvailable,
                rules: rules.length ? rules.map(r => ({ id: r.action, set: true, ...r })) : [{ id: 'MASKING_RELEASE', set: false }],
                customRoles
            };
        }
    }
}, { connect: false });
const sent = () => callsOf('EditResources');

const { openApprovalRules } = await import('../admin/operations/approval-rules.js');
const lists = () => doc.body.children.filter(n => n.querySelector('[data-list]'));
const forms = () => doc.body.children.filter(n => n.querySelector('[data-act="submit"]'));

async function openList() {
    reads = 0;
    const opened = openApprovalRules(1, 'Sales');
    await tick();
    const [list] = lists();
    assert.ok(list, 'the list opens');
    return { list, closed: opened };
}

async function closeList(list, opened) {
    await doc.dispatch('click', list.querySelector('.modal__header [data-act="close"]'));
    await opened;
}

test('규칙이 없는 동작은 신청할 수 없다는 상태로 보이고, 정하기 단추가 선다', async () => {
    rules = [];
    const { list, closed } = await openList();
    assert.match(list.textContent, /resources\.approval\.none/);
    assert.ok(list.querySelector('[data-act="edit"]'));
    assert.equal(list.querySelector('[data-act="delete"]'), null, 'nothing to delete yet');
    await closeList(list, closed);
});

test('External 은 배포가 승인 endpoint 를 정하지 않았으면 잠긴다', async () => {
    externalAvailable = false;
    const { list, closed } = await openList();
    doc.dispatch('click', list.querySelector('[data-act="edit"]'));
    await tick();
    const [form] = forms();
    const external = form.querySelectorAll('[data-field="source"] option').find(o => o.getAttribute('value') === 'EXTERNAL');
    assert.ok(external.hasAttribute('disabled'));
    await doc.dispatch('click', form.querySelector('[data-act="cancel"]'));
    await tick();
    await closeList(list, closed);
});

test('Custom Role 이 하나도 없으면 승인할 사람의 Custom Role 은 까닭을 단 채 잠긴다', async () => {
    customRoles = [];
    const { list, closed } = await openList();
    doc.dispatch('click', list.querySelector('[data-act="edit"]'));
    await tick();
    const [form] = forms();
    const customRole = form.querySelectorAll('[data-field="approverKind"] option').find(o => o.getAttribute('value') === 'CUSTOM_ROLE');
    assert.ok(customRole.hasAttribute('disabled'));
    assert.match(customRole.textContent, /resources\.approval\.decider\.customRoleOff/);
    await doc.dispatch('click', form.querySelector('[data-act="cancel"]'));
    await tick();
    await closeList(list, closed);
    customRoles = [{ id: 7, name: 'Reviewers' }];
});

test('Built-in 과 Universe Admin 은 승인할 Custom Role 없이 실리고, Custom Role 을 고르면 그 id 가 숫자로 실린다', async () => {
    host.calls.length = 0;
    externalAvailable = true;
    const { list, closed } = await openList();
    doc.dispatch('click', list.querySelector('[data-act="edit"]'));
    await tick();
    let [form] = forms();
    await doc.dispatch('click', form.querySelector('[data-act="submit"]'));
    await tick();
    assert.deepEqual(sent(), [{ area: 'approvalRules', op: 'update', id: 'MASKING_RELEASE',
        values: { source: 'BUILT_IN', approverKind: 'UNIVERSE_ADMIN', maxDays: 7 } }]);

    host.calls.length = 0;
    doc.dispatch('click', list.querySelector('[data-act="edit"]'));
    await tick();
    [form] = forms();
    const kind = form.querySelector('[data-field="approverKind"]');
    kind.value = 'CUSTOM_ROLE';
    doc.dispatch('change', kind);
    await doc.dispatch('click', form.querySelector('[data-act="submit"]'));
    await tick();
    assert.equal(sent().length, 1);
    assert.deepEqual(sent()[0].values, { source: 'BUILT_IN', approverKind: 'CUSTOM_ROLE', customRoleId: 7, maxDays: 7 });
    await closeList(list, closed);
});

test('있는 규칙은 바뀐 칸만 실린다 — 도구는 지금 값과 같은 칸을 받지 않는다', async () => {
    host.calls.length = 0;
    rules = [{ action: 'MASKING_RELEASE', source: 'BUILT_IN', approverKind: 'UNIVERSE_ADMIN', customRoleId: null, maxDays: 7 }];
    const { list, closed } = await openList();
    doc.dispatch('click', list.querySelector('[data-act="edit"]'));
    await tick();
    const [form] = forms();
    form.querySelector('[data-field="maxDays"]').value = '14';
    await doc.dispatch('click', form.querySelector('[data-act="submit"]'));
    await tick();
    assert.deepEqual(sent(), [{ area: 'approvalRules', op: 'update', id: 'MASKING_RELEASE', values: { maxDays: 14 } }]);
    await closeList(list, closed);
    rules = [];
});

test('Custom Role 목록을 못 읽으면 편집 창을 열지 않는다 — 저장하면 승인할 사람이 바뀐다', async () => {
    host.calls.length = 0;
    alerts.length = 0;
    customRolesFail = true;
    rules = [{ action: 'MASKING_RELEASE', source: 'BUILT_IN', approverKind: 'CUSTOM_ROLE', customRoleId: 7, customRoleName: 'Reviewers', maxDays: 14 }];
    const { list, closed } = await openList();
    assert.match(list.textContent, /Reviewers/);
    doc.dispatch('click', list.querySelector('[data-act="edit"]'));
    await tick();
    assert.equal(forms().length, 0);
    assert.ok(alerts.some(a => a.type === 'error' && a.message.includes('resources.approval.customRolesLoadFailed')));
    assert.deepEqual(sent(), []);
    await closeList(list, closed);
});

test('지우기는 그 동작을 id 로 겨눈다', async () => {
    host.calls.length = 0;
    customRolesFail = false;
    const { list, closed } = await openList();
    doc.dispatch('click', list.querySelector('[data-act="delete"]'));
    await tick();
    assert.deepEqual(sent(), [{ area: 'approvalRules', op: 'delete', id: 'MASKING_RELEASE' }]);
    await closeList(list, closed);
});

test('Permit 최장 기간을 비우거나 1~90 밖으로 적으면 보내지 않고 그 칸을 짚는다', async () => {
    host.calls.length = 0;
    customRolesFail = false;
    rules = [];
    const { list, closed } = await openList();
    doc.dispatch('click', list.querySelector('[data-act="edit"]'));
    await tick();
    const [form] = forms();
    const days = form.querySelector('[data-field="maxDays"]');
    for (const typed of ['', '0', '91']) {
        days.value = typed;
        await doc.dispatch('click', form.querySelector('[data-act="submit"]'));
        await tick();
        assert.deepEqual(sent(), [], `'${typed}' is not sent`);
        assert.ok(form.querySelector('[data-group="maxDays"]').classList.contains('form__group--error'));
        assert.equal(form.querySelector('[data-test-result] [data-go-field]').getAttribute('data-go-field'), 'maxDays');
    }
    days.value = '7';
    await doc.dispatch('click', form.querySelector('[data-act="cancel"]'));
    await tick();
    await closeList(list, closed);
});
