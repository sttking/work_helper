// Purpose: invariant — an Eval Run's score counts every case it ran, so where the read leaves held-out rows out the page says how
// many are missing from the table, says so instead of "could not be saved" when every row is held-out, and says that the numbers
// behind a level's count are not shown. The changes window lists the difference the button counted, without the held-out changes the
// raw version difference holds, and says how many were left out. Where nothing is left out it says none of this.
// Rule: TI-I98
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { runPage, settle } from './eval-page.mjs';

const row = { displayNo: 3, viewEvalCaseId: 11, viewDisplayNo: 3, question: 'q', now: { bucket: 'PASS' } };
let pairing = { rows: [row] };
const verdict = { runId: 7, runPreset: 'low', rows: [{ preset: 'low', runId: 7, verdict: 'FAIL', judged: ['none', 'low'],
    byLevel: { none: { total: 2, passed: 2 }, low: { total: 3, passed: 1 } } }] };
let numbersHidden = true;
let diff = { summary: { modified: 1 }, entries: [{ category: 'expression', name: 'net_sales', status: 'MODIFIED', changes: [] }] };
const { doc, EvalRun } = await runPage({
    summary: { id: 7, status: 'COMPLETED', totalCount: 5, passCount: 3, failCount: 2 },
    cases: () => pairing,
    presetVerdict: () => verdict,
    settingsDiff: () => ({ status: 'AVAILABLE', runId: 7, baseRunId: 6, fromVersionId: 90, toVersionId: 100, diff })
});
const answer = host.tools.ReadEval;
let left = 0;
host.tools.ReadEval = async args => {
    const out = await answer(args);
    if (args.view === 'runCases' && left) out.data.heldOutNotShown = left;
    if (args.view === 'runSettingsDiff' && left) out.data.heldOutNotShown = left;
    if (args.view === 'presetVerdict' && numbersHidden) out.data.caseNumbersNotShown = true;
    return out;
};
const open = async () => {
    // 답을 얹은 칸이 다음 읽기에 남지 않게 새 몸을 준다.
    pairing = { rows: pairing.rows };
    delete verdict.caseNumbersNotShown;
    const opened = EvalRun.open();
    await settle();
    await opened;
    await settle();
};
const note = () => (doc.getElementById('evalRunHeldOutNote').hidden ? null : doc.getElementById('evalRunHeldOutText').textContent);
const levelTips = () => doc.querySelectorAll('#evalPresetVerdictBody [data-tooltip]').map(n => n.getAttribute('data-tooltip'));

test('표가 빼놓은 Held-out 의 수와 단계 판정의 번호를 가렸음을 말한다', async () => {
    left = 4;
    await open();
    assert.equal(note(), 'eval.heldOut.notShown 4');
    assert.deepEqual(levelTips(), ['eval_run.preset.numbersNotShown'], '모두 Pass 한 단계에는 말할 번호가 없다');
});

const diffButton = () => doc.getElementById('evalRunSettingsDiff');
const openDiff = async () => {
    await doc.dispatch('click', diffButton());
    await settle();
    const modal = doc.querySelector('.modal--app');
    const text = { intro: modal.querySelector('.diff__intro').textContent, body: modal.querySelector('#commitDiffBody').textContent };
    modal.parentNode.removeChild(modal);
    return text;
};

test('변경 내역 창은 버튼이 센 변경만 보이고 빼놓은 Held-out 의 수를 말한다', async () => {
    const versions = host.tools.ReadVersions;
    host.tools.ReadVersions = args => (args.view === 'diff' ? { success: true, data: { body: { summary: { modified: 2 }, entries: [...diff.entries,
        { category: 'eval_case', name: 'held question', status: 'MODIFIED', changes: [{ field: 'gold', oldValue: 'SELECT 1', newValue: 'SELECT 2' }] }] } } }
        : versions(args));
    left = 1;
    await open();
    assert.equal(diffButton().textContent, 'eval_run.settingsDiff.button 1');
    const shown = await openDiff();
    assert.match(shown.body, /net_sales/);
    assert.doesNotMatch(shown.body, /held question|SELECT/);
    assert.match(shown.intro, /eval\.heldOut\.notShown 1/);
    host.tools.ReadVersions = versions;
});

test('바뀐 것이 Held-out 뿐이면 변경 내역 없음이라 하지 않고 뺀 수를 말한다', async () => {
    const before = diff;
    diff = { summary: {}, entries: [] };
    left = 2;
    await open();
    assert.equal(diffButton().textContent, 'eval_run.settingsDiff.button 0');
    assert.equal(diffButton().disabled, true);
    assert.equal(diffButton().getAttribute('data-tooltip'), 'eval.heldOut.notShown 2');
    diff = before;
});

test('행이 모두 Held-out 이면 저장하지 못했다고도, 지금 version 에 없다고도 하지 않는다', async () => {
    pairing = { rows: [] };
    await open();
    assert.equal(doc.getElementById('evalRunEmptyText').textContent, 'eval.heldOut.empty');
    assert.equal(doc.getElementById('evalRunShowCases').getAttribute('aria-disabled'), null);
});

test('뺀 것이 없으면 말하지 않는다', async () => {
    left = 0;
    numbersHidden = false;
    pairing = { rows: [row] };
    await open();
    assert.equal(note(), null);
    assert.deepEqual(levelTips(), []);
    assert.doesNotMatch((await openDiff()).intro, /heldOut/);
});
