// property: opening a conversation draws its past once, however many events it takes, and an event of the running answer redraws
// only the rows it changes. Counted through the clock beside each message bubble.
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import * as time from '../time';
import { replayed } from './replayed';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { StreamEvent } from './types';

vi.mock('../time', async (original) => {
  const real = await original<typeof import('../time')>();
  return { ...real, formatClock: vi.fn(real.formatClock) };
});

let push: ((event: StreamEvent) => void) | undefined;
let close: () => void;
let resumedAfter: (string | null)[];

beforeEach(() => {
  push = undefined;
  resumedAfter = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    resumedAfter.push(new Headers(init?.headers).get('Last-Event-ID'));
    return new Response(testStream((controller) => {
      push = (e) => controller.enqueue(new TextEncoder().encode(`data: ${JSON.stringify(e)}\n\n`));
      close = () => controller.close();
    }), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const AT = Date.now();
const said = (seq: number, type: 'userMessage' | 'agentMessage', workflowId: string): StreamEvent => ({ seq, type: 'message.completed', workflowId,
  message: { type, id: `m${seq}`, text: `words ${seq}`, at: AT } }) as StreamEvent;
const past = Array.from({ length: 10 }, (_, i) => [said(2 * i + 1, 'userMessage', `t${i}`), said(2 * i + 2, 'agentMessage', `t${i}`)]).flat();
// Each event in a read of its own, as a socket delivers them.
const emit = async (...events: StreamEvent[]) => {
  for (const event of events) await act(async () => { push!(event); await taken(); });
};
const drawn = () => vi.mocked(time.formatClock).mock.calls.length;

async function open() {
  render(<SessionScreen id="replay" />);
  await waitFor(() => expect(push).toBeDefined());
}

test('the past stands at once when its replay ends, not row by row', async () => {
  await open();
  await emit(...past);
  expect(screen.queryByText('words 1')).toBeNull();
  // Still opening — an empty conversation would say it has nothing in it.
  expect(document.getElementById('emptyState')).toBeNull();

  await emit(...replayed(past).slice(-1));
  expect(screen.getByText('words 1')).toBeTruthy();
  expect(screen.getByText('words 20')).toBeTruthy();
});

test('an event of the running answer does not redraw the messages before it', async () => {
  await open();
  await emit(...replayed(past), { seq: 21, type: 'workflow.started', workflowId: 'live' },
    { seq: 22, type: 'node.started', workflowId: 'live', node: { type: 'toolCall', id: 'tool', name: 'RunQuery', state: 'run', startedAt: AT } } as StreamEvent);
  await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  vi.mocked(time.formatClock).mockClear();

  await emit({ seq: 23, type: 'tool.progress', workflowId: 'live', nodeId: 'tool', elapsedMs: 5000 },
    { seq: 24, type: 'message.started', workflowId: 'live', message: { type: 'agentMessage', id: 'answer', text: 'so ' } } as StreamEvent,
    { seq: 25, type: 'message.delta', workflowId: 'live', messageId: 'answer', text: 'far' });

  expect(await screen.findByText('so far')).toBeTruthy();
  expect(drawn()).toBe(0);
});

test('a replay that stalls shows what came, and one that breaks goes on from there', async () => {
  await open();
  await emit(...past.slice(0, 2));
  expect(await screen.findByText('words 2')).toBeTruthy();

  await emit(past[2]);
  const first = push;
  await act(async () => close());
  expect(screen.getByText('words 3')).toBeTruthy();
  await waitFor(() => expect(push).not.toBe(first), { timeout: 3000 });
  expect(resumedAfter).toEqual([null, '3']);
  await emit(...replayed(past.slice(3)));
  expect(screen.getByText('words 20')).toBeTruthy();
  expect(screen.getAllByText('words 3')).toHaveLength(1);
});
