// Purpose: invariant — MCP Server 의 켬/끔 칩은 켬·끔 짝으로 서고, '쓰는 중' 은 MCP Server Version 의 상태에만 남는다.
// 켜진 서버가 '쓰는 중' 이면 꺼 둔 서버의 상세에 '끔' 과 MCP Server Version 의 '쓰는 중' 이 같은 낱말 둘로 함께 선다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 모듈은 어드민 앱의 사본(apps/admin/operations)이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { MiniDocument } from './mini-dom.mjs';
import { domUtils } from './query-guard-tools.mjs';

globalThis.document = new MiniDocument();
globalThis.CSS = { escape: s => String(s) };
globalThis.I18n = { t: key => key };
globalThis.DOMUtils = domUtils();
globalThis.window = globalThis;
globalThis.InfoTip = { html: text => `<span class="info-tip">${text}</span>` };
globalThis.SemanticUtils = { showAlert: () => {} };

const { stateBadges } = await import('../admin/operations/mcp-server-form.js');

test('켜진 서버는 켬, 꺼 둔 서버는 끔 — MCP Server Version 의 상태 낱말을 빌리지 않는다', () => {
    const on = stateBadges({ state: 'ACTIVE', enabled: true });
    const off = stateBadges({ state: 'ACTIVE', enabled: false });
    assert.match(on, />ops\.on</);
    assert.match(off, />ops\.off</);
    for (const html of [on, off]) assert.doesNotMatch(html, /resources\.mcp\.(status\.ACTIVE|state\.active)/);
});
