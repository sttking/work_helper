// Ported from web_quvi composer-text-stays-with-conversation.test.mjs.
// incident — 2026-12 (#9270): text written in one conversation's input followed into the new chat after going back. Unsent text
// stays with the conversation it was written in and stands again on return; it never follows into another one. The original's
// third case — a new chat getting its id from its first question — is the new conversation opening one here: that is not
// leaving it, so what was written meanwhile stays in the input.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../../App';
import { navigate } from '../../shell/router';

beforeEach(() => {
  window.history.replaceState(null, '', '/session/abc');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) return new Response(new ReadableStream(), { status: 200 });
    const body = url === '/api/sessions' ? { items: [] } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const input = () => screen.getByLabelText('Message') as HTMLTextAreaElement;
const write = (text: string) => fireEvent.change(input(), { target: { value: text } });

async function go(path: string, back = false) {
  await act(async () => {
    if (back) {
      const moved = new Promise((done) => window.addEventListener('popstate', done, { once: true }));
      window.history.back();
      await moved;
    } else {
      navigate(path);
    }
  });
}

test('going back to the new chat leaves its screen without the text', async () => {
  window.history.replaceState(null, '', '/');
  render(<App />);
  await go('/session/abc');
  write('one more question');

  await go('/', true);
  expect(window.location.pathname).toBe('/');
  expect(input().value).toBe('');
});

test('forward from the new chat to the conversation brings its text back', async () => {
  render(<App />);
  write('written before leaving');
  await go('/');
  expect(input().value).toBe('');

  await go('/session/abc');
  expect(input().value).toBe('written before leaving');
});

test('going to another conversation leaves the text with the one it was written in', async () => {
  render(<App />);
  write('for abc');

  await go('/session/xyz');
  expect(input().value).toBe('');

  write('for xyz');
  await go('/session/abc');
  expect(input().value).toBe('for abc');

  await go('/session/xyz', true);
  expect(input().value).toBe('for xyz');
});

test('a sent message leaves nothing behind for the next visit', async () => {
  render(<App />);
  write('sent');
  await act(async () => { fireEvent.keyDown(input(), { key: 'Enter' }); });
  expect(input().value).toBe('');

  await go('/session/xyz');
  await go('/session/abc');
  expect(input().value).toBe('');
});

test('the new conversation opening on its first question is not leaving it — what was written meanwhile stays', async () => {
  let answer: (r: Response) => void = () => undefined;
  const base = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn((url: string, init?: RequestInit) => (url === '/api/sessions' && init?.method === 'POST'
    ? new Promise<Response>((resolve) => { answer = resolve; })
    : base(url, init))));
  render(<App />);
  await go('/');
  write('first question');
  await act(async () => { fireEvent.keyDown(input(), { key: 'Enter' }); });
  expect(input().value).toBe('');

  write('written while it opens');
  await act(async () => { answer(new Response(JSON.stringify({ id: 'new1' }), { status: 200 })); });

  expect(window.location.pathname).toBe('/session/new1');
  expect(input().value).toBe('written while it opens');
});
