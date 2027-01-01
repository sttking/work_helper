// Purpose: invariant — what a person sends stands in the conversation at once, with the thinking line, and the server's own row takes its
// place without the words standing twice; what never reached the server goes back into the input, ahead of what was typed since, with its
// attachments; the row of an earlier message with the same words is never taken for the new one.
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { stillAhead, type SaidAhead } from './chat/said-ahead';
import { keepDraft } from './chat/drafts';
import type { Row } from './reducer';
import { replayed } from './replayed';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let detail: object;
/** Each send waits here until the test answers it. */
let sends: { text: string; attachments?: string[]; answer: (body: object, status?: number) => void }[];

beforeEach(() => {
  detail = {};
  sends = [];
  keepDraft('c1', '');
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url.endsWith('/stream')) {
      return new Response(testStream((controller) => { push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url === '/api/capabilities') return Response.json({ features: { attachments: true } });
    if (url.includes('/files?name=')) return Response.json({ items: [{ name: 'sales.csv', size: 20 }] });
    if (url.endsWith('/messages')) {
      const body = JSON.parse(String(init?.body)) as { text: string; attachments?: string[] };
      return new Promise<Response>((resolve) => {
        sends.push({ ...body, answer: (answer, status = 200) => resolve(new Response(JSON.stringify(answer), { status })) });
      });
    }
    return Response.json(detail);
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const input = () => screen.getByLabelText('Message') as HTMLTextAreaElement;
const bubbles = (text: string) => screen.queryAllByText(text, { selector: '.message-user-bubble *' });
const user = (seq: number, id: string, text: string, workflowId?: string, extra: object = {}): StreamEvent =>
  ({ seq, type: 'message.completed', workflowId, message: { type: 'userMessage', id, text, ...extra } }) as StreamEvent;
const emit = (...events: StreamEvent[]) => act(async () => { events.forEach(push); await taken(); });

async function open(...events: StreamEvent[]) {
  render(<SessionScreen id="c1" me="person:a" />);
  await waitFor(() => expect(push).toBeTruthy());
  await emit(...replayed(events));
}

async function say(text: string) {
  const before = sends.length;
  fireEvent.change(input(), { target: { value: text } });
  await act(async () => { fireEvent.click(screen.getByTestId('send')); });
  await waitFor(() => expect(sends).toHaveLength(before + 1));
  return sends[before];
}

describe('what was sent stands at once', () => {
  test('the words and the thinking line stand before the server says anything, and its row takes their place', async () => {
    await open(user(1, 'u1', 'hello', 't1'));
    const sent = await say('next question');

    expect(bubbles('next question')).toHaveLength(1);
    expect(screen.getByTestId('thinking')).toBeTruthy();
    expect(input().value).toBe('');

    await emit({ seq: 2, type: 'workflow.started', workflowId: 't2' }, user(3, 'u2', 'next question', 't2'));
    expect(bubbles('next question')).toHaveLength(1);
    await act(async () => sent.answer({ workflowId: 't2', mode: 'started' }));
    expect(bubbles('next question')).toHaveLength(1);
    expect(screen.getByTestId('thinking')).toBeTruthy();

    await emit({ seq: 4, type: 'workflow.completed', workflowId: 't2', status: 'completed' });
    expect(screen.queryByTestId('thinking')).toBeNull();
    expect(bubbles('next question')).toHaveLength(1);
  });

  test('it stays when the send is answered before the row comes', async () => {
    await open(user(1, 'u1', 'hello', 't1'));
    const sent = await say('slow engine');
    await act(async () => sent.answer({ workflowId: 't2', mode: 'started' }));
    expect(bubbles('slow engine')).toHaveLength(1);
    expect(screen.getByTestId('thinking')).toBeTruthy();
    await emit(user(2, 'u2', 'slow engine', 't2'));
    expect(bubbles('slow engine')).toHaveLength(1);
  });

  test('the same words as an earlier message stand as a second one', async () => {
    await open(user(1, 'u1', 'again', 't1'));
    await say('again');
    expect(bubbles('again')).toHaveLength(2);
    await emit(user(2, 'u2', 'again', 't2'));
    expect(bubbles('again')).toHaveLength(2);
  });

  test('sent while another turn was starting, it stands as waiting until the answer takes it in', async () => {
    await open(user(1, 'u1', 'hello', 't1'));
    const sent = await say('add this');
    await emit({ seq: 2, type: 'workflow.started', workflowId: 't9' });
    await act(async () => sent.answer({ workflowId: 't9', mode: 'joined' }));
    expect(bubbles('add this')).toHaveLength(1);
    expect(screen.getByTestId('waiting-message').textContent).toContain('add this');
    await emit(user(3, 'u2', 'add this', 't9', { joined: true }));
    expect(screen.queryByTestId('waiting-message')).toBeNull();
    expect(screen.getAllByText('add this')).toHaveLength(1);
  });

  test('its attachment stands under the words and not in the input as well', async () => {
    await open(user(1, 'u1', 'hello', 't1'));
    fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [new File(['a'], 'sales.csv', { type: 'text/csv' })] } });
    await screen.findByTestId('attached');
    const sent = await say('sum it');
    expect(sent.attachments).toEqual(['sales.csv']);
    expect(screen.getAllByText('sales.csv')).toHaveLength(1);
    expect(screen.queryByTestId('attached')).toBeNull();

    await act(async () => sent.answer({ code: 'x', message: 'no' }, 503));
    expect((await screen.findByTestId('attached')).textContent).toContain('sales.csv');
    expect(screen.getAllByText('sales.csv')).toHaveLength(1);
    expect(input().value).toBe('sum it');
  });

  test('with several people another person’s same words are not taken for mine, and nothing stands twice', async () => {
    detail = { members: [{ id: 'person:a', kind: 'person', name: 'Ada' }, { id: 'person:b', kind: 'person', name: 'Bo' }] };
    await open(user(1, 'u1', 'hello', undefined, { author: { kind: 'person', id: 'person:b', name: 'Bo' } }));
    const sent = await say('ok');
    await emit(user(2, 'u2', 'ok', undefined, { author: { kind: 'person', id: 'person:b', name: 'Bo' } }));
    expect(screen.getAllByText('ok')).toHaveLength(2);
    await emit(user(3, 'u3', 'ok', undefined, { author: { kind: 'person', id: 'person:a', name: 'Ada' } }));
    await act(async () => sent.answer({ mode: 'posted' }));
    expect(screen.getAllByText('ok')).toHaveLength(2);
    expect(screen.queryByTestId('thinking')).toBeNull();
  });
});

describe('what never reached the server', () => {
  test('goes back into the input ahead of what was typed since, leaves the conversation, and the reason stands', async () => {
    await open(user(1, 'u1', 'hello', 't1'));
    const sent = await say('lost words');
    fireEvent.change(input(), { target: { value: 'typed since' } });
    await act(async () => sent.answer({ code: 'x', message: 'The agent did not answer.' }, 503));

    await waitFor(() => expect(input().value).toBe('lost words\ntyped since'));
    expect(bubbles('lost words')).toHaveLength(0);
    expect(screen.queryByTestId('thinking')).toBeNull();
    expect(document.querySelector('.alert')).not.toBeNull();
  });

  test('is not put back when its row already stands — only the answer was lost', async () => {
    await open(user(1, 'u1', 'hello', 't1'));
    const sent = await say('it got there');
    await emit(user(2, 'u2', 'it got there', 't2'));
    await act(async () => sent.answer({}, 504));
    expect(bubbles('it got there')).toHaveLength(1);
    expect(input().value).toBe('');
  });

  test('an edited question whose send fails after the take-back goes into the input', async () => {
    await open(user(1, 'u1', 'first', 't1'));
    fireEvent.click(await screen.findByLabelText('Edit question'));
    const editor = within(screen.getByTestId('question-editor')).getByRole('textbox');
    fireEvent.change(editor, { target: { value: 'first, edited' } });
    await act(async () => { fireEvent.keyDown(editor, { key: 'Enter' }); });
    await waitFor(() => expect(sends).toHaveLength(1));
    expect(bubbles('first, edited')).toHaveLength(1);
    await act(async () => sends[0].answer({}, 503));
    await waitFor(() => expect(input().value).toBe('first, edited'));
    expect(bubbles('first, edited')).toHaveLength(0);
  });
});

describe('which row is the sent one', () => {
  const said = (over: Partial<SaidAhead> = {}): SaidAhead =>
    ({ key: 'k1', text: 'hi', files: [], at: 0, before: new Set(), early: false, answered: false, ...over });
  const row = (key: string, text: string, workflowId = '', extra: object = {}): Row =>
    ({ key, workflowId, entry: { type: 'userMessage', id: key, text, ...extra } }) as Row;

  test('two sends of the same words need two rows', () => {
    const two = [said(), said({ key: 'k2' })];
    expect(stillAhead(two, [row('u1', 'hi')]).map((s) => s.key)).toEqual(['k2']);
    expect(stillAhead(two, [row('u1', 'hi'), row('u2', 'hi')])).toEqual([]);
  });

  test('the turn the send named is the row even when the server wrote the words another way', () => {
    expect(stillAhead([said({ answered: true, workflowId: 't1' })], [row('u1', 'hi there', 't1')])).toEqual([]);
    expect(stillAhead([said({ answered: true, workflowId: 't1' })], [row('u1', 'hi there', 't2')])).toHaveLength(1);
  });

  test('sent before the record was read, an old row with the same words is not it until the server answers', () => {
    expect(stillAhead([said({ early: true })], [row('u1', 'hi', 't0')])).toHaveLength(1);
  });

  test('words the default chat relayed or a report brought are nobody’s send', () => {
    expect(stillAhead([said()], [row('u1', 'hi', 't1', { origin: 'relayed' })])).toHaveLength(1);
  });
});
