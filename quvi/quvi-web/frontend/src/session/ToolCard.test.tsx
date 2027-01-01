// Ported from web_quvi chat-tool-progress.test.mjs.
// invariant — a tool call inside a turn is progress: a call that ended is not the end of the answer, and a call whose end
// never came stops spinning once the turn has ended. (The original's AskData sub-steps and its other-conversation frames have
// no counterpart: tool.progress here carries no steps, and each conversation has its own stream.)
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let stream: ((event: StreamEvent) => void) | undefined;
const push = (event: StreamEvent) => stream!(event);

beforeEach(() => {
  stream = undefined;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    const body = testStream((controller) => {
      stream = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    });
    return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const started: StreamEvent[] = [
  { seq: 1, type: 'session.updated', state: 'running' },
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
  { seq: 3, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', target: 'last month sales', state: 'run', startedAt: Date.now() } },
];

async function open() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(stream).toBeDefined());
  await act(async () => { started.forEach(push); await taken(); });
  fireEvent.click(await screen.findByTestId('open-work-log'));
  return screen.findByTestId('tool-tc1');
}

test('a tool call that ended is not the end of the answer — the turn still runs and can be stopped', async () => {
  await open();

  await act(async () => { push({ seq: 4, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok' } }); await taken(); });

  expect(screen.getByTestId('tool-tc1').classList.contains('tool-call--ok')).toBe(true);
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();
  expect(screen.getByTestId('thinking')).toBeTruthy();
});

test('a failed call says it failed and the turn goes on', async () => {
  await open();

  await act(async () => { push({ seq: 4, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'fail' } }); await taken(); });

  expect(screen.getByTestId('tool-tc1').classList.contains('tool-call--fail')).toBe(true);
  expect(screen.getByTestId('tool-fail').className).toBe('tool-call-error');
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();
});

test('a call whose end never came stops spinning once the turn has ended', async () => {
  const tool = await open();
  expect(tool.classList.contains('tool-call--running')).toBe(true);
  expect(screen.getByTestId('progress').querySelector('.spinner')).not.toBeNull();

  await act(async () => {
    push({ seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'completed' });
    push({ seq: 5, type: 'session.updated', state: 'idle' });
    await taken();
  });

  expect(screen.getByTestId('tool-tc1').classList.contains('tool-call--ended')).toBe(true);
  expect(screen.getByTestId('tool-elapsed').textContent).toBe('');
  expect(screen.getByTestId('progress').querySelector('.spinner')).toBeNull();
  expect(screen.queryByText('Stop only this tool')).toBeNull();
});
