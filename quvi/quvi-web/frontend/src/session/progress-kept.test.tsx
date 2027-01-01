// Ported from web_quvi chat-progress-kept.test.mjs.
// invariant — each running conversation keeps its own progress. What arrives for a conversation the person is not looking at is
// never drawn in the one on screen; coming back stands its progress up again (turn, tool rows) and it carries on, and a turn that
// ended meanwhile comes back ended. Here the record is the conversation's stream, read again from its start on return.
// (The original's reasoning text and late frames into a frozen shared record have no counterpart: there is no shared record.)
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { navigate } from '../shell/router';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
// What the agent holds for each conversation, and the stream each open screen reads.
let logs: Record<string, StreamEvent[]>;
let live: Record<string, ((e: StreamEvent) => void) | undefined>;
let opened: { id: string; after: string | null }[];

function streamOf(id: string, after: string | null): Response {
  opened.push({ id, after });
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      const send = (e: StreamEvent) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      (logs[id] ?? []).filter((e) => after === null || e.seq > Number(after)).forEach(send);
      live[id] = send;
    },
    cancel() {
      live[id] = undefined;
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

/** The agent records an event for `id`; a screen reading that conversation gets it too. */
function record(id: string, e: StreamEvent) {
  (logs[id] ??= []).push(e);
  live[id]?.(e);
}

beforeEach(() => {
  logs = {};
  live = {};
  opened = [];
  window.history.replaceState(null, '', '/session/A');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const stream = /^\/api\/sessions\/([^/]+)\/stream$/.exec(url);
    if (stream) return streamOf(stream[1], new Headers(init?.headers).get('Last-Event-ID'));
    const body = url === '/api/sessions' ? { items: [{ id: 'A', title: 'a', state: 'running', updatedAt: 1 }, { id: 'B', title: 'b', state: 'running', updatedAt: 1 }] }
      : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const running = (id: string, tool: string): StreamEvent[] => [
  { seq: 1, type: 'session.updated', state: 'running' },
  { seq: 2, type: 'workflow.started', workflowId: `wf-${id}` },
  { seq: 3, type: 'node.started', workflowId: `wf-${id}`, node: { type: 'toolCall', id: tool, name: 'AskData', target: 'last month sales', state: 'run', startedAt: Date.now() } },
];

async function go(path: string) {
  await act(async () => {
    navigate(path);
    await new Promise((r) => setTimeout(r, 20));
  });
}

test('another conversation\'s progress stays there, and coming back stands it up again and carries on', async () => {
  render(<App />);
  await waitFor(() => expect(live.A).toBeDefined());

  await go('/session/B');
  await waitFor(() => expect(live.B).toBeDefined());
  running('B', 'tb1').forEach((e) => record('B', e));
  await waitFor(() => expect(screen.getByTestId('progress').textContent).toContain('Using AskData'));
  fireEvent.click(screen.getByTestId('open-work-log'));
  expect(screen.getByTestId('tool-tb1')).toBeTruthy();
  // meanwhile A runs a tool of its own — it must not be drawn in B
  running('A', 'ta1').forEach((e) => record('A', e));
  await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  expect(screen.queryByTestId('tool-ta1')).toBeNull();

  await go('/session/A');
  fireEvent.click(await screen.findByTestId('open-work-log'));
  const tool = await screen.findByTestId('tool-ta1');
  expect(tool.classList.contains('tool-call--running')).toBe(true);
  expect(screen.queryByTestId('tool-tb1')).toBeNull();
  // the answer of the conversation come back to can be stopped
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();
  // read from its start, not after where the screen left it
  expect(opened.filter((o) => o.id === 'A').map((o) => o.after)).toEqual([null, null]);

  await act(async () => record('A', { seq: 4, type: 'node.completed', workflowId: 'wf-A', node: { type: 'toolCall', id: 'ta1', name: 'AskData', state: 'ok' } }));
  await waitFor(() => expect(screen.getByTestId('tool-ta1').classList.contains('tool-call--ok')).toBe(true));
});

test('the conversation left behind keeps its progress', async () => {
  render(<App />);
  await waitFor(() => expect(live.A).toBeDefined());
  running('A', 'ta1').forEach((e) => record('A', e));
  await screen.findByTestId('progress');

  await go('/session/B');
  expect(screen.queryByTestId('progress')).toBeNull();

  await go('/session/A');
  fireEvent.click(await screen.findByTestId('open-work-log'));
  expect((await screen.findByTestId('tool-ta1')).classList.contains('tool-call--running')).toBe(true);
});

test('a turn that ended while the person was elsewhere comes back ended', async () => {
  render(<App />);
  await waitFor(() => expect(live.A).toBeDefined());
  await go('/session/B');
  running('A', 'ta1').forEach((e) => record('A', e));
  record('A', { seq: 4, type: 'message.completed', workflowId: 'wf-A', message: { type: 'agentMessage', id: 'm1', text: 'ok' } });
  record('A', { seq: 5, type: 'workflow.completed', workflowId: 'wf-A', status: 'completed' });
  record('A', { seq: 6, type: 'session.updated', state: 'idle' });

  await go('/session/A');
  expect(await screen.findByText('ok')).toBeTruthy();
  expect(screen.queryByTestId('stop-workflow')).toBeNull();
  expect(screen.queryByTestId('thinking')).toBeNull();
  expect(screen.getByTestId('progress').querySelector('.spinner')).toBeNull();
});
