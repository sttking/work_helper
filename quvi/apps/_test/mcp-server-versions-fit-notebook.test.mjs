// Purpose: incident — 2026-12-01 코드 리뷰(#8591, UX-1201-02): 1280 폭의 MCP Server 상세에서 MCP Server Version 표의 처리 칸이
// 사람과 시각 사이에서 카드 오른쪽에 잘리고, 그 뒤 이유 칸은 있는 줄도 몰랐다(밀 수 있다는 표시도 없었다).
// 요청·처리는 사람 아래 시각, 종류는 Version 아래, 이유는 행 아래 온 폭 줄이고, 그래도 넘치면 가장자리에 그림자가 선다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 상세와 MCP Server Version 이력은 ReadResources area mcpServers 의 한 행이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { host, mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';

const doc = await mcpServersPage();
globalThis.console = { ...console, error() {} };

const rejected = { revision: 2, version: '1.1.0', kind: 'UPDATE', status: 'REJECTED', requestedBy: 'user1',
    requestedAt: '2026-11-30T10:00:00', decidedBy: 'user2', decidedAt: '2026-11-30T11:00:00',
    memo: 'move to the new endpoint', note: 'endpoint not reachable yet' };
const active = { revision: 1, version: '1.0.0', kind: 'REGISTER', status: 'ACTIVE', requestedBy: 'user1',
    requestedAt: '2026-11-16T17:00:00', decidedBy: 'user2', decidedAt: '2026-11-16T17:05:00' };
mcpServersTools({
    catalog: () => ({ approvalRequired: false, servers: [] }),
    detail: () => ({ id: '9', kind: 'webhook', name: 'Alerts', alias: 'alerts', state: 'ACTIVE', enabled: true,
        url: 'https://hooks.example.com/x', headers: [], bodyTemplate: '{}', secretHeadersStored: [], usages: [],
        versions: [rejected, active] })
});

const { mcpServerPane } = await import('../admin/operations/mcp-server-pane.js');
const pane = doc.getElementById('pane');
const view = mcpServerPane({ linkBase: '/admin/mcp-gateway' });

async function versionsTable() {
    await view.render(9, pane);
    await host.settle();
    const card = pane.querySelectorAll('.mcp-pane__card').find(c => c.innerHTML.includes('resources.mcp.versions'));
    assert.ok(card, 'the MCP Server Version card is drawn');
    return card.querySelector('table');
}

test('Version 표는 이유·종류에 제 칸을 주지 않는다 — Version · 상태 · 요청 · 처리 · 손잡이', async () => {
    const table = await versionsTable();
    const heads = table.querySelectorAll('th').map(th => th.textContent.trim());
    assert.deepEqual(heads, ['resources.mcp.version', 'ops.status', 'resources.mcp.requested.col', 'resources.mcp.decided', '']);
    const first = table.querySelector('tbody tr');
    assert.equal(first.querySelectorAll('td').length, heads.length);
    assert.ok(first.querySelector('td').textContent.includes('resources.mcp.kind.UPDATE'), 'the kind sits under the Version');
});

test('요청·처리 칸은 사람 아래 줄에 시각을 둔다', async () => {
    const table = await versionsTable();
    const cells = table.querySelector('tbody tr').querySelectorAll('td');
    for (const [cell, at] of [[cells[2], '2026-11-30 10:00'], [cells[3], '2026-11-30 11:00']]) {
        const line = cell.querySelector('div.settings-hint');
        assert.ok(line, cell.innerHTML);
        assert.equal(line.textContent, at);
    }
});

test('이유는 그 행 바로 아래 온 폭 한 줄이고, 이유 없는 행에는 줄이 붙지 않는다', async () => {
    const table = await versionsTable();
    const rows = table.querySelectorAll('tbody tr');
    assert.equal(rows.length, 3, 'two versions and one reason line');
    const reason = rows[1];
    assert.ok(reason.classList.contains('mcp-pane__reason'));
    assert.equal(reason.querySelector('td').getAttribute('colspan'), '5');
    assert.ok(reason.textContent.includes('move to the new endpoint / endpoint not reachable yet'), reason.textContent);
    assert.ok(!rows[2].classList.contains('mcp-pane__reason'));
    assert.ok(!(rows[2].nextElementSibling && rows[2].nextElementSibling.classList.contains('mcp-pane__reason')));
});

test('판의 표가 넘치면 밀 수 있는 쪽 가장자리에 그림자가 선다', () => {
    const css = fs.readFileSync(new URL('../admin/css/pages/mcp-servers.css', import.meta.url), 'utf8')
        .replace(/\/\*[\s\S]*?\*\//g, '');
    const rule = /\.mcp-pane__table \{([^}]*)\}/.exec(css);
    assert.ok(rule, '.mcp-pane__table');
    assert.match(rule[1], /overflow-x: auto;/);
    // 덮개는 표 끝을 따라 움직이고(local) 그림자는 판에 붙어 있어야(scroll) 넘칠 때만 보인다.
    assert.equal((rule[1].match(/no-repeat local/g) || []).length, 2, rule[1]);
    assert.equal((rule[1].match(/no-repeat scroll/g) || []).length, 2, rule[1]);
});
