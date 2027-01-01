// boundary — the browser reads and stops a conversation's background tasks one by one through quring-agent, and nothing is
// stopped before the person confirms.
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let push: ((event: StreamEvent) => void) | undefined;
let work: { tasks: Record<string, unknown>[]; unlisted?: number };
let stops: string[][];
let answer: ((ids: string[]) => Response) | undefined;

beforeEach(() => {
  // How long a task runs is told to the second, and a machine others are using takes more than one to draw it.
  vi.useFakeTimers({ toFake: ['Date'] });
  push = undefined;
  stops = [];
  answer = undefined;
  work = { tasks: [
    { id: 'b1', kind: 'local_agent', title: 'survey the tables', agent: 'Explore', startedAt: Date.now() - 65_000, tokens: 1200, toolCalls: 3, lastTool: 'Read', detail: 'look at every table' },
    { id: 'w1', kind: 'command', title: 'the build', detail: 'make all' },
  ] };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url.endsWith('/background/stop')) {
      const { taskIds } = JSON.parse(String(init!.body)) as { taskIds: string[] };
      stops.push(taskIds);
      if (answer) return answer(taskIds);
      work = { tasks: work.tasks.filter((task) => !taskIds.includes(task.id as string)) };
      return Response.json({ stopped: taskIds, notRunning: [], failed: [] });
    }
    if (url.endsWith('/background')) return Response.json(work);
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    const body = testStream((controller) => {
      push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    });
    return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
  }));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const emit = (...events: StreamEvent[]) => act(async () => { events.forEach((e) => push!(e)); await taken(); });

async function open() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(push).toBeDefined());
  await emit({ seq: 1, type: 'session.updated', state: 'background' });
  fireEvent.click(await screen.findByTestId('phase'));
  return screen.findByTestId('background-panel');
}
const confirmed = async (press: 'Stop' | 'Stop all' | 'Cancel') => {
  const dialog = await screen.findByRole('alertdialog');
  const said = dialog.textContent;
  fireEvent.click(within(dialog).getByRole('button', { name: press }));
  return said;
};

test('each task says what it is and what it has done', async () => {
  await open();
  const agent = (await screen.findByTestId('background-b1')).textContent;
  for (const said of ['Subagent', 'Explore', 'survey the tables', 'Running for 1m 5s', '1,200', 'Read', 'look at every table']) {
    expect(agent).toContain(said);
  }
  expect(screen.getByTestId('background-w1').textContent).toContain('make all');
});

test('one task ends after the person confirms, and the others stay', async () => {
  await open();
  const stop = within(await screen.findByTestId('background-b1')).getByRole('button', { name: 'Stop survey the tables' });
  fireEvent.click(stop);
  expect(await confirmed('Cancel')).toContain('its final report does not come');
  expect(stops).toEqual([]);

  fireEvent.click(stop);
  await confirmed('Stop');
  await waitFor(() => expect(screen.queryByTestId('background-b1')).toBeNull());
  expect(stops).toEqual([['b1']]);
  expect(screen.getByTestId('background-w1')).toBeTruthy();
  expect(screen.queryByTestId('stop-all-background')).toBeNull();
});

test('all end at once, and the head no longer says that work goes on until the conversation says so again', async () => {
  await open();
  fireEvent.click(await screen.findByTestId('stop-all-background'));
  await confirmed('Stop all');
  await waitFor(() => expect(screen.getByTestId('background-panel').textContent).toContain('Nothing is running'));
  expect(stops).toEqual([['b1', 'w1']]);
  expect(screen.queryByTestId('phase')).toBeNull();

  work = { tasks: [{ id: 'b2', kind: 'local_bash', title: 'tests' }] };
  await emit({ seq: 2, type: 'session.updated', state: 'background' });
  expect(await screen.findByTestId('background-b2')).toBeTruthy();
  expect(screen.getByTestId('phase')).toBeTruthy();
});

test('a stop that could not be confirmed is said, and the task stays', async () => {
  answer = (ids) => Response.json({ stopped: [], notRunning: [], failed: ids });
  await open();
  fireEvent.click(within(await screen.findByTestId('background-b1')).getByRole('button', { name: 'Stop survey the tables' }));
  await confirmed('Stop');
  expect(await screen.findByText(/Could not confirm/)).toBeTruthy();
  expect(screen.getByTestId('background-b1')).toBeTruthy();
});

test('work an older sandbox cannot name is counted, not read as nothing', async () => {
  work = { tasks: [], unlisted: 2 };
  const panel = await open();
  expect((await screen.findByTestId('background-unlisted')).textContent).toContain('2');
  expect(panel.textContent).not.toContain('Nothing is running');
  expect(within(panel).queryByRole('button', { name: /^Stop/ })).toBeNull();
});
