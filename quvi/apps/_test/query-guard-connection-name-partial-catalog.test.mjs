// Purpose: invariant — 카탈로그 첫 페이지에 다 들지 않은 배포에서는 첫 페이지에 없는 id 를 「읽을 수 없는 DB Source」라 단정하지
// 않는다. 뒤 페이지의 그 DB Source 는 이 사람이 읽을 수 있을 수 있으므로 번호(db=N)로 degrade 한다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 카탈로그는 fetch 대신 호스트의 도구(ReadUniverses view dbSources)가 답한다.
// 그 view 는 이 사람이 읽는 DB Source 를 한 번에 다 주므로(끝 page) 「첫 페이지만 받은」 카탈로그는 앱에서 생기지 않는다 — 다 모르는
// 채로 남는 길은 카탈로그 읽기의 실패 하나라, 번호로 degrade 하는 시험은 그 길로 옮겼고 다 받은 카탈로그의 단정을 따로 잠근다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { queryGuardTools } from './query-guard-tools.mjs';

globalThis.window = globalThis;
globalThis.I18n = { t: (k, ...a) => [k, ...a].join('|') };
let catalogUp = true;
const host = await queryGuardTools({ catalog: [{ dbSourceId: 1, label: 'pg://a/sales', dbType: 'POSTGRESQL' }] });
const catalogAnswer = host.tools.ReadUniverses;
host.tools.ReadUniverses = (a) => (catalogUp ? catalogAnswer(a) : host.toolError('HTTP 502'));

const { loadConnectionLabels, connectionName, connectionOutOfView } =
    await import('../admin/query-guard/core/query-guard-connection.js');
await loadConnectionLabels();

test('첫 페이지에 있는 DB Source 는 라벨로 부른다', () => {
    assert.equal(connectionName(1), 'pg://a/sales');
    assert.equal(connectionOutOfView(1), false);
    assert.deepEqual(host.calls.filter(c => c.name === 'ReadUniverses').map(c => c.arguments), [{ view: 'dbSources' }]);
});

test('카탈로그는 한 번에 다 오므로 없는 id 는 읽을 수 없는 DB Source 라 부른다', () => {
    assert.equal(connectionName(150), 'query_guard.common.dbSourceOutOfView');
    assert.equal(connectionOutOfView(150), true);
});

test('카탈로그가 첫 페이지에 다 들지 않으면 없는 id 는 번호로 부르고 읽을 수 없다고 하지 않는다', async () => {
    // 앱에서 다 모르는 채로 남는 것은 읽기가 거절된 때다 — 캐시가 없는 새 모듈로 다시 읽는다.
    catalogUp = false;
    const fresh = await import('../admin/query-guard/core/query-guard-connection.js?catalog-refused');
    await fresh.loadConnectionLabels();
    assert.equal(fresh.connectionName(1), 'db=1');
    assert.equal(fresh.connectionName(150), 'db=150');
    assert.equal(fresh.connectionOutOfView(150), false);
});
