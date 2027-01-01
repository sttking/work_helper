// Purpose: boundary — Eval Run 화면이 web_quvi 의 REST 대신 호스트에 부르는 도구와 그 인자. 읽기는 quvi-data `/api/eval/runs/{id}/**`
// 의 path·query 이름 그대로인 ReadEval 의 view(runSummary·runCases·runSettingsDiff·presetVerdict·runPage),
// 지금 Branch(viewVersionId)는 version 줄이 읽은 연결의 Version, main 의 최신 결과는 ReadVersions main. 변경 내역 창의 이력 링크는
// 창을 닫고 앱 안 Version 화면으로 간다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { runPage, serveVersion, settle } from './eval-page.mjs';

let summary = { id: 7, status: 'RUNNING', totalCount: 2, passCount: 1, failCount: 0, effortPreset: 'low' };
const { doc } = await runPage({
    roles: ['SL_EDITOR'],
    summary: () => summary,
    cases: { baseRunId: 6, rows: [
        { displayNo: 1, viewEvalCaseId: 11, viewDisplayNo: 1, question: 'q1', change: 'BETTER', before: { bucket: 'FAIL' }, now: { bucket: 'PASS' } },
        { displayNo: 2, viewEvalCaseId: null, viewDisplayNo: null, question: 'q2', change: 'SAME', before: { bucket: 'FAIL' }, now: { bucket: 'FAIL' } }
    ] },
    presetVerdict: { runId: 7, runPreset: null, rows: [] },
    settingsDiff: { status: 'AVAILABLE', runId: 7, baseRunId: 6, fromVersionId: 90, toVersionId: 100, diff: { summary: { modified: 2 }, entries: [
        { category: 'expression', name: 'net_sales', status: 'MODIFIED', changes: [] }, { category: 'expression', name: 'margin', status: 'MODIFIED', changes: [] }] },
        baseOrigin: { kind: 'MAIN_COMMIT', recorded: true, baseVersionId: 90, baseVersionNumber: 2, baseBranchName: 'main' },
        runOrigin: { kind: 'MAIN_COMMIT', recorded: true, baseVersionId: 100, baseVersionNumber: 3, baseBranchName: 'main' } },
    runList: { content: [{ id: 6, startedAt: '2026-12-01T09:00:00', branchName: 'main', versionNumber: 2, passCount: 1, totalCount: 2 }] },
    beforeOpen: () => serveVersion({ mainVersionId: 100, pinned: 205, branches: [{ versionId: 205, branchName: 'fix-sales', status: 'ACTIVE' }] })
});
const calls = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const evalCalls = view => calls('ReadEval').filter(a => a.view === view);
const { Screens } = await import('../admin/core/screens.js');
const { frameLocation } = await import('../admin/core/frame-history.js');
const { EvalRun } = await import('../admin/eval/eval-run-page.js');
// 앱의 화면 고르기 — 이 화면과, 옮겨 갈 Eval Runs·Version 화면의 자리. Eval Cases 는 아직 앱에 없다.
const opened = [];
const stub = path => ({ gate: 'G', root: 'none', match: p => p === path, load: () => Promise.resolve({ open() { opened.push(path); } }) });
await Screens.start({
    screens: [{ gate: 'G', root: 'evalRun-content', match: p => /^\/admin\/eval\/runs\/\d+$/.test(p),
        load: () => Promise.resolve({ open() {} }) }, stub('/admin/eval/runs'), stub('/admin/versions')],
    opens: () => true, gateRoles: () => [], landing: () => '/admin/eval/runs'
});

test('처음 읽기 — run 의 요약·단계 판정·짝지은 행(지금 Branch 의 Version)·바뀐 설정·견줄 run 목록', () => {
    assert.deepEqual(evalCalls('runSummary')[0], { view: 'runSummary', runId: 7 });
    assert.deepEqual(evalCalls('presetVerdict')[0], { view: 'presetVerdict', runId: 7 });
    assert.deepEqual(evalCalls('runCases')[0], { view: 'runCases', runId: 7, viewVersionId: 205 });
    assert.deepEqual(evalCalls('runSettingsDiff')[0], { view: 'runSettingsDiff', runId: 7 });
    assert.deepEqual(evalCalls('runPage')[0], { view: 'runPage', size: 50 });
    assert.equal(doc.getElementById('evalRunSettingsDiff').textContent, 'eval_run.settingsDiff.button 2');
    assert.ok(doc.getElementById('evalRunBase').querySelector('option[value="6"]'), '견줄 run 목록');
});

test('비교 대상을 main 의 최신 결과로 고르면 main 의 versionId 를 baseVersion 으로, run 을 고르면 base 로 싣는다', async () => {
    host.calls.length = 0;
    const base = doc.getElementById('evalRunBase');
    base.value = 'main';
    await doc.dispatch('change', base);
    await settle();
    assert.deepEqual(evalCalls('runCases')[0], { view: 'runCases', runId: 7, viewVersionId: 205, baseVersion: 100 });
    assert.deepEqual(evalCalls('runSettingsDiff')[0], { view: 'runSettingsDiff', runId: 7, baseVersion: 100 });
    assert.equal(frameLocation.search, '?base=main');

    host.calls.length = 0;
    base.value = '6';
    await doc.dispatch('change', base);
    await settle();
    assert.deepEqual(evalCalls('runCases')[0], { view: 'runCases', runId: 7, viewVersionId: 205, base: 6 });
    assert.deepEqual(evalCalls('runSettingsDiff')[0], { view: 'runSettingsDiff', runId: 7, base: 6 });
    assert.equal(frameLocation.search, '?compare=6');
});

test('변경 내역 창은 runSettingsDiff 가 준 diff 를 다시 읽지 않고 그리고, 안내의 이력 링크는 창을 닫고 앱 안 Version 화면으로 간다', async () => {
    host.calls.length = 0;
    await doc.dispatch('click', doc.getElementById('evalRunSettingsDiff'));
    await settle();
    assert.equal(calls('ReadVersions').find(a => a.view === 'diff'), undefined);
    const modal = doc.querySelector('.modal--app');
    assert.match(modal.querySelector('#commitDiffBody').textContent, /net_sales[\s\S]*margin/);
    const link = modal.querySelector('.diff__intro a[href^="/admin/versions"]');
    assert.equal(link.getAttribute('href'), '/admin/versions?tab=history&open=90');
    await doc.dispatch('click', link, { button: 0 });
    await settle();
    assert.equal(doc.querySelector('.modal--app'), null, '창이 닫힌다');
    assert.equal(frameLocation.pathname, '/admin/versions');
    assert.deepEqual(opened, ['/admin/versions']);
});
