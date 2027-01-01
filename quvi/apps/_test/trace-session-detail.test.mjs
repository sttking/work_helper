// Purpose: invariant — Trace drills down by session as web_quvi's session detail does: `/admin/trace/sessions/{id}` reads that
// session and its turns, each turn row leads to the turn's detail carrying this screen (and this screen's own back link) as its
// way back, the back link accepts only addresses inside Trace, and a highlighted turn is marked. The conversation's messages
// stand under the turns only when chat has them — a deployment without chat (tool refused) shows the turns alone. Messages show
// only the text parts of the stored envelope, keep retracted ones with a mark, and fall back to the raw body when it is no
// envelope.
// Rule: WI-C13
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { tracePage, lastCall, alerts } from './trace-page.mjs';

const session = { sessionId: 's/1', userId: 'user1', universeId: 1, universeName: 'Acme', sessionStart: '2020-11-23T17:00:00',
    sessionEnd: '2020-11-23T18:30:00', sessionQuestion: 'first question', sessionStatus: 'deleted', deletedAt: '2020-11-24T09:00:00',
    deletedBy: 'admin1' };
const turn = (id, status) => ({ workflowId: id, workflowType: 'CHAT', userId: 'user1', workflowStart: '2020-11-23T17:00:00',
    workflowEnd: '2020-11-23T17:00:02', workflowStatus: status, inputQuestion: 'q ' + id, signals: ['no_data'] });
traceTools.session(() => ({ session, workflows: [turn('wf-1', 'completed'), turn('wf-2', 'error')], vocWorkflowIds: [] }));
traceTools.messages(() => [
    { messageId: 1, role: 'USER', createdAt: '2020-11-23T17:00:00', message: '{"content":[{"data_type":"text","content":"hello"}]}' },
    { messageId: 2, role: 'AGENT', createdAt: '2020-11-23T17:00:02', retractedAt: '2020-11-23T17:05:00',
        message: '{"content":[{"data_type":"text","content":"a"},{"data_type":"table","content":[[1]]},{"data_type":"text","content":"b"}]}' },
    { messageId: 3, role: 'SYSTEM', createdAt: null, message: 'not json' }
]);

const BACK = '/admin/trace?view=session&days=30&page=2';
const doc = await tracePage('/admin/trace/sessions/s%2F1?highlight=wf-2&back=' + encodeURIComponent(BACK));
const { TraceSession } = await import('../admin/trace/trace-session.js');
const { frameHistory } = await import('../admin/core/frame-history.js');
const root = () => doc.getElementById('history-session-content');

test('주소의 session 을 읽고 그 정보와 발화를 그린다 — 지운 session 은 언제·누가를 적는다', async () => {
    await TraceSession.open();
    assert.deepEqual(lastCall('ListWorkflows', 'session'), { view: 'session', sessionId: 's/1' });
    assert.deepEqual(lastCall('ListWorkflows', 'messages'), { view: 'messages', sessionId: 's/1' });
    const meta = root().querySelectorAll('.voc-detail-meta-row').map(r => r.querySelector('.voc-detail-meta-value').textContent);
    assert.equal(meta[0], 's/1');
    assert.equal(meta.at(-2), '삭제됨');
    assert.equal(meta.at(-1), '2020. 11. 24. 09:00:00 / admin1');
    assert.equal(root().querySelector('h2 .status-badge').textContent, 'Workflow 2건');
});

test('발화 행은 그 발화의 상세로 가며 이 화면과 이 화면의 목록으로를 돌아올 주소로 싣고, 고른 발화가 표시된다', () => {
    const rows = root().querySelectorAll('tbody tr');
    assert.deepEqual(rows.map(r => r.getAttribute('class')), ['hl-row', 'hl-row highlighted']);
    const href = rows[0].querySelector('a').getAttribute('href');
    const [path, qs] = href.split('?');
    assert.equal(path, '/admin/trace/workflows/wf-1');
    const back = new URLSearchParams(qs).get('back');
    assert.equal(back, '/admin/trace/sessions/s%2F1?highlight=wf-2&back=' + encodeURIComponent(BACK));
    assert.equal(new URLSearchParams(back.split('?')[1]).get('back'), BACK);
    assert.equal(root().querySelector('.admin-page-header a').getAttribute('href'), BACK);
    assert.match(rows[1].innerHTML, /status-badge--error/);
    assert.match(rows[1].innerHTML, /0행/);
});

test('말풍선은 봉투의 글 조각만 — 표는 빼고, 철회분은 표시를 달고 남으며, 봉투가 아니면 원문 그대로다', () => {
    const items = root().querySelectorAll('.history-message-item');
    assert.deepEqual(items.map(i => i.getAttribute('class')),
        ['history-message-item history-message--user', 'history-message-item history-message--assistant',
            'history-message-item history-message--system']);
    assert.deepEqual(items.map(i => i.querySelector('.history-message-text').textContent), ['hello', 'a\nb', 'not json']);
    const retracted = items[1].querySelector('.status-badge');
    assert.equal(retracted.textContent, '질문을 고쳐 빠짐');
    assert.equal(retracted.getAttribute('title'), '2020-11-23T17:05:00');
    assert.equal(items[0].querySelector('.status-badge'), null);
    assert.match(root().innerHTML, /메시지 3건/);
});

test('chat 이 없는 배포(대화 기록 도구를 호스트가 거절)에서는 말풍선 자리가 없고, 발화 이력은 그대로 뜬다', async () => {
    traceTools.remove('ListWorkflows', 'messages');
    alerts.length = 0;
    await TraceSession.open();
    assert.equal(root().querySelectorAll('.history-message-item').length, 0);
    assert.equal(root().querySelectorAll('tbody tr').length, 2);
    assert.deepEqual(alerts, []);
});

test('Trace 밖으로 가는 돌아갈 주소는 받지 않고 Session 목록이다', async () => {
    frameHistory.pushState(null, '', '/admin/trace/sessions/s-2?back=' + encodeURIComponent('https://evil.example/admin/trace'));
    await TraceSession.open();
    assert.equal(root().querySelector('.admin-page-header a').getAttribute('href'), '/admin/trace?view=session');
});

test('발화가 없는 session 은 그 사실을 말하고, session 을 못 읽으면 돌아갈 길만 남기고 알린다', async () => {
    traceTools.session(() => ({ session: Object.assign({}, session, { deletedAt: null, deletedBy: null, sessionStatus: 'active' }),
        workflows: [] }));
    await TraceSession.open();
    assert.equal(root().querySelector('.voc-detail-text--empty').textContent, 'Workflow 이력이 없습니다.');
    assert.equal(root().querySelectorAll('.voc-detail-meta-row').length, 7);

    traceTools.session(() => host.toolError('not in your scope'));
    alerts.length = 0;
    await TraceSession.open();
    assert.equal(root().querySelectorAll('.voc-detail-section').length, 0);
    assert.ok(root().querySelector('.admin-page-header a'));
    assert.deepEqual(alerts, [['error', '불러오지 못했습니다: not in your scope']]);
});
