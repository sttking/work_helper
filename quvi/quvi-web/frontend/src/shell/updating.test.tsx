import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { authFetch, forgetToken } from '../auth/token';
import { SessionScreen } from '../session/SessionScreen';
import type { StreamEvent } from '../session/types';
import { isUpdating, markReached, unreachable } from './updating';
import { taken, testStream } from '../session/testStream';

// invariant — while an update restarts the server (502·503 from the front, quring-web's `agent.unreachable`, a dropped
// connection) the top says it is updating and reads are asked again at a short interval; the state leaves once the server
// answers, and the streams resume after the last event they were given, so nothing sent meanwhile is lost.
// Rule: SHL-C3

const encoder = new TextEncoder();
const UPDATING = 'Updating… reconnecting in a moment';

const front502 = () => new Response('<html>Bad Gateway</html>', { status: 502, headers: { 'Content-Type': 'text/html' } });
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

let calls: { url: string; init?: RequestInit }[];

beforeEach(() => {
  calls = [];
  forgetToken();
  markReached();
  window.localStorage.clear();
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  markReached();
  vi.unstubAllGlobals();
});

function serve(answer: (url: string, init?: RequestInit) => Response | Promise<Response>) {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    return answer(url, init);
  }));
}

function quietStream(): Response {
  return new Response(new ReadableStream(), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

test('a gateway that cannot reach the server is told from an answer the agent gave itself', async () => {
  expect(await unreachable(front502())).toBe(true);
  expect(await unreachable(new Response('', { status: 503 }))).toBe(true);
  expect(await unreachable(json({ code: 'agent.unreachable', message: 'the agent could not be reached' }, 502))).toBe(true);
  expect(await unreachable(json({ code: 'session.failed', message: 'try again' }, 502))).toBe(false);
  expect(await unreachable(json({ code: 'not.ready', message: 'not ready' }, 503))).toBe(false);
  expect(await unreachable(new Response('', { status: 504 }))).toBe(false);
  expect(await unreachable(new Response('', { status: 500 }))).toBe(false);
});

test('the top says it is updating while the server is away and the state leaves by itself when it answers', async () => {
  let away = true;
  serve((url) => {
    if (url.startsWith('/api/') && away) return front502();
    if (url.endsWith('/stream')) return quietStream();
    if (url === '/health') return json({ status: 'UP' });
    return json({});
  });
  render(<App />);

  expect(await screen.findByText(UPDATING)).toBeTruthy();
  // 다시 물어도 서버가 없으면 그대로다.
  const asked = calls.length;
  await waitFor(() => expect(calls.length).toBeGreaterThan(asked));
  expect(screen.getByText(UPDATING)).toBeTruthy();

  away = false;
  await waitFor(() => expect(screen.queryByText(UPDATING)).toBeNull());
});

test('a dropped connection is the same state, and a read asked during it comes back on its own', async () => {
  let down = 2;
  serve((url) => {
    if (url === '/api/things' && down-- > 0) throw new TypeError('Failed to fetch');
    return json({ ok: true });
  });

  const res = await authFetch('/api/things');

  expect(res.status).toBe(200);
  expect(calls.filter((c) => c.url === '/api/things')).toHaveLength(3);
  expect(isUpdating()).toBe(false);
});

test('a write is sent once — the screen answers for it — and the state stays until the server answers', async () => {
  serve((url) => (url === '/api/things' ? front502() : json({})));

  const res = await authFetch('/api/things', { method: 'POST', body: '{}' });

  expect(res.status).toBe(502);
  expect(calls.filter((c) => c.url === '/api/things')).toHaveLength(1);
  expect(isUpdating()).toBe(true);
});

test('a token the server could not give during the update does not send the person to sign in', async () => {
  const assign = vi.fn();
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/', search: '' });
  const tokens = [front502, front502, () => json({ accessToken: 'tok', expiresIn: 300 })];
  serve((url, init) => {
    if (url === '/api/auth/token') return (tokens.shift() ?? tokens[0])();
    const auth = new Headers(init?.headers).get('Authorization');
    return auth === 'Bearer tok' ? json({ ok: true }) : json({ code: 'auth.required' }, 401);
  });

  const res = await authFetch('/api/things');

  expect(res.status).toBe(200);
  expect(assign).not.toHaveBeenCalled();
});

test('a conversation stream cut by an update resumes after its last event — a canvas opened meanwhile still arrives', async () => {
  let push: (e: StreamEvent) => void = () => undefined;
  let end: () => void = () => undefined;
  let streams = 0;
  serve((url) => {
    if (!url.endsWith('/stream')) return json({});
    streams++;
    // 두 번째 연결은 업데이트 한가운데다 — 앞단이 502 를 낸다.
    if (streams === 2) return front502();
    const body = testStream((controller) => {
      push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      end = () => controller.close();
    });
    return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
  });
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(streams).toBe(1));
  await act(async () => {
    push({ seq: 1, type: 'workflow.started', workflowId: 't1' });
    push({ seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'OpenInCanvas', state: 'run', startedAt: Date.now() } });
    await taken();
  });

  await act(async () => end());
  await waitFor(() => expect(streams).toBe(3), { timeout: 5000 });

  const resumed = calls.filter((c) => c.url.endsWith('/stream'));
  expect(new Headers(resumed[1].init?.headers).get('Last-Event-ID')).toBe('2');
  expect(new Headers(resumed[2].init?.headers).get('Last-Event-ID')).toBe('2');
  await act(async () => { push({ seq: 3, type: 'node.completed', workflowId: 't1', node: { type: 'canvas', id: 'cv1', name: 'outputs/report/index.html' } as StreamEvent['node'] }); await taken(); });
  expect(await screen.findByTestId('canvas-cv1')).toBeTruthy();
  expect(isUpdating()).toBe(false);
});

test('the session-list stream opens again after a drop, and a message to check that came meanwhile is toasted', async () => {
  let items: unknown[] = [];
  let end: () => void = () => undefined;
  serve((url) => {
    if (url === '/api/sessions/to-check') return json({ items });
    if (url !== '/api/sessions/stream') {
      if (url.endsWith('/stream')) return quietStream();
      return json(url === '/health' ? { status: 'UP' } : {});
    }
    const body = new ReadableStream<Uint8Array>({ start(controller) { end = () => controller.close(); } });
    return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
  });
  render(<App />);
  expect(await screen.findByText('No messages to check')).toBeTruthy();
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/stream')).toBe(true));

  items = [{ sessionId: 'c1', title: 'Branch report', why: 'waiting', at: 5 }];
  await act(async () => end());

  await waitFor(() => expect(document.querySelector('.toast')?.textContent).toContain('Human needed · Branch report'), { timeout: 4000 });
  expect(calls.filter((c) => c.url === '/api/sessions/stream').length).toBeGreaterThan(1);
  expect((await screen.findByTestId('to-check-c1')).textContent).toContain('Human needed');
});
