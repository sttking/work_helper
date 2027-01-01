// Purpose: incident — web_quvi eval-runs-duration-tooltip-below 이식. 2026-12-08 Eval Run 목록 맨 위 행의 걸린 시간 말풍선이
// 위로 열려 표 머리 줄 뒤로 들어갔고, 글자만으로는 무엇을 잰 시간인지 읽히지 않았다(UX-1208-28). 행의 걸린 시간에 '전체' 라벨을
// 글로 붙이고, 그 설명은 표 머리의 i 가 한 번 말한다 — 행에는 말풍선이 없다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runsPage } from './eval-page.mjs';

const { doc } = await runsPage({ runList: { content: [{ id: 7, status: 'COMPLETED', totalCount: 3, passCount: 1, triggeredBy: 'user1',
    startedAt: '2020-03-04T17:06:07', finishedAt: '2020-03-04T17:08:07' }], totalElements: 1, totalPages: 1, triggeredByOptions: ['user1'] } });

test('걸린 시간은 \'전체\' 라벨을 글로 달고, 행에는 말풍선을 달지 않는다', () => {
    const body = doc.getElementById('evalRunsBody');
    const label = body.querySelector('.eval__time-label');
    assert.ok(label, '걸린 시간 이름표가 있다');
    assert.equal(label.textContent, 'eval_run.time.label.total');
    assert.equal(label.getAttribute('data-tooltip'), null);
    assert.equal(body.querySelector('[data-tooltip="eval_run.list.durationTooltip"]'), null);
});

test('그 설명은 표 머리의 시간 칸에서 정렬 손잡이 옆 i 가 한 번 말한다', () => {
    const th = doc.querySelector('th[data-sort="time"]');
    assert.ok(th.querySelector('[data-info-tip="eval_run.list.durationTooltip"]'), th.outerHTML);
});
