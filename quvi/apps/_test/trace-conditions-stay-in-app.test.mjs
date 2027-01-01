// Purpose: incident — web_quvi TraceFilterKeepsContextPathTest, moved with the screen. 2026-11-03 (#2758) Trace's condition form
// was drawn with an action that dropped the context path, so under a context path Search, Set and the custom period left the app
// (404). The app's frame is that case again: the sandbox blocks form submission (no allow-forms) and anything that leaves the
// frame finds no page. So the screen draws no form and no address outside the app; Search, Set and Enter in a field carry the
// conditions — as the form's GET did — to `/admin/trace?…` inside the frame, and a carried condition's × drops only itself.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host } from './fake-host.mjs';
import { traceTools } from './trace-tools.mjs';
import { tracePage, lastCall, tracePageOf } from './trace-page.mjs';

traceTools.workflows(() => tracePageOf([], { page: 0, totalElements: 60 }));
traceTools.sessions(() => tracePageOf([]));
traceTools.summary(({ since }) => ({ since: since || '10m', from: '2026-12-16T10:00:00', turns: 1, errors: 0, signals: 0 }));

const doc = await tracePage('/admin/trace?view=workflow&days=30&userId=user1&exactUser=true&group=g1&groupLabel=G&page=2',
    { roles: ['SYSTEM_ADMIN'] });
const { TraceList } = await import('../admin/trace/trace-list.js');
const { frameLocation } = await import('../admin/core/frame-history.js');
await TraceList.open();

const root = () => doc.getElementById('history-content');
const address = () => Object.fromEntries(new URLSearchParams(frameLocation.search));

test('화면은 form 을 그리지 않고, 모든 링크가 앱 안의 주소다', () => {
    assert.equal(root().querySelectorAll('form').length, 0);
    const hrefs = root().querySelectorAll('a[href]').map(a => a.getAttribute('href'));
    assert.ok(hrefs.length > 10);
    assert.deepEqual(hrefs.filter(h => !h.startsWith('/admin/trace')), []);
});

test('검색은 조건 칸의 값을 주소로 옮겨 같은 화면을 다시 연다 — 꺼진 칸·빈 칸은 싣지 않는다', async () => {
    root().querySelector('input[name="question"]').value = '잔액';
    root().querySelector('select[name="status"]').value = 'error';
    root().querySelector('input[name="hasSignal"]').checked = true;
    await doc.dispatch('click', root().querySelector('.admin-filter-actions [data-trace-submit]'));
    assert.equal(frameLocation.pathname, '/admin/trace');
    assert.deepEqual(address(), { view: 'workflow', days: '30', exactUser: 'true', group: 'g1', groupLabel: 'G', question: '잔액',
        userId: 'user1', status: 'error', hasSignal: 'true' });
    const args = lastCall('ListWorkflows', 'workflows');
    assert.equal(args.question, '잔액');
    assert.equal(args.status, 'error');
    assert.equal(args.page, 0);
});

test('칸의 Enter 도 검색이고, [직접] 을 열면 프리셋 대신 날짜 칸이 실린다', async () => {
    await doc.dispatch('click', root().querySelector('#tracePeriodCustom'));
    assert.equal(root().querySelector('#traceRange').hidden, false);
    root().querySelector('input[name="startFrom"]').value = '2026-12-01T09:30';
    await doc.dispatch('keydown', root().querySelector('input[name="startFrom"]'), { key: 'Enter' });
    assert.equal(address().days, undefined);
    assert.equal(address().startFrom, '2026-12-01T09:30');
    assert.equal(lastCall('ListWorkflows', 'workflows').startFrom, '2026-12-01T09:30:00');
    assert.equal(root().querySelector('#tracePeriodCustom').getAttribute('class'), 'segmented__option segmented__option--active');
});

test('요약의 [적용] 은 창 칸을 목록 조건과 함께 싣는다', async () => {
    root().querySelector('.trace-summary__since').value = '45m';
    await doc.dispatch('click', root().querySelector('.trace-summary__set'));
    assert.equal(address().since, '45m');
    assert.equal(address().startFrom, '2026-12-01T09:30');
    assert.deepEqual(lastCall('ListWorkflows', 'summary'), { view: 'summary', since: '45m' });
});

test('넘어온 조건 칩의 × 는 그 조건만 빼고 쪽은 처음으로 — 묶음을 빼면 그 이름도 뺀다', () => {
    const drop = name => new URLSearchParams(root().querySelector(`a[data-drop="${name}"]`).getAttribute('href').split('?')[1]);
    const group = drop('group');
    assert.equal(group.get('group'), null);
    assert.equal(group.get('groupLabel'), null);
    assert.equal(group.get('exactUser'), 'true');
    assert.equal(group.get('page'), null);
    assert.equal(drop('exactUser').get('exactUser'), null);
    assert.equal(drop('exactUser').get('group'), 'g1');
});

test('모두 지우기는 그 탭의 첫 화면이다', () => {
    assert.equal(root().querySelector('.trace-chips__clear').getAttribute('href'), '/admin/trace?view=workflow');
});

test('목록을 못 읽으면 조건 줄은 남아 고쳐 다시 찾을 수 있고, 목록 자리는 「결과 없음」 이 아니라 못 읽었다고 말한다', async () => {
    traceTools.workflows(() => host.toolError('quvi-data is down'));
    await doc.dispatch('click', root().querySelector('.admin-filter-actions [data-trace-submit]'));
    assert.ok(root().querySelector('#traceFilters input[name="userId"]'));
    assert.equal(root().querySelector('.admin-table-empty p').textContent, '불러오지 못했습니다');
    assert.equal(root().querySelector('.admin-pagination'), null);
});
