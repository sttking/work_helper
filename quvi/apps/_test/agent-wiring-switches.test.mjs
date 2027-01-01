// Purpose: invariant — node 만 읽는 on/off 칸은 저장된 값을 읽어 그리고, 어느 카드의 Apply 도 그 값을 그대로 실어 보낸다
// (override 는 통째로 교체되므로 다른 카드의 Apply 가 false 를, Node 카드의 Apply 가 null 을 실으면 켜 둔 값이 지워진다).
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.I18n = { t: key => key };
const { nodeFields, nodeValues, wiringPatch } = await import('../admin/agent/agent-wiring.js');

const SWITCHES = ['concurrentToolExecution', 'finalOnLimit', 'finalAfterDataResponse', 'textToolCallGuard',
    'lengthRetryNudge'];

const view = override => ({
    nodeType: 'ORCHESTRATOR', toolCalling: true, userPromptSlot: false, promptChoices: [], tools: [],
    override, switchDefaults: Object.fromEntries(SWITCHES.map(k => [k, false])), numberDefaults: {},
    modelTypeChoices: [], verbosityChoices: [], effortChoices: []
});

const saved = { finalOnLimit: true, finalAfterDataResponse: false, textToolCallGuard: true, lengthRetryNudge: null };

test('저장된 on/off 를 칸의 값으로 읽는다', () => {
    const values = nodeValues(view(saved));
    assert.equal(values.ov_finalOnLimit, 'true');
    assert.equal(values.ov_finalAfterDataResponse, 'false');
    assert.equal(values.ov_textToolCallGuard, 'true');
    assert.equal(values.ov_lengthRetryNudge, '');
});

test('다른 카드의 Apply 는 저장된 on/off 를 그대로 싣는다', () => {
    const v = view(saved);
    const values = nodeValues(v);
    const draft = JSON.parse(JSON.stringify(values));
    draft.systemPromptDescription = 'edited';
    const override = wiringPatch(v, values, draft, ['systemPromptDescription']).override;
    assert.equal(override.finalOnLimit, true);
    assert.equal(override.finalAfterDataResponse, false);
    assert.equal(override.textToolCallGuard, true);
    assert.equal(override.lengthRetryNudge, null);
});

test('Node 카드의 Apply 는 고친 칸만 바꾸고 나머지 on/off 는 저장된 값으로 싣는다', () => {
    const v = view(saved);
    const values = nodeValues(v);
    const draft = JSON.parse(JSON.stringify(values));
    draft.ov_lengthRetryNudge = 'true';
    const nodeKeys = nodeFields(v).filter(f => f.key.startsWith('ov_')).map(f => f.key);
    const override = wiringPatch(v, values, draft, nodeKeys).override;
    assert.equal(override.finalOnLimit, true);
    assert.equal(override.finalAfterDataResponse, false);
    assert.equal(override.textToolCallGuard, true);
    assert.equal(override.lengthRetryNudge, true);
});
