// Purpose: incident — 2026-12 노트북 폭(1280px)의 Agent ANALYSIS_INTENT 판에서 Training Set 행의 손잡이 칸이 판 오른쪽 밖으로
// 밀려 보이지 않았고, 표를 옆으로 밀 수 있다는 표시도 없어 위 Decision Head 표의 마지막 머리 칸도 말없이 잘렸다(UX-1203-36).
// 질문 칸이 남는 폭만 받아 손잡이 칸을 판 안에 두고, 판 폭을 넘는 표는 밀 수 있는 쪽 가장자리에 그림자를 단다.
// web_quvi decision-training-row-actions-in-view 의 사본 — 표의 틀은 앱의 index.html, 규칙은 앱의 css/components.css 다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { panelPage, host, settle } from './agent-panel-page.mjs';

const { doc } = await panelPage({ panel: 'decision-training-content', address: '/admin/agent?section=set' });

const node = { nodeType: 'ANALYSIS_INTENT', choices: [{ meaning: 'not_analysis' }, { meaning: 'analysis' }], fields: ['question', 'earlierQuestions'] };
const items = [{ id: 3, nodeType: 'ANALYSIS_INTENT', input: { question: '지난 분기 지점별 매출을 전년 같은 분기와 견주어 보여 줘' },
    answer: 'not_analysis', reference: 'analysis', referenceBackend: 'HEAD', source: 'TRACE', status: 'USED', updatedAt: '2026-12-03T09:00:00' }];
host.reads.ListDecisionTrainingNodes = () => ({ nodes: [node] });
host.reads.ListDecisionTrainingExamples = () => ({ items, total: items.length, distribution: { not_analysis: 1 } });

const { mountDecisionTraining, headTableHtml } = await import('../admin/agent/decision-training.js');
await mountDecisionTraining({ nodeType: 'ANALYSIS_INTENT' });
await settle();

const css = fs.readFileSync(new URL('../admin/css/components.css', import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '');

test('질문 칸 하나만 남는 폭을 받고(최소 폭은 지킨다), 손잡이 칸은 행의 마지막 칸이다', () => {
    const cells = doc.querySelector('tr[data-id="3"]').querySelectorAll('td');
    const fill = cells.filter(td => td.classList.contains('cell-fill'));
    assert.equal(fill.length, 1, cells.map(td => td.outerHTML).join('\n'));
    assert.ok(fill[0].textContent.includes('지난 분기'), fill[0].outerHTML);
    assert.ok(fill[0].classList.contains('cell-wrap--min'), fill[0].outerHTML);
    const last = cells[cells.length - 1];
    assert.ok(last.classList.contains('admin-table__actions') && last.querySelector('[data-open="3"]'), last.outerHTML);
    assert.match(css, /\.admin-table td\.cell-fill \{\s*width: 100%;\s*max-width: 0;/);
});

test('Training Set·Training Run·Decision Head 표는 밀 수 있는 쪽 가장자리에 그림자를 단다', () => {
    for (const id of ['dtSetBody', 'dtRunBody']) {
        const scroll = doc.getElementById(id).closest('.admin-table-scroll');
        assert.ok(scroll.classList.contains('admin-table-scroll--edges'), id);
    }
    assert.match(headTableHtml([]), /class="admin-table-scroll admin-table-scroll--edges"/);
    const rule = css.match(/\.admin-table-scroll--edges \{([^}]*)\}/);
    assert.ok(rule, 'admin-table-scroll--edges');
    assert.match(rule[1], /radial-gradient\(farthest-side at 100% 50%.*\) right .* no-repeat scroll/);
    assert.match(rule[1], /linear-gradient\(to left.*\) right .* no-repeat local/);
});
