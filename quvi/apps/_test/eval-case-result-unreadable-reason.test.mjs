// Purpose: incident — web_quvi eval-case-result-unreadable-reason 이식. 2026-12-12 (UX-1212-06) 문법이 틀린 Gold SQL 을 실행한 Test
// Case 상세에서 Gold SQL 위 줄은 'SQL 을 읽지 못함 — line N, col M 근처를 확인해 주세요' 인데, 아래 결과 칸의 이유는 같은 실패를 파서
// 원문(반말·구현 용어)으로 붙여 한 화면의 말투가 갈렸다. 결과 칸의 이유도 파서 꼬리만 같은 문장(자리만)으로 서고 앞부분(어느 SQL 인가·턴의
// 종류 구절)은 남으며, 원문은 title 로 간다. 자리가 없거나 파서 문구가 아닌 사유는 그대로 보인다. 앱에서는 화면 모듈이 그린 Eval Case
// 페이지의 결과 칸에 그린다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { casesPage, evalCase } from './eval-cases-page.mjs';

const ID = 7;
const GOLD_UNREADABLE = "Gold SQL 을 실행할 수 없습니다: SQL 을 구문 트리로 분해하지 못했습니다 - DB 가 낸 오류가 아니라서 DB 에서 직접"
    + " 실행하면 정상일 수 있습니다. 표시된 위치는 실제 원인보다 앞일 수 있습니다: 'WHERE' 부터 읽지 못했다 - 문법이 틀렸거나"
    + " 아직 이식되지 않은 구문이다 (line 1, col 7)";

const { doc } = await casesPage({ address: '/admin/eval/cases/' + ID, tests: [evalCase(ID, ID)], history: [] });
const { EvalResultRenderer: Renderer } = await import('../admin/eval/eval-result-renderer.js');

function reasonAfter(result) {
    Renderer.renderEvalArea(ID, result);
    return doc.getElementById(`eval-eval-slot-${ID}`).querySelector('.eval__eval-reason');
}

test('Gold SQL 을 읽지 못해 끝난 실행의 이유는 주어를 남기고 파서 꼬리만 Gold SQL 위 줄과 같은 문장이며, 원문은 title 로 간다', () => {
    const reason = reasonAfter({ isPass: false, overallPassed: false, resultFailReason: GOLD_UNREADABLE });
    assert.ok(reason, '이유 칸이 선다');
    assert.match(reason.textContent, /Gold SQL 을 실행할 수 없습니다: eval_case\.slRefs\.analysisFailedAt 1 7/);
    assert.doesNotMatch(reason.textContent, /읽지 못했다|이식되지 않은|정상일 수 있습니다/);
    const titled = reason.querySelector('[title]');
    assert.equal(titled.getAttribute('title'), GOLD_UNREADABLE);
});

test('멀티턴 turn 이유는 서버가 앞에 붙인 종류 구절을 남기고 파서 꼬리만 같은 문장으로 선다', () => {
    const turnReason = 'SQL 을 내야 하는데 오류로 끝났습니다 / ' + GOLD_UNREADABLE;
    const reason = reasonAfter({
        overallPassed: false,
        turnResults: [{ turnIndex: 0, goldSql: 'SELECT', overallPassed: false, resultFailReason: turnReason }],
    });
    assert.match(reason.textContent,
        /SQL 을 내야 하는데 오류로 끝났습니다 \/ Gold SQL 을 실행할 수 없습니다: eval_case\.slRefs\.analysisFailedAt 1 7/);
    assert.doesNotMatch(reason.textContent, /읽지 못했다/);
    assert.equal(reason.querySelector('[title]').getAttribute('title'), turnReason);
});

test('자리가 붙었어도 파서 문구가 아닌 사유는 그대로 보인다', () => {
    const notParser = 'JSON 을 해석하지 못했습니다 (line 2, col 3)';
    const reason = reasonAfter({ isPass: false, overallPassed: false, resultFailReason: notParser });
    assert.match(reason.textContent, /JSON 을 해석하지 못했습니다 \(line 2, col 3\)/);
    assert.equal(reason.querySelector('[title]'), null);
});

test('자리가 없는 사유는 사람이 쓴 문장이라 그대로 보이고 title 을 달지 않는다', () => {
    const reason = reasonAfter({ isPass: false, overallPassed: false, resultFailReason: '행 수가 다릅니다' });
    assert.match(reason.textContent, /행 수가 다릅니다/);
    assert.equal(reason.querySelector('[title]'), null);
});
