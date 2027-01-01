// web_quvi src/test/js/sql-exec-and-trace-id-copy-over-http.test.mjs 의 Trace 몫을 옮긴 것 — 앱의 발화 상세 머리의 ID 단추와 SQL 칸의
// [복사] 를 본다(Eval Case 실행문의 [복사] 몫은 Eval 화면의 것이라 여기서 보지 않는다).
// Purpose: incident — 2026-11-30 (#8570): 평문 HTTP 배포(navigator.clipboard 없음)에서 Trace 발화 상세 머리의 workflow ID 단추가 아무
// 일도 하지 않아, 사람은 복사된 줄 알고 옛 클립보드 내용을 붙여 넣었다. 복사는 clipboard API 가 없거나 거절하면(앱의 frame 은
// sandbox 라 거절될 수 있다) execCommand 로 한 번 더 하고, 그것도 실패하면 실패 toast 를 띄운다 — 복사됨을 보이지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { alerts } from './trace-page.mjs';
import { openDetail, wire, node, attempts } from './trace-detail-page.mjs';

const doc = globalThis.document;
const copied = [];
let execOk = true;
Object.getPrototypeOf(doc.createElement('textarea')).select = function () { copied.push(this.value); };
doc.execCommand = () => execOk;
const tick = async () => { for (let i = 0; i < 5; i++) await new Promise(r => setTimeout(r, 0)); };

function clipboard(api) {
    Object.defineProperty(globalThis, 'navigator', { value: api ? { clipboard: api } : {}, configurable: true, writable: true });
}

const { root } = await openDetail({ workflow: wire({ nodes: [node('n-1', 'sqlAgent', 0, 500)],
    sqlAttempts: attempts({ sql: 'SELECT cnt\nFROM t', execTimeMs: 10, rowCount: 1, endedAt: 400 }), profile: '{}',
    reading: { discardedCallIds: [], attempts: [{ index: 1, nodeId: 'n-1', receivedItem: null }], failedAt: null, subRunOwners: {}, answerItem: null } }, 500) });
const idButton = () => root.querySelector('.hd-title__id');

test('clipboard API 가 없어도 execCommand 로 복사하고 복사됨 toast 를 띄운다', async () => {
    clipboard(null);
    alerts.length = 0;
    copied.length = 0;
    execOk = true;
    await idButton().click();
    await tick();
    assert.deepEqual(copied, ['wf-1']);
    assert.deepEqual(alerts, [['success', '복사했습니다']]);
});

test('clipboard API 가 거절해도(sandbox) execCommand 로 한 번 더 한다', async () => {
    const written = [];
    clipboard({ writeText: text => { written.push(text); return Promise.reject(new Error('NotAllowedError')); } });
    alerts.length = 0;
    copied.length = 0;
    await idButton().click();
    await tick();
    assert.deepEqual(written, ['wf-1']);
    assert.deepEqual(copied, ['wf-1']);
    assert.deepEqual(alerts, [['success', '복사했습니다']]);
});

test('둘 다 실패하면 실패 toast 를 띄우고 복사됨을 보이지 않는다', async () => {
    clipboard(null);
    alerts.length = 0;
    execOk = false;
    await idButton().click();
    await tick();
    assert.deepEqual(alerts.map(a => a[0]), ['error']);
    assert.match(alerts[0][1], /복사하지 못했습니다/);
});

test('SQL 칸 위 [sql · 복사] 머리줄은 그 칸의 글을 줄바꿈째 복사한다', async () => {
    clipboard(null);
    copied.length = 0;
    execOk = true;
    const pane = root.querySelector('[data-pane="n0"]');
    const bar = pane.querySelector('.code-copy-bar');
    assert.ok(bar, pane.innerHTML);
    assert.equal(bar.querySelector('.code-copy-bar__lang').textContent, 'sql');
    assert.equal(bar.nextElementSibling.getAttribute('class').split(' ')[0], 'hd-sql-block');
    await bar.querySelector('.code-copy-bar__btn').click();
    await tick();
    assert.deepEqual(copied, ['SELECT cnt\nFROM t']);
});
