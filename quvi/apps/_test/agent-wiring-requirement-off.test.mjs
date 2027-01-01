// Purpose: invariant — "호출한 tool 함께 실행" 칸은 따르는 칸(한 응답에 여러 tool 부르기)이 꺼졌을 때만 막힌다: node 의 값이
// 먼저이고, 비었으면 Universe 설정(`GET /settings` 의 llmParallelToolCalls)을, 그것도 비었으면 끔을 따른다. Universe 설정을
// 못 읽었으면(null) 막지 않는다 — 모르는 것을 끔으로 그리면 켜진 배포에서 칸을 못 고친다. 키 이름이 어긋나면 어디서나
// 회색 select 로만 드러나므로 여기서 잠근다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.I18n = { t: key => key };
const { nodeFields, requirementOff } = await import('../admin/agent/agent-wiring.js');

const view = {
    nodeType: 'ORCHESTRATOR', toolCalling: true, userPromptSlot: false, promptChoices: [], tools: [],
    override: {}, switchDefaults: { concurrentToolExecution: false }, numberDefaults: {},
    modelTypeChoices: [], verbosityChoices: [], effortChoices: []
};
const concurrent = nodeFields(view).find(f => f.key === 'ov_concurrentToolExecution');

test('함께 실행 칸은 한 응답에 여러 tool 부르기 칸을 따른다', () => {
    assert.equal(concurrent.requires, 'ov_parallelToolCalls');
});

test('node 의 값이 Universe 설정보다 먼저다', () => {
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: 'true' }, {}), false);
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: 'true' }, null), false);
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: 'false' }, { llmParallelToolCalls: true }), true);
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: 'false' }, null), true);
});

test('node 의 값이 비었으면 GET /settings 의 llmParallelToolCalls 를 따른다', () => {
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: '' }, { llmParallelToolCalls: true }), false);
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: '' }, { llmParallelToolCalls: false }), true);
});

test('Universe 설정도 비었으면 끔이다', () => {
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: '' }, {}), true);
});

test('Universe 설정을 못 읽었으면 막지 않는다', () => {
    assert.equal(requirementOff(concurrent, { ov_parallelToolCalls: '' }, null), false);
});

test('따르는 칸이 없는 칸은 막지 않는다', () => {
    const parallel = nodeFields(view).find(f => f.key === 'ov_parallelToolCalls');
    assert.equal(requirementOff(parallel, {}, {}), false);
});
