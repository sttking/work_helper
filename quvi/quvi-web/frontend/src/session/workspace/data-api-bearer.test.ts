// Purpose: incident — 2026-12-19 새 대화의 `inquiry-purpose-policy` 가 세 번 모두 401(`identity token required`)이었다. 작업 공간이 agent 를 부르는
// 호출이 접근 토큰 없이 나갔고 401 이면 새 토큰으로 한 번 다시 부르는 길도 타지 않았다(#11281). 이 면의 호출은 접근 토큰을 싣고, 서명 키가
// 바뀌어 쥔 토큰이 거절되면 새 토큰으로 이어진다.
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

import { forgetToken } from '../../auth/token';
import { readTable } from '../api';
import { runSql, screenCall, screenFile } from './data-api';

let valid = 'tok-new';
let issued: string[] = [];
let seen: { url: string; authorization: string | null }[] = [];

beforeEach(() => {
  forgetToken();
  valid = 'tok-new';
  issued = ['tok-old', 'tok-new'];
  seen = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/token') {
      const accessToken = issued.length > 1 ? issued.shift() : issued[0];
      return new Response(JSON.stringify({ accessToken, expiresIn: 300 }), { status: 200 });
    }
    const authorization = new Headers(init?.headers).get('Authorization');
    seen.push({ url, authorization });
    if (authorization !== `Bearer ${valid}`) {
      return new Response(JSON.stringify({ code: 'auth.required', message: 'identity token required' }), { status: 401 });
    }
    return new Response(JSON.stringify({ result: { ok: true }, rows: [], columns: [] }), { status: 200 });
  }));
});

afterEach(() => vi.unstubAllGlobals());

test('a screen tool call carries the access token, and a token the issuer no longer accepts is replaced once', async () => {
  const outcome = await screenCall<{ ok: boolean }>('c-1', 'inquiry-purpose-policy');
  expect(outcome.result).toEqual({ ok: true });
  expect(seen.map((s) => s.authorization)).toEqual(['Bearer tok-old', 'Bearer tok-new']);
});

test('every call of this surface sends the bearer — SQL page, file and table page too', async () => {
  issued = ['tok-new'];
  await runSql('c-1', { sql: 'SELECT 1' });
  await screenFile('c-1', 'export.sql', { sql: 'SELECT 1' }).catch(() => undefined);
  await readTable('c-1', 'w', 'n', 1, 0);
  expect(seen.length).toBe(3);
  expect(seen.every((s) => s.authorization === 'Bearer tok-new')).toBe(true);
});
