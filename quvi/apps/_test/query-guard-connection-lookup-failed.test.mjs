// Purpose: refactor-safety — 기본 DB Source 조회가 실패해 소스를 못 고른 화면은 "DB 연결이 설정되지 않음"이 아니라
// "조회 실패"를 알린다. 조회가 성공했는데 고를 소스가 없을 때만 미매핑 안내가 나간다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 고를 소스가 없는 자리는 fetch 도 도구도 부르지 않아 호스트 없이 돈다. web_quvi 는
// 그 안내를 Bench 의 임계 줄·연결 확인으로 쟀다 — 앱에는 Bench 가 없어 모든 탭이 같이 쓰는 안내(noConnectionMessage)를 잰다.
import { test } from 'node:test';
import assert from 'node:assert/strict';

const nodes = {};
function node(id) {
    if (!nodes[id]) nodes[id] = { id, value: '', textContent: '' };
    return nodes[id];
}
globalThis.window = globalThis;
globalThis.document = { getElementById: node, querySelector: () => null, querySelectorAll: () => [] };
globalThis.I18n = { t: (k, ...a) => [k, ...a].join('|') };
const alerts = [];
globalThis.SemanticUtils = { showAlert: (msg, type) => alerts.push([msg, type]) };

const { setSelectedDbConnection } =
    await import('../admin/query-guard/core/query-guard-state.js');
const { markConnectionLookupFailed, resolveDbConnectionId, noConnectionMessage } =
    await import('../admin/query-guard/core/query-guard-connection.js');

function reset(lookupFailed) {
    setSelectedDbConnection(null);
    markConnectionLookupFailed(lookupFailed);
    alerts.length = 0;
}

test('조회가 실패해 소스가 없으면 조회 실패를 알린다', async () => {
    reset(true);
    assert.equal(await resolveDbConnectionId(), null);
    assert.equal(noConnectionMessage('query_guard.common.noConnection'), 'query_guard.common.connectionLookupFailed');
});

test('조회는 됐는데 소스가 없으면 미매핑 안내 그대로다', async () => {
    reset(false);
    assert.equal(await resolveDbConnectionId(), null);
    assert.equal(noConnectionMessage('query_guard.common.noConnection'), 'query_guard.common.noConnection');
});
