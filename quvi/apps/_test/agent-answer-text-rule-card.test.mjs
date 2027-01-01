// Purpose: invariant — the Orchestrator's answer text rule card says the Version's one CHARSET_PENALTY rule (its sets and
// strength) and its one TEMPLATE_GRAMMAR rule in each language and offers edit and delete only to a person who may change
// Decoding Rules. Both cards are drawn from the rule rows alone; a card that could not be read draws nothing.
// Deleting from either card asks about, and on failure names, that card's own rule.
// web_quvi agent-answer-text-rule-card 의 사본 — 앱의 문장은 web_quvi 의 properties 가 아니라 shared/messages.js 에 있다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';

const languages = { ko: MESSAGES.ko, en: MESSAGES.en };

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

useLanguage(languages.ko);
globalThis.window = globalThis;
globalThis.InfoTip = { html: text => `<span class="info-tip" data-tip="${text}"></span>` };
await import('../admin/shared/escape.js');
await import('../admin/shared/dom-utils.js');
const { answerTextCard, ruleText, CHARSETS, templateCard, templateRuleText, loadAnswerTextRule,
    bindAnswerTextCard, bindTemplateCard } =
    await import('../admin/agent/agent-answer-text-rule.js');

const rule = { id: 7, kind: 'CHARSET_PENALTY', enabled: true, params: { sets: 'HAN,CYRILLIC', strength: '10' } };

test('every set and the card have a sentence in every language', () => {
    for (const [code, messages] of Object.entries(languages)) {
        for (const s of CHARSETS) assert.ok(messages['agent.atr.set.' + s], `${code} agent.atr.set.${s}`);
        for (const key of ['agent.atr.title', 'agent.atr.hint', 'agent.atr.none', 'agent.atr.summary']) {
            assert.ok(messages[key], `${code} ${key}`);
        }
    }
});

test('the card says the sets and the strength, and offers edit and delete only to an editor', () => {
    useLanguage(languages.en);
    const state = { rule };
    assert.equal(ruleText(rule), 'All Han characters, Cyrillic · strength 10');
    const editor = answerTextCard(state, true);
    assert.ok(editor.includes('data-atr="edit"') && editor.includes('data-atr="remove"'));
    const reader = answerTextCard(state, false);
    assert.ok(!reader.includes('data-atr='));
    assert.ok(answerTextCard({ rule: null }, true).includes('No rule'));
    assert.equal(answerTextCard(null, true), '');
});

test('the template grammar card says its strength and offers edits only to an editor', () => {
    for (const messages of Object.values(languages)) {
        useLanguage(messages);
        for (const key of ['agent.tgr.title', 'agent.tgr.hint', 'agent.tgr.summary']) assert.ok(messages[key], key);
        const templateRule = { id: 8, kind: 'TEMPLATE_GRAMMAR', enabled: true, params: { strength: '10' } };
        assert.ok(templateRuleText(templateRule).includes('10'));
        assert.ok(templateCard({ templateRule }, true).includes('data-tgr="edit"'));
        assert.ok(!templateCard({ templateRule }, false).includes('data-tgr='));
    }
});

test('each card asks to delete its own rule and names it when the delete fails', async () => {
    const state = { rule, templateRule: { id: 8, kind: 'TEMPLATE_GRAMMAR', enabled: true, params: { strength: '10' } } };
    const consoleError = console.error;
    console.error = () => {};
    try {
        for (const messages of Object.values(languages)) {
            useLanguage(messages);
            for (const [bind, button, words] of [[bindAnswerTextCard, 'data-atr', 'agent.atr'], [bindTemplateCard, 'data-tgr', 'agent.tgr']]) {
                let asked;
                let press;
                let reloaded = false;
                globalThis.ConfirmDialog = { show: async message => { asked = message; return true; } };
                // 목록을 읽은 적이 없어 지우기는 실패한다 — 실패의 말까지 본다.
                const failed = new Promise(resolve => { globalThis.SemanticUtils = { showAlert: resolve }; });
                bind({ querySelector: selector => (selector === `[${button}="remove"]`
                    ? { addEventListener: (_, handler) => { press = handler; } } : null) }, state, null, () => { reloaded = true; });
                press();
                const said = await failed;
                assert.ok(messages[words + '.removeConfirm'] && messages[words + '.removeFailed'], words);
                assert.equal(asked, messages[words + '.removeConfirm']);
                assert.ok(said.startsWith(messages[words + '.removeFailed'] + ': '), said);
                assert.equal(reloaded, false);
            }
            assert.notEqual(messages['agent.atr.removeConfirm'], messages['agent.tgr.removeConfirm']);
        }
    } finally {
        console.error = consoleError;
        delete globalThis.ConfirmDialog;
        delete globalThis.SemanticUtils;
    }
});
