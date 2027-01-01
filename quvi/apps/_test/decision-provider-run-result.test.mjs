// Purpose: invariant — a Training Run that measured Provider Decision reads as the provider's probabilities, not as a
// trained head: its Linking help and the question that sets the top Coverage speak of the provider, not of
// cross-validation or a head, and every string it uses exists in both languages.
// web_quvi decision-provider-run-result 의 사본 — 문장은 web_quvi 의 decision_training_*.properties 대신 앱의 shared/messages.js 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';
import { agentPage } from './agent-page.mjs';

const languages = { ko: MESSAGES.ko, en: MESSAGES.en };
const t = (key, ...args) => {
    const text = languages.ko[key];
    if (text === undefined) return key;
    return args.length ? text.replace(/\{(\d+)\}/g, (_, i) => String(args[i])) : text;
};
await agentPage({ markup: '<div></div>', t });
const { linkingSections } = await import('../admin/agent/decision-linking.js');

const point = (threshold, coverage) => ({ threshold, questionCoverage: coverage, itemCoverage: coverage, resultTokens: 1000,
    outsideTokens: 500, candidateShare: 0.5 });
const linking = {
    questions: 2, withoutGold: 0,
    points: [{ ...point(0.5, 0.5), standard: true }, point(0.1, 1)],
    allCandidates: point(0, 1),
    decider: { group: 'testcase:1', question: '월별 매출', item: 'TB_A', p: 0.12, withoutThreshold: 0.5 },
    perQuestion: [{ group: 'testcase:1', question: '월별 매출', gold: 1, candidates: 4, neededK: 2, lowestGold: 'TB_A', lowestGoldP: 0.12 }],
    diagnostics: { sparse: [] }
};

test('Provider Decision 을 잰 결과는 교차 검증·head 가 아니라 provider 의 확률을 말한다', () => {
    const html = linkingSections(linking, 'SCHEMA_LINKING', true).map(s => s.html).join('');
    assert.ok(html.includes(languages.ko['decision_training.linking.points.help.PROVIDER']));
    assert.ok(html.includes(languages.ko['decision_training.linking.questions.help.PROVIDER']));
    assert.ok(!html.includes(languages.ko['decision_training.linking.points.help']));
    assert.ok(html.includes('provider 가 그 질문의 TB_A'));
});

test('head 를 학습한 결과는 그대로 읽힌다', () => {
    const html = linkingSections(linking, 'SCHEMA_LINKING').map(s => s.html).join('');
    assert.ok(html.includes(languages.ko['decision_training.linking.points.help']));
    assert.ok(!html.includes(languages.ko['decision_training.linking.points.help.PROVIDER']));
});

test('두 언어 모두 Provider Decision 측정의 문장이 있다', () => {
    const keys = Object.keys(languages.ko).filter(k => k.includes('provider') || k.endsWith('.PROVIDER'));
    assert.ok(keys.length > 0);
    for (const k of keys) assert.ok(languages.en[k], 'en ' + k);
});
