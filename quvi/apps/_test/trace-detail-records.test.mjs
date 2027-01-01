// Purpose: incident — 2026-12-13 (#10206): of the turn's three records only the Semantic Layer retrieval said when it was written;
// the assembly record and the final state were bare JSON, and a past day's record time wrapped onto two lines in the bar column.
// All three panes say when they were recorded (with the i), the assembly record has its summary place, the final state says
// what it is a checkpoint of, and the record time in the bar column is the one-line cell (web_quvi TraceDetailTurnRecordsShareHeadTest).
// The records are not steps: they stand hidden until turned on, and the summaries read the same record as the raw view.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { openDetail, wire } from './trace-detail-page.mjs';

const AT = '2026-12-12T10:02:14';
const records = [
    { field: 'assembly:1', kind: 'ASSEMBLY', recordedAt: AT },
    { field: 'retrieval:1', kind: 'RETRIEVAL', recordedAt: '2026-12-12T10:02:17' },
    { field: 'final_state:1', kind: 'FINAL_STATE', recordedAt: '2026-12-12T10:02:18' }
];
const bodies = {
    'assembly:1': JSON.stringify({ _schema: 3, assembledNodes: [{ type: 'SCHEMA_LINKING' }, { type: 'SQL_AGENT' }], nodeSkips: { LABEL_REVIEW: 'not_asked' } }),
    'retrieval:1': JSON.stringify({ calls: [{ domain: 'model', site: 'schemaLinking', query: '매출', k: 5, candidates: 9, narrowed: true,
        delivered: [{ rank: 1, name: 'orders' }] }], version: { id: 3, branch: 'main' } }),
    'final_state:1': '{"done":true}'
};

const { root } = await openDetail({ workflow: wire({ inputQuestion: 'hi', workflowType: 'NL2SQL', records }),
    record: args => ({ record: bodies[args.field] }) });

function pane(id) {
    const p = root.querySelector(`[data-pane="${id}"]`);
    assert.ok(p, id + ' 의 상세 판');
    return p;
}

test('turn 기록 셋 모두 언제 적은 기록인지를 i 와 함께 달고, 조립은 요약 자리를·최종 상태는 무엇의 체크포인트인지를 원문 위에 둔다', () => {
    const [assembly, retrieval, finalState] = ['r0', 'r1', 'r2'].map(id => pane(id).innerHTML);
    assert.ok(assembly.includes('<b>조립 때 기록</b>'));
    assert.ok(retrieval.includes('<b>turn 뒤 기록</b>'));
    assert.ok(finalState.includes('<b>turn 뒤 기록</b>'));
    for (const p of [assembly, retrieval, finalState]) assert.ok(p.includes('info-tip'), '언제 적은 기록인지의 i');
    assert.ok(assembly.includes('data-assembly-record'));
    assert.ok(!retrieval.includes('data-assembly-record') && retrieval.includes('data-retrieval-record'));
    assert.ok(finalState.includes('hd-dt__lead') && finalState.includes('체크포인트'));
});

test('막대 칸의 기록 시각은 한 줄 칸이고 전문을 제목에 둔다', () => {
    const cells = root.querySelectorAll('.hd-wf__at');
    assert.equal(cells.length, 3);
    cells.forEach(c => {
        assert.equal(c.getAttribute('class'), 'hd-wf__muted hd-wf__at');
        assert.match(c.getAttribute('title'), /10:02:1/);
    });
});

test('기록은 단계가 아니라 켜야 보이고, 막대가 없으며, 요약은 같은 기록을 한 번 읽어 원문 칸과 나눠 쓴다', async () => {
    assert.ok(!root.querySelector('.hd-wf').classList.contains('hd-wf--records'));
    assert.equal(root.querySelectorAll('.hd-wf__row--record .hd-wf__bar').length, 0);
    const reads = host.calls.filter(c => c.name === 'GetWorkflowTrace' && c.arguments.view === 'record').map(c => c.arguments.field);
    assert.deepEqual(reads.sort(), ['assembly:1', 'retrieval:1']);
    const box = root.querySelector('[data-trace-records]');
    box.checked = true;
    await root.ownerDocument.dispatch('change', box);
    assert.ok(root.querySelector('.hd-wf').classList.contains('hd-wf--records'));
    await root.querySelector('[data-row="r0"]').click();
    await host.settle();
    assert.equal(host.calls.filter(c => c.name === 'GetWorkflowTrace' && c.arguments.view === 'record').length, 2, '원문 칸은 요약이 받은 것을 쓴다');
    assert.match(pane('r0').querySelector('[data-assembly-record]').textContent, /schemaLinking · sqlAgent/);
    assert.match(pane('r0').querySelector('[data-assembly-record]').textContent, /labelReview/);
    assert.match(pane('r1').querySelector('[data-retrieval-record]').textContent, /orders/);
});
