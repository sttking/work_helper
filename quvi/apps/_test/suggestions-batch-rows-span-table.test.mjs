// Purpose: refactor-safety — Suggestions 의 Batch 보기에서 Batch 머리·낱개 머리·더 보기 행은 표 머리와 같은 칸 수를 걸친다.
// 칸 수가 모자라거나 넘치면 손잡이 칸이 오른쪽 끝에서 어긋나고, 표 머리에 칸을 더하거나 빼면 이 행들만 조용히 틀어진다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — Batch 머리는 ListSuggestions 의 view batches, 그 행은 batch 를 단 view list 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { suggestionsPage, reads, openAt, click, NO_COUNTS } from './suggestions-page.mjs';

const BATCH = 'b-1';

reads((name, args) => {
    if (name === 'ListSuggestionBatches') {
        return { batches: { content: [{ id: BATCH, userId: 'user1', actions: { ADD: 25 }, applicableEvalCases: 25,
            from: '2026-11-01T00:00:00', to: '2026-11-01T00:00:00' }], number: 0, totalPages: 1, totalElements: 1 },
            looseTotal: 2, names: {} };
    }
    if (name === 'CountSuggestions') return NO_COUNTS;
    if (name === 'ListSuggestionQueue' && args.batch) {
        return { content: [{ id: 's-1', status: args.status === 'PENDING' ? 'PENDING' : 'APPLIED', kind: 'EVAL_CASE',
            action: 'ADD', source: 'MCP', batchId: BATCH, batchSize: 25, signals: [] }], totalElements: 25, totalPages: 2, number: 0 };
    }
    return { content: [], totalElements: 0, totalPages: 0, number: 0 };
});

const { doc, Suggestions } = await suggestionsPage();

async function openBatchView(status) {
    await openAt(Suggestions, `/admin/suggestions?view=batch&status=${status}`);
    const toggle = doc.querySelectorAll('[data-sg-batch-toggle]').find(b => b.dataset.sgBatchToggle === BATCH);
    assert.ok(toggle, 'Batch 머리의 펼치기 단추가 그려져야 한다');
    await click(doc, toggle);
    await host.settle();
}

function span(tr) {
    return tr.querySelectorAll('td').filter(td => td.parentNode === tr)
        .reduce((sum, td) => sum + (parseInt(td.getAttribute('colspan'), 10) || 1), 0);
}

for (const status of ['PENDING', 'APPLIED']) {
    test(`${status} 의 Batch 보기에서 머리·낱개·더 보기 행은 표 머리와 같은 칸 수를 걸친다`, async () => {
        await openBatchView(status);
        const width = doc.querySelectorAll('thead th').length;
        assert.equal(width, status === 'PENDING' ? 8 : 7, '표 머리의 칸 수');

        const rows = [
            ['Batch 머리', doc.querySelectorAll('tr.sugg__ghead').find(tr => tr.dataset.sgBatchHead === BATCH)],
            ['낱개 머리', doc.querySelector('tr.sugg__ghead--loose')],
            ['펼친 행', doc.querySelectorAll('tr[data-sg-in]').find(tr => !tr.classList.contains('sugg__more'))],
            ['더 보기', doc.querySelector('tr.sugg__more')],
        ];
        for (const [name, tr] of rows) {
            assert.ok(tr, `${name} 행이 그려져야 한다`);
            assert.equal(span(tr), width, `${name} 행이 걸친 칸 수`);
        }
    });
}
