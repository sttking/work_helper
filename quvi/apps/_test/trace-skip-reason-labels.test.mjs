// web_quvi i18n/TraceSkipReasonLabelsTest 를 옮긴 것 — 앱의 문장(shared/messages.js)을 본다.
// Purpose: invariant — every skip reason of the execution record, current or retired, has a label in both of the app's languages,
// so the workflow detail never shows the wire string. Recorded values do not change, so an old record's retired reason must still
// read as a label.
// Rule: TR-I10
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MESSAGES } from '../admin/shared/messages.js';

// quvi-data 의 NodeSkipReason 은 이 앱이 못 읽고, 은퇴한 값은 거기서 이미 지워졌다 — 그래서 목록을 여기 적는다(web_quvi 와 같은 목록).
const CURRENT = ['resume', 'unavailable', 'no_data', 'no_execution', 're_question', 'error_answer', 'orchestrated', 'not_asked', 'not_reached'];
const RETIRED = ['dry_run', 'on_topic', 'off_topic', 'cancelled', 'has_data', 'all_failed', 'not_with_response'];

test('모든 건너뜀 사유에 두 언어의 표기가 있다', () => {
    for (const lang of ['ko', 'en']) {
        for (const reason of [...CURRENT, ...RETIRED]) {
            const label = MESSAGES[lang]['trace.run.skip.' + reason];
            assert.ok(label && label.trim(), lang + ' ' + reason);
        }
    }
});
