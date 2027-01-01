// Purpose: incident — 2026-12-22 (#11615) 유사도 검색에서 임계 슬라이더를 시험값으로 옮긴 뒤 [검색]을 다시 누르거나 상위 K 를 바꾸면
// 판정은 저장값으로 돌아가는데 슬라이더와 상태 줄은 시험값 그대로였다. 두 손잡이는 슬라이더의 시험값으로 판정하고, 저장값으로
// 되돌리기·저장·다른 화면에서 실어 온 SQL 의 검색은 저장값으로 판정한다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { queryGuardTools, atAddress, domUtils } from './query-guard-tools.mjs';

const doc = new MiniDocument();
doc.body.innerHTML = '<textarea id="probe-sql"></textarea><select id="probe-k"><option value="5" selected>5</option></select>'
    + '<button id="probe-search"></button><button id="probe-clear"></button>'
    + '<input type="range" id="probe-threshold"><output id="probe-threshold-value"></output><input type="number" id="probe-min-pool">'
    + '<span id="probe-op-state"></span><button id="probe-threshold-reset"></button><button id="probe-op-clear"></button>'
    + '<button id="probe-op-save"></button><div id="probe-idle"></div>'
    + '<div id="probe-result"><div id="probe-verdict"></div><table><tbody id="probe-neighbors-tbody"></tbody></table></div>';
globalThis.document = doc;
globalThis.window = globalThis;
const windowListeners = {};
globalThis.addEventListener = (type, fn) => { windowListeners[type] = fn; };
atAddress('?tab=probe');
globalThis.I18n = { t: (key, ...args) => [key, ...args].join('|'), lang: 'ko' };
globalThis.DOMUtils = domUtils();
globalThis.SemanticUtils = { showAlert() {} };
globalThis.ConfirmDialog = { show: async () => true };
globalThis.ICONS = { eye: '' };

let stored = 0.5;
const judged = [];
const setting = () => ({ dbConnectionId: 1, similarityBlockThreshold: stored, minSafePoolSize: 1,
    similarityBlockThresholdOverridden: true, minSafePoolSizeOverridden: false });
const host = await queryGuardTools({ ops: {
    update: values => { stored = values.similarityBlockThreshold; return setting(); },
}, views: {
    '': () => ({ value: [setting()] }),
    similarity: filters => {
        judged.push(filters.threshold ?? null);
        return { verdict: 'PASS', threshold: filters.threshold ?? stored, thresholdOverridden: filters.threshold != null,
            topScore: 0.9, modelVersion: 'm1', safePoolSize: 3, minSafePoolSize: 1, neighbors: [] };
    },
} });

const { setSelectedDbConnection } = await import('../admin/query-guard/core/query-guard-state.js');
setSelectedDbConnection(1);
const { showProbe } = await import('../admin/query-guard/tabs/tab-pool.js');
const el = id => doc.getElementById(id);

const fire = async (id, type) => {
    doc.dispatch(type, el(id));
    await host.settle();
};
const verdict = () => el('probe-verdict').textContent;

/** 저장값 0.50 에서 한 번 검색한 뒤 슬라이더를 0.70 으로 옮긴 자리. */
async function movedToTrial() {
    stored = 0.5;
    showProbe();
    await host.settle();
    el('probe-sql').value = 'select 1';
    await fire('probe-search', 'click');
    el('probe-threshold').value = '0.7';
    await fire('probe-threshold', 'input');
    await fire('probe-threshold', 'change');
    assert.equal(judged.at(-1), 0.7);
    assert.equal(el('probe-op-state').textContent, 'query_guard.pool.op.trial');
    judged.length = 0;
}

test('시험값으로 옮긴 뒤 [검색]을 다시 눌러도 시험값으로 판정한다', async () => {
    await movedToTrial();
    await fire('probe-search', 'click');
    assert.deepEqual(judged, [0.7]);
    assert.match(verdict(), /\|0\.70/);
    assert.match(verdict(), /trialNotSaved/);
});

test('시험값으로 옮긴 뒤 상위 K 를 바꿔도 시험값으로 판정한다', async () => {
    await movedToTrial();
    await fire('probe-k', 'change');
    assert.deepEqual(judged, [0.7]);
});

test('슬라이더가 저장값이면 임계를 싣지 않는다', async () => {
    await movedToTrial();
    el('probe-threshold').value = '0.5';
    await fire('probe-search', 'click');
    assert.deepEqual(judged, [null]);
    assert.doesNotMatch(verdict(), /trialNotSaved/);
});

test('저장값으로 되돌리면 저장값으로 판정한다', async () => {
    await movedToTrial();
    await fire('probe-threshold-reset', 'click');
    assert.deepEqual(judged, [null]);
    assert.equal(el('probe-threshold-value').textContent, '0.50');
});

test('저장하면 방금 저장한 값으로 판정하고 시험값 표시가 걷힌다', async () => {
    await movedToTrial();
    await fire('probe-op-save', 'click');
    assert.equal(stored, 0.7);
    assert.deepEqual(judged, [null]);
    assert.match(verdict(), /\|0\.70/);
    assert.doesNotMatch(verdict(), /trialNotSaved/);
});

// 탭이 열리며 슬라이더가 저장값으로 되맞춰지는 중이다 — 그 전 시험값으로 판정하면 되맞춘 슬라이더와 어긋난다.
test('다른 화면에서 실어 온 SQL 은 저장값으로 판정한다', async () => {
    await movedToTrial();
    showProbe();
    windowListeners['query-guard:probe']({ detail: { sql: 'select 2' } });
    await host.settle();
    assert.deepEqual(judged, [null]);
    assert.equal(el('probe-threshold-value').textContent, '0.50');
});
