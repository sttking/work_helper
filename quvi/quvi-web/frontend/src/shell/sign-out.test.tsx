// Ported from web_quvi gnb-logout-reaches-server.test.mjs.
// incident — 2026-12-06 (#9270): the rail's sign-out sent logout once and went to the sign-in page whatever came back, so a
// dropped connection or the front's 502/503/504 left the server session alive and the next person got into that account with
// Back. Logout is sent again until it reaches the server and the sign-in page comes only after; if it never does, the wait stops
// at a fixed limit. (The original runs it with and without a session clock; there is no session clock here.)
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../auth/token', async (importOriginal) => ({ ...(await importOriginal<typeof import('../auth/token')>()), goToSignIn: vi.fn() }));

let answers: (() => Response)[];
let logouts: number;
let goToSignIn: ReturnType<typeof vi.fn>;

beforeEach(() => {
  logouts = 0;
  // 로그아웃은 한 문서에 한 번이라 시계(모듈 하나)가 기다리는 줄을 들고 있다 — 시험마다 새 문서처럼 모듈을 다시 읽는다.
  vi.resetModules();
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/api/auth/logout') {
      logouts++;
      return answers.length > 1 ? answers.shift()!() : answers[0]();
    }
    return new Response(JSON.stringify(url === '/api/sessions' ? { items: [] } : {}), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const unreachable = () => { throw new TypeError('Failed to fetch'); };
const status = (code: number) => () => new Response('', { status: code });

async function signOut() {
  const { Shell } = await import('./Shell');
  goToSignIn = vi.mocked((await import('../auth/token')).goToSignIn);
  goToSignIn.mockClear();
  render(<Shell path="/session/abc" title="" apps={[]}><div /></Shell>);
  vi.useFakeTimers();
  await act(async () => { fireEvent.click(screen.getByTestId('sign-out')); });
}

const wait = (ms: number) => act(async () => { await vi.advanceTimersByTimeAsync(ms); });

test('a logout that did not reach the server is sent again, and the sign-in page comes after it reaches', async () => {
  answers = [unreachable, status(502), status(200)];
  await signOut();
  expect(goToSignIn).not.toHaveBeenCalled();

  await wait(1000);
  expect(goToSignIn).not.toHaveBeenCalled();
  await wait(2000);

  expect(logouts).toBe(3);
  expect(goToSignIn).toHaveBeenCalledTimes(1);
  expect(goToSignIn).toHaveBeenCalledWith(true);
});

test('any answer the server gave is not sent again — it received the logout', async () => {
  answers = [status(403)];
  await signOut();
  await wait(0);

  expect(logouts).toBe(1);
  expect(goToSignIn).toHaveBeenCalledTimes(1);
  expect(goToSignIn).toHaveBeenCalledWith(true);
});

test('if it never reaches, the wait stops at the limit and the sign-in page comes', async () => {
  answers = [status(503)];
  await signOut();
  await wait(1000);
  expect(goToSignIn).not.toHaveBeenCalled();

  await wait(9000);
  expect(goToSignIn).toHaveBeenCalledTimes(1);
  expect(goToSignIn).toHaveBeenCalledWith(true);
});

test('pressing again while waiting sends no more logouts', async () => {
  answers = [unreachable];
  await signOut();
  await act(async () => { fireEvent.click(screen.getByTestId('sign-out')); });

  expect(logouts).toBe(1);
});
