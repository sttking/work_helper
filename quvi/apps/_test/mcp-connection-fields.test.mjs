// Purpose: refactor-safety — MCP Server Version 비교가 server.json 밖의 연결 칸(alias·인증)도 나란히 보이고, 바뀐 칸을 짚는다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 모듈은 어드민 앱의 사본(apps/admin/operations)이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { connectionRows, connectionHtml } from '../admin/operations/mcp-connection-fields.js';

const t = (key, arg) => (arg === undefined ? `[${key}]` : `[${key}] ${arg}`);
const esc = s => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

const serverJson = '{"name":"io.example/doc","version":"1.0.0"}';
const active = { serverJson, alias: 'doc', authMode: 'NONE', oauthIssuer: null, oauthClientId: null, oauthScopes: null };
const pending = { ...active, alias: 'docs' };

test('alias 만 바뀐 두 MCP Server Version 을 비교하면 alias 칸이 바뀐 것으로 나온다', () => {
    const rows = connectionRows(pending, active);
    assert.deepEqual(rows.filter(r => r.changed).map(r => r.key), ['alias']);
    const alias = rows.find(r => r.key === 'alias');
    assert.equal(alias.value, 'docs');
    assert.equal(alias.previous, 'doc');

    const html = connectionHtml(rows, t, esc);
    assert.match(html, /\[resources\.mcp\.compare\.changed\]/);
    assert.match(html, /\[resources\.mcp\.compare\.before\] doc/);
});

test('비교 대상이 없으면(보기) 바뀐 칸이 없다', () => {
    assert.ok(connectionRows(active).every(r => !r.changed));
    assert.doesNotMatch(connectionHtml(connectionRows(active), t, esc), /compare\.changed/);
});

test('OAuth 칸은 어느 한쪽이라도 OAUTH 일 때만 서고, 인증 방식이 바뀌면 그 칸들도 바뀐 것으로 나온다', () => {
    assert.deepEqual(connectionRows(active, active).map(r => r.key), ['alias', 'authMode']);
    const oauth = { ...active, authMode: 'OAUTH', oauthIssuer: 'https://idp.example', oauthClientId: 'quvi' };
    assert.deepEqual(connectionRows(oauth, active).filter(r => r.changed).map(r => r.key),
        ['authMode', 'oauthIssuer', 'oauthClientId']);
});

test('연결 칸 목록 끝에 덧붙인 줄은 같은 목록 안에 선다', () => {
    const html = connectionHtml(connectionRows(active), t, esc, '<div class="kv-list__row">extra</div>');
    assert.match(html, /extra<\/div><\/div>$/);
    assert.equal(html.match(/<div class="kv-list">/g).length, 1);
});
