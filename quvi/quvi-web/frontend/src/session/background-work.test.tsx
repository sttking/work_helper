// invariant — a command that runs in the background is one line with the call that started it, and that line does not read as
// done while the command still runs. Only a subagent has a line of its own.
// incident — 2026-12-28: a Bash call of a few seconds drew a "subagent" card beside its own line; such records are stored.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { applyEvent, emptySession, withBackground } from './reducer';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { Entry, StreamEvent, TaskEntry } from './types';

const encoder = new TextEncoder();
let stream: ((event: StreamEvent) => void) | undefined;
let seq = 0;

beforeEach(() => {
  stream = undefined;
  seq = 0;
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

type Body = Omit<StreamEvent, 'seq'>;
const node = (entry: object): Body => ({ type: 'node.completed', workflowId: 't1', node: entry as Entry });
const bash = (state: string) => node({ type: 'toolCall', id: 'c1', name: 'Bash', state, startedAt: Date.now(), input: '{"command":"make build"}' });
const work = (state: TaskEntry['state'], kind?: 'background') => node({ type: 'task', id: 'b1', title: 'build', state, parentId: 'c1', kind });
const opening: Body[] = [{ type: 'session.updated', state: 'running' }, { type: 'workflow.started', workflowId: 't1' }];
const ending: Body = { type: 'workflow.completed', workflowId: 't1', status: 'completed' };

const emit = (...events: Body[]) => act(async () => { events.forEach((e) => stream!({ ...e, seq: ++seq } as StreamEvent)); await taken(); });

async function open(...events: Body[]) {
  render(<SessionScreen id="c1" />);
  // The library's waitFor looks again on a DOM change or on the clock, and a test here stops the clock.
  await vi.waitFor(() => expect(stream).toBeDefined());
  await emit(...opening, ...events);
  fireEvent.click(await screen.findByTestId('open-work-log'));
  return screen.findByTestId('tool-c1');
}

test('a background command is its call\'s one line: running until it ends, then ended as it ended', async () => {
  const line = await open(bash('ok'), work('run', 'background'));

  expect(screen.queryByTestId('task-b1')).toBeNull();
  expect(screen.getByTestId('work-log').textContent).not.toContain('Subagent');
  expect(line.className).toContain('tool-call--running');
  expect(line.textContent).toContain('Running in the background');
  expect(screen.getByTestId('progress').textContent).toContain('Running in the background');

  await emit(work('ok', 'background'));
  expect(screen.getByTestId('tool-c1').className).toContain('tool-call--ok');
  expect(screen.getByTestId('progress').textContent).not.toContain('background');

  await emit(work('fail', 'background'));
  expect(screen.getByTestId('tool-c1').className).toContain('tool-call--fail');

  await emit(work('stopped', 'background'));
  expect(screen.getByTestId('tool-c1').className).toContain('tool-call--ended');
  expect(screen.getByTestId('tool-c1').textContent).toContain('Stopped in the background');
});

test('its time goes on while nothing else runs', async () => {
  vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] });
  try {
    await open(bash('ok'), work('run', 'background'));
    await act(async () => { vi.advanceTimersByTime(65_000); });
    expect(screen.getByTestId('tool-elapsed').textContent).toMatch(/1.*5/);
  } finally {
    vi.useRealTimers();
  }
});

test('a command that outlives the turn is neither running nor done: the line says how it stood', async () => {
  await open(bash('ok'), work('run', 'background'), ending);
  const line = screen.getByTestId('tool-c1');
  expect(line.className).toContain('tool-call--ended');
  expect(line.textContent).toContain('Still running in the background when the turn ended');
  expect(screen.getByTestId('progress').textContent).toContain('Still running in the background when the turn ended');
});

test('a stored task without a kind joins its Bash call, and calls around it stay one trace', async () => {
  await open(bash('ok'), work('ok'), node({ type: 'toolCall', id: 'c2', name: 'Read', state: 'ok' }), ending);
  expect(screen.queryByTestId('task-b1')).toBeNull();
  expect(screen.getAllByTestId('progress')).toHaveLength(1);
  expect(screen.getByTestId('tool-c1').className).toContain('tool-call--ok');
});

const rowsOf = (...events: Body[]) => withBackground(events.reduce((s, e, i) => applyEvent(s, { ...e, seq: i + 1 } as StreamEvent, 0), emptySession).entries);
const ids = (...events: Body[]) => rowsOf(...events).map((r) => r.entry.id);

test('a subagent keeps its line whichever orchestrator began it, and so does work whose call is not here', () => {
  for (const name of ['Agent', 'delegate', 'SendMessage']) {
    expect(ids(node({ type: 'toolCall', id: 'c1', name, state: 'ok' }), work('run'))).toEqual(['c1', 'b1']);
  }
  // Codex names no call.
  expect(ids(bash('ok'), node({ type: 'task', id: 'b1', title: 'x', state: 'run' }))).toEqual(['c1', 'b1']);
  expect(ids(work('run', 'background'))).toEqual(['b1']);
});

test('a call that failed or has not come back speaks for itself', () => {
  for (const state of ['run', 'fail']) {
    expect(rowsOf(bash(state), work('run', 'background')).map((r) => r.entry)).toMatchObject([{ id: 'c1', state }]);
  }
});

test('a joined line is the same object until its call or its work changes', () => {
  const s = [bash('ok'), work('run', 'background')].reduce((acc, e, i) => applyEvent(acc, { ...e, seq: i + 1 } as StreamEvent, 0), emptySession);
  const later = applyEvent(s, { seq: 3, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'ok' } } as StreamEvent, 0);
  expect(withBackground(later.entries)[0]).toBe(withBackground(s.entries)[0]);
});
