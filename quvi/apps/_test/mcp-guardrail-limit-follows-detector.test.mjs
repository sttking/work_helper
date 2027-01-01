// Purpose: incident — 2026-11-30: 새 규칙을 입력 크기로 고르면 상한이 4000 이 아니라 60(호출 빈도의 기본값)으로 저장돼, Enforce 면
// 60자 넘는 tool 인자가 모두 막힌다. 호출 빈도에서 입력 크기로 바꿔도 호출 수가 글자 수로 남는다. 상한은 폼을 연 때의 탐지기로
// 한 번만 정해졌다. 사람이 손대지 않은 상한은 탐지기를 바꿀 때 그 탐지기의 기본값을 따르고, 사람이 정한 상한은 그대로다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 정책은 fetch 대신 호스트의 도구(ReadResources area mcpGuardrail)가 답하고,
// 저장은 EditResources area mcpGuardrail 의 op add(새 규칙)·update(`<층>:<규칙 id>`)다.
// Rule: GR-I9
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { gatewayPage, gatewayTools, guardrailArea, host } from './mcp-gateway-page.mjs';

const rule = (detector, limit) => ({ direction: 'INBOUND', detector, action: 'FLAG', enabled: true, tools: [], fields: [],
    limit, windowSeconds: detector === 'RATE' ? 60 : null, patterns: [], label: null, kinds: [] });
const writes = [];
const guardrail = guardrailArea({
    deployment: { universeId: null, universeName: null, mode: 'MONITOR', editable: true, rules: [
        { id: 'rate-default', rule: rule('RATE', 60), detections: 0, falsePositives: 0 },
        { id: 'rate-own', rule: rule('RATE', 100), detections: 0, falsePositives: 0 }
    ] },
    universe: null, alwaysOn: [], countDays: 7
});
const save = op => (values, id) => { writes.push({ op, id, values }); return guardrail; };
gatewayTools({
    areas: { mcpGuardrail: () => guardrail },
    views: { 'mcpGuardrailEvents.events': () => ({ rows: [], totalElements: 0, page: 0, size: 50, nextPage: null }) },
    edits: { mcpGuardrail: { add: save('add'), update: save('update') } }
});

const { doc, McpGateway } = await gatewayPage('/admin/mcp-gateway#guardrail');
McpGateway.open();
await host.settle();

async function openModal(button) {
    const opening = doc.dispatch('click', button);
    await host.settle();
    const overlay = doc.body.children[doc.body.children.length - 1];
    const field = key => overlay.querySelector(`[data-field="${key}"]`);
    // 브라우저의 select 는 고를 때 input 과 change 를 차례로 올린다.
    const pick = async detector => {
        field('detector').value = detector;
        await doc.dispatch('input', field('detector'));
        await doc.dispatch('change', field('detector'));
    };
    const type = async (key, value) => {
        field(key).value = value;
        await doc.dispatch('input', field(key));
    };
    const saveModal = async () => {
        writes.length = 0;
        await doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
        await host.settle();
        await opening;
        assert.ok(!doc.contains(overlay), 'saved — modal closed');
        assert.equal(writes.length, 1);
        return writes[0];
    };
    return { field, pick, type, save: saveModal };
}

const addRule = async id => {
    const m = await openModal(doc.getElementById('grAdd'));
    m.field('id').value = id;
    return m;
};
const editRule = id => openModal(doc.getElementById('grRules').querySelector(`[data-rule="${id}"] [data-act="edit"]`));

test('새 규칙에서 입력 크기를 고르면 상한은 4000 으로 저장된다', async () => {
    const m = await addRule('size-new');
    await m.pick('SIZE');
    assert.equal(m.field('limit').value, '4000');
    const saved = await m.save();
    assert.equal(saved.op, 'add');
    assert.equal(saved.values.ruleId, 'size-new');
    assert.equal(saved.values.detector, 'SIZE');
    assert.equal(saved.values.limit, 4000);
});

test('새 규칙에서 호출 빈도(60)를 거쳐 입력 크기로 바꾸면 상한은 4000 이다', async () => {
    const m = await addRule('rate-then-size');
    await m.pick('RATE');
    assert.equal(m.field('limit').value, '60');
    await m.pick('SIZE');
    assert.equal((await m.save()).values.limit, 4000);
});

test('기본값 그대로인 호출 빈도 규칙을 입력 크기로 바꾸면 상한은 4000 이다', async () => {
    const m = await editRule('rate-default');
    await m.pick('SIZE');
    const saved = await m.save();
    assert.equal(saved.op, 'update');
    assert.equal(saved.id, 'deployment:rate-default');
    assert.equal(saved.values.detector, 'SIZE');
    assert.equal(saved.values.limit, 4000);
});

test('사람이 정한 상한은 탐지기를 바꿔도 그대로다', async () => {
    const own = await editRule('rate-own');
    await own.pick('SIZE');
    assert.equal((await own.save()).values.limit, 100);

    const typed = await addRule('typed');
    await typed.pick('SIZE');
    await typed.type('limit', '5000');
    await typed.pick('RATE');
    assert.equal((await typed.save()).values.limit, 5000);
});
