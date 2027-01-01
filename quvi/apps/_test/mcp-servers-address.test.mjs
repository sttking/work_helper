// Purpose: invariant — the MCP Servers screen's address says what it shows, as web_quvi's did: `#<id>` is the server whose pane is
// open (a link that asks someone to approve a request opens that server), `?state=&type=` are the list's filters, and the old
// `/admin/mcp-servers/{id}` lands on the list with that server open. The address lives in the frame's history.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { host, mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';
import { screenMarkup } from './curation-page.mjs';

const doc = await mcpServersPage(screenMarkup('mcp-servers-content'));
globalThis.console = { ...console, error() {} };
const { frameHistory, frameLocation } = await import('../admin/core/frame-history.js');

const row = (id, name, extra) => ({ id: String(id), kind: 'mcpServer', name, alias: name.split('/')[1], description: name, state: 'ACTIVE',
    enabled: true, authMode: 'NONE', serverJson: '{}', endpoint: 'https://mcp.example.com/' + id, ...extra });
const SERVERS = [row(7, 'com.example/weather'), row(8, 'com.example/docs', { enabled: false }),
    { id: '9', kind: 'webhook', name: 'Alerts', alias: 'alerts', description: 'Alerts', state: 'ACTIVE', enabled: true,
        url: 'https://hooks.example.com/x', headers: [], bodyTemplate: '{}', secretHeadersStored: [] }];
mcpServersTools({
    catalog: () => ({ approvalRequired: false, servers: SERVERS }),
    detail: id => ({ ...SERVERS.find(s => s.id === String(id)), tools: { registered: 0 }, usages: [] })
});

const { McpServers } = await import('../admin/operations/mcp-servers.js');
McpServers.mount();

const tabs = () => doc.querySelectorAll('#mcpServersTabs [data-ntab]').map(t => t.getAttribute('data-ntab'));
const listed = () => doc.querySelectorAll('#mcpServersNav [data-item]').map(a => a.getAttribute('data-item'));

test('옛 주소 /admin/mcp-servers/{id} 는 목록의 #id 로 옮겨 그 서버를 연다', async () => {
    frameHistory.replaceState(null, '', '/admin/mcp-servers/8');
    await McpServers.open();
    await host.settle();
    assert.equal(frameLocation.pathname, '/admin/mcp-servers');
    assert.equal(frameLocation.hash, '#8');
    assert.deepEqual(tabs(), ['8']);
    assert.equal(doc.querySelector('#mcpServersPane .mcp-pane__title').textContent, 'com.example/docs');
});

test('주소의 #id 가 바뀌면(뒤로 가기) 그 서버의 탭을 연다', async () => {
    frameHistory.replaceState(null, '', '/admin/mcp-servers#7');
    await McpServers.pop();
    await host.settle();
    assert.deepEqual(tabs(), ['8', '7']);
    assert.equal(doc.querySelector('#mcpServersPane .mcp-pane__title').textContent, 'com.example/weather');
});

test('?state=&type= 는 목록의 거르기다 — 다시 서면 주소의 거르기로 목록을 다시 그린다', async () => {
    frameHistory.replaceState(null, '', '/admin/mcp-servers?type=WEBHOOK');
    await McpServers.open();
    await host.settle();
    assert.deepEqual(listed(), ['9']);
    assert.equal(doc.querySelector('[data-mcp-type="WEBHOOK"]').getAttribute('aria-pressed'), 'true');
    frameHistory.replaceState(null, '', '/admin/mcp-servers?state=off');
    await McpServers.open();
    await host.settle();
    assert.deepEqual(listed(), ['8']);
    assert.equal(doc.querySelector('[data-mcp-type=""]').getAttribute('aria-pressed'), 'true');
});
