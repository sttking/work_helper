// Purpose: boundary — the app↔host seam that replaces web_quvi's `/api/admin/resources-versions*` REST. The list and the point view
// go out as ReadResources area resourcesVersions, view history, with the screen's conditions as its filters (the text one as text),
// empty ones left out and the point view told by `at`, and come back as the `data` web_quvi's REST returned. A restore goes out as the edit tool of the item's kind — EditUniverses
// assignmentCondition with entryId for an Assignment Condition, EditResources op restore in the area that saves the item otherwise —
// and resolves to the person's decision `{ message, entryId, warnings? }`, whose warning codes the screen shows as web_quvi did. A
// refused or declined call rejects with the server's words. The restore button stands only for the roles that may restore.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { host, rv, historyCalls, resourcesVersionsPage } from './resources-versions-page.mjs';

const { doc, screen } = await resourcesVersionsPage('?group=dbSource&q=orders&from=2026-12-01&page=2');
const { ResourcesVersionsAPI } = await import('../admin/core/resources-versions-api.js');
const { frameHistory, frameLocation } = await import('../admin/core/frame-history.js');
const { useRoles } = await import('../admin/core/roles.js');

const applied = result => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result } });
const callsTo = name => host.calls.filter(c => c.name === name).map(c => c.arguments);
const view = (kind, over) => Object.assign({
    entry: { id: 'e-1', at: '2026-12-01T00:00:00.123Z', actor: 'user1', kind, key: 'db:7', label: 'warehouse', universeId: 3,
        op: 'UPDATE', before: { host: 'a' }, after: { host: 'b' }, secrets: [], restoredFrom: null, note: null },
    number: 'r58', group: 'dbSource', restorable: true, notRestorable: null
}, over);

beforeEach(() => {
    host.calls.length = 0;
    useRoles(null);
});

test('기록 목록은 ReadResources resourcesVersions 의 view history — 화면의 조건이 거르기가 되고 빈 조건은 싣지 않으며, 답은 web_quvi REST 의 data 그대로다', async () => {
    const page = { total: 1, page: 0, size: 50, items: [view('DB_SOURCE')], sort: null };
    rv.list = () => page;
    assert.deepEqual(await ResourcesVersionsAPI.list({ page: 0, size: 50, group: '', q: 'orders', actor: null, sort: 'actor,asc' }), page);
    assert.deepEqual(callsTo('ReadResources'), [{ area: 'resourcesVersions', view: 'history',
        filters: { page: 0, size: 50, text: 'orders', sort: 'actor,asc' } }]);
});

test('몸이 창으로 잘려 오면 nextOffset 을 따라 이어 읽어 한 덩어리로 푼다', async () => {
    const whole = JSON.stringify({ total: 1, page: 0, size: 50, items: [view('DB_SOURCE')], sort: null });
    const screenRead = host.tools.ReadResources;
    host.tools.ReadResources = a => {
        const from = a.offset || 0, to = Math.min(whole.length, from + 40);
        return { success: true, data: { view: 'history', totalChars: whole.length, offset: from,
            nextOffset: to < whole.length ? to : null, bodyText: whole.slice(from, to) } };
    };
    try {
        assert.deepEqual(await ResourcesVersionsAPI.list({ page: 0 }), JSON.parse(whole));
    } finally {
        host.tools.ReadResources = screenRead;
    }
});

test('화면이 주소의 조건·page 로 처음 읽는다', async () => {
    rv.list = () => ({ total: 120, page: 1, size: 50, items: [] });
    await screen.open();
    await host.settle();
    assert.deepEqual(historyCalls()[0], { page: 1, size: 50, group: 'dbSource', text: 'orders', from: '2026-12-01' });
    assert.equal(doc.querySelector('[data-cv="pageInfo"]').textContent, '2 / 3');
});

test('시점 보기는 같은 view 에 at 을 실은 것 — 받은 시각 그대로 묻고, view 가 items 에 싸 준 목록을 배열로 푼다', async () => {
    const items = [{ kind: 'DB_SOURCE', group: 'dbSource', key: 'db:7', label: 'warehouse', state: { host: 'b' }, unreadable: false,
        lastNumber: 'r58', lastAt: '2026-12-01T00:00:00.123Z' }];
    rv.state = () => ({ items });
    assert.deepEqual(await ResourcesVersionsAPI.state('2026-12-01T00:00:00.123456Z', ''), items);
    assert.deepEqual(await ResourcesVersionsAPI.state('2026-12-01T00:00:00Z', 'universe'), items);
    assert.deepEqual(historyCalls(), [{ at: '2026-12-01T00:00:00.123456Z' }, { at: '2026-12-01T00:00:00Z', group: 'universe' }]);

    host.calls.length = 0;
    frameHistory.replaceState(null, '', '/admin/resources-versions?tab=point&at=2026-12-01T00:00:00.123456Z&pointGroup=dbSource');
    await screen.open();
    await host.settle();
    assert.deepEqual(historyCalls().filter(f => f.at), [{ at: '2026-12-01T00:00:00.123456Z', group: 'dbSource' }]);
    assert.match(doc.querySelector('[data-cv="pointRows"]').innerHTML, /point-item__name">warehouse</);
    frameHistory.replaceState(null, '', '/admin/resources-versions');
});

test('되돌리기는 항목의 종류가 고르는 편집 도구다 — Assignment Condition 은 EditUniverses, 그 밖은 EditResources 의 그 영역', async () => {
    const done = { message: 'set back', entryId: 'e-9' };
    host.tools.EditUniverses = () => applied(done);
    host.tools.EditResources = () => applied(done);
    const areas = {
        TABLE_OWNER: 'tableOwners', DB_SOURCE: 'dbSources', EXECUTE_AS: 'dbSourceExecuteAs', WRITES: 'dbSourceWrites',
        MCP_SERVER: 'mcpServers', TOOL_POLICY: 'mcpGatewayToolPolicies', TOOL_POLICY_DEFAULT: 'mcpGatewayToolPolicies',
        GUARDRAIL_RULE: 'mcpGuardrail', GUARDRAIL_MODE: 'mcpGuardrail', ATTRIBUTE_MAPPING: 'attributeMapping'
    };
    for (const kind of Object.keys(areas)) {
        assert.deepEqual(await ResourcesVersionsAPI.restore(view(kind).entry), done, kind);
    }
    assert.deepEqual(callsTo('EditResources'), Object.values(areas).map(area => ({ area, op: 'restore', id: 'e-1' })));

    assert.deepEqual(await ResourcesVersionsAPI.restore(view('UNIVERSE_ASSIGNMENT').entry), done);
    assert.deepEqual(callsTo('EditUniverses'), [{ op: 'assignmentCondition', universeId: 3, entryId: 'e-1' }]);

    host.calls.length = 0;
    for (const kind of ['UNIVERSE', 'API_KEY', 'PIPELINE']) {
        await assert.rejects(ResourcesVersionsAPI.restore(view(kind).entry), kind);
    }
    assert.deepEqual(host.calls, [], 'a kind nothing restores calls no tool');
});

test('사람이 카드를 물리거나 도구가 거절하면 그 말로 reject 한다', async () => {
    host.tools.EditResources = () => ({ success: true, data: { decidedBy: 'user1', decision: 'cancel', result: 'Cancelled by the person.' } });
    await assert.rejects(ResourcesVersionsAPI.restore(view('DB_SOURCE').entry), /Cancelled by the person\./);
    host.tools.EditResources = () => host.toolError('Resources Version r58 cannot be restored: the item was deleted.');
    await assert.rejects(ResourcesVersionsAPI.restore(view('DB_SOURCE').entry), /cannot be restored: the item was deleted/);
});

test('되돌린 저장이 남긴 경고 코드는 web_quvi 처럼 화면 언어의 경고로 띄우고, 모르는 코드는 코드 그대로 띄운다', async () => {
    const shown = [];
    globalThis.SemanticUtils = { showAlert: (message, type) => shown.push([type, message]) };
    globalThis.ConfirmDialog = { show: async () => true };
    const known = 'resources.db.warning.CATALOG_UNQUALIFIED';
    globalThis.I18n.has = k => k === known;
    rv.list = () => ({ total: 1, page: 0, size: 50, items: [view('DB_SOURCE')] });
    host.tools.EditResources = () => applied({ message: 'set back', entryId: 'e-9', warnings: ['CATALOG_UNQUALIFIED', 'NEW_CODE'] });
    await screen.open();
    await host.settle();
    doc.querySelector('[data-open="e-1"]').click();
    doc.querySelector('[data-restore="e-1"]').click();
    await host.settle();
    assert.deepEqual(callsTo('EditResources'), [{ area: 'dbSources', op: 'restore', id: 'e-1' }]);
    assert.deepEqual(shown, [
        ['success', 'resources_version.restored r58'],
        ['warning', known],
        ['warning', 'NEW_CODE']
    ]);
    assert.equal(new URLSearchParams(frameLocation.search).get('page'), null, 'a restore reads the first page again');
    globalThis.I18n.has = () => false;
});

test('되돌리기 단추는 되돌릴 수 있는 역할에게만 선다 — 읽는 Auditor 에게는 서지 않는다', async () => {
    rv.list = () => ({ total: 1, page: 0, size: 50, items: [view('DB_SOURCE')] });
    useRoles(['AUDITOR']);
    await screen.open();
    await host.settle();
    doc.querySelector('[data-open="e-1"]').click();
    assert.equal(doc.querySelector('[data-restore="e-1"]'), null);
    assert.ok(doc.querySelector('[data-jump="e-1"]'), 'the point view jump stays');

    useRoles(['ACCESS_ADMIN']);
    await screen.open();
    await host.settle();
    doc.querySelector('[data-open="e-1"]').click();
    assert.ok(doc.querySelector('[data-restore="e-1"]'));
});
