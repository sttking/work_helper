// Purpose: incident — Eval Run 목록의 결과가 좁은 판에서 보이지 않았다. 2026-11 폰 폭에서 Pass 수와 상태가 옆으로 밀어야 보이는
// 오른쪽 끝에 섰고(UX-1126-08), 칸을 접은 뒤에는 노트북 폭에서 직전 Eval Run 대비가 사라지고 Pass 수가 번호 아래 작은 글로
// 내려갔다(#13354). 결과는 앞 칸에 늘 서고, 실행 조건(Version·LLM·단계·실행한 사람)은 끝 칸의 한 줄이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { runsPage, screenMarkup, RUNS_ROOT } from './eval-page.mjs';

const run = { status: 'COMPLETED', totalCount: 120, passCount: 112, triggeredBy: 'user1', llmModelName: 'model-a-flash-lite',
    effortPreset: 'LOW', branchName: 'a-long-branch-name-for-review', versionId: 9, baseRunId: 5, worseCount: 0, betterCount: 2 };
const { doc } = await runsPage({ runList: { content: [
    { ...run, id: 8, label: 'after the rule fix' },
    { ...run, id: 7, status: 'CANCELLED', baseRunId: null, worseCount: null, betterCount: null, llmModelName: null, effortPreset: null,
        branchName: 'main', versionNumber: 3 }
], totalElements: 2, totalPages: 1, triggeredByOptions: ['user1'] } });
const cells = i => doc.getElementById('evalRunsBody').querySelectorAll('tr')[i].querySelectorAll('td');
const css = fs.readFileSync(new URL('../admin/css/pages/eval.css', import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

test('Pass 와 직전 Eval Run 대비가 시작 시각보다 앞 칸에 서고, 머리와 행의 칸 수가 같다', () => {
    const heads = [...screenMarkup(RUNS_ROOT).matchAll(/data-i18n="eval_run\.list\.col\.(\w+)"/g)].map(m => m[1]);
    assert.deepEqual(heads, ['run', 'pass', 'delta', 'startedTotal']);
    assert.equal(cells(0).length, heads.length + 1);
    assert.ok(cells(0)[2].textContent.includes('112 / 120'), cells(0)[2].outerHTML);
    assert.ok(cells(0)[2].textContent.includes('93.3%'), cells(0)[2].outerHTML);
    assert.ok(cells(0)[3].querySelector('a.eval__delta'), cells(0)[3].outerHTML);
    assert.equal(cells(1)[3].textContent, '—');
});

test('실행 조건은 끝 칸의 한 줄에 모이고, 없는 조건은 빠진다', () => {
    assert.ok(cells(0)[4].textContent.endsWith(
        'a-long-branch-name-for-review · model-a-flash-lite · common.effortPreset.LOW · user1'), cells(0)[4].textContent);
    assert.ok(cells(1)[4].textContent.endsWith('main v3 · user1'), cells(1)[4].textContent);
    assert.equal(cells(0)[4].querySelector('.eval__runs-version').getAttribute('title'), run.branchName);
});

test('상태는 끝까지 돌지 않은 run 의 번호 옆에만 선다', () => {
    assert.equal(cells(0)[1].querySelector('.status-badge'), null);
    assert.ok(cells(1)[1].querySelector('.status-badge--warning'), cells(1)[1].outerHTML);
});

test('목록은 초록을 쓰지 않고, 0 건은 흐리게 선다', () => {
    assert.ok(cells(0)[3].querySelector('.eval__arrow--none').textContent.includes('▼ 0'), cells(0)[3].outerHTML);
    assert.match(css, /\.eval__runs-table \.eval__arrow--better \{\s*color: var\(--text-primary\);/);
    assert.match(css, /\.eval__mini > i \{[^}]*background: var\(--fill-brand\);/);
});
