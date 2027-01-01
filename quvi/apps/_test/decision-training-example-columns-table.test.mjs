// Purpose: boundary — LABEL_REVIEW 의 판정 입력 「결과 column 목록」은 quvi-data 가 prompt 에 싣는 줄 글이다
// (ColumnLabelReviewService#formatColumns: `- column: …, label from this turn: …, type: …[, label an earlier turn left unsaved
// (not a decision): …][, rejected labels: …]`). Training Example 창은 그 꼴을 표로 읽고 판정하는 column 의 줄을 가른다 —
// quvi-data 가 꼴을 바꾸면 표 대신 글 그대로 선다(값을 잃지 않는다).
// web_quvi decision-training-example-columns-table 의 사본 — 읽기는 fake host 의 ListDecisionTrainingExamples 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decision-training-content', address: '/admin/agent?section=set' });

const COLUMNS = [
    '- column: sales_this_year, label from this turn: 2026 Sales, type: number',
    '- column: growth_rate, label from this turn: Growth (%), type: number, label an earlier turn left unsaved (not a decision): Sales Change Rate (%)',
    '- column: region, label from this turn: Region, type: -, rejected labels: Area | Zone'
].join('\n');
const node = { nodeType: 'LABEL_REVIEW', choices: [{ meaning: 'asis' }, { meaning: 'reword' }, { meaning: 'hold' }],
    fields: ['column', 'label', 'columns', 'question', 'sql', 'semanticReferences'] };
const items = [
    { id: 1, input: { column: 'growth_rate', label: 'Growth (%)', columns: COLUMNS, question: 'q', sql: 'SELECT 1', semanticReferences: '' },
      answer: '', source: 'MANUAL', status: 'USED' },
    { id: 2, input: { column: 'c', label: 'L', columns: 'column c is labelled L', question: 'q', sql: 'SELECT 1', semanticReferences: '' },
      answer: '', source: 'MANUAL', status: 'USED' }
];
host.reads.ListDecisionTrainingNodes = () => ({ nodes: [node] });
host.reads.ListDecisionTrainingExamples = () => ({ items, total: items.length, distribution: {} });

const { mountDecisionTraining } = await import('../admin/agent/decision-training.js');
await mountDecisionTraining({ nodeType: 'LABEL_REVIEW' });
await settle();

async function openDialog(id) {
    doc.dispatch('click', doc.querySelector(`[data-open="${id}"]`));
    await settle();
    const dialog = doc.body.children.find(n => n.querySelector && n.querySelector('[data-act="submit"]'));
    assert.ok(dialog, 'the Training Example dialog is open');
    return dialog;
}

async function close(dialog) {
    await doc.dispatch('click', dialog.querySelector('[data-act="cancel"]'));
    await settle();
}

test('quvi 가 쓴 결과 column 목록은 표가 되고, 판정하는 column 의 줄만 가려진다', async () => {
    const dialog = await openDialog(1);
    const table = dialog.querySelector('table.dt-columns');
    assert.ok(table, 'the column list is a table');
    const rows = table.querySelectorAll('tbody tr').map(tr => tr.querySelectorAll('td').map(td => td.textContent.trim()));
    assert.deepEqual(rows.map(r => r[0]), ['sales_this_year', 'growth_rate', 'region']);
    assert.deepEqual(rows[1].slice(0, 4), ['growth_rate', 'Growth (%)', 'number', 'Sales Change Rate (%)'],
        'the label an earlier turn left has its own column');
    assert.equal(rows[2][4], 'Area | Zone', 'rejected labels have their own column');
    const current = table.querySelectorAll('tr.dt-columns__current');
    assert.equal(current.length, 1);
    assert.equal(current[0].querySelector('td').textContent.trim(), 'growth_rate');
    await close(dialog);
});

test('다른 꼴의 결과 column 목록은 글 그대로 선다', async () => {
    const dialog = await openDialog(2);
    assert.equal(dialog.querySelector('table.dt-columns'), null);
    assert.ok(dialog.querySelectorAll('pre').some(pre => pre.textContent.includes('column c is labelled L')), 'the text is kept as it came');
    await close(dialog);
});
