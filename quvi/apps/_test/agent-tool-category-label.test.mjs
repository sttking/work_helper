// Purpose: invariant — Agent 화면의 tool 묶음 머리는 seed 의 category 를 그대로 보이지 않고, 고른 언어의 화면 문자열로 보인다.
// seed 가 적는 모든 category 와 화면이 기워 넣는 MCP·Other 에 언어마다 문장이 있어야 한다 — 없으면 그 머리만 영문으로 남는다.
// web_quvi agent-tool-category-label 의 사본 — 앱의 문장은 web_quvi 의 properties 가 아니라 shared/messages.js 에 있다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

import { MESSAGES } from '../admin/shared/messages.js';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');

const languages = { en: MESSAGES.en, ko: MESSAGES.ko };
const seedCategories = new Set(Array.from(read('../../quvi-data/src/main/resources/seed/tools.yaml')
    .matchAll(/^\s+category:\s*(.+?)\s*$/gm), m => m[1]));

globalThis.I18n = { t: key => key, has: () => false };
const { categoryLabel } = await import('../admin/agent/agent-wiring.js');

const useLanguage = messages => {
    globalThis.I18n = {
        t: key => messages[key] ?? key,
        has: key => Object.prototype.hasOwnProperty.call(messages, key)
    };
};

test('seed 가 적는 category 를 읽어 낸다', () => {
    assert.ok(seedCategories.has('Query'));
    assert.ok(seedCategories.has('Semantic Layer'));
});

test('모든 category 의 머리는 언어마다 화면 문자열에서 온다', () => {
    for (const [lang, messages] of Object.entries(languages)) {
        useLanguage(messages);
        for (const category of [...seedCategories, 'MCP', 'Other']) {
            const key = 'agent.toolCategory.' + category.replace(/\s+/g, '');
            assert.ok(Object.prototype.hasOwnProperty.call(messages, key), `${lang}: ${key}`);
            assert.equal(categoryLabel(category), messages[key], `${lang}: ${category}`);
        }
    }
});

test('한국어를 고르면 제품 어휘가 아닌 머리는 한국어로 선다', () => {
    useLanguage(languages.ko);
    assert.equal(categoryLabel('Query'), '질의');
    assert.equal(categoryLabel('Other'), '기타');
    assert.equal(categoryLabel('Semantic Layer'), 'Semantic Layer');
});

test('문장이 없는 category 는 받은 그대로 선다', () => {
    useLanguage(languages.ko);
    assert.equal(categoryLabel('Something New'), 'Something New');
});
