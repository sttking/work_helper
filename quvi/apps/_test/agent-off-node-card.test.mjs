// Purpose: refactor-safety — 꺼진 Node 판: 맨 위 카드가 꺼짐·켜면 바뀌는 것·남아 있는 Decision Training·[켜기]를 말하고, 그 아래에 켜면 받을
// 배선(Prompt·Response format·Node 설정·판정 방식)과 Decision Training 의 수가 누를 것 없이 선다. [켜기]는 머리줄이 아니라 카드에 하나다.
// web_quvi agent-off-node-card 의 사본 — 켜기는 fake host 의 EditContext(agentNodes 영역)로 가고, main 위라 보내기 전에 Branch 를 묻는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';
import { agentPage, serveAgent, openAgent, editorView, host as fakeHost, settle } from './agent-page.mjs';

const languages = { ko: MESSAGES.ko, en: MESSAGES.en };
const ko = languages.ko;
const t = (key, ...args) => (ko[key] === undefined ? key : ko[key].replace(/\{(\d+)\}/g, (_, i) => String(args[i])));

const NODE = 'ANALYSIS_INTENT';
const { doc } = await agentPage({ roles: ['SL_EDITOR'], address: '/admin/agent#' + NODE, t });
globalThis.I18n.has = key => Object.prototype.hasOwnProperty.call(ko, key);
globalThis.Loading = { ...globalThis.Loading, html: () => '<span data-loading></span>', failHtml: text => `<p data-failed>${text}</p>` };

let enabled = false;
const posts = [];
const groups = () => [{ agentType: 'UTILITY', nodes: [{ nodeType: NODE, enabled, optional: true, toolCalling: false }] }];
serveAgent({
    editor: nodeType => editorView(nodeType, { systemPromptDescription: 'seed - system', promptChoices: [{ description: 'seed - system' }],
        defaultMaxIterations: 0 }),
    context: nodeType => ({ nodeType, toolCalling: false, systemPrompt: { description: 'seed - system', content: 'body' },
        responseFormat: { name: 'analysis_intent', schema: '{}' } })
});
fakeHost.reads.ListAgentNodes = () => ({ groups: groups() });
fakeHost.reads.ListDecisionTrainingHeads = () => ({ heads: [{ id: 3, accuracy: 0.9, fits: true }] });
fakeHost.reads.ListDecisionTrainingExamples = () => ({ items: [], total: 12 });
fakeHost.reads.ListDecisionTrainingRuns = () => ({ runs: [{ id: 1 }, { id: 2 }] });
// 켜기는 agentNodes 영역의 카드다. main 위라 그 앞에 Branch 를 묻는다 — CreateBranch 가 연결을 그 Branch 로 옮긴다.
fakeHost.tools.EditContext = (args) => {
    posts.push(args);
    enabled = true;
    return { success: true, data: { decision: 'apply', result: {} } };
};
fakeHost.tools.CreateBranch = args => ({ success: true, data: { created: true, branch: args.name } });
await openAgent();

const host = () => doc.getElementById('plNode');
const offCard = () => host().querySelector('[data-off-node]');
const text = node => (node ? node.textContent.replace(/\s+/g, ' ').trim() : '');

test('맨 위 카드가 꺼짐·켜면 바뀌는 것·남아 있는 Training Example 과 Decision Head·Branch 에 담긴다는 것을 말한다', () => {
    const card = text(offCard());
    assert.ok(card.includes(ko['agent.node.isOff']));
    assert.ok(card.includes(ko['agent.node.off.effect.ANALYSIS_INTENT']));
    assert.ok(card.includes('Training Example 12건과 Decision Head 1개'), card);
    assert.ok(card.includes(ko['agent.node.off.onMain']));
});

test('[켜기]는 카드에 하나뿐이고 머리줄에는 없다', () => {
    assert.equal(host().querySelectorAll('[data-act="enable"]').length, 1);
    assert.ok(offCard().querySelector('[data-act="enable"]'));
    assert.equal(host().querySelector('[data-node-bar] [data-act="enable"]'), null);
});

test('아래에 켜면 받을 배선과 Decision Training 의 수가 누를 것 없이 선다', () => {
    const preview = host().querySelector('[data-off-preview]');
    const value = sec => text(preview.querySelector(`[data-off-section="${sec}"] .pl-off__card-value`));
    assert.equal(value('prompt'), 'seed - system');
    assert.equal(value('format'), 'analysis_intent');
    assert.equal(value('settings'), ko['agent.section.allFollow']);
    assert.equal(value('decision'), ko['agent.dm.method.GENERATION']);
    const training = text(preview.querySelector('[data-off-training]'));
    assert.ok(training.includes('Training Set 12건') && training.includes('Training Run 2번'), training);
    assert.equal(preview.querySelectorAll('button, a, input, select').length, 0);
});

test('[켜기]를 누르면 그 Node 를 켜고, 켠 판에는 꺼짐 카드가 없다', async () => {
    doc.dispatch('click', offCard().querySelector('[data-act="enable"]'));
    await settle();
    const fork = doc.querySelector('[aria-labelledby="bfdTitle"]');
    fork.querySelector('#bfdName').value = 'b1';
    doc.dispatch('click', fork.querySelector('[data-bfd-primary]'));
    await settle();
    assert.deepEqual(posts, [{ area: 'agentNodes', op: 'enable', id: NODE }]);
    assert.equal(offCard(), null);
    assert.ok(host().querySelector('[data-node-bar] [data-act="disable"]'));
});

test('선택 사항 Node 마다 켜면 바뀌는 것을 두 언어로 말한다', () => {
    const optional = ['SCHEMA_LINKING', 'EXPRESSION_LINKING', 'LABEL', 'ORCHESTRATOR', 'LABEL_REVIEW', 'ANALYSIS_INTENT', 'STARTER_HARVEST'];
    for (const [code, messages] of Object.entries(languages)) {
        for (const node of optional) assert.ok(messages['agent.node.off.effect.' + node], `${code} ${node}`);
        for (const key of ['preview', 'who', 'onBranch', 'onMain', 'kept', 'trainingSet', 'trainingRuns', 'trainingNote']) {
            assert.ok(messages['agent.node.off.' + key], `${code} agent.node.off.${key}`);
        }
    }
});
