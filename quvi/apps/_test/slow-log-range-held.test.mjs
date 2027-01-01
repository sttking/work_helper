// Purpose: invariant — Slow Log 은 보이는 범위를 소스마다 지금 ring 에 든 로그 이벤트 수로 말하고, 설정의 건수 상한을
// 범위로 말하지 않는다. ring 은 글자 수 상한이 먼저 차면 건수 상한보다 훨씬 적게 들고 있어, 상한을 적으면 짧은 목록이
// "최근 N건 중 느린 것 없음"으로 읽힌다. web_quvi 의 같은 시험 — 문장은 앱이 실은 사본(messages.js)이다.
// Rule: OBS-I8, OBS-I11
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';

function useCatalog(lang) {
    const messages = MESSAGES[lang];
    globalThis.I18n = {
        t: (key, ...args) => messages[key].replace(/\{(\d+)\}/g, (m, i) => String(args[Number(i)]))
    };
}

const { heldText } = await import('../admin/observability/slow-range.js');

// 글자 수 상한에 먼저 닿아 480건만 든 quvi ring 과, push 가 닿지 않아 빈 web_quvi ring.
const SOURCES = [
    { name: 'quvi', transport: 'SELF', lines: 480 },
    { name: 'web_quvi', transport: 'PUSH', lines: 0 }
];

for (const lang of ['ko', 'en']) {
    test(lang + ': 범위 안내는 소스마다 지금 든 이벤트 수를 말한다', () => {
        useCatalog(lang);
        const note = I18n.t('observability.slowLog.note', heldText(SOURCES));

        assert.match(note, /quvi\D+480/);
        assert.match(note, /web_quvi\D+0/);
        assert.doesNotMatch(note, /5000|5,000/);
        assert.doesNotMatch(note, /\{\d\}/);
    });
}

test('소스가 없으면 범위 조각도 비어 있다', () => {
    useCatalog('en');
    assert.equal(heldText([]), '');
    assert.equal(heldText(undefined), '');
});
