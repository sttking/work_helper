// Purpose: invariant — web_quvi TraceTabsShareConditionsTest, moved with the screen: Trace's three tabs (Workflow · Session ·
// Statistics) share one condition row. Moving between tabs, turning a page or changing the period or window leaves every
// condition but the one changed; coming back from a detail through its back link returns to those conditions and that page.
// The period is the preset when given, else the carried dates, else 7 days. On the app the same address reaches the list tool
// with the same conditions, and the drawn tab, period and page links carry them.
// Rule: WI-C13
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { tracePage, lastCall, tracePageOf } from './trace-page.mjs';
import { traceRequest, traceLinks, traceFields, backOrDefault } from '../admin/trace/trace-conditions.js';

// 오늘 — 프리셋 창이 오늘을 n 일의 하루로 세는지 날짜 그대로 본다.
const TODAY = '2026-10-29';

const query = q => new URLSearchParams(q);
const param = (url, name) => new URL(url, 'http://app').searchParams.get(name);

// web_quvi 시험의 open(view, userId, days, startFrom, channel, group) — 나머지 조건은 같은 값이다.
function open(view, userId, days, startFrom, channel, group, page = 2) {
    const q = query({ view, question: '잔액', status: 'error', hasSignal: 'true', since: '1h', universeId: '3',
        groupLabel: '지점별 신규 고객', queryType: 'GROUPED', excludeStarter: 'true', statsTab: 'tables', page: String(page) });
    if (userId) q.set('userId', userId);
    if (days != null) q.set('days', String(days));
    if (startFrom) q.set('startFrom', startFrom);
    if (channel) q.set('channel', channel);
    if (group) q.set('group', group);
    const req = traceRequest(q, TODAY);
    return { req, links: traceLinks(req, null), fields: traceFields(req, null, TODAY) };
}

test('주소로 온 조건은 목록 질의와 쪽 링크와 칸에 함께 실리고 빈 값은 없는 조건이다', () => {
    const req = traceRequest(query('view=workflow&days=30&userId=%20user1%20&status=&hasSignal=true&universeId=3&group=g1&excludeStarter=true'), TODAY);
    const links = traceLinks(req, null);
    const fields = traceFields(req, null, TODAY);
    assert.equal(req.filter.userId, 'user1');
    assert.equal(req.filter.status, null);
    assert.equal(req.filter.hasSignal, true);
    assert.equal(req.filter.universeId, 3);
    assert.equal(req.filter.group, 'g1');
    assert.equal(req.filter.exactUser, false);
    for (const part of ['userId=user1', 'hasSignal=true', 'universeId=3', 'group=g1', 'excludeStarter=true']) {
        assert.ok(links.listBase.includes(part), part);
    }
    assert.ok(!links.listBase.includes('status=') && !links.listBase.includes('exactUser='));
    assert.equal(fields.filterUserId, 'user1');
    assert.equal(fields.filterStatus, null);
    assert.equal(fields.filterGroup, 'g1');
    assert.equal(fields.filterExcludeStarter, true);
});

test('탭을 옮겨도 조건은 그대로이고 쪽과 안쪽 탭만 처음으로 간다', () => {
    const { links } = open('workflow', 'user1', 30, null, 'CHAT', 'g1');
    assert.equal(param(links.tabBase, 'view'), null);
    assert.equal(param(links.tabBase, 'statsTab'), null);
    assert.equal(param(links.tabBase, 'page'), null);
    for (const part of ['userId=user1', 'days=30', 'status=error', 'hasSignal=true', 'since=1h', 'universeId=3', 'channel=CHAT',
        'group=g1', 'queryType=GROUPED', 'excludeStarter=true']) {
        assert.ok(links.tabBase.includes(part), part);
    }
    // 한글 값은 한 번만 encode 된다 — 두 번 되면 넘어간 화면의 칸에 %EC.. 가 그대로 찍힌다.
    assert.ok(links.tabBase.includes('question=%EC%9E%94%EC%95%A1'));
});

test('쪽 링크는 지금 탭과 조건을 싣고 기간·창 링크는 자기 칸만 비운다', () => {
    const { links } = open('session', 'user1', 30, null, null, null);
    assert.equal(param(links.listBase, 'view'), 'session');
    assert.equal(param(links.listBase, 'days'), '30');
    assert.equal(param(links.periodBase, 'days'), null);
    assert.equal(param(links.periodBase, 'userId'), 'user1');
    assert.equal(param(links.sinceBase, 'since'), null);
    assert.equal(param(links.sinceBase, 'days'), '30');
});

test('상세의 목록으로는 들어온 목록의 조건과 쪽으로 가고 Trace 밖의 주소는 받지 않는다', () => {
    const req = traceRequest(query('view=session&days=30&userId=user1&question=%EC%9E%94%EC%95%A1&status=closed&page=3'), TODAY);
    const back = traceLinks(req, null).detailBack;
    assert.equal(param(back, 'view'), 'session');
    assert.equal(param(back, 'page'), '3');
    assert.equal(param(back, 'status'), 'closed');
    assert.equal(backOrDefault(back, 'workflow'), back);
    assert.equal(backOrDefault('https://evil.example/admin/trace', 'workflow'), '/admin/trace?view=workflow');
    assert.equal(backOrDefault('/admin/trace-other', 'session'), '/admin/trace?view=session');
});

test('기간은 프리셋이 이기고 없으면 실려 온 날짜 둘 다 없으면 7일이다', () => {
    assert.equal(open('workflow', null, 30, '2026-10-01T09:30', null, null).req.filter.startFrom, '2026-09-30T00:00:00');

    const custom = open('workflow', null, null, '2026-10-01T09:30', null, null);
    assert.equal(custom.req.filter.startFrom, '2026-10-01T09:30:00');
    assert.equal(custom.fields.periodCustom, true);
    assert.equal(param(custom.links.listBase, 'startFrom'), '2026-10-01T09:30');

    assert.equal(open('workflow', null, null, null, null, null).req.filter.startFrom, '2026-10-23T00:00:00');
});

test('직접 기간의 끝은 적은 분 전체를 포함하고 쪽을 넘겨도 같은 창이다', () => {
    const first = traceRequest(query('view=workflow&startFrom=2026-10-01T00:00&startTo=2026-10-31T23:59'), TODAY);
    assert.equal(first.filter.startTo, '2026-10-31T23:59:59');
    const carried = param(traceLinks(first, null).listBase, 'startTo');
    assert.equal(carried, '2026-10-31T23:59');
    assert.equal(traceFields(first, null, TODAY).rangeTo, '2026-10-31T23:59');

    // 초가 실려 와도(다른 화면의 링크) 같은 창이다 — 쪽 링크가 초를 버려도 창이 좁아지지 않는다.
    assert.equal(traceRequest(query('startFrom=2026-10-01T00:00&startTo=2026-10-31T23:59:30'), TODAY).filter.startTo, '2026-10-31T23:59:59');
    assert.equal(traceRequest(query('startFrom=2026-10-01T00:00&startTo=' + carried + '&page=1'), TODAY).filter.startTo, '2026-10-31T23:59:59');
});

test('Statistics 는 비워 둔 종류를 사용자 질문으로 세고 칸에도 그렇게 보인다', () => {
    const { fields, req } = open('stats', null, 7, null, null, null);
    assert.equal(fields.view, 'stats');
    assert.equal(fields.filterChannel, 'QUESTIONS');
    assert.equal(req.filter.channel, 'QUESTIONS');
    assert.equal(fields.statsFrom, '2026-10-23');
    assert.equal(fields.statsTo, '2026-10-29');
});

// ── 앱 위에서 — 같은 주소가 같은 조건으로 도구에 닿고, 그린 링크가 조건을 싣는다 ──

traceTools.workflows(() => tracePageOf([], { page: 2, totalElements: 120, sort: 'time,desc' }));
traceTools.sessions(() => tracePageOf([], { totalElements: 0 }));
traceTools.summary(({ since }) => ({ since: since || '10m', from: '2026-10-29T10:00:00', turns: 4, errors: 1, signals: 0 }));

const doc = await tracePage('/admin/trace?view=workflow&days=30&userId=user1&channel=CHAT&group=g1&groupLabel=G&hasSignal=true&page=2',
    { roles: ['AUDITOR'] });
const { TraceList } = await import('../admin/trace/trace-list.js');
const { frameHistory } = await import('../admin/core/frame-history.js');

test('앱: 주소의 조건이 목록 도구의 인자로 가고, 쪽·크기를 싣는다', async () => {
    await TraceList.open();
    const args = lastCall('ListWorkflows', 'workflows');
    assert.match(args.startFrom, /^\d{4}-\d{2}-\d{2}T00:00:00$/);
    delete args.startFrom;
    assert.deepEqual(args, { page: 2, limit: 20, questionChars: 4000, userId: 'user1', hasSignal: true, channel: 'CHAT', group: 'g1' });
});

test('앱: 탭 링크는 조건을 싣고 쪽을 버리며, 쪽 링크는 탭과 조건을 싣는다', () => {
    const tabs = doc.querySelectorAll('.trace-head .tabs__tab').map(a => a.getAttribute('href'));
    assert.equal(tabs.length, 3, 'Auditor 에게는 Slow Log 탭이 없다');
    for (const href of tabs) {
        assert.equal(param(href, 'userId'), 'user1');
        assert.equal(param(href, 'group'), 'g1');
        assert.equal(param(href, 'page'), null);
    }
    assert.deepEqual(tabs.map(h => param(h, 'view')), ['workflow', 'session', 'stats']);
    const pages = doc.querySelectorAll('.admin-pagination a').map(a => a.getAttribute('href'));
    assert.ok(pages.length > 0);
    for (const href of pages) {
        assert.equal(param(href, 'view'), 'workflow');
        assert.equal(param(href, 'channel'), 'CHAT');
    }
    // 켜진 목록 탭은 건수를 단다.
    assert.equal(doc.querySelector('.tabs__tab--active .tabs__count').textContent, '120');
});

test('앱: 다른 탭으로 옮기면 그 탭의 축으로 읽는다 — Session 은 종류·신호·묶음 없이', async () => {
    frameHistory.pushState(null, '', '/admin/trace?view=session&days=30&userId=user1&channel=CHAT&group=g1&hasSignal=true');
    await TraceList.open();
    const args = lastCall('ListWorkflows', 'sessions');
    delete args.startFrom;
    assert.deepEqual(args, { view: 'sessions', page: 0, limit: 20, userId: 'user1' });
    // 그 탭에 없는 조건은 칸 대신 숨은 값으로 실린다 — 탭을 오가도 풀리지 않는다.
    const hidden = doc.querySelectorAll('#traceFilters input[type="hidden"]').map(i => i.getAttribute('name') + '=' + i.getAttribute('value'));
    for (const kept of ['channel=CHAT', 'hasSignal=true', 'group=g1']) assert.ok(hidden.includes(kept), kept);
});

test('앱: System Admin 에게는 Slow Log 탭이 Trace 의 탭 줄 끝에 선다', async () => {
    const { useRoles } = await import('../admin/core/roles.js');
    useRoles(['SYSTEM_ADMIN']);
    await TraceList.open();
    const tabs = doc.querySelectorAll('.trace-head .tabs__tab').map(a => a.getAttribute('href'));
    assert.equal(tabs.at(-1), '/admin/trace/slow-log');
    useRoles(['AUDITOR']);
});
