// Purpose: invariant — Agent 화면 SQL_AGENT 카드의 Decoding Rule 요약은 읽기 전용이다. quvi-data 가 규칙이 실리지 않는다고 하면 카드는 그
// 까닭을 언어마다 쉬운 말로 눈에 보이게 말하고(켜진 규칙이 있으면 경고로), Decoding Rule 화면으로 가는 링크는 그 화면을 여는 사람에게만
// 선다. 요약을 못 읽으면 아무것도 그리지 않는다 — 카드를 깨지 않는다. Decoding Rule 탭에서는 카드 대신 탭 줄이 손볼 수만, 목록 판 위
// 한 줄이 실리지 않는 까닭을 말한다.
// web_quvi agent-decoding-rule-summary 의 사본 — 문장은 shared/messages.js 에서 읽고, 요약은 fake host 의 GetDecodingRuleSummary 로
// 읽는다. 도구는 연결이 선 Version 을 읽으므로 읽기에 versionId 가 실리는지는 보지 않는다.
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
const { decodingRuleCard, summaryText, sectionText, notAppliedText, showNotApplied, loadDecodingRuleSummary, DECODING_RULE_PAGE } =
    await import('../admin/agent/agent-decoding-rule.js');

const summary = over => ({ ruleCount: 4, enabledCount: 3, defaultStrength: 3, maskCount: 1,
    eligible: true, ineligibleReason: null, ...over });

const REASONS = ['NOT_VLLM', 'UNKNOWN_FORMAT', 'OLD_PROCESSOR', 'NO_DECODING_PROCESSOR', 'UNCONFIRMED'];

test('실리지 않는 까닭마다 언어마다 문장이 있다', () => {
    for (const [code, messages] of Object.entries(languages)) {
        for (const reason of REASONS) {
            assert.ok(messages['agent.dr.reason.' + reason], `${code} agent.dr.reason.${reason}`);
        }
        for (const key of ['agent.dr.hint', 'agent.dr.summary', 'agent.dr.count', 'agent.dr.noDefault', 'agent.dr.off',
            'agent.dr.leftOut',
            'agent.dr.none', 'agent.dr.open', 'agent.dr.notApplied']) {
            assert.ok(messages[key], `${code} ${key}`);
        }
    }
});

test('수·기본 강도·Mask 수를 한 줄로 말하고, 꺼진 규칙이 있으면 그 수를 덧붙인다', () => {
    useLanguage(languages.ko);
    assert.equal(summaryText(summary()), '규칙 4개 · 기본 강도 3 · Mask 1개 · 끔 1개');
    assert.equal(summaryText(summary({ enabledCount: 4 })), '규칙 4개 · 기본 강도 3 · Mask 1개');
    assert.equal(summaryText(summary({ defaultStrength: null, enabledCount: 4 })), '규칙 4개 · 기본 강도 없음 · Mask 1개');
    assert.equal(summaryText(summary({ ruleCount: 0, enabledCount: 0, defaultStrength: null, maskCount: 0 })), '규칙 없음');
});

test('안쪽 탭 줄은 손볼 수만 — 규칙 수, 0 이 아닌 안 보냄·끔 수 — 를 말하고 기본 강도·Mask 는 싣지 않는다', () => {
    useLanguage(languages.ko);
    assert.equal(sectionText(summary({ ruleCount: 6, enabledCount: 2, leftOutCount: 1 })), '규칙 6개 · 안 보냄 1개 · 끔 4개');
    assert.equal(sectionText(summary({ leftOutCount: 0 })), '규칙 4개 · 끔 1개');
    assert.equal(sectionText(summary({ enabledCount: 4, leftOutCount: 2 })), '규칙 4개 · 안 보냄 2개');
    assert.equal(sectionText(summary({ enabledCount: 4, leftOutCount: 0 })), '규칙 4개');
    assert.equal(sectionText(summary({ ruleCount: 0, enabledCount: 0, defaultStrength: null, maskCount: 0 })), '규칙 없음');
    useLanguage(languages.en);
    assert.equal(sectionText(summary({ ruleCount: 6, enabledCount: 2, leftOutCount: 1 })), '6 rules · 1 not sent · 4 off');
});

// 목록 판 위 한 줄의 자리 — hidden·class·글만 본다.
const noticeBox = () => {
    const classes = new Set(['alert', 'alert--compact', 'alert--warning', 'dr-notice']);
    const message = { textContent: '' };
    return {
        hidden: true, message, classes,
        classList: { toggle: (name, on) => (on ? classes.add(name) : classes.delete(name)) },
        querySelector: sel => (sel === '.alert__message' ? message : null)
    };
};

test('Decoding Rule 탭에서는 카드 대신 목록 판 위 한 줄이 실리지 않는 까닭을 말한다 — 실리거나 요약을 못 읽으면 숨는다', () => {
    useLanguage(languages.ko);
    const box = noticeBox();
    const ineligible = summary({ eligible: false, ineligibleReason: 'NO_DECODING_PROCESSOR' });
    showNotApplied(box, ineligible);
    assert.equal(box.hidden, false);
    assert.equal(box.message.textContent, notAppliedText(ineligible));
    assert.ok(box.classes.has('alert') && box.classes.has('alert--warning') && !box.classes.has('settings-hint'));

    // 켜진 규칙이 없으면 같은 말을 띠 없이 글로 — 카드와 같고, 위아래 main 안내 띠(alert--info)와 한 덩어리로 읽히지 않는다
    showNotApplied(box, summary({ ruleCount: 1, enabledCount: 0, eligible: false, ineligibleReason: 'NOT_VLLM' }));
    assert.equal(box.hidden, false);
    assert.ok(box.classes.has('settings-hint') && box.classes.has('dr-notice'));
    for (const name of ['alert', 'alert--warning', 'alert--info']) assert.ok(!box.classes.has(name), name);

    // 규칙을 켜면 다시 경고 띠로 선다
    showNotApplied(box, ineligible);
    assert.ok(box.classes.has('alert') && box.classes.has('alert--compact') && box.classes.has('alert--warning'));
    assert.ok(!box.classes.has('settings-hint'));

    showNotApplied(box, summary());
    assert.equal(box.hidden, true);
    showNotApplied(box, ineligible);
    showNotApplied(box, null);
    assert.equal(box.hidden, true);
});

test('안 보내는 까닭이 모두 꺼진 기본 강도일 때만 그 까닭을 덧붙인다', () => {
    useLanguage(languages.ko);
    const base = { enabledCount: 3, defaultStrength: null, leftOutCount: 2 };
    assert.equal(summaryText(summary({ ...base, leftOutByDefaultOff: true })),
        '규칙 4개 · 기본 강도 없음 · Mask 1개 · 끔 1개 · 안 보냄 2개 (기본 강도 꺼짐)');
    assert.equal(summaryText(summary({ ...base, leftOutByDefaultOff: false })),
        '규칙 4개 · 기본 강도 없음 · Mask 1개 · 끔 1개 · 안 보냄 2개');
    for (const [code, messages] of Object.entries(languages)) {
        assert.ok(messages['agent.dr.leftOut.defaultOff'], `${code} agent.dr.leftOut.defaultOff`);
    }
});

test('실리면 까닭 줄이 없고, 아니면 quvi 가 준 까닭을 쉬운 말로 말한다', () => {
    for (const messages of Object.values(languages)) {
        useLanguage(messages);
        assert.equal(notAppliedText(summary()), '');
        for (const reason of REASONS) {
            const text = notAppliedText(summary({ eligible: false, ineligibleReason: reason }));
            assert.ok(text.includes(I18n.t('agent.dr.reason.' + reason)), text);
            assert.ok(!text.includes(reason), '코드 이름이 아니라 문장이다: ' + text);
            assert.ok(!text.includes("''"), text);
        }
    }
});

test('켜진 규칙이 실리지 않으면 경고가 눈에 남는다 — i 안에 접히지 않는다', () => {
    useLanguage(languages.ko);
    const html = decodingRuleCard(summary({ eligible: false, ineligibleReason: 'NO_DECODING_PROCESSOR' }), true);
    const reason = I18n.t('agent.dr.reason.NO_DECODING_PROCESSOR');
    assert.match(html, /alert alert--warning/);
    assert.ok(html.includes(`<p class="alert__message">${DOMUtils.escapeHtml(notAppliedText(
        summary({ eligible: false, ineligibleReason: 'NO_DECODING_PROCESSOR' })))}</p>`));
    assert.ok(!/data-tip="[^"]*decoding processor/.test(html), 'i 안에 넣지 않는다');
    assert.ok(html.includes(DOMUtils.escapeHtml(reason)));
});

test('켜진 규칙이 없으면 같은 말을 경고 없이 글로 둔다', () => {
    useLanguage(languages.ko);
    const html = decodingRuleCard(summary({ ruleCount: 1, enabledCount: 0, eligible: false, ineligibleReason: 'NOT_VLLM' }), true);
    assert.doesNotMatch(html, /alert--warning/);
    assert.ok(html.includes(DOMUtils.escapeHtml(I18n.t('agent.dr.reason.NOT_VLLM'))));
});

test('Decoding Rule 화면을 여는 사람에게만 링크가 서고, 고치는 손잡이는 없다', () => {
    useLanguage(languages.ko);
    const open = decodingRuleCard(summary(), true);
    const text = decodingRuleCard(summary(), false);
    assert.ok(open.includes(`href="${DECODING_RULE_PAGE}"`));
    assert.ok(!text.includes('href='));
    assert.ok(text.includes(DOMUtils.escapeHtml(summaryText(summary()))));
    for (const html of [open, text]) {
        assert.doesNotMatch(html, /<(button|input|select|textarea)\b/);
    }
});

test('요약을 못 읽으면 null 이고 카드는 아무것도 그리지 않는다', async () => {
    host.reads.GetDecodingRuleSummary = () => host.toolError('403');
    const warn = console.warn;
    console.warn = () => {};
    try {
        assert.equal(await loadDecodingRuleSummary(12), null);
    } finally {
        console.warn = warn;
    }
    assert.equal(decodingRuleCard(null, true), '');
});

test('요약은 연결이 선 Version 의 요약 도구로 읽는다', async () => {
    const asked = [];
    host.reads.GetDecodingRuleSummary = args => { asked.push(args); return summary(); };
    assert.deepEqual(await loadDecodingRuleSummary(12), summary());
    assert.deepEqual(asked, [{}]);
});
