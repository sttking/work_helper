// Purpose: incident — web_quvi eval-case-loading-before-active-branch 이식. 2026-12-03 (#8895) Eval Case 페이지를 주소로 바로 열면 active
// Branch 가 정해지기 전에 최신 결과를 version 없이 읽어 빈 답을 받고, 이 version 에서 이미 돌린 케이스인데도 결과 칸과 Gold·예측 실행문 칸이
// "이 version 에서 아직 돌리지 않았습니다" 라고 적었다. Branch 가 정해지기 전에는 최신 결과를 묻지 않고, 결과 응답이 올 때까지(Branch 가
// 정해진 뒤의 조회 포함) 그 칸들은 불러오는 중이다. 앱에서는 지금 Branch 를 version 줄(VersionBar)이 안다 — Branch 목록을 아직 못 읽은
// 동안이 「정해지기 전」이고, version 줄의 다시 읽기(VersionBar.refresh)가 web_quvi 의 `eval-version-select:loaded` 자리다. 최신 결과 도구는
// version 을 인자로 받지 않고 연결이 선 version 의 것을 준다 — 그래서 「묻지 않는다」는 도구를 부르지 않는 것으로 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { casesPage, evalCase } from './eval-cases-page.mjs';
import { settle } from './eval-page.mjs';

const CASE = evalCase(7, 7, { inputQuestion: '5월 잔액은?', goldSql: 'SELECT 잔액 FROM 거래' });
const turn = (i) => ({ turnIndex: i, question: i ? '그중 상위 3개만' : CASE.inputQuestion, goldSql: CASE.goldSql,
    predSql: CASE.goldSql, goldRowCount: 1, predRowCount: 1, overallPassed: false, finalAnswer: '답 ' + i });
// version 10 에서 돈 결과. version 20 에서는 돌린 적이 없다.
const LATEST = { id: 701, evalCaseId: CASE.id, runId: 70, workflowId: 'wf-70', overallPassed: false, bucket: 'FAIL',
    goldSql: CASE.goldSql, predSql: CASE.goldSql, finalAnswer: '답 1', turnResults: [turn(0), turn(1)] };
const DETAIL = Object.assign({}, LATEST, {
    goldResult: { columns: [{ name: '잔액' }], rows: [[100]] },
    predResult: { columns: [{ name: '잔액' }], rows: [[90]] },
});

// 지금 Branch — null 이면 version 줄이 Branch 목록을 아직 못 읽었다.
let branch = null;
let latestGate = Promise.resolve();
const latestAsked = [];

// version 줄이 읽는 Branch 목록과, 지금 Branch 의 Eval Case 목록 — Branch 가 정해지면 그 version 이 main 이다.
function undecidedBranch() {
    const readVersions = host.tools.ReadVersions;
    host.tools.ReadVersions = args => {
        if (args.view !== 'branches') return readVersions(args);
        if (branch == null) return host.toolError('not yet');
        return { success: true, data: { body: { main: { versionId: branch }, branches: [] } } };
    };
    const readEval = host.tools.ReadEval;
    host.tools.ReadEval = async args => {
        const out = await readEval(args);
        if (args.view === 'cases') out.data.body[0].versionId = branch == null ? 100 : branch;
        return out;
    };
}

const { doc } = await casesPage({
    address: '/admin/eval/cases/7',
    tests: [CASE],
    history: [],
    latest: async () => {
        latestAsked.push(branch);
        await latestGate;
        return branch === 10 ? [LATEST] : [];
    },
    detail: () => DETAIL,
    beforeOpen: undecidedBranch,
});
const { VersionBar } = await import('../admin/version/version-bar.js');

const NOT_RUN = 'eval_explorer.case.noResult';
const note = () => doc.getElementById('evalCaseNoResult');
const slot = (prefix) => doc.getElementById(prefix + CASE.id);
const resultSlots = () => ['eval-eval-slot-', 'eval-gold-exec-', 'eval-pred-exec-'].map(slot);
const loading = (el) => el.querySelectorAll('.loading-status').length > 0;

function assertLoading(when) {
    assert.ok(!doc.isShown(note()), when + ': 돌리지 않았다는 문장이 서지 않는다');
    for (const el of resultSlots()) {
        assert.ok(loading(el), when + ': ' + el.id + ' 는 불러오는 중');
        assert.ok(!el.textContent.includes(NOT_RUN), when + ': ' + el.id + ' 가 돌리지 않았다고 적지 않는다');
    }
}

async function decideBranch(versionId) {
    let release;
    latestGate = new Promise(r => { release = r; });
    branch = versionId;
    await VersionBar.refresh();
    await settle();
    return release;
}

test('Branch 가 정해지기 전과 정해진 뒤 결과를 받는 동안 결과·실행문 칸은 불러오는 중이고, 결과가 오면 그것을 그린다', async () => {
    assert.deepEqual(latestAsked, [], 'Branch 가 정해지기 전에는 최신 결과를 묻지 않는다');
    assertLoading('Branch 를 기다리는 동안');

    const release = await decideBranch(10);
    assert.deepEqual(latestAsked, [10]);
    assertLoading('정해진 Branch 의 결과를 받는 동안');

    release();
    await settle();
    assert.ok(slot('eval-eval-slot-').textContent.includes('그중 상위 3개만'), '받은 결과를 그린다');
    assert.ok(!doc.isShown(note()));
    for (const el of resultSlots()) assert.ok(!el.textContent.includes(NOT_RUN), el.id);
});

test('정해진 Branch 에서 돌린 적이 없으면 응답이 온 뒤에 돌리지 않았다고 적는다', async () => {
    const release = await decideBranch(20);
    assertLoading('결과를 받는 동안');
    release();
    await settle();
    assert.ok(doc.isShown(note()));
    assert.equal(note().textContent, NOT_RUN);
    for (const side of ['gold', 'pred']) {
        const el = slot('eval-' + side + '-exec-');
        assert.ok(!loading(el), side);
        assert.ok(el.textContent.includes(NOT_RUN), side);
    }
});
