// Purpose: incident — 2026-10-29 (#2551) Pool 탭 일괄 demote/requeue 에서 일부가 실패하면 토스트가 "N건 실패"만 말해,
// 서버가 준 사유와 실패한 id 가 버려졌다. 선택은 비워지고 목록은 다시 읽히므로 운영자가 어느 SQL 이 왜 실패했는지 찾을 수 없었다.
// 실패한 id 와 첫 사유가 토스트에 실리고 전체 목록이 콘솔에 남아야 한다.
// Pool 탭이 아닌 채로 돌려 목록 재조회(DOM 가득한 화면)를 건너뛴다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — requeue 는 fetch 대신 호스트의 도구(EditResources op requeue)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, refuse, atAddress, domUtils } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<span id="poolPicked"></span><div id="poolBulk"></div>';
globalThis.document = doc;
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
// web_quvi 는 Bench 탭으로 돌렸다 — 앱에는 Bench 가 없어(그 주소는 Pool) Verdict Log 탭으로 돌린다.
atAddress('?tab=log');
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };
globalThis.DOMUtils = domUtils();
const alerts = [];
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push({ msg, type }) };
globalThis.ConfirmDialog = { show: async () => true };

const failing = { 12: 'only BLOCKED can be requeued', 14: 'server error' };
// web_quvi 의 409 와 그 본문의 message 는 도구의 거절과 그 말이다.
await queryGuardTools({ ops: {
    requeue: (values, id) => { if (failing[id]) throw refuse(failing[id]); return null; },
} });

const { setSelectedDbConnection } = await import('../admin/query-guard/core/query-guard-state.js');
setSelectedDbConnection(7);
const { selected } = await import('../admin/query-guard/pool/pool-state.js');
const { runBulk } = await import('../admin/query-guard/pool/sql-actions.js');

test('일괄 requeue 에서 일부가 실패하면 토스트에 실패 id 와 첫 사유가 실리고 전체 목록이 콘솔에 남는다', async () => {
    [11, 12, 13, 14].forEach(id => selected.add(id));
    const warnings = [];
    const origWarn = console.warn;
    console.warn = (...args) => warnings.push(args);
    try {
        await runBulk('requeue');
    } finally {
        console.warn = origWarn;
    }
    const toast = alerts[alerts.length - 1];
    assert.equal(toast.type, 'info');
    assert.ok(toast.msg.includes('query_guard.pool.requeue.bulkDone|2'), toast.msg);
    assert.ok(toast.msg.includes('query_guard.pool.bulk.failedCount|2|12, #14|only BLOCKED can be requeued'), toast.msg);
    assert.equal(warnings.length, 1);
    assert.deepEqual(warnings[0][1].map(f => f.id), [12, 14]);
    assert.deepEqual(warnings[0][1].map(f => f.message), ['only BLOCKED can be requeued', 'server error']);
});
