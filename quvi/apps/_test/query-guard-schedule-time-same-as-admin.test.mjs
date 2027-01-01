// Purpose: incident — 2026-12-07(#9424): Query Guard 의 시각은 toLocaleString(24시간제·0 채움 없음)으로 적혀 같은 사건을 다른 화면에서
// 맞대 볼 때 꼴을 바꿔 읽어야 했다. Query Guard 의 날짜·시각도 TimeText 의 꼴(오늘이면 시각만, 그 밖에는 연도부터 0 채움)로 적는다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 날짜 꼴은 web_quvi 의 common_ko.properties 대신 앱의 문장(shared/messages.js 의 ko)에서
// 읽고, TimeText·QuviServerTime 은 web_quvi mini-dom 대신 앱의 server-time.js·time-text.js 가 세운다. 조회가 없어 도구가 답할 것이 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { timeText } from './query-guard-tools.mjs';
import { MESSAGES } from '../admin/shared/messages.js';

// 서버 시각(zone 없음)은 KST 로 읽힌다 — KST PC 에서 보는 글자를 단언한다.
process.env.TZ = 'Asia/Seoul';

const bundle = Object.fromEntries(Object.entries(MESSAGES.ko).filter(([key]) => key.startsWith('common.format.')));
globalThis.window = globalThis;
globalThis.I18n = { t: key => bundle[key] ?? key, lang: 'ko' };
globalThis.DOMUtils = { escapeHtml: s => String(s) };
await timeText();
const { fmtDateTime } = await import('../admin/query-guard/core/query-guard-helpers.js');

test('지난해의 시각은 연도부터 0 을 채워 24시간제로 적는다', () => {
    assert.equal(fmtDateTime('2020-03-04T05:06:07'), '2020. 03. 04. 05:06:07');
    assert.equal(fmtDateTime('2020-03-04T17:06:07'), TimeText.text('2020-03-04T17:06:07'));
});

test('빈 값은 줄표다', () => {
    assert.equal(fmtDateTime(null), '—');
});
