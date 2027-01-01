// Purpose: invariant — 유사도 검색 프로브의 재판정이 겹쳐도 화면은 마지막에 건 요청의 판정만 보인다. 늦게 온 옛 응답은
// 지금 슬라이더와 다른 차단 기준의 판정을 덮지 못하고, Clear·연결 전환 뒤에 온 응답은 비운 결과를 되살리지 못한다.
// web_quvi src/test/js 의 같은 이름 시험을 옮긴 것 — 검색은 fetch 대신 호스트의 도구(ReadResources view similarity)가 답한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import './mini-dom.mjs'; // window.Loading 전역
import { queryGuardTools, refuse, atAddress } from './query-guard-tools.mjs';

const nodes = {};
function node(id) {
    if (!nodes[id]) nodes[id] = { id, value: '', innerHTML: '', textContent: '', hidden: false, focus() {} };
    return nodes[id];
}
globalThis.window = globalThis;
globalThis.addEventListener = () => {};
atAddress('');
globalThis.document = { getElementById: node, querySelector: () => null, querySelectorAll: () => [] };
globalThis.I18n = { t: (k, ...a) => [k, ...a].join('|'), lang: 'ko' };
globalThis.DOMUtils = { escapeHtml: (s) => String(s) };
globalThis.SemanticUtils = { showAlert: () => {} };
globalThis.ICONS = { eye: '' };

// 검색 응답을 테스트가 원하는 순서로 풀어 준다.
let pending = [];
await queryGuardTools({ views: {
    similarity: (filters) => new Promise((resolve, reject) => {
        pending.push({
            threshold: filters.threshold,
            reply: () => resolve({
                verdict: 'PASS', threshold: filters.threshold ?? 0.5, topScore: 0.9, thresholdOverridden: filters.threshold != null,
                modelVersion: 'm1', safePoolSize: 3, minSafePoolSize: 1, neighbors: [],
            }),
            fail: () => reject(refuse('boom')),
        });
    }),
} });

const { setSelectedDbConnection } =
    await import('../admin/query-guard/core/query-guard-state.js');
const { runProbeSearch, hasProbe, clearProbe } =
    await import('../admin/query-guard/pool/probe.js');
setSelectedDbConnection(1);

// 요청이 호스트의 port 를 건너 도구에 닿기까지 몇 바퀴가 걸린다 — 건 수만큼 닿을 때까지 기다린다.
const settle = async () => {
    const before = pending.length;
    for (let i = 0; i < 200 && pending.length === before; i++) await new Promise((r) => setTimeout(r, 0));
};

function reset() {
    clearProbe();
    pending = [];
    node('probe-sql').value = 'select 1';
    node('probe-k').value = '5';
    node('probe-verdict').innerHTML = '';
}

test('늦게 온 옛 차단 기준의 판정이 새 차단 기준의 판정을 덮지 않는다', async () => {
    reset();
    const older = runProbeSearch(0.3);
    await settle();
    const newer = runProbeSearch(0.7);
    await settle();
    pending[1].reply();
    await newer;
    pending[0].reply();
    await older;
    assert.match(node('probe-verdict').innerHTML, /0\.70/);
    assert.doesNotMatch(node('probe-verdict').innerHTML, /0\.30/);
});

test('늦게 온 옛 요청의 실패가 새 판정을 지우지 않는다', async () => {
    reset();
    const older = runProbeSearch(0.3);
    await settle();
    const newer = runProbeSearch(0.7);
    await settle();
    pending[1].reply();
    await newer;
    pending[0].fail();
    await older;
    assert.match(node('probe-verdict').innerHTML, /0\.70/);
    assert.doesNotMatch(node('probe-verdict').innerHTML, /searchFailed/);
});

test('Clear 뒤에 온 응답은 비운 결과를 되살리지 않는다', async () => {
    reset();
    const search = runProbeSearch();
    await settle();
    clearProbe();
    node('probe-verdict').innerHTML = '';
    pending[0].reply();
    await search;
    assert.equal(hasProbe(), false);
    assert.equal(node('probe-verdict').innerHTML, '');
});
