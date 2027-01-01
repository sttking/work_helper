// Purpose: invariant — a server that asks the person more than run or reject gets its form drawn on the conversation's
// confirmation card, as the server wrote it: a field with choices is a pick of those choices by their titles, a text field starts
// at the server's default, and Run stays off until every required field fits the form. Run sends the filled values in
// the decision only; Reject sends none.
// A form that names the desktop app's server picker offers it on the card; what the app attached is what Run then sends, without a
// second press, and nothing else of the list answers the card.
// Rule: QAP-I7, RD-I13, RD-C9
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { PRESS_GUARD_MS } from '../components/ChoiceList';
import { SESSION_CHANGED } from './api';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let calls: { url: string; init?: RequestInit }[];
let dirs: { alias: string; host: string; dir: string; kind: string }[];

function openStream(): Response {
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

beforeEach(() => {
  calls = [];
  dirs = [{ alias: 'old', host: 'acme', dir: '/srv/old', kind: 'customer' }];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url === '/api/sessions/c1/remote-dirs') {
      return new Response(JSON.stringify({ linked: true, dirs }), { status: 200 });
    }
    return url.endsWith('/stream') ? openStream() : new Response(JSON.stringify({}), { status: 200 });
  }));
});

afterEach(() => {
  cleanup();
  delete (window as { quringNative?: unknown }).quringNative;
  vi.restoreAllMocks();
});

const FORM = {
  properties: {
    host: { type: 'string', title: '서버', oneOf: [{ const: 'acme', title: 'acme · 고객사' }, { const: 'box-1', title: 'box-1 · 사내 · Tier 2' }] },
    dir: { type: 'string', title: '디렉토리', default: '/srv/acme', pattern: '^(/|~$|~/)', maxLength: 1024, 'x-quring-picker': 'remote-server' },
    alias: { type: 'string', title: '별칭', default: 'acme', pattern: '^[a-z0-9][a-z0-9-]{0,31}$' },
  },
  required: ['host', 'dir', 'alias'],
};

async function showCard() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await act(async () => [
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    {
      seq: 2, type: 'node.started', workflowId: 't1',
      node: { type: 'confirmation', id: 'conf-form-1', tool: 'EditRemoteServers', summary: ['에이전트가 원격 서버를 붙이려고 해요'], form: FORM, state: 'waiting', origin: 'declared' },
    },
    { seq: 3, type: 'session.updated', state: 'asking' },
  ].forEach((e) => push(e as StreamEvent)));
  await screen.findByTestId('confirm-form-conf-form-1');
}

function decision() {
  const sent = calls.find((c) => c.url === '/api/sessions/c1/decisions');
  return JSON.parse(String(sent?.init?.body));
}

test('the form is drawn as the server wrote it and Run waits until every required field fits', async () => {
  await showCard();
  const host = screen.getByTestId('confirm-field-host') as HTMLSelectElement;
  expect(Array.from(host.options).map((o) => o.textContent)).toEqual(['', 'acme · 고객사', 'box-1 · 사내 · Tier 2']);
  expect((screen.getByTestId('confirm-field-dir') as HTMLInputElement).value).toBe('/srv/acme');
  const approve = screen.getByTestId('confirm-run') as HTMLButtonElement;
  expect(approve.disabled).toBe(true);

  fireEvent.change(host, { target: { value: 'box-1' } });
  fireEvent.change(screen.getByTestId('confirm-field-dir'), { target: { value: 'relative/path' } });
  expect((screen.getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(true);

  fireEvent.change(screen.getByTestId('confirm-field-dir'), { target: { value: '~/app' } });
  fireEvent.change(screen.getByTestId('confirm-field-alias'), { target: { value: 'box' } });
  expect((screen.getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(false);
  fireEvent.click(screen.getByTestId('confirm-run'));

  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/decisions')).toBe(true));
  expect(decision()).toEqual({ confirmationId: 'conf-form-1', decision: 'approve', content: { host: 'box-1', dir: '~/app', alias: 'box' } });
});

test('Reject sends no filled value', async () => {
  await showCard();
  fireEvent.change(screen.getByTestId('confirm-field-host'), { target: { value: 'acme' } });
  fireEvent.click(screen.getByText('Reject'));

  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/decisions')).toBe(true));
  expect(decision()).toEqual({ confirmationId: 'conf-form-1', decision: 'reject' });
});

const listChanged = (sessionId: string) => act(async () => {
  window.dispatchEvent(new CustomEvent(SESSION_CHANGED, { detail: { sessionId } }));
});

test('in the desktop app the card opens the app\'s picker, and what the app attached answers the card', async () => {
  const pick = vi.fn();
  (window as { quringNative?: unknown }).quringNative = { version: '0.3.2', remoteDirs: { pick } };
  await showCard();
  fireEvent.click(screen.getByTestId('confirm-browse'));
  await waitFor(() => expect(pick).toHaveBeenCalledWith('c1'));

  await listChanged('c1');
  expect(calls.some((c) => c.url === '/api/sessions/c1/decisions')).toBe(false);

  dirs = [...dirs, { alias: 'box-1', host: 'box-1', dir: '/home/maker/work', kind: 'fleet' }];
  await listChanged('another');
  expect(calls.some((c) => c.url === '/api/sessions/c1/decisions')).toBe(false);
  await listChanged('c1');
  await listChanged('c1');
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/decisions')).toBe(true));
  expect(decision()).toEqual({ confirmationId: 'conf-form-1', decision: 'approve',
    content: { host: 'box-1', dir: '/home/maker/work', alias: 'box-1' } });
  expect(calls.filter((c) => c.url === '/api/sessions/c1/decisions')).toHaveLength(1);
});

test('a browser has no picker, so the card offers none', async () => {
  await showCard();
  expect(screen.queryByTestId('confirm-browse')).toBeNull();
});

// A form whose one required pick is short is answered by pressing: no Run follows, what was typed goes with the press, and a field
// that stops the answer says why.
const DECIDE = {
  properties: {
    outcome: { type: 'string', title: '결정', oneOf: [
      { const: 'GO', title: 'Go — 지금 들인다', 'x-quring-danger': true },
      { const: 'WAIT', title: 'Wait', description: 'Ask — again later' },
    ] },
    reason: { type: 'string', title: '이유', maxLength: 5 },
  },
  required: ['outcome'],
};

async function showForm(form: object, guarded = true) {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await act(async () => [
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1',
      node: { type: 'confirmation', id: 'conf-form-1', tool: 'decide', summary: ['고른다'], form, state: 'waiting', origin: 'declared' } },
    { seq: 3, type: 'session.updated', state: 'asking' },
  ].forEach((e) => push(e as StreamEvent)));
  await screen.findByTestId('confirm-conf-form-1');
  if (guarded) await act(() => new Promise((r) => { setTimeout(r, PRESS_GUARD_MS + 50); }));
}

const decided = () => calls.filter((c) => c.url === '/api/sessions/c1/decisions');

test('one short required pick is answered by the press itself, with what was typed', async () => {
  await showForm(DECIDE);
  expect(screen.queryByTestId('confirm-run')).toBeNull();
  expect(screen.getByText('Reject')).toBeTruthy();
  const go = screen.getByTestId('confirm-answer-GO');
  expect(go.querySelector('.choice-list__title')?.textContent).toBe('Go');
  expect(go.querySelector('.choice-list__meta')?.textContent).toBe('지금 들인다');
  expect(go.className).toContain('choice-list__button--danger');
  const wait = screen.getByTestId('confirm-answer-WAIT');
  expect(wait.textContent).toBe('WaitAsk — again later');
  expect(wait.className).not.toMatch(/--danger|--suggested/);

  fireEvent.change(screen.getByTestId('confirm-field-reason'), { target: { value: 'why' } });
  fireEvent.click(go);
  fireEvent.click(wait);
  await waitFor(() => expect(decided()).toHaveLength(1));
  expect(decision()).toEqual({ confirmationId: 'conf-form-1', decision: 'approve', content: { outcome: 'GO', reason: 'why' } });
});

test('a press names the field that stops it and sends nothing', async () => {
  await showForm({ ...DECIDE, required: ['outcome', 'reason'] });
  fireEvent.click(screen.getByTestId('confirm-answer-GO'));
  expect(screen.getByRole('alert').textContent).toBe('Fill this in, then press again');
  expect(document.activeElement).toBe(screen.getByTestId('confirm-field-reason'));
  expect(decided()).toHaveLength(0);

  fireEvent.change(screen.getByTestId('confirm-field-reason'), { target: { value: 'why' } });
  expect(screen.queryByRole('alert')).toBeNull();
  fireEvent.click(screen.getByTestId('confirm-answer-WAIT'));
  await waitFor(() => expect(decided()).toHaveLength(1));
  expect(decision().content).toEqual({ outcome: 'WAIT', reason: 'why' });
});

test('a press aimed at what stood there before the buttons is dropped', async () => {
  const now = vi.spyOn(performance, 'now').mockReturnValue(1000);
  await showForm(DECIDE, false);
  now.mockReturnValue(1000 + PRESS_GUARD_MS - 1);
  fireEvent.click(screen.getByTestId('confirm-answer-GO'));
  await act(() => new Promise((r) => { setTimeout(r, 50); }));
  expect(decided()).toHaveLength(0);
});

test('two picks are laid out and sent by Run', async () => {
  const pick = (title: string) => ({ type: 'string', title, enum: ['a', 'b'] });
  await showForm({ properties: { one: pick('One'), two: pick('Two') }, required: ['one', 'two'] });
  const run = () => screen.getByTestId('confirm-run') as HTMLButtonElement;
  const [oneA, , , twoB] = screen.getAllByRole('radio');
  fireEvent.click(oneA);
  expect(run().disabled).toBe(true);
  fireEvent.click(twoB);
  fireEvent.click(run());
  await waitFor(() => expect(decided()).toHaveLength(1));
  expect(decision().content).toEqual({ one: 'a', two: 'b' });
});

test('more choices than fit as buttons stay a list with Run', async () => {
  await showForm({ properties: { one: { type: 'string', enum: ['1', '2', '3', '4', '5', '6', '7'] } }, required: ['one'] });
  expect(screen.getByTestId('confirm-field-one').tagName).toBe('SELECT');
  expect(screen.getByTestId('confirm-run')).toBeTruthy();
});
