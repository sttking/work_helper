// Purpose: invariant — a Linking Training Run's result is read as question Coverage against result size: the Threshold rows
// come in the order quvi sent with the one quvi marked standard shown as default (the last one for a run from before the
// mark), "all candidates" stands below them for comparison, the
// question that sets the top question Coverage is named, and a diagnosis only stands when quvi gave it a state and says
// what to do next. A Threshold reads to three decimals, as the Decision Head card shows it (2026-11-26: the table said 0.02
// for a head that used 0.023). Each tried "needed" weight is named for what it is. No classification accuracy or
// confusion table is drawn for it. Every string exists in both languages.
// web_quvi decision-linking-result 의 사본 — 문장은 web_quvi 의 decision_training_*.properties 대신 앱의 shared/messages.js 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';
import { agentPage } from './agent-page.mjs';

const languages = { ko: MESSAGES.ko, en: MESSAGES.en };
const t = (key, ...args) => {
    const text = languages.ko[key];
    if (text === undefined) return key;
    return args.length ? text.replace(/''/g, "'").replace(/\{(\d+)\}/g, (_, i) => String(args[i])) : text;
};
await agentPage({ markup: '<div></div>', t });
const { linkingSections, diagnosisRows, tokens, settingHtml } = await import('../admin/agent/decision-linking.js');

const point = (threshold, coverage, size) => ({ threshold, questionCoverage: coverage, itemCoverage: coverage, resultTokens: size,
    outsideTokens: size / 2, candidateShare: 0.5 });
const linking = {
    questions: 3, withoutGold: 0,
    points: [point(0.5, 0.52, 3100), { ...point(0.2, 0.86, 6800), standard: true }, point(0.05, 1, 11200)],
    allCandidates: point(0, 1, 17000),
    decider: { group: 'testcase:1', question: '월별 매출', item: 'TB_A', p: 0.06, withoutThreshold: 0.2 },
    perQuestion: [{ group: 'testcase:1', question: '월별 매출', gold: 2, candidates: 18, neededK: 5, lowestGold: 'TB_A', lowestGoldP: 0.06 }],
    diagnostics: {
        sparse: [{ item: 'TB_A', positives: 1 }],
        fit: { threshold: 0.05, crossValidated: 1, inSample: 1, state: 'OK' },
        learningCurve: { state: 'IMPROVING', candidateShare: 0.4, steps: [{ share: 0.5, questionCoverage: 1, resultTokens: 15400 }, { share: 1, questionCoverage: 1, resultTokens: 11200 }] }
    }
};

test('Threshold 줄은 quvi 가 준 순서대로 서고 quvi 가 정한 점이 기본이며, 후보 전부가 견주는 줄로 아래에 선다', () => {
    const html = linkingSections(linking).map(s => s.html).join('');
    const rows = html.split('<tr').slice(1);
    const defaults = rows.filter(r => r.includes('dt-linking__default'));
    assert.equal(defaults.length, 1);
    assert.match(defaults[0], /0\.20/);
    assert.doesNotMatch(html, /생성/, '생성과 견주는 줄은 없다');
    assert.ok(html.indexOf('0.50') < html.indexOf('0.20') && html.indexOf('0.20') < html.indexOf('0.05'));
    assert.ok(html.indexOf('dt-linking__default') < html.indexOf('dt-linking__reference'));
    assert.match(html, /11\.2k/);
    assert.doesNotMatch(html, /dt-confusion/, '정확도·혼동표는 싣지 않는다');
});

test('기본 표시가 없는 옛 run 은 quvi 가 서빙에 쓰는 규칙대로 후보의 절반 이하를 가져오는 마지막 점이 기본이다', () => {
    const shares = [0.2, 0.45, 0.9];
    const old = { ...linking, points: linking.points.map(({ standard, ...p }, i) => ({ ...p, candidateShare: shares[i] })) };
    const rows = linkingSections(old).map(s => s.html).join('').split('<tr').slice(1);
    const defaults = rows.filter(r => r.includes('dt-linking__default'));
    assert.equal(defaults.length, 1);
    assert.match(defaults[0], /0\.20/);
    const none = { ...linking, points: linking.points.map(({ standard, ...p }) => ({ ...p, candidateShare: 0.8 })) };
    const first = linkingSections(none).map(s => s.html).join('').split('<tr').slice(1)
        .filter(r => r.includes('dt-linking__default'));
    assert.match(first[0], /0\.50/, '절반 이하인 점이 없으면 가장 적게 가져오는 첫 점');
});

test('학습 곡선은 같은 몫의 후보를 가져올 때로 견준다고 말한다', () => {
    const curve = diagnosisRows(linking.diagnostics)[2][1];
    assert.match(curve, /후보의 40% 를 가져올 때/);
});

test('맨 위 질문 Coverage 를 정하는 질문과 그 Semantic Table 이 이름으로 선다', () => {
    const html = linkingSections(linking).map(s => s.html).join('');
    assert.ok(html.includes('월별 매출'));
    assert.ok(html.includes('TB_A'));
    assert.match(html, /alert--info/);
});

test('진단은 quvi 가 정한 상태로만 서고, 상태가 없으면 서지 않는다', () => {
    const rows = diagnosisRows(linking.diagnostics);
    assert.equal(rows.length, 3);
    assert.match(rows[0][0], /status-badge--warning/);
    assert.match(rows[1][0], /status-badge--success/);
    assert.match(rows[2][0], /status-badge--warning/);
    assert.equal(diagnosisRows({ sparse: [], learningCurve: { state: 'UNKNOWN', steps: [] } }).length, 0);
});

test('진단 줄은 다음에 할 일을 함께 말한다 — 외우지 않음은 할 일이 없다', () => {
    const k = key => languages.ko[key];
    const rows = diagnosisRows(linking.diagnostics);
    assert.ok(rows[2][1].includes(k('decision_training.linking.diag.improving.next')));
    assert.ok(!rows[1][1].includes('<br>'), '외우지 않음');
    const memorized = diagnosisRows({ fit: { threshold: 0.023, crossValidated: 0.8, inSample: 1, state: 'MEMORIZED' },
        learningCurve: { state: 'FLAT', steps: [{ share: 1, questionCoverage: 0.8, resultTokens: 100 }] } });
    assert.ok(memorized[0][1].includes(k('decision_training.linking.diag.memorized.next')));
    assert.ok(memorized[1][1].includes(k('decision_training.linking.diag.flat.next')));
});

test('Training Run 이 정한 Threshold 는 세 자리까지 읽힌다', () => {
    const html = linkingSections({ ...linking, points: [{ ...point(0.023, 0.8, 5000), standard: true }, point(0.5, 0.5, 100)] })
        .map(s => s.html).join('');
    const defaults = html.split('<tr').filter(r => r.includes('dt-linking__default'));
    assert.match(defaults[0], />0\.023</);
    assert.match(html, />0\.50</, '셋째 자리가 0 이면 두 자리');
});

test('quvi 가 고른 학습 설정이 시도한 것들 가운데 표시되고, 무게마다 무엇인지 이름이 붙는다', () => {
    const k = key => languages.ko[key];
    const html = settingHtml({ lambda: 0.01, neededWeight: 2.7, tried: [
        { lambda: 1, neededWeight: 1, questionCoverage: 0.5 }, { lambda: 0.01, neededWeight: Math.sqrt(7.2), questionCoverage: 0.8 },
        { lambda: 0.01, neededWeight: 7.2, questionCoverage: 0.7 }] });
    const rows = html.split('<tr').slice(2);
    assert.equal(rows.length, 3);
    assert.doesNotMatch(rows[0], /dt-linking__default/);
    assert.ok(rows[0].includes(k('decision_training.linking.setting.weight.same')));
    assert.ok(rows[1].includes(k('decision_training.linking.setting.weight.sqrt')));
    assert.ok(rows[2].includes(k('decision_training.linking.setting.weight.ratio')));
    assert.match(html, /7\.2배/, '비는 머리 칸의 설명이 말한다');
    assert.equal(settingHtml(undefined), '', '옛 run 에는 없다');
});

test('Linking 이 아닌 결과에는 칸이 없다', () => {
    assert.deepEqual(linkingSections(null), []);
    assert.deepEqual(linkingSections(undefined), []);
});

test('토큰은 천 단위를 k 로 한 자리까지 줄인다', () => {
    assert.equal(tokens(11234), '11.2k');
    assert.equal(tokens(980), '980');
});

test('두 언어 모두 Linking 결과의 문장이 있다', () => {
    const keys = Object.keys(languages.ko).filter(k => k.startsWith('decision_training.linking.')
        || k === 'decision_training.result.counts.heldOut' || k === 'decision_training.result.accuracy.heldOut'
        || k === 'decision_training.run.col.evaluated');
    assert.ok(keys.length > 20);
    for (const k of keys) assert.ok(languages.en[k], 'en ' + k);
    for (const k of Object.keys(languages.en).filter(k => k.startsWith('decision_training.linking.'))) assert.ok(languages.ko[k], 'ko ' + k);
});
