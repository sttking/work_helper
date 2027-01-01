// Ported from web_quvi chat-finished-head-stored-tool-count.test.mjs.
// incident — 2026-12-02 (#9270): the progress line of an answer that had just arrived counted the rows drawn on screen,
// while the same answer in the reopened conversation showed the stored tool-call count. The line reads the same in both.
// (The original's elapsed time and Trace button have no counterpart: no turn timestamps here, and Trace is not on this screen.)
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let replay: StreamEvent[];
let stream: ((event: StreamEvent) => void) | undefined;

beforeEach(() => {
  replay = [];
  stream = undefined;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        stream = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
        replay.forEach(stream);
      },
    });
    return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const tool = (seq: number, id: string, state: 'run' | 'ok', name = 'AskData'): StreamEvent =>
  ({ seq, type: state === 'run' ? 'node.started' : 'node.completed', workflowId: 't1', node: { type: 'toolCall', id, name, state } });
const turn: StreamEvent[] = [
  { seq: 1, type: 'message.completed', message: { type: 'userMessage', id: 'u1', text: 'last month sales' } },
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
  tool(3, 'tc1', 'run'), tool(4, 'tc1', 'ok'),
  tool(5, 'tc2', 'run', 'RunQuery'), tool(6, 'tc2', 'ok', 'RunQuery'),
  tool(7, 'tc3', 'run'), tool(8, 'tc3', 'ok'),
  { seq: 9, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'here is the answer' } },
  { seq: 10, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
];

const head = () => screen.getByTestId('progress').querySelector('.tool-trace__text')?.textContent;

test('the progress line of a just-finished answer reads as it does in the reopened conversation', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(stream).toBeDefined());
  for (const e of turn) await act(async () => stream!(e));
  await screen.findByText('here is the answer');
  const justFinished = head();
  cleanup();

  replay = turn;
  render(<SessionScreen id="c1" />);
  await screen.findByText('here is the answer');
  const reopened = head();

  expect(justFinished).toBe('Used AskData and 1 more');
  expect(reopened).toBe(justFinished);
});
