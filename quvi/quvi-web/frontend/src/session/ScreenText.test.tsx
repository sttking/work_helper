// invariant — the heading of an empty conversation, the hint of its empty input and the line under the input take the person's
// Universe's own words in the screen's language; until the words are known those three spots show nothing, so the product wording
// never flashes before the Universe's; a spot or language the Universe did not set, and words that cannot be read, leave the
// product wording.
// Rule: CW-I22
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { forgetScreenTexts } from './chat/screenText';

let calls: string[];
let answer: () => Promise<Response>;
let release: () => void;

beforeEach(() => {
  calls = [];
  forgetScreenTexts();
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    calls.push(url);
    if (url.startsWith('/api/screen-text')) return answer();
    const body = url === '/api/sessions' ? { items: [] } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status }));
const input = () => screen.getByLabelText('Message') as HTMLTextAreaElement;
const heading = () => document.querySelector('.chat-empty-heading')?.textContent;
const footnote = () => document.querySelector('.question-footnote')?.textContent;

test('the three spots show nothing until the words are known, then the Universe\'s words', async () => {
  const held = new Promise<void>((resolve) => { release = resolve; });
  answer = async () => {
    await held;
    return new Response(JSON.stringify({ universeId: 7, texts: {
      emptyHeading: { en: 'Ask the finance team anything', ko: '재무팀에 무엇이든 물어보세요' },
      inputHint: { en: 'Type a question about the ledger' },
      footnote: { en: 'Check figures against the ledger.' },
    } }), { status: 200 });
  };
  render(<App />);
  await screen.findByLabelText('Message');
  await waitFor(() => expect(calls).toContain('/api/screen-text'));
  expect(heading()).toBe('');
  expect(footnote()).toBe('');
  expect(input().placeholder.trim()).toBe('');

  release();
  await waitFor(() => expect(heading()).toBe('Ask the finance team anything'));
  expect(input().placeholder).toBe('Type a question about the ledger');
  expect(footnote()).toBe('Check figures against the ledger.');
});

test('a spot the Universe did not set, or set only in another language, shows the product wording', async () => {
  answer = () => json({ universeId: 7, texts: { emptyHeading: { en: 'Ask the finance team anything' }, footnote: { ko: '원장과 대조하세요' } } });
  render(<App />);
  await waitFor(() => expect(heading()).toBe('Ask the finance team anything'));
  expect(input().placeholder).toBe('What would you like to find out?');
  expect(footnote()).toBe('Check QUVI\'s analysis against the source data.');
});

test('words that cannot be read leave the product wording — the screen never stays blank', async () => {
  answer = () => json({ code: 'auth.forbidden', message: 'the Universe is not yours' }, 403);
  render(<App />);
  await waitFor(() => expect(heading()).toBe('What would you like to know about your company?'));
  expect(input().placeholder).toBe('What would you like to find out?');
  expect(footnote()).toBe('Check QUVI\'s analysis against the source data.');
});
