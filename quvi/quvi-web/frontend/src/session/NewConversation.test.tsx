// invariant — the new conversation is an empty conversation with its input, not a step: the first question opens the
// conversation (nothing picked on the chip leaves model and Effort Preset to the server), moves to it and stands there once — it is sent once, by the conversation,
// after the Inquiry Purpose gate (a Universe that asks a purpose at each inquiry holds it until one is chosen). A file picked
// first opens the conversation too and is uploaded into its workspace. A `?q=` question fills the input, is not sent, and leaves
// the address.
// Rule: IP-I7
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let calls: { url: string; init?: RequestInit }[];
let push: (e: StreamEvent) => void = () => undefined;
let attachments = false;
let purposePolicy: unknown = null;
const posted = () => calls.filter((c) => c.url === '/api/sessions/n1/messages');

beforeEach(() => {
  calls = [];
  attachments = false;
  purposePolicy = null;
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(c) { push = (e) => c.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); },
      }), { status: 200 });
    }
    if (url === '/api/sessions' && init?.method === 'POST') return new Response(JSON.stringify({ id: 'n1' }), { status: 200 });
    if (url === '/api/capabilities') return new Response(JSON.stringify({ features: { attachments } }), { status: 200 });
    if (url.startsWith('/api/sessions/n1/files?name=')) return new Response(JSON.stringify({ items: [{ name: 'sales.csv', size: 20 }] }), { status: 200 });
    if (url === '/api/sessions/n1/screen/inquiry-purpose-policy') return new Response(JSON.stringify({ result: purposePolicy }), { status: 200 });
    if (url === '/api/sessions/n1/screen/inquiry-purpose-choice') {
      return new Response(JSON.stringify({ pending: { id: 'p1', message: 'Use the purpose Audit for this inquiry?', state: 's', token: 'k',
        expiresAt: Date.now() + 60_000, requestedSchema: { properties: { choice: { type: 'string', enum: ['approve', 'decline'] } } } } }), { status: 200 });
    }
    if (url === '/api/sessions/n1/screen/inquiry-purpose-choice/answer') {
      return new Response(JSON.stringify({ result: { code: 'AUDIT', name: 'Audit', reason: null, oneShot: true } }), { status: 200 });
    }
    if (url === '/api/sessions/n1/messages') return new Response(JSON.stringify({ mode: 'started', workflowId: 'w1' }), { status: 200 });
    const body = url === '/api/sessions' ? { items: [] } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

const input = () => screen.getByLabelText('Message') as HTMLTextAreaElement;
const created = () => calls.filter((c) => c.url === '/api/sessions' && c.init?.method === 'POST');

test('/c is an empty conversation with its heading and input — nothing to pick first', async () => {
  render(<App />);
  expect(await screen.findByRole('heading', { name: 'What would you like to know about your company?' })).toBeTruthy();
  expect(input().placeholder).toBe('What would you like to find out?');
  expect(document.querySelector('.chat-pane.is-empty')).not.toBeNull();
  expect(screen.queryByRole('combobox')).toBeNull();
});

test('the first question opens the conversation and stands there once', async () => {
  render(<App />);
  await screen.findByLabelText('Message');
  fireEvent.change(input(), { target: { value: 'how many tables?' } });
  await act(async () => { fireEvent.keyDown(input(), { key: 'Enter' }); });

  await waitFor(() => expect(window.location.pathname).toBe('/session/n1'));
  const body = JSON.parse(created()[0].init?.body as string) as Record<string, unknown>;
  // The conversation is opened empty — the first question goes after the Inquiry Purpose gate, which needs a conversation.
  expect(body).not.toHaveProperty('firstMessage');
  // Nothing picked on the chip: the server applies the account's default model and Effort Preset.
  expect(Object.keys(body)).toEqual(['clientRequestId']);
  // Until the conversation's own record arrives, the question stands as sent.
  expect(screen.getAllByText('how many tables?')).toHaveLength(1);

  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/n1/stream')).toBe(true));
  await act(async () => push({ seq: 1, type: 'message.completed', workflowId: 'w1', message: { type: 'userMessage', id: 'u1', text: 'how many tables?' } }));
  expect(screen.getAllByText('how many tables?')).toHaveLength(1);
  // Sent once, by the conversation.
  await waitFor(() => expect(posted()).toHaveLength(1));
  expect(JSON.parse(posted()[0].init?.body as string).text).toBe('how many tables?');
});

test('a Universe that asks a purpose at each inquiry holds the first question until one is chosen, then sends it once', async () => {
  purposePolicy = { enabled: true, timing: 'AT_EACH_INQUIRY', countOutputs: false, allowChange: true, current: null,
    options: [{ code: 'AUDIT', name: 'Audit', reason: 'NONE' }] };
  render(<App />);
  await screen.findByLabelText('Message');
  fireEvent.change(input(), { target: { value: 'how many tables?' } });
  await act(async () => { fireEvent.keyDown(input(), { key: 'Enter' }); });
  await waitFor(() => expect(window.location.pathname).toBe('/session/n1'));

  // Held — the picker stands, nothing is posted, and the question is back in the input (not shown as sent).
  expect(await screen.findByTestId('inquiry-purpose-modal')).toBeTruthy();
  expect(posted()).toHaveLength(0);
  expect(input().value).toBe('how many tables?');

  fireEvent.click(screen.getByTestId('inquiry-purpose-AUDIT'));
  await act(async () => { fireEvent.click(screen.getByTestId('inquiry-purpose-confirm')); });
  expect((await screen.findByTestId('screen-ask-message')).textContent).toBe('Use the purpose Audit for this inquiry?');
  expect(posted()).toHaveLength(0);
  await act(async () => { fireEvent.click(screen.getByTestId('screen-ask-approve')); });

  await waitFor(() => expect(posted()).toHaveLength(1));
  expect(JSON.parse(posted()[0].init?.body as string).text).toBe('how many tables?');
  expect(input().value).toBe('');
  expect(screen.queryByTestId('inquiry-purpose-modal')).toBeNull();
});

test('a file picked first opens the conversation, goes into its workspace and keeps the text written', async () => {
  attachments = true;
  render(<App />);
  await screen.findByLabelText('Message');
  fireEvent.change(input(), { target: { value: 'summarize' } });
  const picker = await screen.findByTestId('attach-input');
  await act(async () => {
    fireEvent.change(picker, { target: { files: [new File(['region,sales\n'], 'sales.csv', { type: 'text/csv' })] } });
  });

  await waitFor(() => expect(window.location.pathname).toBe('/session/n1'));
  expect(JSON.parse(created()[0].init?.body as string)).not.toHaveProperty('firstMessage');
  expect((await screen.findByTestId('attached')).textContent).toContain('sales.csv');
  expect(calls.some((c) => c.url === '/api/sessions/n1/files?name=sales.csv' && c.init?.method === 'POST')).toBe(true);
  expect(input().value).toBe('summarize');
  expect(document.querySelector('.chat-pane.is-empty')).not.toBeNull();
});

test('?q= fills the input without sending and leaves the address', async () => {
  window.history.replaceState(null, '', '/?q=sales%20by%20region');
  render(<App />);
  await waitFor(() => expect(input().value).toBe('sales by region'));
  // 주소에서 q 를 거두는 것은 입력이 선 뒤의 효과다 — 입력이 보이는 순간과 같지 않다.
  await waitFor(() => expect(window.location.search).toBe(''));
  expect(window.location.pathname).toBe('/');
  expect(created()).toHaveLength(0);
});
