// Purpose: incident — 2026-12-30 야간 UI 리뷰(#13346): Branch 를 거치지 않는 Resources 화면 위에도 Branch 고르기가 서서, 여기서 고친 것도
// 나중에 합쳐지는 줄 알았다. Resources 묶음의 화면에서는 그 줄 대신 저장하면 바로 적용된다는 줄이 서고, 다른 화면에서는 Branch 고르기가 선다.
// 승인을 켠 배포의 MCP Server 는 저장이 요청일 뿐이라 바로 적용된다고 말하지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { host, mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';
import { screenMarkup } from './curation-page.mjs';

const html = readFileSync(new URL('../admin/index.html', import.meta.url), 'utf8');
const bar = html.match(/<div class="version-bar version-bar--top" id="appliedBar"[\s\S]*?<\/div>\s*<\/div>/)[0];
const doc = await mcpServersPage('<div id="versionBar"></div>' + bar + screenMarkup('mcp-servers-content'));

const { AppliedBar } = await import('../admin/operations/applied-bar.js');
const { MENU } = await import('../admin/registry.js');
const { frameHistory } = await import('../admin/core/frame-history.js');
const { McpServers } = await import('../admin/operations/mcp-servers.js');

// 화면 모듈이 실은 진짜 문장 대신 key 로 본다.
globalThis.I18n = { t: (key, ...args) => [key, ...args].join(' '), has: () => false };

const shown = id => !doc.getElementById(id).hidden;
const lead = () => (shown('appliedBarLead') ? doc.getElementById('appliedBarLead').textContent : null);
const rows = MENU.filter(e => !e.divider).flatMap(e => (e.rows || [e]).map(r => ({ group: e.group, path: r.path })));

test('두 줄 가운데 하나만 선다 — Resources 묶음에서는 바로 적용 줄, 다른 화면에서는 Branch 고르기', () => {
    for (const { group, path } of rows) {
        AppliedBar.show(path);
        assert.equal(shown('appliedBar'), group === 'resources', path);
        assert.equal(shown('versionBar'), group !== 'resources', path);
    }
});

test('메뉴에 줄이 없는 아래 주소와 옛 주소도 그 묶음을 따른다', () => {
    for (const [path, applied] of [['/admin/mcp-servers/7', true], ['/admin/api-keys', true], ['/admin/trace/slow-log', false],
        ['/semantic-layer', false], ['/admin/eval/runs/7', false]]) {
        AppliedBar.show(path);
        assert.equal(shown('appliedBar'), applied, path);
    }
});

test('바꾼 기록으로 가는 링크는 그 기록 화면에서만 걷힌다', () => {
    AppliedBar.show('/admin/mcp-gateway');
    assert.equal(lead(), 'resources.appliedBar.onSave');
    assert.equal(shown('appliedBarHistory'), true);
    assert.equal(doc.getElementById('appliedBarHistory').getAttribute('href'), '/admin/resources-versions');
    AppliedBar.show('/admin/resources-versions');
    assert.equal(shown('appliedBarHistory'), false);
});

test('MCP Server 는 승인이 켜졌는지 읽기 전에는 말하지 않고, 읽은 대로 말한다', async () => {
    let approvalRequired = true;
    mcpServersTools({ catalog: () => ({ approvalRequired, servers: [] }) });
    frameHistory.replaceState(null, '', '/admin/mcp-servers');
    AppliedBar.show('/admin/mcp-servers');
    assert.equal(lead(), null);
    McpServers.mount();
    await McpServers.open();
    await host.settle();
    assert.equal(lead(), 'resources.appliedBar.onApproval');

    AppliedBar.show('/admin/mcp-gateway');
    assert.equal(lead(), 'resources.appliedBar.onSave', 'approval concerns the MCP Server screen only');

    approvalRequired = false;
    AppliedBar.show('/admin/mcp-servers');
    await McpServers.open();
    await host.settle();
    assert.equal(lead(), 'resources.appliedBar.onSave');
});
