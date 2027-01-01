// invariant — a conversation stands in one Universe chosen when it opens: a person who reaches two or more picks it on the
// new conversation, their default picked first, and the conversation opens in the one the chip shows; one Universe offers
// nothing to pick. An open conversation says which Universe it stands in, and a turn refused because the person no longer
// reaches it says so in the person's words.
// Rule: PID-I30
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { ApiError } from './api';
import { describeFailure } from './failure';
import { SessionScreen } from './SessionScreen';

let calls: { url: string; init?: RequestInit }[];
let me: Record<string, unknown>;

beforeEach(() => {
  calls = [];
  me = { id: 'user1', name: 'Kim', roles: [], universeIds: [7, 8], defaultUniverseId: 8 };
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url === '/api/me') return new Response(JSON.stringify(me), { status: 200 });
    if (url === '/api/sessions' && init?.method === 'POST') return new Response(JSON.stringify({ id: 'n1' }), { status: 200 });
    if (url === '/api/sessions/s1') return new Response(JSON.stringify({ id: 's1', title: 't', universeId: 8 }), { status: 200 });
    if (url.endsWith('/stream')) return new Response(new ReadableStream<Uint8Array>({ start() {} }), { status: 200 });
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
const opened = () => calls.filter((c) => c.url === '/api/sessions' && c.init?.method === 'POST')
  .map((c) => JSON.parse(c.init?.body as string) as Record<string, unknown>);

async function ask(text: string) {
  fireEvent.change(input(), { target: { value: text } });
  await act(async () => { fireEvent.keyDown(input(), { key: 'Enter' }); });
  await waitFor(() => expect(window.location.pathname).toBe('/session/n1'));
}

test('two Universes: the chip shows the default first, and the conversation opens in the one picked', async () => {
  render(<App />);
  const chip = await screen.findByTestId('universe-chip');
  expect(chip.textContent).toBe('Universe #8');
  fireEvent.click(chip);
  expect((await screen.findByTestId('universe-item-8')).getAttribute('aria-checked')).toBe('true');
  expect(screen.getByTestId('universe-item-8').textContent).toContain('Default');
  fireEvent.click(screen.getByTestId('universe-item-7'));
  expect(screen.getByTestId('universe-chip').textContent).toBe('Universe #7');

  await ask('sales by region');
  expect(opened()[0].universeId).toBe(7);
});

test('the default goes along when nothing else is picked', async () => {
  render(<App />);
  await screen.findByTestId('universe-chip');
  await ask('sales by region');
  expect(opened()[0].universeId).toBe(8);
});

test('one Universe: nothing to pick, and the conversation names none', async () => {
  me = { ...me, universeIds: [7], defaultUniverseId: 7 };
  render(<App />);
  await screen.findByLabelText('Message');
  expect(screen.queryByTestId('universe-chip')).toBeNull();
  await ask('sales by region');
  expect(opened()[0]).not.toHaveProperty('universeId');
});

test('an open conversation says which Universe it stands in, and that it is no longer reached', async () => {
  const { unmount } = render(<SessionScreen id="s1" universeIds={[7, 8]} />);
  expect((await screen.findByTestId('session-universe')).textContent).toBe('Universe #8');
  unmount();

  render(<SessionScreen id="s1" universeIds={[7]} />);
  expect((await screen.findByTestId('session-universe')).textContent).toBe('Universe #8 · no longer reached');
});

test('what loads of mine is asked for the Universe the conversation stands in, never for the default one first', async () => {
  render(<SessionScreen id="s1" universeIds={[7, 8]} />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/custom-context?universeId=8')).toBe(true));
  expect(calls.some((c) => c.url === '/api/custom-context')).toBe(false);
});

test("a person with one Universe is not told it on every conversation", async () => {
  render(<SessionScreen id="s1" universeIds={[8]} />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/s1')).toBe(true));
  expect(screen.queryByTestId('session-universe')).toBeNull();
});

test("the server's Universe refusals read in the person's words", () => {
  expect(describeFailure(new ApiError(409, 'you no longer reach the Universe this conversation stands in', 'session.universeChanged')))
    .toBe('You no longer reach the Universe this conversation stands in, so it does not answer. Ask again in a new conversation.');
  expect(describeFailure(new ApiError(403, 'the conversation can stand only in one of your Universes', 'universe.notYours')))
    .toBe('The Universe picked is no longer one of yours. Pick again.');
});
