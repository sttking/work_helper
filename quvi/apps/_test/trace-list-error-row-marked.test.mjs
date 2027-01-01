// Purpose: invariant — web_quvi TraceListErrorRowMarkedTest, moved with the screen: in the Workflow list a turn that ended in
// error is marked across the whole row, its status stands in the first cell, and its end time is only the start cell's
// title, never a column. A row that is not an error is not marked.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { tracePage } from './trace-page.mjs';

await tracePage('/admin/trace');
const { workflowRow } = await import('../admin/trace/trace-cells.js');

const START = '2020-11-23T17:09:02';

function run(status) {
    return { workflowId: 'wf-1', workflowType: 'CHAT', userId: 'user2', workflowStart: START, workflowEnd: '2020-11-23T17:09:31',
        workflowStatus: status, inputQuestion: '상위 거래처 20곳의 월별 주문 추이', signals: [], failure: null, parentWorkflowId: null,
        children: [] };
}

test('오류 행은 표시되고 오류가 아닌 행은 아니다', () => {
    assert.match(workflowRow(run('error'), false, null, null), /hl-row--error/);
    assert.doesNotMatch(workflowRow(run('completed'), false, null, null), /hl-row--error/);
});

test('상태가 첫 칸이고 종료 시각은 시작 칸의 title 에만 탄다', () => {
    const html = workflowRow(run('error'), false, null, null);
    const status = html.indexOf('status-badge');
    const user = html.indexOf('user2');
    assert.ok(status > 0 && status < user);
    // 종료 시각은 시작 칸 title 에만 — 칸으로는 서지 않는다
    assert.ok(html.includes('title="종료 2020. 11. 23. 17:09:31"'), html);
    assert.equal(html.split('<td').length, 7);
    // 시작 칸 — 시각 뒤에 소요 시간이 흐리게 붙는다.
    assert.match(html, />2020\. 11\. 23\. 17:09:02 <span class="trace-list__mute">· 29\.0초<\/span>/);
});

test('실패 사유가 기록된 발화는 상태 배지의 title 에 분류와 문구 한 줄을 얹는다', () => {
    const failed = Object.assign(run('error'), { failure: { category: 'LLM_TIMEOUT', message: '응답이 늦습니다', errorId: 'e1' } });
    assert.match(workflowRow(failed, false, null, null), /<span class="status-badge status-badge--error" title="LLM 응답 시간 초과 — 응답이 늦습니다">오류<\/span>/);
    const unknown = Object.assign(run('error'), { failure: { category: 'NEW_KIND', message: '' } });
    assert.match(workflowRow(unknown, false, null, null), /title="NEW_KIND"/);
});

test('하위 발화는 부모 밑의 줄로 ↳ 표식을 달고, 상세 링크는 목록으로 돌아올 주소를 싣는다', () => {
    const html = workflowRow(run('completed'), true, '/admin/trace?view=workflow&days=7', null);
    assert.match(html, /class="hl-row hl-row--child"/);
    assert.match(html, /<span class="hl-child-mark" title="맡긴 질문으로 띄운 하위 실행">↳<\/span>/);
    assert.ok(html.includes('href="/admin/trace/workflows/wf-1?back=%2Fadmin%2Ftrace%3Fview%3Dworkflow%26days%3D7"'));
});
