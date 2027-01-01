// Purpose: incident — web_quvi eval-run-show-cases-none-on-version 이식. 2026-11-29 코드 리뷰(UX-1129-15): 지금 version 에 없는
// Eval Case 만 든 Eval Run 에서 'Eval Case 목록에 표시' 가 눌려, Eval Case 탭이 까닭 없이 빈 목록을 보였다. 다시 실행 단추처럼 그 링크도
// 꺼지고 까닭을 말하며, 하나라도 있으면 다시 켜진다. UX-1209-28: 두 단추는 행이 오기 전에도 꺼져 있고, 꺼진 단추는 곁에서 까닭을 말한다.
// 앱에서는 web_quvi 의 「active branch 가 정해짐」(eval-version-select:loaded) 자리에 version 줄의 다시 읽기가 선다. 다시 실행 단추는
// 앱에 없어(실행은 채팅에서 에이전트가 한다) 링크만 본다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runPage, settle } from './eval-page.mjs';

const notOnVersion = { displayNo: 3, viewEvalCaseId: null, viewDisplayNo: null, question: 'q', now: { bucket: 'PASS' } };
const onVersion = { displayNo: 3, viewEvalCaseId: 11, viewDisplayNo: 3, question: 'q', now: { bucket: 'PASS' } };
let rows = [notOnVersion];
const { doc, alerts } = await runPage({
    roles: ['SL_EDITOR'],
    summary: { id: 7, status: 'COMPLETED', totalCount: 1, passCount: 1, failCount: 0 },
    cases: () => ({ rows }),
    // 링크의 tooltip 은 언어를 고를 때 채워진다(translate) — 화면이 서기 전에 그 자리를 채워 둔다.
    beforeOpen: d => d.getElementById('evalRunShowCases').setAttribute('data-tooltip', 'show-tip')
});
const link = doc.getElementById('evalRunShowCases');

test('지금 version 에 있는 Eval Case 가 없으면 Eval Case 목록 링크가 꺼지고, 눌러도 가지 않고 까닭을 말한다', async () => {
    assert.equal(link.getAttribute('aria-disabled'), 'true');
    assert.equal(link.dataset.tooltip, 'eval_run.page.runAgainNone');
    assert.equal(link.getAttribute('href'), '/admin/eval/cases?run=7');

    let prevented = false;
    await doc.dispatch('click', link, { preventDefault() { prevented = true; } });
    assert.equal(prevented, true);
    assert.deepEqual(alerts, [['eval_run.page.runAgainNone', 'warning']]);
});

test('지금 version 에 있는 Eval Case 가 생기면 링크가 다시 켜지고 원래 tooltip 으로 돌아온다', async () => {
    rows = [onVersion];
    const { VersionBar } = await import('../admin/version/version-bar.js');
    await VersionBar.refresh();
    await settle();

    assert.equal(link.getAttribute('aria-disabled'), null);
    assert.equal(link.dataset.tooltip, 'show-tip');

    let prevented = false;
    await doc.dispatch('click', link, { preventDefault() { prevented = true; } });
    assert.equal(prevented, false);
});
