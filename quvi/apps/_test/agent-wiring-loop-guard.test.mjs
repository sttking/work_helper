// Purpose: invariant — 헛도는 loop 선택지 6개(횟수 noProgressWarnAfter·sameToolWarnAfter, on/off finalOnLimit·
// finalAfterDataResponse·textToolCallGuard·lengthRetryNudge)는 quvi-data 가 준 numberDefaults/switchDefaults 에 있는 node 에만 그려지고
// (Agent 화면과 Trigger 의 node 칸 모두), 저장한 값(true·false·빈 칸, 숫자·빈 칸)은 다시 열 때 그대로 읽히며 어느 카드의 Apply 도
// 그 값을 지우지 않는다. 빈 숫자 칸은 끔이고, 빈 on/off 칸은 quvi-data 가 준 기본값(finalOnLimit 만 켬)으로 보이며, 횟수의 판정은 quvi-data 가 해 화면은 그 거절 문구를 그대로 보인다.
// web_quvi agent-wiring-loop-guard 의 사본 — Trigger 화면이 앱에 없어 Trigger 의 node 칸 몫은 옮기지 않았다. Apply 는 fake host 의
// EditContext(agentNodes 영역)로 가고, 문장은 shared/messages.js 에서 읽는다.
// Rule: PL-I10c
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { MESSAGES } from '../admin/shared/messages.js';
import { agentPage, host } from './agent-page.mjs';

const { alerts } = await agentPage();
globalThis.I18n = { t: key => key, has: () => false };
const { nodeFields, nodeValues, wiringPatch } = await import('../admin/agent/agent-wiring.js');
const { apiPost } = await import('../admin/core/agent-api.js');
const { guard } = await import('../admin/shared/ops-common.js');

const COUNTS = ['noProgressWarnAfter', 'sameToolWarnAfter'];
const SWITCHES = ['finalOnLimit', 'finalAfterDataResponse', 'textToolCallGuard', 'lengthRetryNudge'];
const SIX = [...COUNTS, ...SWITCHES];

// quvi-data 의 NodeOverrideChoices.numberDefaults / switchDefaults 와 같은 칸(값은 런타임 기본값 — finalOnLimit 만 켬).
const NUMBER_DEFAULTS = {
    SQL_AGENT: { maxRepeatedFailures: 3, noProgressWarnAfter: 0, sameToolWarnAfter: 0, resultViewMaxChars: 8000 },
    ORCHESTRATOR: { maxRepeatedFailures: 3, noProgressWarnAfter: 0, sameToolWarnAfter: 0 },
    QUVI_BOT: { maxRepeatedFailures: 3, noProgressWarnAfter: 0, sameToolWarnAfter: 0 },
    PROSPECTOR: { maxRepeatedFailures: 3, noProgressWarnAfter: 0, sameToolWarnAfter: 0 },
    LABEL: {}
};
const SWITCH_DEFAULTS = {
    SQL_AGENT: { concurrentToolExecution: false, dataResponseFallback: false,
        finalOnLimit: true, textToolCallGuard: false, lengthRetryNudge: false },
    ORCHESTRATOR: { concurrentToolExecution: false, finalOnLimit: true, finalAfterDataResponse: false,
        textToolCallGuard: false, lengthRetryNudge: false },
    QUVI_BOT: { concurrentToolExecution: false, finalOnLimit: true, textToolCallGuard: false,
        lengthRetryNudge: false },
    PROSPECTOR: { concurrentToolExecution: false, finalOnLimit: true, textToolCallGuard: false, lengthRetryNudge: false },
    LABEL: {}
};
const EXPECTED = {
    SQL_AGENT: [...COUNTS, 'finalOnLimit', 'textToolCallGuard', 'lengthRetryNudge'],
    ORCHESTRATOR: SIX,
    QUVI_BOT: [...COUNTS, 'finalOnLimit', 'textToolCallGuard', 'lengthRetryNudge'],
    PROSPECTOR: [...COUNTS, 'finalOnLimit', 'textToolCallGuard', 'lengthRetryNudge'],
    LABEL: []
};

const view = (nodeType, override, extra = {}) => ({
    nodeType, toolCalling: nodeType !== 'LABEL', userPromptSlot: false, promptChoices: [], tools: [],
    override, switchDefaults: SWITCH_DEFAULTS[nodeType], numberDefaults: NUMBER_DEFAULTS[nodeType],
    modelTypeChoices: [], verbosityChoices: [], effortChoices: [], ...extra
});

const loopGuardKeys = fields => fields.map(f => f.key).filter(k => k.startsWith('ov_'))
    .map(k => k.slice('ov_'.length)).filter(k => SIX.includes(k)).sort();

const clone = o => JSON.parse(JSON.stringify(o));

/** 한 카드의 Apply 가 실을 override — agent.js 의 keysOf 와 같은 칸 묶음. */
function applyOverride(v, card, edit) {
    const saved = nodeValues(v);
    const draft = clone(saved);
    edit(draft);
    const keys = card === 'node' ? nodeFields(v).filter(f => f.key.startsWith('ov_')).map(f => f.key)
        : { system: ['systemPromptDescription'], user: ['userPromptDescription'], tools: ['toolNames', 'residentTools'] }[card];
    return wiringPatch(v, saved, draft, keys).override;
}

for (const nodeType of Object.keys(EXPECTED)) {
    test(`${nodeType}: Agent 화면은 그 node 가 읽는 선택지만 그린다`, () => {
        assert.deepEqual(loopGuardKeys(nodeFields(view(nodeType, null))), EXPECTED[nodeType].slice().sort());
    });
}

test('빈 횟수 칸은 끔으로 보인다', () => {
    const agentFields = nodeFields(view('ORCHESTRATOR', null));
    for (const key of COUNTS) {
        const p = agentFields.find(f => f.key === 'ov_' + key);
        assert.equal(p.type, 'number');
        assert.equal(p.placeholder, 'agent.ov.off', key);
        assert.equal(p.hint, `agent.ov.${key}.hint`);
    }
    for (const key of SWITCHES) {
        const s = agentFields.find(f => f.key === 'ov_' + key);
        assert.deepEqual(s.options.map(o => o.value), ['', 'true', 'false'], key);
        assert.equal(s.options[0].label, key === 'finalOnLimit' ? 'agent.ov.defaultOn' : 'agent.ov.defaultOff', key);
        assert.equal(s.label, `agent.ov.${key}`);
        assert.equal(s.hint, `agent.ov.${key}.hint`);
    }
});

for (const key of SWITCHES) {
    for (const saved of [true, false, null]) {
        test(`${key}=${saved}: 다시 열면 그 값이고, Node 카드의 다른 칸 Apply 도 그 값을 싣는다`, () => {
            const v = view('ORCHESTRATOR', { [key]: saved });
            assert.equal(nodeValues(v)['ov_' + key], saved === null ? '' : String(saved));
            const override = applyOverride(v, 'node', d => { d.ov_temperature = '0.2'; });
            assert.equal(override[key], saved);
            assert.equal(override.temperature, 0.2);
        });
    }
}

for (const key of COUNTS) {
    for (const saved of [2, 7, null]) {
        test(`${key}=${saved}: 다시 열면 그 값이고, Node 카드의 다른 칸 Apply 도 그 값을 싣는다`, () => {
            const v = view('ORCHESTRATOR', { [key]: saved });
            assert.equal(nodeValues(v)['ov_' + key], saved === null ? '' : String(saved));
            const override = applyOverride(v, 'node', d => { d.ov_maxIterations = '9'; });
            assert.equal(override[key], saved);
            assert.equal(override.maxIterations, 9);
        });
    }
}

const ALL_SET = { noProgressWarnAfter: 3, sameToolWarnAfter: 4, finalOnLimit: true,
    finalAfterDataResponse: false, textToolCallGuard: true, lengthRetryNudge: false };

for (const card of ['system', 'user', 'tools']) {
    test(`${card} 카드의 Apply 는 저장된 여섯 값을 false/null 로 덮지 않는다`, () => {
        const v = view('ORCHESTRATOR', ALL_SET, { userPromptSlot: true, promptChoices: [{ description: 'a', tag: '' }, { description: 'b', tag: '' }] });
        const override = applyOverride(v, card, d => {
            if (card === 'system') d.systemPromptDescription = 'b';
            if (card === 'user') d.userPromptDescription = 'b';
            if (card === 'tools') { d.toolNames = ['AskData']; d.residentTools = ['AskData']; }
        });
        for (const key of SIX) assert.equal(override[key], ALL_SET[key], key);
    });
}

test('Node 카드에서 횟수 칸을 비우면 null(끔)을 싣고, 다른 값은 그대로다', () => {
    const v = view('ORCHESTRATOR', ALL_SET);
    const override = applyOverride(v, 'node', d => { d.ov_sameToolWarnAfter = ''; d.ov_finalOnLimit = ''; });
    assert.equal(override.sameToolWarnAfter, null);
    assert.equal(override.finalOnLimit, null);
    for (const key of SIX.filter(k => k !== 'sameToolWarnAfter' && k !== 'finalOnLimit')) {
        assert.equal(override[key], ALL_SET[key], key);
    }
});

test('읽지 않는 node 의 Apply 는 그 칸을 싣지 않는다 (SQL_AGENT 의 finalAfterDataResponse)', () => {
    const v = view('SQL_AGENT', { finalOnLimit: true });
    const override = applyOverride(v, 'system', d => { d.systemPromptDescription = 'x'; });
    assert.equal('finalAfterDataResponse' in override, false);
    assert.equal(override.finalOnLimit, true);
});

test('횟수의 판정은 quvi 가 한다 — 화면은 친 값을 그대로 보내고, 거절 문구를 Apply 실패 알림에 그대로 보인다', async () => {
    const sent = [];
    host.tools.EditContext = (args) => {
        sent.push(args);
        return host.toolError('noProgressWarnAfter must be 2 or more: 1');
    };
    alerts.length = 0;
    const v = view('ORCHESTRATOR', null);
    const result = await guard(() => apiPost('/agent/nodes/ORCHESTRATOR',
        wiringPatch(v, nodeValues(v), { ...nodeValues(v), ov_noProgressWarnAfter: '1' }, ['ov_noProgressWarnAfter'])),
        'agent.apply.failed');

    assert.equal(result, undefined);
    assert.equal(sent.length, 1);
    assert.equal(sent[0].values.override.noProgressWarnAfter, 1);
    assert.deepEqual(alerts.map(([message, type]) => ({ message, type })),
        [{ message: 'agent.apply.failed: noProgressWarnAfter must be 2 or more: 1', type: 'error' }]);
});

test('Agent 화면의 Apply 는 실패를 guard 로 알린다', () => {
    const page = readFileSync(new URL('../admin/agent/agent.js', import.meta.url), 'utf8');
    assert.match(page, /guard\(\(\) => apiPost\('\/agent\/nodes\/'[^]*?wiringPatch\([^]*?I18n\.t\('agent\.apply\.failed'\)\)/);
});

const properties = lang => MESSAGES[lang];

for (const lang of ['ko', 'en']) {
    test(`${lang}: 여섯 칸 모두 이름과 설명이 있다`, () => {
        const messages = properties(lang);
        for (const key of SIX) {
            assert.ok(messages[`agent.ov.${key}`], `agent.ov.${key}`);
            assert.ok(messages[`agent.ov.${key}.hint`], `agent.ov.${key}.hint`);
        }
    });
}

test('횟수 칸의 설명은 검증과 같은 기준(2 이상, 비우면 끔)을 말한다', () => {
    const ko = properties('ko');
    const en = properties('en');
    for (const key of COUNTS) {
        assert.match(ko[`agent.ov.${key}.hint`], /2 이상, 비우면 끔/, key);
        assert.match(en[`agent.ov.${key}.hint`], /2 or more, blank = off/, key);
    }
});

test('finalOnLimit 설명은 동작과 같다 — 쓴 말이 있으면 그것이 답, 없으면 오류 답', () => {
    const ko = properties('ko')['agent.ov.finalOnLimit.hint'];
    const en = properties('en')['agent.ov.finalOnLimit.hint'];
    assert.match(ko, /tool 을 부르면 실행하지 않고/);
    assert.match(ko, /함께 쓴 말이 있으면 그것을 답으로, 없으면 오류 답으로 끝납니다/);
    assert.match(en, /the tool is not run/);
    assert.match(en, /the text it wrote, if any, is the answer, else the turn ends with an error answer/);
});
