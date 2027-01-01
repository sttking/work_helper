// Purpose: refactor-safety — 탭이 쓰는 DB Source 는 entry 가 심은 값 그대로다. 탭 쪽 해소는 기본 소스를 따로 정하지 않아,
// 심긴 값이 없으면 서버의 current-connection 이 다른 소스를 답해도 null 을 준다(규칙이 둘로 갈리지 않는다).
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — current-connection 은 fetch 대신 호스트의 도구(ReadUniverses view sources 의
// 첫 소스)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { queryGuardTools, atAddress } from './query-guard-tools.mjs';

globalThis.window = globalThis;
atAddress('');
globalThis.document = { querySelector: () => null };
await queryGuardTools({ sources: [{ universeSourceId: 1, dbConnectionId: 9, label: 'warehouse' }] });

const { resolveDbConnectionId } = await import('../admin/query-guard/core/query-guard-connection.js');
const { setSelectedDbConnection } = await import('../admin/query-guard/core/query-guard-state.js');

test('심긴 소스가 없으면 current-connection 이 답해도 null 이다', async () => {
    assert.equal(await resolveDbConnectionId(), null);
});

test('entry 가 심은 소스를 그대로 준다 — current-connection 과 달라도', async () => {
    setSelectedDbConnection(3);
    assert.equal(await resolveDbConnectionId(), 3);
});
