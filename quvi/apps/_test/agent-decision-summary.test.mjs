// Purpose: invariant — Agent 화면의 Decision Node 카드는 이 Version 이 그 Node 를 생성으로, 어느 Decision Head 로, 또는 Provider Decision
// 으로 판정할지 정하는 자리다. 고르던 값을 그리고, 저장된 판정 방식이 Decision Head 인데 지금은 생성으로 돌면 그 까닭을 경고로 눈에 남기며, 판정 방식과 가리키는 head 는
// Node 설정 카드가 아니라 이 카드의 칸으로 Apply 에 실린다. 쓸 수 없는 사람에게는 칸이 잠기고 요약을 못 읽으면 아무것도 그리지 않는다.
// web_quvi agent-decision-summary 의 사본 — 문장은 shared/messages.js 에서 읽고, 요약·head 는 fake host 의 도구로 읽는다. 도구는
// 연결이 선 Version 을 읽으므로 읽기에 versionId 가 실리는지는 보지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';
import { agentPage, serveAgent, host } from './agent-page.mjs';

const languages = { ko: MESSAGES.ko, en: MESSAGES.en };

// 화면의 I18n.t 처럼 — 자리표시가 있는 문장의 '' 는 ' 로 접는다.
const useLanguage = messages => {
    globalThis.I18n = {
        t: (key, ...args) => {
            const text = messages[key];
            if (text === undefined) return key;
            return args.length ? text.replace(/''/g, "'").replace(/\{(\d+)\}/g, (_, i) => String(args[i])) : text;
        },
        has: key => Object.prototype.hasOwnProperty.call(messages, key)
    };
};

await agentPage();
serveAgent();
useLanguage(languages.ko);
globalThis.InfoTip = { html: text => `<span class="info-tip" data-tip="${text}"></span>` };
const { decisionCard, reasonText, loadDecisionSummary, loadDecisionHeads, decisionTrainingAddress, DECISION_NODES, thresholdOptions,
    thresholdRefusal } =
    await import('../admin/agent/agent-decision.js');
const { nodeFields, wiringPatch, DECISION_KEYS } = await import('../admin/agent/agent-wiring.js');

const head = over => ({ backend: 'HEAD', accuracy: 0.91, reason: null, headId: 7, mode: 'HEAD', ...over });
const generation = over => ({ backend: 'GENERATION', accuracy: null, reason: 'MODE_GENERATION', headId: null, mode: 'GENERATION', ...over });
const heads = [{ id: 7, accuracy: 0.91, fits: true }, { id: 6, accuracy: 0.8, fits: false }];

const REASONS = ['MODE_GENERATION', 'NO_PROVIDER_DECISIONS', 'NO_HEAD', 'PROMPT_CHANGED', 'MODEL_CHANGED', 'NOT_VLLM', 'UNKNOWN_FORMAT',
    'NO_DECODING_PROCESSOR', 'UNCONFIRMED'];

test('판정 방식의 문장과 생성으로 도는 까닭마다 언어마다 문장이 있다', () => {
    for (const [code, messages] of Object.entries(languages)) {
        for (const reason of REASONS) {
            assert.ok(messages['agent.dh.reason.' + reason], `${code} agent.dh.reason.${reason}`);
        }
        for (const key of ['agent.dh.hint', 'agent.dh.open', 'agent.dm.method', 'agent.dm.method.hint',
            'agent.dm.method.GENERATION', 'agent.dm.method.HEAD', 'agent.dm.head', 'agent.dm.head.accuracy',
            'agent.dm.head.notFit', 'agent.dm.noHeads', 'agent.dm.resting', 'agent.dm.resting.unknown',
            'agent.dm.semanticChanged', 'agent.dm.semanticChanged.retrain', 'agent.dm.threshold.hint',
            'agent.dm.threshold.default', 'agent.dm.threshold.point', 'agent.dm.threshold.former',
            'agent.dm.method.PROVIDER', 'agent.dm.resting.PROVIDER',
            'agent.dm.threshold.provider.hint', 'agent.dm.threshold.range']) {
            assert.ok(messages[key], `${code} ${key}`);
        }
    }
});

test('카드는 Decision Node 에 선다', () => {
    assert.deepEqual(DECISION_NODES.slice().sort(), ['ANALYSIS_INTENT', 'EXPRESSION_LINKING', 'LABEL_REVIEW', 'SCHEMA_LINKING']);
});

test('Expression Linking 은 head 로 판정하지 않을 때 생성이 아니라 lexical 검색이라고 말한다', () => {
    for (const [code, messages] of Object.entries(languages)) {
        useLanguage(messages);
        const card = decisionCard(generation(), true, { nodeType: 'EXPRESSION_LINKING', mode: 'GENERATION', headId: '', heads: [],
            canEdit: true });
        assert.ok(card.includes(I18n.t('agent.dm.method.LEXICAL')), `${code} 선택지`);
        assert.ok(!card.includes(I18n.t('agent.dm.method.GENERATION')), `${code} 생성이라 부르지 않는다`);
    }
});

test('head 의 정확도는 백분율로 말한다', () => {
    useLanguage(languages.ko);
    const html = decisionCard(head(), true, { mode: 'HEAD', headId: '7', heads: [{ id: 7, accuracy: 0.875, fits: true }], canEdit: true });
    assert.match(html, /<option value="7" selected>#7 · 정확도 87\.5%<\/option>/);
});

test('생성으로 도는 까닭은 코드 이름이 아니라 문장이다', () => {
    for (const messages of Object.values(languages)) {
        useLanguage(messages);
        for (const reason of REASONS.filter(r => r !== 'MODE_GENERATION')) {
            const text = reasonText(reason);
            assert.ok(text, reason);
            assert.ok(!text.includes(reason), '코드 이름이 아니라 문장이다: ' + text);
            assert.ok(!text.includes("''"), text);
        }
    }
});

test('판정 방식은 판정 방식 칸 한 곳에서만 말한다 — 카드 머리가 그 값을 되풀이하지 않는다', () => {
    const cases = [
        [generation(), { nodeType: 'ANALYSIS_INTENT', mode: 'GENERATION', heads, canEdit: true }, 'agent.dm.method.GENERATION'],
        [generation(), { nodeType: 'EXPRESSION_LINKING', mode: 'GENERATION', heads, canEdit: true }, 'agent.dm.method.LEXICAL'],
        [{ backend: 'PROVIDER', accuracy: null, reason: null, headId: null, mode: 'PROVIDER' },
            { nodeType: 'ANALYSIS_INTENT', mode: 'PROVIDER', heads, canEdit: true }, 'agent.dm.method.PROVIDER']];
    for (const messages of Object.values(languages)) {
        useLanguage(messages);
        for (const [summary, edit, key] of cases) {
            const html = decisionCard(summary, false, edit);
            // i 안의 설명은 선택지를 모두 말한다 — 눈에 보이는 머리만 본다
            const header = html.slice(0, html.indexOf('<div class="settings-fields')).replace(/<span class="info-tip"[^>]*><\/span>/g, '');
            assert.ok(!header.includes(I18n.t(key)), `${key} 는 머리에 없다`);
            assert.doesNotMatch(header, /card__subtitle/);
            assert.ok(html.includes(`selected>${DOMUtils.escapeHtml(I18n.t(key))}</option>`), `${key} 는 칸에 있다`);
        }
    }
});

test('판정 방식 칸이 서고, 생성이면 head 칸은 서지 않는다', () => {
    useLanguage(languages.ko);
    const html = decisionCard(generation(), true, { mode: 'GENERATION', headId: '', heads, canEdit: true });
    assert.match(html, /data-card="decision"/);
    assert.match(html, /data-wire="ov_decisionMode" data-wire-card="decision"/);
    assert.doesNotMatch(html, /data-wire="ov_decisionHeadId"/);
    assert.match(html, /<option value="GENERATION" selected>/);
    assert.doesNotMatch(html, /alert--warning/, '생성으로 정한 Node 가 생성하는 것은 경고가 아니다');
});

test('Decision Head 를 고르면 head 칸이 서고 그 head 가 골라진다 — 맞지 않는 head 는 그렇다고 적힌다', () => {
    useLanguage(languages.ko);
    const html = decisionCard(head(), true, { mode: 'HEAD', headId: '7', heads, canEdit: true });
    assert.match(html, /data-wire="ov_decisionHeadId" data-wire-card="decision"/);
    assert.match(html, /<option value="7" selected>#7 · 정확도 91%<\/option>/);
    assert.match(html, /<option value="6">#6 · 정확도 80% · 맞지 않음<\/option>/);
    assert.doesNotMatch(html, /alert--warning/);
});

test('만들어 둔 head 가 없으면 Decision Head 를 고를 수 없고 그 까닭이 적힌다', () => {
    useLanguage(languages.ko);
    const html = decisionCard(generation({ reason: 'NO_HEAD' }), true, { mode: 'GENERATION', heads: [], canEdit: true });
    assert.match(html, /<option value="HEAD" disabled>/);
    assert.ok(html.includes(DOMUtils.escapeHtml(I18n.t('agent.dm.noHeads'))));
});

test('저장된 판정 방식이 Decision Head 인데 지금은 생성으로 돌면 경고가 눈에 남는다 — i 안에 접히지 않는다', () => {
    useLanguage(languages.ko);
    for (const reason of ['PROMPT_CHANGED', 'MODEL_CHANGED', 'NO_DECODING_PROCESSOR']) {
        const html = decisionCard({ backend: 'GENERATION', accuracy: 0.9, reason, headId: 7, mode: 'HEAD' }, true,
            { mode: 'HEAD', headId: '7', heads, canEdit: true });
        assert.match(html, /alert alert--warning/);
        assert.ok(html.includes(DOMUtils.escapeHtml(I18n.t('agent.dm.resting', I18n.t('agent.dh.reason.' + reason)))), reason);
    }
});

test('고른 head 를 학습한 뒤 Semantic Layer 가 달라졌으면 알림이 서지만 경고가 아니고, 판정은 head 그대로다', () => {
    useLanguage(languages.ko);
    const changedHeads = [{ id: 7, accuracy: 0.91, fits: true, semanticLayer: 'CHANGED' }, { id: 6, accuracy: 0.8, fits: true, semanticLayer: 'SAME' }];
    const html = decisionCard(head(), true, { nodeType: 'SCHEMA_LINKING', mode: 'HEAD', headId: '7', heads: changedHeads, canEdit: true });
    assert.match(html, /alert alert--info/);
    assert.doesNotMatch(html, /alert--warning/);
    assert.ok(html.includes(DOMUtils.escapeHtml(I18n.t('agent.dm.semanticChanged'))));
    assert.ok(html.includes(`href="${DOMUtils.escapeHtml(decisionTrainingAddress('SCHEMA_LINKING'))}"`), '다시 학습하는 곳으로 간다');
    const other = decisionCard(head(), true, { nodeType: 'SCHEMA_LINKING', mode: 'HEAD', headId: '6', heads: changedHeads, canEdit: true });
    assert.doesNotMatch(other, /alert--info/, '고른 head 만 본다');
    const generating = decisionCard(generation(), true, { nodeType: 'SCHEMA_LINKING', mode: 'GENERATION', headId: '', heads: changedHeads, canEdit: true });
    assert.doesNotMatch(generating, /alert--info/, '생성으로 정한 Node 에는 없다');
    const unknown = decisionCard(head(), true, { nodeType: 'SCHEMA_LINKING', mode: 'HEAD', headId: '7',
        heads: [{ id: 7, accuracy: 0.91, fits: true, semanticLayer: null }], canEdit: true });
    assert.doesNotMatch(unknown, /alert--info/, '견줄 수 없으면 아무 말도 하지 않는다');
});

test('head 가 쉬는 중이면 Semantic Layer 알림이 경고를 가리지 않는다', () => {
    useLanguage(languages.ko);
    const html = decisionCard({ backend: 'GENERATION', accuracy: 0.9, reason: 'PROMPT_CHANGED', headId: 7, mode: 'HEAD' }, true,
        { nodeType: 'SCHEMA_LINKING', mode: 'HEAD', headId: '7', heads: [{ id: 7, accuracy: 0.9, fits: false, semanticLayer: 'CHANGED' }], canEdit: true });
    assert.match(html, /alert alert--warning/);
    assert.doesNotMatch(html, /alert--info/);
});

test('Linking Node 를 head 로 판정하면 Threshold 칸이 서고, 빈 값은 그 head 의 기본이다', () => {
    useLanguage(languages.ko);
    const linkingHeads = [{ id: 7, accuracy: 0.9, fits: true, thresholds: [
        { threshold: 0.5, questionCoverage: 0.52, itemCoverage: 0.8, resultTokens: 3100, candidateShare: 0.2, standard: true },
        { threshold: 0.06, questionCoverage: 1, itemCoverage: 1, resultTokens: 11200, candidateShare: 0.9, standard: false }] }];
    const html = decisionCard(head(), true, { nodeType: 'SCHEMA_LINKING', mode: 'HEAD', headId: '7', threshold: '', heads: linkingHeads, canEdit: true });
    assert.match(html, /data-wire="ov_decisionThreshold" data-wire-card="decision"/);
    assert.match(html, /<option value="" selected>기본 · 0\.50 — 질문 Coverage 52% · 3\.1k 토큰 · 후보의 20%<\/option>/);
    const chosen = decisionCard(head(), true, { nodeType: 'SCHEMA_LINKING', mode: 'HEAD', headId: '7', threshold: '0.5', heads: linkingHeads, canEdit: true });
    assert.match(chosen, /<option value="0\.5" selected>/);
    assert.match(chosen, /0\.06 — 질문 Coverage 100% · 11\.2k 토큰 · 후보의 90%/, '선택지마다 후보 대비가 붙는다');
    const classification = decisionCard(head(), true, { nodeType: 'LABEL_REVIEW', mode: 'HEAD', headId: '7', heads: linkingHeads, canEdit: true });
    assert.doesNotMatch(classification, /ov_decisionThreshold/, 'Classification Node 에는 없다');
    const generating = decisionCard(generation(), true, { nodeType: 'SCHEMA_LINKING', mode: 'GENERATION', headId: '', heads: linkingHeads, canEdit: true });
    assert.doesNotMatch(generating, /ov_decisionThreshold/, '생성이면 없다');
});

test('저장된 Threshold 가 고른 head 의 점에 없으면 말없이 기본으로 바뀌지 않고 그 값이 남는다', () => {
    useLanguage(languages.ko);
    const options = thresholdOptions({ thresholds: [{ threshold: 0.2, questionCoverage: 1, itemCoverage: 1, resultTokens: 900 }] }, '0.33');
    assert.deepEqual(options.filter(o => o.selected).map(o => o.value), ['0.33']);
    assert.equal(thresholdOptions({ thresholds: [] }, '')[0].label, I18n.t('agent.dm.threshold.former'));
});

test('Training Run 이 정한 세 자리 Threshold 는 카드에서도 세 자리다 — 결과 표와 같은 값을 말한다', () => {
    useLanguage(languages.ko);
    const options = thresholdOptions({ thresholds: [{ threshold: 0.023, questionCoverage: 0.8, itemCoverage: 0.9, resultTokens: 900, standard: true }] }, '');
    assert.ok(options[0].label.includes('0.023'));
    assert.ok(options[1].label.includes('0.023'));
});

test('고칠 수 없는 사람에게는 칸이 잠기고, Apply 손잡이는 머리에 실린다', () => {
    useLanguage(languages.ko);
    const locked = decisionCard(head(), true, { mode: 'HEAD', headId: '7', heads, canEdit: false });
    assert.equal((locked.match(/<select[^>]* disabled/g) || []).length, 2);
    const dirty = decisionCard(head(), true, { mode: 'HEAD', headId: '7', heads, canEdit: true,
        controls: '<button data-apply="decision">Apply</button>' });
    assert.ok(dirty.indexOf('data-apply="decision"') < dirty.indexOf('settings-fields'), '손잡이는 머리에 있다');
});

test('Decision Training 탭을 여는 사람에게만 링크가 서고, 판정 방식 칸은 그 사람이 아니어도 읽힌다', () => {
    useLanguage(languages.ko);
    const edit = { nodeType: 'LABEL_REVIEW', mode: 'HEAD', headId: '7', heads, canEdit: false };
    assert.ok(decisionCard(head(), true, edit).includes(`href="${DOMUtils.escapeHtml(decisionTrainingAddress('LABEL_REVIEW'))}"`));
    assert.ok(!decisionCard(head(), false, edit).includes('href='));
    assert.match(decisionCard(head(), false, edit), /data-wire="ov_decisionMode"/);
});

test('Node 카드의 링크는 그 Node 가 골라진 Decision Training 탭을 가리키고, 같은 창에서 열 때 쓸 Node 를 싣는다', () => {
    useLanguage(languages.ko);
    assert.equal(decisionTrainingAddress('LABEL_REVIEW'), '/admin/agent#LABEL_REVIEW/decision');
    assert.equal(decisionTrainingAddress(), '/admin/agent');
    const html = decisionCard(head(), true, { nodeType: 'LABEL_REVIEW', mode: 'HEAD', headId: '7', heads, canEdit: true });
    assert.match(html, /data-open-decision-training="LABEL_REVIEW"/);
});

test('요약을 못 읽으면 null 이고 카드는 아무것도 그리지 않는다', async () => {
    host.reads.GetDecisionTrainingSummary = () => host.toolError('403');
    host.reads.ListDecisionTrainingHeads = () => host.toolError('403');
    const warn = console.warn;
    console.warn = () => {};
    try {
        assert.equal(await loadDecisionSummary('LABEL_REVIEW', 12), null);
        assert.deepEqual(await loadDecisionHeads('LABEL_REVIEW', 12), [], 'head 를 못 읽으면 빈 목록이다');
    } finally {
        console.warn = warn;
    }
    assert.equal(decisionCard(null, true, {}), '');
});

test('요약과 head 목록은 그 Node 를 지목해 읽는다', async () => {
    const asked = [];
    host.reads.GetDecisionTrainingSummary = args => { asked.push(['GetDecisionTrainingSummary', args]); return head(); };
    host.reads.ListDecisionTrainingHeads = args => { asked.push(['ListDecisionTrainingHeads', args]); return { heads }; };
    assert.deepEqual(await loadDecisionSummary('LABEL_REVIEW', 12), head());
    assert.deepEqual(await loadDecisionSummary('LABEL_REVIEW', null), head());
    assert.deepEqual(await loadDecisionHeads('LABEL_REVIEW', 12), heads);
    assert.deepEqual(asked, [['GetDecisionTrainingSummary', { nodeType: 'LABEL_REVIEW' }],
        ['GetDecisionTrainingSummary', { nodeType: 'LABEL_REVIEW' }],
        ['ListDecisionTrainingHeads', { nodeType: 'LABEL_REVIEW' }]]);
});

const view = nodeType => ({ nodeType, promptChoices: [], userPromptSlot: false, toolCalling: false, switchDefaults: {},
    numberDefaults: {}, modelTypes: [], verbosity: [], effort: [], tools: [], override: null });

test('판정 방식 칸은 Decision Node 의 배선 칸에만 서고 Trigger 의 칸에는 서지 않는다', () => {
    const keys = nodeType => nodeFields(view(nodeType)).map(f => f.key);
    for (const key of DECISION_KEYS) {
        assert.ok(keys('SCHEMA_LINKING').includes(key), key);
        assert.ok(!keys('SQL_AGENT').includes(key), '결정하지 않는 Node 는 판정 방식이 없다');
        assert.ok(!nodeFields(view('SCHEMA_LINKING'), { scope: 'trigger' }).map(f => f.key).includes(key));
    }
});

test('Apply 는 판정 방식과 head 의 id 를 override 에 싣고, 빈 칸은 비움으로 접는다', () => {
    const v = view('SCHEMA_LINKING');
    const saved = { systemPromptDescription: '', ov_decisionMode: '', ov_decisionHeadId: '' };
    const picked = wiringPatch(v, saved, { ...saved, ov_decisionMode: 'HEAD', ov_decisionHeadId: '12' }, DECISION_KEYS);
    assert.equal(picked.override.decisionMode, 'HEAD');
    assert.strictEqual(picked.override.decisionHeadId, 12, 'id 는 숫자다');
    const cleared = wiringPatch(v, { ...saved, ov_decisionMode: 'HEAD', ov_decisionHeadId: '12' }, saved, DECISION_KEYS);
    assert.equal(cleared.override.decisionMode, null);
    assert.strictEqual(cleared.override.decisionHeadId, null);
});

test('Threshold 는 Linking Node 에만 서고 숫자로 실리며, 빈 칸은 head 의 기본을 따르는 비움이다', () => {
    assert.ok(!nodeFields(view('LABEL_REVIEW')).map(f => f.key).includes('ov_decisionThreshold'));
    const v = view('SCHEMA_LINKING');
    const saved = { systemPromptDescription: '', ov_decisionMode: 'HEAD', ov_decisionHeadId: '12', ov_decisionThreshold: '' };
    const set = wiringPatch(v, saved, { ...saved, ov_decisionThreshold: '0.06' }, DECISION_KEYS);
    assert.strictEqual(set.override.decisionThreshold, 0.06);
    const back = wiringPatch(v, { ...saved, ov_decisionThreshold: '0.06' }, saved, DECISION_KEYS);
    assert.strictEqual(back.override.decisionThreshold, null);
});

test('Provider Decision 은 head 없이 고를 수 있고, Linking Node 면 Threshold 를 사람이 적으며 비우면 0.5 다', () => {
    useLanguage(languages.ko);
    const provider = { backend: 'PROVIDER', accuracy: null, reason: null, headId: null, mode: 'PROVIDER' };
    const html = decisionCard(provider, true, { nodeType: 'SCHEMA_LINKING', mode: 'PROVIDER', headId: '', threshold: '', heads: [], canEdit: true });
    assert.match(html, /<option value="PROVIDER" selected>/);
    assert.doesNotMatch(html, /id="plDmHead"/, 'head 칸은 서지 않는다');
    assert.match(html, /<input type="number" class="settings-input" id="plDmThreshold" data-wire="ov_decisionThreshold"/);
    assert.match(html, /placeholder="0\.5"/);
    const classification = decisionCard(provider, true, { nodeType: 'LABEL_REVIEW', mode: 'PROVIDER', heads: [], canEdit: true });
    assert.doesNotMatch(classification, /ov_decisionThreshold/, 'Classification Node 에는 없다');
});

test('Provider Decision 의 Threshold 가 quvi 가 거절하는 범위(0 초과 1 이하) 밖이면 칸이 확인 전에 그 자리에서 사유를 말한다', () => {
    useLanguage(languages.ko);
    for (const ok of ['', null, undefined, '0.01', '0.5', '1']) assert.equal(thresholdRefusal(ok), '', String(ok));
    for (const bad of ['0', '-0.2', '1.01', '1.5']) assert.equal(thresholdRefusal(bad), I18n.t('agent.dm.threshold.range'), bad);
    const provider = { backend: 'PROVIDER', accuracy: null, reason: null, headId: null, mode: 'PROVIDER' };
    const edit = threshold => ({ nodeType: 'SCHEMA_LINKING', mode: 'PROVIDER', headId: '', threshold, heads: [], canEdit: true });
    const bad = decisionCard(provider, false, edit('1.5'));
    assert.match(bad, /settings-field[^"]*form__group--error/);
    assert.match(bad, /aria-invalid="true"/);
    assert.ok(bad.includes(`<p class="form__error" data-threshold-refusal>${DOMUtils.escapeHtml(I18n.t('agent.dm.threshold.range'))}</p>`));
    const fine = decisionCard(provider, false, edit('0.4'));
    assert.doesNotMatch(fine, /form__group--error|aria-invalid/);
    assert.match(fine, /<p class="form__error" data-threshold-refusal hidden><\/p>/, '사유 줄은 비어 감춰 둔다');
});

test('저장된 판정 방식이 Provider Decision 인데 provider 에 판정 API 가 없으면 그 까닭이 경고로 남는다', () => {
    useLanguage(languages.ko);
    const html = decisionCard({ backend: 'GENERATION', accuracy: null, reason: 'NO_PROVIDER_DECISIONS', headId: null, mode: 'PROVIDER' },
        true, { nodeType: 'ANALYSIS_INTENT', mode: 'PROVIDER', heads: [], canEdit: true });
    assert.match(html, /alert alert--warning/);
    assert.ok(html.includes(DOMUtils.escapeHtml(I18n.t('agent.dm.resting.PROVIDER', I18n.t('agent.dh.reason.NO_PROVIDER_DECISIONS')))));
});
