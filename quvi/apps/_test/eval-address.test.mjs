// Purpose: invariant — web_quvi eval-address 이식(주소 규칙 module 을 통째로 옮겼다 — Eval Cases 화면도 같은 module 을 쓴다). Eval 화면이 보고 있는 것(고른 run·견주는 base·거르기·연 Eval Case·page)은 주소에 살고 기본값은
// 적히지 않으며, Run 페이지의 거르기는 서버가 case_key 로 짝지은 결과를 그대로 나눈다. 브라우저 없이 돈다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
    parseRunsAddress, runsAddress, parseRunAddress, runAddress, effectiveShow, rowMatchesShow, showCounts,
    rowMatchesQuery, rowNo, isUnidentifiedRow, parseCasesAddress, casesAddress, withFilter, classifyAxisOf, isBareCasesSearch, noiseRange,
    bareTable, clampPage, pageWindow, needsListReload
} from '../admin/eval/eval-address.js';

test('세 화면의 주소 ↔ 상태가 왕복하고 기본값은 주소에 적히지 않는다', () => {
    assert.equal(runsAddress(parseRunsAddress('')), '');
    for (const a of ['?version=37&by=user1&page=2', '?page=3', '?by=user1&sort=pass,desc&page=2']) {
        assert.equal(runsAddress(parseRunsAddress(a)), a, a);
    }
    assert.equal(runsAddress(parseRunsAddress('?sort=time,desc')), '', '기본 정렬은 주소에 적지 않는다');
    assert.equal(runsAddress(parseRunsAddress('?sort=llm,asc')), '', '서버가 모르는 열은 기본 정렬이다');

    assert.equal(runAddress(parseRunAddress('/admin/eval/runs/142', '')), '');
    for (const a of ['?compare=139', '?base=main&show=worse', '?show=all&q=stores']) {
        assert.equal(runAddress(parseRunAddress('/admin/eval/runs/142', a)), a, a);
    }
    assert.equal(parseRunAddress('/admin/eval/runs/142', '').runId, 142);

    const base = '/admin/eval/cases';
    assert.equal(casesAddress(base, parseCasesAddress(base, '')), base);
    for (const a of ['?by=duplicates&group=abc', '?group=orders%2Cstores&group=customers&changed=1', '?q=net&searchIn=both&evalCaseIds=1-3%2C7&status=fail&page=2',
        '?run=142', '?ofRun=142', '?table=orders&column=net_amount', '?by=none']) {
        assert.equal(casesAddress(base, parseCasesAddress(base, a)), base + a, a);
    }
    assert.equal(casesAddress(base, parseCasesAddress(base + '/7', '?q=x')), base + '/7?q=x');
});

test('연 Eval Case 의 주소에는 목록 page 가 따라가지 않고, 거르기를 바꾸면 첫 page 로 돌아간다', () => {
    const base = '/admin/eval/cases';
    const s = parseCasesAddress(base, '?page=3&status=fail');
    assert.equal(casesAddress(base, Object.assign({}, s, { no: 12 })), base + '/12?status=fail');
    assert.equal(withFilter(s, { status: 'pass' }).page, 0);
    assert.equal(withFilter(s, { page: 5 }).page, 5);
});

test('주소의 page 는 사람이 보는 번호(1 부터)이고 상태는 서버 목록처럼 0 부터다', () => {
    const base = '/admin/eval/cases';
    assert.equal(parseCasesAddress(base, '?page=3').page, 2);
    assert.equal(parseCasesAddress(base, '?page=1').page, 0);
    assert.equal(casesAddress(base, parseCasesAddress(base, '?page=1')), base, '첫 page 는 적지 않는다');
    assert.equal(parseCasesAddress(base, '?page=0').page, 0);
    assert.equal(parseRunsAddress('?page=2').page, 1);
    assert.equal(runsAddress({ page: 1 }), '?page=2');
});

test('판정 거르기·연 것·page 만 바뀌면 서버 목록을 다시 받지 않는다', () => {
    const base = '/admin/eval/cases';
    const a = parseCasesAddress(base, '?q=x');
    assert.equal(needsListReload(a, parseCasesAddress(base, '?q=x&status=fail')), false);
    assert.equal(needsListReload(a, parseCasesAddress(base + '/7', '?q=x')), false);
    assert.equal(needsListReload(a, parseCasesAddress(base, '?q=y')), true);
    assert.equal(needsListReload(a, parseCasesAddress(base, '?q=x&group=A')), true);
    assert.equal(needsListReload(parseCasesAddress(base, '?group=A'), parseCasesAddress(base, '?group=B')), true);
    assert.equal(needsListReload(a, parseCasesAddress(base, '?q=x&run=3')), true, '고른 run 은 목록의 결과를 바꾼다');
    assert.equal(needsListReload(a, parseCasesAddress(base, '?q=x&ofRun=3')), true, 'run 의 Eval Case 로 좁히면 목록이 바뀐다');
});

test('page 는 범위 안으로 붙고, 페이지 바는 처음·끝과 앞뒤 둘을 보인다', () => {
    assert.equal(clampPage(9, 3), 3);
    assert.equal(clampPage(0, 0), 1);
    assert.deepEqual(pageWindow(1, 1), [1]);
    assert.deepEqual(pageWindow(5, 10), [1, null, 3, 4, 5, 6, 7, null, 10]);
    assert.deepEqual(pageWindow(2, 4), [1, 2, 3, 4]);
});

test('모르는 값·짝 없는 값은 기본값으로 떨어진다', () => {
    const base = '/admin/eval/cases';
    assert.equal(parseCasesAddress(base, '?by=nope').by, 'tables');
    assert.equal(parseCasesAddress(base, '?status=maybe').status, 'all');
    assert.equal(parseCasesAddress(base, '?table=orders').table, '', 'column 없는 table 은 거르기가 아니다');
    assert.deepEqual(parseCasesAddress(base, '?by=none&group=x&changed=1').groups, []);
    assert.equal(parseCasesAddress(base, '?by=none&changed=1').changed, false, '분류가 없으면 바뀐 묶음도 없다');
    assert.equal(parseRunAddress('/admin/eval/runs/9', '?compare=0').compare, null);
    assert.equal(parseRunAddress('/admin/eval/runs/9', '?compare=5&base=main').base, '', 'run 을 고르면 그것이 base 다');
    assert.equal(parseRunsAddress('?page=-1').page, 0);
    assert.equal(parseCasesAddress(base, '?pin=42').run, 42, '고정한 run 의 옛 이름(pin)도 같은 run 이다');
    assert.equal(parseCasesAddress(base, '?pin=-3').run, null);
    assert.equal(classifyAxisOf('tables'), 'HETEROGENEOUS');
    assert.equal(classifyAxisOf('none'), null);
    assert.ok(isBareCasesSearch(''));
    assert.ok(!isBareCasesSearch('?q=a'));
});

const P = (b) => ({ bucket: b });
const ROWS = [
    { displayNo: 1, question: 'Monthly net sales', change: 'WORSE', now: P('FAIL'), before: P('PASS') },
    { displayNo: 2, question: 'Top customers', change: 'BETTER', now: P('PASS'), before: P('FAIL') },
    { displayNo: 3, question: 'Grain to range', change: 'CHANGED', now: P('RANGE'), before: P('GRAIN') },
    { displayNo: 4, question: 'Still bad', change: 'SAME', now: P('FAIL'), before: P('FAIL') },
    { displayNo: 5, question: 'Fine', change: 'SAME', now: P('PASS'), before: P('PASS') },
    { displayNo: 6, question: 'New here', change: 'ONLY_NOW', now: P('PASS'), before: null },
    { displayNo: 7, question: 'Left out', change: 'ONLY_BEFORE', now: null, before: P('PASS') },
    { displayNo: 8, question: 'Pending', change: 'NOT_JUDGED', now: P('NOT_JUDGED'), before: P('FAIL') }
];

test('Run 페이지의 거르기는 서버의 change 를 그대로 나누고, 이 run 에 없는 case 는 "전부" 에 들지 않는다', () => {
    assert.deepEqual(showCounts(ROWS), { changed: 3, worse: 1, better: 1, still: 1, all: 7, gone: 1 });
    assert.ok(rowMatchesShow(ROWS[3], 'still'), '두 run 모두 Fail 이면 여전히 실패다');
    assert.ok(!rowMatchesShow(ROWS[2], 'still'), 'Grain → Range 는 실패가 아니다');
    assert.ok(!rowMatchesShow(ROWS[7], 'still'), '판정이 없는 쪽이 있으면 여전히 실패로 세지 않는다');
    const failToUndecidable = { displayNo: 9, change: 'BETTER', now: P('UNDECIDABLE'), before: P('FAIL') };
    assert.deepEqual(['better', 'still'].filter(s => rowMatchesShow(failToUndecidable, s)), ['better'],
        'Fail → Undecidable 은 나아짐에만 들고 여전히 실패에는 들지 않는다');
    assert.ok(!rowMatchesShow({ change: 'SAME', now: P('GRAIN'), before: P('GRAIN') }, 'still'), 'Grain 이 이어져도 실패가 아니다');
    assert.equal(effectiveShow({ show: '' }, true, ROWS), 'changed');
    assert.equal(effectiveShow({ show: '' }, false, ROWS), 'all');
    assert.equal(effectiveShow({ show: 'worse' }, false, ROWS), 'worse');
    const nothingChanged = ROWS.filter(r => !rowMatchesShow(r, 'changed'));
    assert.equal(effectiveShow({ show: '' }, true, nothingChanged), 'all', '바뀐 것이 없으면 빈 표 대신 전부로 연다');
});

test('Run 페이지 검색은 번호와 질문 글을 찾는다', () => {
    assert.ok(rowMatchesQuery(ROWS[0], '#1'));
    assert.ok(rowMatchesQuery(ROWS[0], 'net sales'));
    assert.ok(!rowMatchesQuery(ROWS[1], '#1'));
    assert.ok(rowMatchesQuery({ displayNo: 9, viewDisplayNo: 4, question: '' }, '4'), '지금 version 의 번호로도 찾는다');
    const gone = { displayNo: null, viewDisplayNo: null, baseDisplayNo: 7, question: '' };
    assert.equal(rowNo(gone), 7, '이 run 에 없는 행은 기준 쪽 번호를 보인다');
    assert.ok(rowMatchesQuery(gone, '#7'), '보이는 번호로 찾는다');
    assert.equal(rowNo({ displayNo: 9, viewDisplayNo: 4, baseDisplayNo: 7 }), 4, '지금 version 의 번호가 먼저다');
    assert.ok(!rowMatchesQuery({ displayNo: 9, viewDisplayNo: 4, baseDisplayNo: 7, question: '' }, '7'), '보이지 않는 기준 쪽 번호로는 찾지 않는다');
});

test('이 run 에 없고 번호도 질문도 없는 행만 "어느 Eval Case 인지 알 수 없는 행" 으로 따로 보인다', () => {
    const blank = { now: null, displayNo: null, viewDisplayNo: null, baseDisplayNo: null, question: '' };
    assert.ok(isUnidentifiedRow(blank));
    assert.ok(!isUnidentifiedRow(Object.assign({}, blank, { baseDisplayNo: 7 })), '기준 쪽 번호가 있으면 번호가 단서다');
    assert.ok(!isUnidentifiedRow(Object.assign({}, blank, { question: 'net sales' })), '질문이 있으면 질문이 단서다');
    assert.ok(!isUnidentifiedRow(Object.assign({}, blank, { now: { bucket: 'PASS' } })), '이 run 에 있는 행은 해당하지 않는다');
});

test('흔들림 폭은 같은 version·model·Effort Preset·채점 설정으로 끝난 run 이 둘 이상이고 Pass 수가 달라졌을 때만 선다', () => {
    const run = (id, v, pass, extra) => Object.assign({ id, versionId: v, passCount: pass, totalCount: 77, status: 'COMPLETED',
        llmModelName: 'm', evalSettingsDigest: 'd', branchName: 'b' }, extra || {});
    assert.equal(noiseRange([run(1, 37, 60)]), null);
    assert.equal(noiseRange([run(1, 37, 60), run(2, 37, 64, { llmModelName: 'other' })]), null, '다른 model 은 다른 조건이다');
    assert.equal(noiseRange([run(1, 37, 60, { effortPreset: 'low' }), run(2, 37, 64, { effortPreset: 'high' })]), null,
        '다른 Effort Preset 으로 돈 run 은 다른 조건이다');
    assert.equal(noiseRange([run(1, 37, 60), run(2, 37, 64, { status: 'CANCELLED' })]), null, '끝나지 않은 run 은 세지 않는다');
    assert.deepEqual(noiseRange([run(3, 38, 50), run(1, 37, 60), run(2, 37, 64), run(4, 37, 61)]),
        { versionId: 37, branchName: 'b', versionNumber: undefined, count: 3, min: 60, max: 64, total: 77 });
    assert.equal(noiseRange([run(1, 37, 60), run(2, 37, 60)]), null, 'Pass 수가 한 번도 달라지지 않았으면 가늠할 폭이 없다');
    assert.equal(noiseRange([run(5, 38, 50), run(6, 38, 50), run(1, 37, 60), run(2, 37, 64)]), null,
        '가장 최근 묶음에 폭이 없으면 더 오래된 묶음의 폭으로 넘어가지 않는다');
});

test('흔들림 폭은 다른 Eval Case 를 고른 run 이나 사이에 Branch 를 고친 run 을 같은 조건으로 묶지 않는다', () => {
    const run = (id, pass, extra) => Object.assign({ id, versionId: 37, passCount: pass, totalCount: 1, status: 'COMPLETED',
        llmModelName: 'm', evalSettingsDigest: 'd', branchName: 'b', settingsVersionId: 901, caseSetDigest: 'c1' }, extra || {});
    assert.equal(noiseRange([run(2, 0, { caseSetDigest: 'c2' }), run(1, 1)]), null,
        '건수가 같아도 다른 Eval Case 를 돈 run 은 다른 조건이다');
    assert.equal(noiseRange([run(2, 0, { settingsVersionId: 902 }), run(1, 1)]), null,
        '사이에 Eval Case 상한을 고친 run 은 다른 조건이다');
    assert.equal(noiseRange([run(4, 0, { settingsVersionId: 902 }), run(3, 0, { caseSetDigest: 'c2' }), run(2, 1), run(1, 0)]).count, 2,
        '같은 설정 복사본·같은 Eval Case 묶음을 돈 run 만 센다');
});

test('흔들림 폭은 다른 client 나 다른 모델이 답한 run 을 같은 조건으로 묶지 않는다', () => {
    const client = { name: 'cli', version: '1.0', model: 'model-a', effort: 'high' };
    const run = (id, pass, extra) => Object.assign({ id, versionId: 37, passCount: pass, totalCount: 10, status: 'COMPLETED',
        evalSettingsDigest: 'd', branchName: 'b', caseSetDigest: 'c1' }, extra || {});
    const agent = (id, pass, changed) => run(id, pass, { mode: 'agentDriven', client: Object.assign({}, client, changed || {}) });
    assert.equal(noiseRange([agent(2, 8), agent(1, 5)]).count, 2, '같은 client 가 답한 run 은 같은 조건이다');
    [{ name: 'other' }, { version: '1.1' }, { model: 'model-b' }, { effort: null }].forEach((changed) => {
        assert.equal(noiseRange([agent(2, 8, changed), agent(1, 5)]), null, JSON.stringify(changed) + ' 이 다르면 다른 조건이다');
    });
    assert.equal(noiseRange([run(2, 8, { mode: 'agentDriven', client: null }), run(1, 5, { mode: 'continuous', client: null })]), null,
        '밖의 agent 가 답한 run 과 서버가 돈 run 은 다른 조건이다');
    assert.equal(noiseRange([run(2, 8, { mode: 'sequential' }), run(1, 5, { mode: 'continuous' })]).count, 2,
        '서버가 돈 run 의 순차·연속은 조건이 아니다');
});

test('SQL 이 schema 를 붙여 적은 테이블도 그 테이블이다', () => {
    assert.equal(bareTable('SALES.Orders'), 'orders');
});
