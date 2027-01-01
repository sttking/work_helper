// invariant — a sentence QUVI filled from every row (`dataResponse`) is never a row of its own while the answer can take it:
// it stands where the answer's `[[data_response:<id>]]` points (the marker leaves the text), a card the answer does not point
// at stands before the answer's text, a marker of an unknown or already placed id is dropped, and a card waits unseen while the
// turn runs with no answer. The data agent's steps of a waiting `AskData` stand under its row in the work log, open while it runs and folded
// after, and the person's own press on the row is kept.
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;

beforeEach(() => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      },
    });
    return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function open() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(push).toBeDefined());
}

async function emit(events: StreamEvent[]) {
  await act(async () => events.forEach(push));
}

const card = (id: string, text: string, extra: object = {}) => ({ type: 'dataResponse', id, text, ...extra });
const asked: StreamEvent[] = [
  { seq: 1, type: 'message.completed', message: { type: 'userMessage', id: 'u1', text: 'sales?' } },
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
];

/** What stands in the answer's content, in order: a card or a piece of the answer's text. */
const content = () => {
  const box = document.querySelector('.message-agent-content') as HTMLElement;
  return [...box.children].map((c) => c.classList.contains('data-response-card') ? `card:${c.textContent?.replace(/i.*$/, '')}`
    : c.getAttribute('data-testid') === 'answer' ? `text:${c.textContent}` : '').filter(Boolean);
};

test('a card stands where the answer points, an unpointed card before the text, and a stray or repeated marker leaves the text', async () => {
  await open();
  await emit([
    ...asked,
    { seq: 3, type: 'node.completed', workflowId: 't1', node: card('dr_1', 'Card one.') },
    { seq: 4, type: 'node.completed', workflowId: 't1', node: card('dr_2', 'Card two.') },
    { seq: 5, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1',
      text: 'First.\n\n[[data_response:dr_2]]\n\n[[data_response:dr_2]] [[data_response:dr_9]]Then it fell.' } },
    { seq: 6, type: 'workflow.completed', workflowId: 't1' },
  ]);

  await screen.findByText('Then it fell.');
  // dr_1 is not pointed at: before the answer. dr_2 stands at its marker; the repeat and the unknown dr_9 are gone.
  expect(content()).toEqual(['card:Card one.', 'text:First.', 'card:Card two.', 'text:Then it fell.']);
  expect(document.body.textContent).not.toContain('[[data_response');
  // The cards are not rows of their own.
  expect(screen.queryByText(/unknown entry/i)).toBeNull();
  expect(document.querySelectorAll('.data-response-card')).toHaveLength(2);
});

test('a card alone is not a row: while the turn runs with no answer it waits unseen, and it joins the answer when that comes', async () => {
  await open();
  await emit([...asked, { seq: 3, type: 'node.completed', workflowId: 't1', node: card('dr_1', 'Card one.') }]);

  expect(screen.queryByTestId('data-response-dr_1')).toBeNull();
  expect(screen.queryByText(/unknown entry/i)).toBeNull();

  await emit([{ seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'Sales fell.\n\n[[data_response:dr_1]]' } }]);

  expect(await screen.findByTestId('data-response-dr_1')).toBeTruthy();
  expect(content()).toEqual(['text:Sales fell.', 'card:Card one.']);
});

test('a turn that ended without an answer shows its card by itself', async () => {
  await open();
  await emit([
    ...asked,
    { seq: 3, type: 'node.completed', workflowId: 't1', node: card('dr_1', 'Card one.') },
    { seq: 4, type: 'workflow.completed', workflowId: 't1' },
  ]);

  expect((await screen.findByTestId('data-response-dr_1')).textContent).toContain('Card one.');
});

test('the half of a marker still arriving is not shown, and the card takes its place when it is complete', async () => {
  await open();
  await emit([
    ...asked,
    { seq: 3, type: 'message.started', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'Sales fell. [[data_resp' } },
  ]);
  await waitFor(() => expect(screen.getByTestId('answer').textContent).toContain('Sales fell.'));
  expect(document.body.textContent).not.toContain('[[');

  await emit([
    { seq: 4, type: 'node.completed', workflowId: 't1', node: card('dr_1', 'Card one.') },
    { seq: 5, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'Sales fell. [[data_response:dr_1]]' } },
    { seq: 6, type: 'workflow.completed', workflowId: 't1' },
  ]);

  expect(await screen.findByTestId('data-response-dr_1')).toBeTruthy();
  expect(document.body.textContent).not.toContain('[[');
});

test('a value of the card shows its expression, and the row counts of its tables hide behind the info mark', async () => {
  await open();
  await emit([
    ...asked,
    { seq: 3, type: 'node.completed', workflowId: 't1', node: card('dr_1', 'Sales were 1,234,000.', {
      parts: [{ text: 'Sales were ' }, { text: '1,234,000', expression: "table1['amount'].sum()" }, { text: '.' }],
      tables: [{ name: 'table1', columns: ['month', 'amount'], rowCount: 30 }, { name: 'table2', columns: ['x'], rowCount: 4 }] }) },
    { seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: '[[data_response:dr_1]]' } },
    { seq: 5, type: 'workflow.completed', workflowId: 't1' },
  ]);

  const shown = await screen.findByTestId('data-response-dr_1');
  expect(shown.querySelector('.data-response-card__value')?.getAttribute('title')).toBe("table1['amount'].sum()");
  // table1·table2 are names QUVI made for the expressions: only the row counts show.
  const tip = shown.querySelector('.data-response-card__info-tip') as HTMLElement;
  expect(tip.textContent).toContain('QUVI filled these numbers from every row of the results.');
  expect(tip.textContent).toContain('30 rows · 4 rows');
  expect(shown.textContent).not.toContain('table1');
  const button = within(shown).getByRole('button', { name: 'About these numbers' });
  fireEvent.click(button);
  expect(shown.querySelector('.data-response-card__info')?.classList.contains('is-open')).toBe(true);
});

test('the data agent steps of a waiting AskData stand under its row while it runs, fold when it ends, and a press opens them again', async () => {
  await open();
  await emit([
    ...asked,
    { seq: 3, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'run', startedAt: Date.now() } },
    { seq: 4, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 3000, at: Date.now(), steps: [
      { step: 'sqlAgent', tool: 'GetTableSchema', status: 'completed', durationMs: 800 },
      { step: 'sqlAgent', tool: 'ExecuteSql', status: 'active', durationMs: 2200 },
    ] },
  ]);

  fireEvent.click(await screen.findByTestId('open-work-log'));
  const rows = await screen.findAllByTestId('tool-step');
  expect(rows.map((r) => r.textContent)).toEqual(['sqlAgent › GetTableSchema0.8s', 'sqlAgent › ExecuteSql2.2s']);
  expect(rows.map((r) => r.className)).toEqual(['tool-step tool-step--ok', 'tool-step tool-step--running']);

  // A signal without steps does not wipe the steps passed so far.
  await emit([{ seq: 5, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 4000, at: Date.now() }]);
  expect(screen.getAllByTestId('tool-step')).toHaveLength(2);

  // The call ends: its steps fold (a step never seen finishing reads as done), and the press on the row opens them.
  await emit([{ seq: 6, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok' } }]);
  await waitFor(() => expect(screen.queryByTestId('tool-steps')).toBeNull());
  fireEvent.click(screen.getByTestId('tool-toggle'));
  expect(screen.getAllByTestId('tool-step').map((r) => r.className)).toEqual(['tool-step tool-step--ok', 'tool-step tool-step--ok']);
});

test("a person's press on the row is kept when the call ends", async () => {
  await open();
  await emit([
    ...asked,
    { seq: 3, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'run', startedAt: Date.now() } },
    { seq: 4, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 3000, at: Date.now(), steps: [{ step: 'sqlAgent', status: 'completed' }] },
  ]);
  fireEvent.click(await screen.findByTestId('open-work-log'));
  fireEvent.click(await screen.findByTestId('tool-toggle'));
  expect(screen.queryByTestId('tool-steps')).toBeNull();

  await emit([{ seq: 5, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok' } }]);
  fireEvent.click(await screen.findByTestId('tool-toggle'));
  expect(screen.getByTestId('tool-step').textContent).toBe('sqlAgent');
});
