// Purpose: invariant — Eval Cases 화면이 끝내 갖지 않는 것(내보내기·콘솔 대화 화면에서 열기·질문 복사)은 markup 에도 없다 — 채팅으로 간
// 손잡이는 eval-chat-bound-handles 가 본다. 보는 손잡이(전역 설정·Eval Profile 목록·화면 결과 지우기)는 선다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { casesPage, evalCase, savedResult, settle } from './eval-cases-page.mjs';

const html = readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');
const { doc } = await casesPage({ roles: ['SYSTEM_ADMIN', 'SL_EDITOR'], tests: [evalCase(11, 1), evalCase(12, 2)],
    latest: [savedResult(11, 5)], profiles: [{ id: 'p1', name: 'p1', attributes: {} }], settings: { effortPresetEnabled: true } });

test('앱이 갖지 않는 손잡이는 markup 에도 없다 — 내보내기·콘솔 대화 화면에서 열기·질문 복사', () => {
    const screen = html.slice(html.indexOf('id="eval-content"'), html.indexOf('<!-- web_quvi version/versions.html'));
    assert.doesNotMatch(screen, /data-export-format|evalSendToQuvibotBtn|test__question-copy/);
    assert.equal(doc.querySelector('#evalListContainer .test__question-copy'), null);
});

test('보는 손잡이는 선다 — 전역 설정·Eval Profile 목록·화면 결과 지우기', () => {
    assert.ok(doc.getElementById('evalDefaultsBtn'));
    assert.ok(doc.getElementById('evalProfilesBtn'));
    assert.ok(doc.getElementById('evalClearResultsBtn'));
});

test('화면 결과 지우기는 그린 결과만 걷는다 — 저장된 결과를 다시 읽지 않는다', async () => {
    assert.match(doc.getElementById('eval-status-slot-11').innerHTML, /verdict\.pass/);
    doc.getElementById('evalClearResultsBtn').click();
    await settle();
    assert.equal(doc.getElementById('eval-status-slot-11').innerHTML, '');
});
