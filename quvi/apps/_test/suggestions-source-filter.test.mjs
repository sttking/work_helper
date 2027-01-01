// Purpose: invariant — Suggestions 화면의 출처 거르기는 큐가 아는 모든 출처를 고를 수 있게 세운다. 하나라도 빠지면 그 출처의
// Suggestion 만 좁혀 볼 수 없고, 주소의 그 출처는 "전체" 로 떨어지며, 출처 칸의 수가 전체에 맞지 않는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 화면은 앱의 사본, 문장은 앱의 messages.js 다.
// Rule: SG-C2
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { MESSAGES } from '../admin/shared/messages.js';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');

const queueSources = /enum Source \{([^}]*)\}/
    .exec(read('../../quvi-data/src/main/java/com/daquv/quvi/dto/suggestion/Suggestion.java'))[1]
    .split(',').map(s => s.trim()).filter(Boolean);
const screenSources = /const SOURCES = \[([^\]]*)\]/
    .exec(read('../admin/operations/suggestions.js'))[1]
    .split(',').map(s => s.trim().replace(/^'|'$/g, '')).filter(Boolean);

test('큐의 출처를 읽어 낸다', () => {
    assert.ok(queueSources.includes('PROSPECTOR'));
    assert.ok(queueSources.includes('QUVI_BOT'));
});

test('큐가 아는 모든 출처가 화면의 출처 거르기에 선다', () => {
    assert.deepEqual([...screenSources].sort(), [...queueSources].sort());
});

test('출처 거르기의 칸마다 언어별 이름이 있다', () => {
    for (const [lang, messages] of Object.entries(MESSAGES)) {
        for (const source of ['ALL', ...screenSources]) {
            const key = 'suggestions.seg.source.' + source;
            assert.ok(Object.prototype.hasOwnProperty.call(messages, key), `${lang}: ${key}`);
        }
    }
});

// 빈 큐의 안내는 출처마다 무엇을 남기는지 한 줄을 세운다 — 문장이 없으면 그 출처는 키 이름으로 보인다.
test('빈 큐 안내의 출처마다 언어별 설명이 있다', () => {
    for (const [lang, messages] of Object.entries(MESSAGES)) {
        for (const source of screenSources) {
            const key = 'suggestions.guide.source.' + source;
            assert.ok(Object.prototype.hasOwnProperty.call(messages, key), `${lang}: ${key}`);
        }
    }
});
