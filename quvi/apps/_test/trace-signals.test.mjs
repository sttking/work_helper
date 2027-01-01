// Purpose: refactor-safety — web_quvi TraceSignalsTest, moved with the screen: the list's not-run badge names the node by the
// name the detail shows beside its row and keeps the name the Agent screen raises it by (LABEL) and the reason in its title —
// a node that did not run has no row in the detail, so its run-record name finds nothing. The still-active badge uses the
// detail's node name (sqlAgent). Unknown codes stand as they are.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { tracePage } from './trace-page.mjs';

await tracePage('/admin/trace');
const { TraceSignals } = await import('../admin/trace/trace-dto.js');
const { useLanguage } = await import('../admin/shared/i18n.js');

test('안 돎 배지는 node 의 보이는 이름과 까닭을 적는다', () => {
    useLanguage('ko');
    const badge = TraceSignals.badges(['not_run:LABEL'])[0];
    assert.equal(TraceSignals.label(badge), '실행 안 됨: Column Label 붙이기');
    assert.equal(badge.name, 'Column Label 붙이기');
    assert.equal(badge.title, 'LABEL Node 는 켜져 있었지만 돌지 않았고, 까닭이 기록되지 않았습니다.');
    assert.equal(badge.modifier, 'status-badge--warning');
});

test('보이는 이름이 없는 node 는 Agent 화면의 이름으로 적는다', () => {
    useLanguage('ko');
    assert.equal(TraceSignals.label(TraceSignals.badges(['not_run:NEW_NODE'])[0]), '실행 안 됨: NEW_NODE');
});

test('실행 중 배지는 상세와 같은 node 이름을 쓴다', () => {
    useLanguage('en');
    const badges = TraceSignals.badges(['not_run:SCHEMA_LINKING', 'active:sqlAgent']);
    assert.deepEqual(badges.map(TraceSignals.label), ['Not run: Schema Linking', 'Still active: sqlAgent']);
    assert.equal(badges[1].title, null);
    assert.equal(badges[1].modifier, 'status-badge--error');
    useLanguage('ko');
});

test('코드마다 색이 정해지고, 빈 코드는 빠지고, 모르는 코드는 원문 그대로 중립 배지다', () => {
    useLanguage('ko');
    const badges = TraceSignals.badges(['no_data', 'edited', 'retry:2', 'blocked', 'error_answer', '', null, 'new_signal']);
    assert.deepEqual(badges.map(b => [TraceSignals.label(b), b.modifier]), [
        ['0행', 'status-badge--warning'],
        ['사용자가 답을 고침', 'status-badge--error'],
        ['재시도 ×2', 'status-badge--warning'],
        ['차단됨', 'status-badge--warning'],
        ['오류 답변', 'status-badge--error'],
        ['new_signal', 'status-badge--neutral']
    ]);
});
