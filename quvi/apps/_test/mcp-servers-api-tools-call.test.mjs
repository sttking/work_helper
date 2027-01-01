// Purpose: boundary — the MCP Servers screen's web_quvi addresses go out as the host's `tools/call` and come back in the shape
// web_quvi's REST answered, through the tools an agent uses and no other: the catalog (with the OAuth callback URL) and one
// server (with its whole version history) from ReadResources area mcpServers — a row turned into quvi-data's ServerView, a
// version into its VersionDetail — the checks (connection, server.json, body preview) as that area's op test, and each button
// as one EditResources op of that area with only the fields it takes. A secret typed on the screen never
// leaves the frame: the op carries the secret mark and the person types the value on the card. A tool refusal comes back as
// the Error the screen shows.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, refuse, mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';

await mcpServersPage();
const { apiGet, apiPost } = await import('../admin/core/mcp-servers-api.js');

const MCP_ROW = { id: '7', kind: 'mcpServer', alias: 'weather', name: 'com.example/weather', description: 'Weather', enabled: true,
    state: 'ACTIVE', endpoint: 'https://mcp.example.com/weather', authMode: 'OAUTH', oauthIssuer: 'https://idp.example',
    oauthClientId: 'quvi', oauthScopes: 'read', oauthClientSecretSet: true, serverJson: '{"name":"com.example/weather"}',
    inUse: { revision: 1, kind: 'REGISTER', version: '1.0.0' },
    pending: { revision: 2, kind: 'UPDATE', version: '1.1.0', requestedBy: 'user2', mine: false, memo: 'new endpoint' } };
const HOOK_ROW = { id: '9', kind: 'webhook', alias: 'alerts', name: 'Alerts', description: 'Daily alerts', enabled: false,
    state: 'ACTIVE', url: 'https://hooks.example.com/x', headers: [{ name: 'Authorization', secret: true }, { name: 'X-Team', value: 'ops' }],
    bodyTemplate: '{}', secretHeadersStored: ['Authorization'] };

const ops = {};
mcpServersTools({
    catalog: () => ({ approvalRequired: true, oauthCallbackUrl: 'https://quvi.example.com/oauth/callback', servers: [MCP_ROW, HOOK_ROW] }),
    detail: id => (id === '7' ? { ...MCP_ROW, tools: { registered: 3, skipped: [{ tool: 'x', reason: 'TOO_LONG' }] },
        versions: [{ revision: 1, kind: 'REGISTER', status: 'ACTIVE', version: '1.0.0', alias: 'weather', serverJson: '{"v":1}',
            authMode: 'NONE', requestedBy: 'user1', requestedAt: '2026-12-01T09:00', note: 'ok', mine: true }] }
        : { ...HOOK_ROW, usages: [{ source: 'MCP Event', name: 'daily' }] }),
    ops
});

function last(name) {
    return host.calls.filter(c => c.name === name).at(-1).arguments;
}

test('목록은 영역의 행을 ServerView 로 — 승인 여부·Webhook 정의·callback 주소와 함께', async () => {
    const catalog = await apiGet('/mcp-servers');
    assert.deepEqual(last('ReadResources'), { area: 'mcpServers' });
    assert.equal(catalog.approvalRequired, true);
    assert.equal(catalog.oauthCallbackUrl, 'https://quvi.example.com/oauth/callback');
    const [mcp, hook] = catalog.servers;
    assert.equal(mcp.id, 7);
    assert.equal(mcp.webhook, false);
    assert.equal(mcp.endpoint, 'https://mcp.example.com/weather');
    assert.equal(mcp.approvalRequired, true);
    assert.deepEqual([mcp.pending.revision, mcp.pending.kind, mcp.pending.status, mcp.pending.version, mcp.pending.mine],
        [2, 'UPDATE', 'PENDING', '1.1.0', false]);
    assert.equal(mcp.active.status, 'ACTIVE');
    assert.equal(hook.webhook, true);
    assert.equal(hook.endpoint, 'https://hooks.example.com/x');
    assert.deepEqual(hook.webhookDefinition, { name: 'Alerts', description: 'Daily alerts', url: 'https://hooks.example.com/x',
        headers: HOOK_ROW.headers, bodyTemplate: '{}' });
    assert.deepEqual(hook.storedSecretHeaders, ['Authorization']);
});

test('한 서버의 상세·이력·tool·쓰는 곳은 영역의 한 행에서', async () => {
    const detail = await apiGet('/mcp-servers/7');
    assert.deepEqual(last('ReadResources'), { area: 'mcpServers', id: '7' });
    assert.equal(detail.serverJson, MCP_ROW.serverJson);
    assert.equal(detail.oauthClientSecretSet, true);
    assert.deepEqual(await apiGet('/mcp-servers/7/tools'), { registered: 3, skipped: [{ tool: 'x', reason: 'TOO_LONG' }] });
    assert.deepEqual(await apiGet('/mcp-servers/9/webhook-usages'), [{ source: 'MCP Event', name: 'daily' }]);
    // 이력은 판이 상세와 함께 부른다 — 방금 읽은 그 행에서 꺼내고 다시 묻지 않는다.
    const reads = host.calls.filter(c => c.name === 'ReadResources').length;
    const versions = await apiGet('/mcp-servers/7/versions');
    assert.equal(host.calls.filter(c => c.name === 'ReadResources').length, reads);
    assert.deepEqual(versions[0], { head: { revision: 1, kind: 'REGISTER', status: 'ACTIVE', version: '1.0.0', memo: null,
        requestedBy: 'user1', requestedAt: '2026-12-01T09:00', decidedBy: null, decidedAt: null, decisionNote: 'ok', untracked: false,
        mine: true }, serverJson: '{"v":1}', alias: 'weather', authMode: 'NONE', oauthIssuer: null, oauthClientId: null, oauthScopes: null,
        webhook: null });
});

test('server.json 읽어 보기·연결 시험·본문 미리보기는 영역의 시험이다', async () => {
    ops.test = (values, id, test) => (test === 'connection' ? { tested: 'values (not saved)', ok: true, message: 'ok', latencyMs: 12 }
        : test === 'serverJson' ? { error: null, name: 'com.example/weather', version: '1.0.0', warnings: [] }
            : { ok: true, body: '{"text":"x"}' });
    const preview = await apiPost('/mcp-servers/server-json/preview', { serverJson: '{}' });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'test', test: 'serverJson', values: { serverJson: '{}' } });
    assert.equal(preview.name, 'com.example/weather');

    const draft = await apiPost('/mcp-servers/test', { endpoint: 'https://mcp.example.com/a', name: 'com.example/a', alias: '',
        version: '1.0.0', description: 'A', authMode: 'OAUTH', oauthClientSecret: 's3cret' });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'test', test: 'connection',
        values: { name: 'com.example/a', endpoint: 'https://mcp.example.com/a' } });
    assert.deepEqual([draft.ok, draft.latencyMs], [true, 12]);
    await apiPost('/mcp-servers/7/test', {});
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'test', test: 'connection', id: '7' });
    assert.deepEqual(await apiPost('/mcp-servers/webhook-preview', { bodyTemplate: '{"text":"{{event.name}}"}' }),
        { body: '{"text":"x"}', error: null });
    assert.deepEqual(last('EditResources').values, { bodyTemplate: '{"text":"{{event.name}}"}' });
});

test('등록·새 MCP Server Version 은 영역의 add·update 이고, 돌아온 행은 ServerView 다', async () => {
    ops.add = () => ({ ...MCP_ROW, id: '11', pending: { revision: 1, kind: 'REGISTER', requestedBy: 'user1', mine: true } });
    const created = await apiPost('/mcp-servers', { endpoint: 'https://mcp.example.com/a', name: 'com.example/a', version: '1.0.0',
        description: 'A', alias: '', authMode: 'NONE', memo: 'please' });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'add', values: { kind: 'mcpServer', name: 'com.example/a',
        version: '1.0.0', description: 'A', endpoint: 'https://mcp.example.com/a', authMode: 'NONE', memo: 'please' } });
    assert.equal(created.id, 11);
    assert.equal(created.pending.mine, true);

    ops.update = () => MCP_ROW;
    await apiPost('/mcp-servers/7', { serverJson: '{"v":2}', alias: 'weather', authMode: 'NONE', oauthIssuer: null, memo: '' });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'update', id: '7',
        values: { serverJson: '{"v":2}', alias: 'weather', authMode: 'NONE' } });

    ops.add = () => ({ ...HOOK_ROW, id: '12' });
    await apiPost('/mcp-servers', { alias: 'routine', memo: undefined, webhook: { name: 'R', description: 'D', url: 'https://h.example.com',
        bodyTemplate: '{}', headers: [{ name: 'Authorization', value: null, secret: true }, { name: 'X-A', value: '1', secret: false }] } });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'add', values: { kind: 'webhook', alias: 'routine', name: 'R',
        description: 'D', url: 'https://h.example.com', bodyTemplate: '{}',
        headers: [{ name: 'Authorization', secret: true }, { name: 'X-A', value: '1' }] } });
});

test('비밀은 표식만 간다 — 값은 카드에서 사람이 친다', async () => {
    ops.update = () => MCP_ROW;
    assert.equal(await apiPost('/mcp-servers/7/oauth-secret', { secret: 's3cret' }), null);
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'update', id: '7', values: { oauthClientSecret: { secret: true } } });
    const before = host.calls.length;
    await apiPost('/mcp-servers/9/webhook-secrets', { secrets: [{ name: 'Authorization', secret: 'tok' }, { name: 'X-Key', secret: 'k' }] });
    const sent = host.calls.slice(before).filter(c => c.name === 'EditResources').map(c => c.arguments.values);
    assert.deepEqual(sent, [{ secretHeaderName: 'Authorization', secretHeaderValue: { secret: true } },
        { secretHeaderName: 'X-Key', secretHeaderValue: { secret: true } }]);
    assert.ok(!JSON.stringify(host.calls).includes('s3cret') && !JSON.stringify(host.calls).includes('"tok"'));
});

test('승인·반려·켬/끔·삭제·되돌리기·tool 다시 찾기·시험 발송은 영역의 op 하나씩이다', async () => {
    ops.approve = () => ({ id: '7', deleted: true });
    assert.equal(await apiPost('/mcp-servers/7/versions/2/approve', {}), null, 'an approved delete leaves no server');
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'approve', id: '7', values: { revision: 2 } });
    ops.reject = () => MCP_ROW;
    await apiPost('/mcp-servers/7/versions/2/reject', { note: 'not yet' });
    assert.deepEqual(last('EditResources').values, { revision: 2, note: 'not yet' });
    ops.disable = () => ({ ...MCP_ROW, enabled: false });
    assert.equal((await apiPost('/mcp-servers/7/enabled', { enabled: false })).enabled, false);
    assert.equal(last('EditResources').op, 'disable');
    ops.delete = () => ({ ...MCP_ROW, pending: { revision: 3, kind: 'DELETE' } });
    assert.equal((await apiPost('/mcp-servers/7/delete', {})).pending.kind, 'DELETE');
    ops.update = () => MCP_ROW;
    await apiPost('/mcp-servers/7/versions/1/restore', {});
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'update', id: '7',
        values: { serverJson: '{"v":1}', alias: 'weather', authMode: 'NONE' } });
    ops.run = () => ({ id: '7', refreshed: true, tools: { registered: 4 } });
    assert.deepEqual(await apiPost('/mcp-servers/7/refresh', {}), { registered: 4, skipped: [] });
    ops.run = () => ({ id: '7', refreshed: false, error: 'connection refused' });
    await assert.rejects(apiPost('/mcp-servers/7/refresh', {}), /connection refused/);
    ops.send = () => ({ ok: true, status: 200, latencyMs: 40 });
    assert.deepEqual(await apiPost('/mcp-servers/9/webhook-test', {}), { ok: true, status: 200, latencyMs: 40 });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'send', id: '9' });
});

test('도구가 거절하면 그 말이 화면의 실패 문장이 되고, 도구가 없는 주소는 부르지 않고 거절한다', async () => {
    ops.enable = () => { throw refuse('weather is a registration not yet approved'); };
    await assert.rejects(apiPost('/mcp-servers/7/enabled', { enabled: true }), /not yet approved/);
    const before = host.calls.length;
    await assert.rejects(apiPost('/mcp-servers/webhook-test', { webhook: {} }), /No tool/);
    assert.equal(host.calls.length, before);
});

test('목록 폴더는 그 목록의 설정 도구다 — view folders 를 web_quvi 의 { folders, assign } 으로, 옮기기는 op placeInFolder 하나', async () => {
    const { createApi } = await import('../admin/core/list-folders-api.js');
    const FOLDERS = { folders: [{ id: 'f1', name: 'Ops', itemCount: 2, itemIds: ['7', '9'] }, { id: 'f2', name: 'Empty', itemCount: 0, itemIds: [] }] };
    const shaped = { folders: [{ id: 'f1', name: 'Ops' }, { id: 'f2', name: 'Empty' }], assign: { 7: 'f1', 9: 'f1' } };
    const applied = () => ({ success: true, data: { decidedBy: 'user1', decision: 'apply', result: { message: 'ok', result: FOLDERS } } });
    host.tools.ReadResources = (a) => ({ success: true, data: { view: a.view, body: FOLDERS } });
    host.tools.EditResources = applied;
    const servers = createApi('/api/list-folders/mcp-server');
    assert.deepEqual(await servers.get(''), shaped);
    assert.deepEqual(last('ReadResources'), { area: 'mcpServers', view: 'folders' });
    assert.deepEqual(await servers.post('/assign', { itemId: 8, folderId: 'f2' }), shaped);
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'placeInFolder', values: { itemIds: ['8'], folderId: 'f2' } });
    await servers.post('/assign', { itemId: 8, folderId: null });
    assert.deepEqual(last('EditResources').values, { itemIds: ['8'] }, 'no folderId takes it out of its folder');
    await servers.post('', { name: 'New' });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'createFolder', values: { name: 'New' } });
    await servers.post('/f1', { name: 'Renamed' });
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'renameFolder', id: 'f1', values: { name: 'Renamed' } });
    await servers.post('/f1/delete', {});
    assert.deepEqual(last('EditResources'), { area: 'mcpServers', op: 'deleteFolder', id: 'f1' });

    host.tools.ReadPipelines = (a) => ({ success: true, data: { view: a.view, body: FOLDERS } });
    host.tools.EditPipelines = applied;
    const pipelines = createApi('/api/list-folders/pipeline');
    assert.deepEqual(await pipelines.get(''), shaped);
    assert.deepEqual(last('ReadPipelines'), { view: 'folders' });
    await pipelines.post('/assign', { itemId: '3', folderId: 'f1' });
    assert.deepEqual(last('EditPipelines'), { op: 'placeInFolder', values: { itemIds: ['3'], folderId: 'f1' } });
});
