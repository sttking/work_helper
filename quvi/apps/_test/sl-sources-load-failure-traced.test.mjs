// Purpose: invariant — Universe 의 소스 목록을 못 읽으면 실패가 console 에 남고 기본값(빈 목록·미적재)으로 물러선다. 읽은 빈 목록과
// 읽지 못한 빈 목록은 다른 진단이다.
// web_quvi src/test/js/sl-sources-load-failure-traced.test.mjs 에서 옮김(경로만) — 가져오기 창 줄은 뺐다(가져오기는 채팅으로 가 앱에
// 없다).
import { test } from 'node:test';
import assert from 'node:assert/strict';

globalThis.window = globalThis;
globalThis.I18n = { t: (k) => k };
// 앱의 아이콘 모듈은 실릴 때 문서의 version 아이콘 자리를 채운다 — 빈 문서로 둔다.
globalThis.document = { documentElement: { classList: { contains: () => false } }, readyState: 'complete', querySelectorAll: () => [] };
globalThis.SemanticUtils = { showAlert() {} };

const { SourceRegistry } = await import('../admin/core/sl-sources.js');
const { SemanticLayerAPI } = await import('../admin/core/sl-api.js');

async function loadWith(read) {
    SemanticLayerAPI.getUniverseSources = read;
    const warned = [];
    const original = console.warn;
    console.warn = (...args) => warned.push(args);
    try {
        await SourceRegistry.load(1);
    } finally {
        console.warn = original;
    }
    return warned;
}

test('목록 읽기가 실패하면 원인이 console 에 남고 기본값(빈 목록·미적재)으로 물러선다', async () => {
    const cause = new Error('502');
    const warned = await loadWith(() => Promise.reject(cause));
    assert.equal(warned.length, 1);
    assert.match(String(warned[0][0]), /SourceRegistry/);
    assert.equal(warned[0][1], cause);
    assert.equal(SourceRegistry.isLoaded(), false);
    assert.equal(SourceRegistry.isMultiSource(), false);
    assert.equal(SourceRegistry.labelOfBinding(1), '');
});
