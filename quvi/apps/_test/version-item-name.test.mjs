// Purpose: refactor-safety — Resources·Users Version 의 고정 이름 항목(Tool Policy 기본값·IdP 역할 매핑·명단 시트)은 화면 언어의
// 문자열로 그려지고, 이미 한국어 label 로 저장된 행도 영어 화면에서 영어로 보인다. 그 문자열은 앱 문구(shared/messages.js)의
// en·ko 양쪽에 있다.
// web_quvi src/test/js/version-item-name.test.mjs 에서 옮김 — 문구는 web_quvi resources_version_*.properties 대신 앱이 실은 사본에서 읽는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { itemName } from '../admin/operations/version-item-name.js';
import { MESSAGES } from '../admin/shared/messages.js';

function catalog(lang) {
    return new Map(Object.entries(MESSAGES[lang]).filter(([k]) => k.startsWith('resources_version.')));
}

const en = catalog('en');
const i18nEn = { has: k => en.has(k), t: k => en.get(k) };
const HANGUL = /[가-힣]/;

test('저장된 한국어 label 의 고정 이름 항목이 영어 화면에서 영어로 보인다', () => {
    for (const item of [
        { key: 'tool-default', label: 'Tool Policy · 기본값' },
        { key: 'idp-role-mapping', label: 'IdP 역할 매핑' },
        { key: 'guardrail-mode:12', label: 'Guardrail · Universe #12 · 모드' },
        { key: 'roster:1760400000000', label: '명단 시트' }
    ]) {
        const name = itemName(item, i18nEn);
        assert.ok(name && !HANGUL.test(name), `${item.key} → ${name}`);
    }
});

test('고정 이름이 아닌 항목은 저장된 label 을, label 이 없으면 key 를 그린다', () => {
    assert.equal(itemName({ key: 'tool:ExecuteSql', label: 'ExecuteSql' }, i18nEn), 'ExecuteSql');
    assert.equal(itemName({ key: 'db:7', label: null }, i18nEn), 'db:7');
});

test('앱 문구의 resources_version 영어와 한국어 key 집합이 같다', () => {
    assert.deepEqual([...en.keys()].sort(), [...catalog('ko').keys()].sort());
});
