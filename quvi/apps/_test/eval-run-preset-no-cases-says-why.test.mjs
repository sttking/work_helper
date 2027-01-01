// Purpose: incident — web_quvi eval-run-preset-no-cases-says-why 이식. 단계 판정 표에 회색 '없음' 만 서면 그 run 의 결과가
// 사라졌거나 돌지 않은 줄로 읽혔다 — 셀 것이 없는 까닭을 칸에 적고, Pass 단계를 정하는 Eval Case 로 가는 길을 곁에 둔다.
// 그 길은 앱 안의 Eval Cases 주소다 — 그 화면이 오기 전까지는 앱의 모르는 주소 규칙을 따른다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runPage } from './eval-page.mjs';

const { doc } = await runPage({
    roles: ['AUDITOR'],
    summary: { id: 7, status: 'COMPLETED', totalCount: 1, passCount: 1, failCount: 0, effortPreset: 'high' },
    presetVerdict: {
        runId: 7, runPreset: 'high', rows: [
            { preset: 'none', runId: null, byLevel: {}, judged: ['none'], verdict: null },
            { preset: 'low', runId: 5, byLevel: { high: { total: 1, passed: 1, notPassed: [], toReview: [] } },
                judged: ['none', 'low'], avgTimeMs: 1000, verdict: 'NO_CASES' },
            { preset: 'medium', runId: 6, byLevel: { medium: { total: 1, passed: 1, notPassed: [], toReview: [] } },
                judged: ['none', 'low', 'medium'], avgTimeMs: 1000, verdict: 'PASS' },
            { preset: 'high', runId: 7, byLevel: {}, judged: ['none', 'low', 'medium', 'high'], avgTimeMs: 1000, verdict: 'NO_CASES' }
        ]
    },
    cases: { rows: [] }
});

const verdictCellOf = (i) => {
    const cells = doc.getElementById('evalPresetVerdictBody').querySelectorAll('tr')[i].querySelectorAll('td');
    return cells[cells.length - 2];
};

test('Pass 단계를 정한 Eval Case 가 없어 판정이 없는 줄은 그 까닭을 말하고 그 run 의 Eval Case 를 Pass 단계로 묶어 보는 길을 둔다', () => {
    assert.equal(doc.getElementById('evalPresetVerdict').hidden, false);
    const cell = verdictCellOf(3);
    assert.match(cell.textContent, /eval_run\.preset\.verdict\.NO_CASES(?!\.)/);
    const link = cell.querySelector('a');
    assert.ok(link, '판정 칸 곁에 Eval Case 로 가는 길이 있다');
    assert.equal(link.getAttribute('href'), '/admin/eval/cases?by=levels&ofRun=7');
    assert.equal(link.textContent, 'eval_run.preset.byPassLevel');
});

test('위 단계의 Eval Case 만 있어 판정이 없는 줄은 이 단계 이하로 정한 것이 없다고 말한다', () => {
    const cell = verdictCellOf(1);
    assert.match(cell.textContent, /eval_run\.preset\.verdict\.NO_CASES\.onlyAbove/);
    assert.equal(cell.querySelector('a').getAttribute('href'), '/admin/eval/cases?by=levels&ofRun=5');
});

test('판정이 선 줄과 돌지 않은 줄에는 그 길이 서지 않는다', () => {
    assert.equal(verdictCellOf(2).querySelector('a'), null);
    assert.equal(verdictCellOf(0).querySelector('a'), null);
});

test('상태를 바꾸지 못하는 사람(Auditor)에게는 줄마다의 [이 단계로 실행] 이 서지 않는다 — web_quvi 의 can.WORK', () => {
    assert.equal(doc.getElementById('evalPresetVerdictBody').querySelector('[data-run-preset]'), null);
});
