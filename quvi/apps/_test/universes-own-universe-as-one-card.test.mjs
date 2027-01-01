// Purpose: invariant — System Admin 이 아닌 사람에게 제 Universe 하나만 보이면 표와 조건 줄 대신 카드 하나가 서고, 거기서 이름 바꾸기·
// Semantic Layer 승인·Approval Rule 이 열린다. 만들기·해체를 하는 System Admin, 여럿이 보이는 사람, 선 Universe 를 못 읽은 때는 표다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { universesPage, tick } from './universes-page.mjs';
import { universesTools, callsOf } from './universes-tools.mjs';

const spec = {
    own: 1,
    views: {
        universes: [{ universeId: 1, name: 'Sales <A>' }],
        sources: [{ label: 'warehouse' }, { label: 'archive' }],
        assignmentConditions: { 1: 'dept == "sales"' }
    }
};
const doc = await universesPage(spec, { address: '/admin/universes?q=nothing', roles: ['UNIVERSE_ADMIN'] });
const at = id => doc.getElementById(id);

async function reopen(next, roles) {
    await universesTools(next, { connect: false });
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(roles);
    const { Universes } = await import('../admin/operations/universes.js');
    await Universes.open();
    await tick();
}

function assertTable() {
    assert.equal(at('uvCard').hidden, true);
    assert.equal(at('uvCard').innerHTML, '');
    assert.equal(at('uvFilters').hidden, false);
    assert.equal(at('uvList').hidden, false);
    assert.ok(doc.querySelector('tr[data-id="1"]'));
}

test('표와 조건 줄이 걷히고 이름·DB Source·조건이 카드에 선다 — 주소에 남은 검색어가 가리지 않는다', () => {
    assert.equal(at('uvCard').hidden, false);
    assert.equal(at('uvFilters').hidden, true);
    assert.equal(at('uvList').hidden, true);
    const card = at('uvCard');
    assert.equal(card.querySelector('.card__title').textContent, 'Sales <A>');
    assert.deepEqual(card.querySelectorAll('.clip').map(n => n.textContent), ['warehouse', 'archive']);
    assert.equal(card.querySelector('code').textContent, 'dept == "sales"');
    assert.ok(card.textContent.includes('resources.uv.card.condition.desc'));
    assert.deepEqual(card.querySelectorAll('[data-act]').map(b => b.getAttribute('data-act')), ['rename', 'governance', 'approval']);
});

test('카드의 단추가 그 Universe 의 창을 연다', async () => {
    const before = callsOf('ReadResources').length;
    at('uvCard').querySelector('[data-act="approval"]').click();
    await tick();
    assert.ok(callsOf('ReadResources').slice(before).some(a => a.area === 'approvalRules'));
});

test('조건이 없으면 조건에 맞는 사람이 배정된다고 말하지 않는다', async () => {
    await reopen({ ...spec, views: { ...spec.views, assignmentConditions: {} } }, ['UNIVERSE_ADMIN']);
    assert.ok(!at('uvCard').textContent.includes('resources.uv.card.condition.desc'));
    assert.ok(at('uvCard').textContent.includes('resources.uv.condition.movedHint'));
});

test('System Admin 에게는 하나뿐이어도 표다', async () => {
    const { frameHistory } = await import('../admin/core/frame-history.js');
    frameHistory.replaceState(null, '', '/admin/universes');
    await reopen(spec, ['SYSTEM_ADMIN']);
    assertTable();
});

test('선 Universe 를 못 읽었거나 여럿이 보이면 표다', async () => {
    await reopen({ ...spec, own: null }, ['UNIVERSE_ADMIN']);
    assertTable();
    await reopen({ ...spec, views: { ...spec.views, universes: [{ universeId: 1, name: 'Sales' }, { universeId: 2, name: 'Support' }] } }, ['UNIVERSE_ADMIN']);
    assertTable();
});
