// Purpose: invariant — MCP Server 등록 창은 사람이 쓸 칸만 세우고, 주소에서 채운 값과 기본값은 접힌 채로도 지금 값을 보이며 그대로
// 저장에 실린다. 연결 시험의 결과는 Endpoint 칸 아래에 서고, 시험한 주소를 고치면 걷힌다 — 옛 주소의 「연결됨」이 새 주소의 것으로 읽히지 않는다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mcpServersPage, mcpServersTools } from './mcp-servers-tools.mjs';

const doc = await mcpServersPage();
const { registerServer } = await import('../admin/operations/mcp-server-form.js');

const tick = () => new Promise(r => setTimeout(r, 20));
const field = (overlay, key) => overlay.querySelector(`[data-field="${key}"]`);
const summary = overlay => overlay.querySelector('[data-fold-summary]');
const result = overlay => overlay.querySelector('[data-group="endpoint"] [data-field-result]');

async function type(overlay, key, value) {
    field(overlay, key).value = value;
    await doc.dispatch('input', field(overlay, key));
}

async function open(ops = {}, options = {}) {
    mcpServersTools({ ops });
    const done = registerServer({ approvalRequired: false, byServerJson: false, ...options });
    await tick();
    return { overlay: doc.body.children[doc.body.children.length - 1], done };
}

test('채운 값은 접힌 채 지금 값을 보이고, 펼치지 않아도 저장에 실린다', async () => {
    let sent;
    const { overlay, done } = await open({ add: values => { sent = values; return { id: '7', kind: 'mcpServer', alias: 'doc-search', state: 'ACTIVE' }; } });
    assert.ok(field(overlay, 'name').closest('[hidden]'));
    assert.equal(field(overlay, 'description').closest('[hidden]'), null);

    await type(overlay, 'endpoint', 'mcp.example.com/doc-search');
    await type(overlay, 'description', 'finds documents');
    const shown = summary(overlay).textContent;
    assert.match(shown, /com\.example\.mcp\/doc-search/);
    assert.match(shown, /resources\.mcp\.filled\.default 1\.0\.0/);
    assert.match(shown, /resources\.mcp\.aliasdoc-search/);
    assert.match(shown, /resources\.mcp\.filled\.default resources\.none/);

    await doc.dispatch('click', overlay.querySelector('[data-act="submit"]'));
    await done;
    assert.equal(sent.name, 'com.example.mcp/doc-search');
    assert.equal(sent.version, '1.0.0');
    assert.equal(sent.authMode, 'NONE');
    assert.equal(sent.description, 'finds documents');
});

test('[고치기] 를 누르면 같은 상자에 칸이 펼쳐지고 접힌 줄은 걷힌다', async () => {
    const { overlay, done } = await open();
    await doc.dispatch('click', overlay.querySelector('[data-fold-open]'));
    assert.equal(field(overlay, 'name').closest('[hidden]'), null);
    assert.ok(summary(overlay).hidden);
    assert.ok(overlay.querySelector('[data-fold-open]').hidden);
    await doc.dispatch('click', overlay.querySelector('[data-act="cancel"]'));
    await done;
});

test('시험 결과는 Endpoint 아래에 서고, 주소를 고치면 걷히고 설명을 고치면 남는다', async () => {
    const { overlay, done } = await open({ test: () => ({ ok: true, latencyMs: 120 }) });
    globalThis.ConfirmDialog = { discard: async () => true };
    assert.equal(overlay.querySelector('[data-extra="test"]'), null);
    await type(overlay, 'endpoint', 'mcp.example.com/doc-search');
    await doc.dispatch('click', overlay.querySelector('[data-field-action="test"]'));
    await tick();
    assert.ok(!result(overlay).hidden);
    assert.match(result(overlay).textContent, /ops\.test\.connected \(120ms\)/);

    await type(overlay, 'description', 'finds documents');
    assert.ok(!result(overlay).hidden);
    await type(overlay, 'endpoint', 'mcp.example.com/other');
    assert.ok(result(overlay).hidden);
    await doc.dispatch('click', overlay.querySelector('[data-act="cancel"]'));
    await done;
});

test('시험이 도는 동안 주소를 고치면 늦게 온 결과를 보이지 않는다', async () => {
    let answer;
    const { overlay, done } = await open({ test: () => new Promise(r => { answer = r; }) });
    globalThis.ConfirmDialog = { discard: async () => true };
    await type(overlay, 'endpoint', 'mcp.example.com/doc-search');
    doc.dispatch('click', overlay.querySelector('[data-field-action="test"]'));
    await tick();
    await type(overlay, 'endpoint', 'mcp.example.com/other');
    answer({ ok: true, latencyMs: 120 });
    await tick();
    assert.ok(result(overlay).hidden);
    await doc.dispatch('click', overlay.querySelector('[data-act="cancel"]'));
    await done;
});

test('server.json 을 붙여 넣는 창은 연결 시험이 바닥에 그대로 선다', async () => {
    const { overlay, done } = await open({}, { byServerJson: true });
    assert.ok(overlay.querySelector('[data-extra="test"]'));
    assert.equal(overlay.querySelector('[data-fold]'), null);
    await doc.dispatch('click', overlay.querySelector('[data-act="cancel"]'));
    await done;
});
