// Purpose: incident — 2026-11-27 Suggestions 화면이 남긴 시각을 9시간 늦게 보였다(15:32 에 남은 제안이 다음 날 00:32). 서버는
// offset 없는 서버 벽시계로 시각을 주는데 화면이 그 값을 UTC 로 읽고 다시 한국 시간으로 바꿨다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 목록은 ListSuggestions 의 view list 가 읽고, 시각은 앱의 TimeText 가 적는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { suggestionsPage, reads, openAt, page, NO_COUNTS } from './suggestions-page.mjs';

// 서버 시각(zone 없음)은 KST 로 읽힌다 — KST PC 에서 보는 글자를 단언한다.
process.env.TZ = 'Asia/Seoul';

const FORMAT = { 'common.format.date': 'yyyy. MM. dd.', 'common.format.monthDay': 'MM. dd.' };

reads(name => name === 'CountSuggestions' ? NO_COUNTS
    : page([{ id: 's-1', status: 'PENDING', kind: 'EVAL_CASE', action: 'ADD', source: 'PROSPECTOR',
        tool: 'SuggestAddEvalCase', place: 'monthly orders', reason: 'r', signals: [],
        createdAt: '2026-11-27T15:32:59.240469973' }]));

const { doc, Suggestions } = await suggestionsPage();
globalThis.I18n = { t: (key, ...args) => FORMAT[key] ?? [key, ...args].join(' '), has: () => false, lang: 'ko' };

test('목록의 남긴 시각은 서버가 준 벽시계 그대로다', async () => {
    await openAt(Suggestions, '/admin/suggestions');

    const when = doc.querySelectorAll('.sugg__line2').map(el => el.textContent).find(t => /15:32/.test(t));
    assert.ok(when, '남긴 시각이 그려져야 한다');
    assert.match(when, /11\. 27\. 15:32$/);
});
