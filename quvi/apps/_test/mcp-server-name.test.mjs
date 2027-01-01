// Purpose: invariant — 손 등록 폼이 Endpoint 에서 채운 MCP Server 이름은 quvi-data 가 저장 때 보는 이름 규칙(이름공간/이름)을 지키고,
// 비운 Alias 자리에 미리 보이는 값은 Alias 규칙(영문·숫자·_·-, 32자, '__' 없음)을 지킨다 — 채운 값이 저장에서 거절되면 채운 뜻이 없다.
// web_quvi src/test/js 의 같은 이름 테스트를 옮긴 것 — 모듈은 어드민 앱의 사본(apps/admin/operations)이다.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { nameFromEndpoint, aliasFromName, NAME_PATTERN, ALIAS_MAX } from '../admin/operations/mcp-server-name.js';

const ENDPOINTS = [
    'https://mcp.example.com/docs',
    'mcp.example.com/docs',
    'https://mcp.example.com/mcp',
    'https://mcp.example.com/',
    'http://localhost:8080/sse',
    'http://10.0.0.5:9000/v1/tools/',
    'https://tools.example.com/a b/검색',
    'https://xn--9n2bp8q.example.com/mcp'
];

test('quvi 의 이름 규칙과 같은 규칙으로 본다', () => {
    const java = fs.readFileSync(new URL('../../quvi-data/src/main/java/com/daquv/quvi/service/mcp/McpServerJson.java', import.meta.url), 'utf8');
    const quvi = java.match(/Pattern NAME = Pattern\.compile\("([^"]+)"\)/)[1].replace(/\\\\/g, '\\');
    assert.equal(NAME_PATTERN.source, new RegExp(quvi).source);
});

test('Endpoint 에서 채운 이름은 이름공간/이름 꼴이다', () => {
    for (const endpoint of ENDPOINTS) {
        const name = nameFromEndpoint(endpoint);
        assert.match(name, NAME_PATTERN, endpoint);
    }
    assert.equal(nameFromEndpoint('https://mcp.example.com/docs'), 'com.example.mcp/docs');
});

test('관례 경로(/mcp·/sse)는 이름이 되지 않는다 — 서버마다 같은 Alias 가 되어 둘째 등록이 막힌다', () => {
    assert.equal(nameFromEndpoint('https://mcp.example.com/mcp'), 'com.example.mcp/example');
    assert.equal(nameFromEndpoint('http://localhost:8080/sse'), 'localhost/localhost');
});

test('주소로 읽히지 않으면 채우지 않는다', () => {
    assert.equal(nameFromEndpoint(''), '');
    assert.equal(nameFromEndpoint('   '), '');
    assert.equal(nameFromEndpoint('http://'), '');
});

test('비운 Alias 자리에 보이는 값은 Alias 규칙을 지킨다', () => {
    const names = ENDPOINTS.map(nameFromEndpoint).concat(['com.example/' + 'x'.repeat(80), 'com.example/__', 'io.example/doc-search']);
    for (const name of names) {
        const alias = aliasFromName(name);
        assert.ok(alias.length > 0 && alias.length <= ALIAS_MAX, name);
        assert.match(alias, /^[A-Za-z0-9_-]+$/, name);
        assert.ok(!alias.includes('__'), name);
    }
    assert.equal(aliasFromName('io.example/doc-search'), 'doc-search');
    assert.equal(aliasFromName(''), '');
});
