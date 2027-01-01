import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { App } from '../App';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { setTimePrefs } from '../time';

let sessions: { id: string; title?: string | null; state: string; updatedAt: number; createdAt?: number }[];

beforeEach(() => {
  sessions = [];
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  // The person turned the default chat off: `/` is a new conversation with the list open beside it.
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as unknown as SettingsResponse);
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) return new Response(new ReadableStream(), { status: 200 });
    const body = url.startsWith('/api/sessions?') ? { items: sessions } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

// Ported from web_quvi history-item-untitled.test.mjs.
// incident — 2026-11 (#5730): a conversation without a first question sat in the list as an empty row, so the list read as empty.
// A row without a title shows the fallback name and the time it was opened, in muted text.
describe('a recent row without a title', () => {
  // 2026-11-05 17:23 in Seoul. The original reads a zone-less server time as KST; here the time is an instant, drawn in the
  // zone the person pinned.
  const opened = Date.parse('2026-11-05T08:23:00Z');
  beforeEach(() => setTimePrefs({ timeDisplay: 'absolute', clock: '24h', timeZone: 'Asia/Seoul' }));
  afterEach(() => setTimePrefs({ timeDisplay: 'absolute', clock: '24h' }));

  test('shows the fallback name and the time it was opened, muted, with the same words as its tooltip', async () => {
    sessions = ['', '   ', null, undefined].map((title, i) => ({ id: `s${i}`, title, state: 'idle', updatedAt: 1, createdAt: opened }));
    render(<App />);
    for (let i = 0; i < 4; i++) {
      const text = await screen.findByTestId(`work-s${i}`);
      expect(text.textContent).toBe('Untitled conversation · 11/5 17:23');
      expect(text.getAttribute('title')).toBe(text.textContent);
      expect(text.classList.contains('work-row__title--untitled')).toBe(true);
    }
  });

  test('without the time it was opened, only the fallback name', async () => {
    sessions = [{ id: 's1', title: '', state: 'idle', updatedAt: 1 }];
    render(<App />);
    expect((await screen.findByTestId('work-s1')).textContent).toBe('Untitled conversation');
  });

  test('a titled row shows its title as it is', async () => {
    sessions = [{ id: 's2', title: 'last month sales', state: 'idle', updatedAt: 1, createdAt: opened }];
    render(<App />);
    const text = await screen.findByTestId('work-s2');
    expect(text.textContent).toBe('last month sales');
    expect(text.getAttribute('title')).toBe('last month sales');
    expect(text.classList.contains('work-row__title--untitled')).toBe(false);
  });
});

// Ported from web_quvi conversation-list-follows-history.test.mjs.
// incident — 2026-11 (#4907): after opening another conversation and going back, the screen and the address came back but the
// list kept marking the one just opened. The mark follows the conversation on screen however it got there.
describe('the recent list mark', () => {
  const marked = () => [...document.querySelectorAll('.work-row.active')].map((row) => (row as HTMLElement).dataset.sessionId);
  // jsdom moves history on a later task — wait for the move itself, not a fixed time (a loaded run took longer than 20ms).
  const back = () => act(async () => {
    const moved = new Promise((r) => window.addEventListener('popstate', r, { once: true }));
    window.history.back();
    await moved;
    await new Promise((r) => setTimeout(r, 0));
  });

  test('follows the conversation on screen when it changes without the list, and a new chat marks none', async () => {
    sessions = [{ id: 'a', title: 'a', state: 'idle', updatedAt: 2 }, { id: 'b', title: 'b', state: 'idle', updatedAt: 1 }];
    render(<App />);
    fireEvent.click(await screen.findByTestId('work-a'));
    expect(marked()).toEqual(['a']);
    fireEvent.click(screen.getByTestId('work-b'));
    expect(marked()).toEqual(['b']);

    await back();
    expect(window.location.pathname).toBe('/session/a');
    expect(marked()).toEqual(['a']);
    expect(screen.getByTestId('work-a').getAttribute('aria-current')).toBe('page');
    expect(screen.getByTestId('work-b').getAttribute('aria-current')).toBeNull();

    // back to the new conversation: its row and a conversation lit together would not say where the question goes
    await back();
    expect(window.location.pathname).toBe('/');
    expect(marked()).toEqual([]);
    expect(screen.getByTestId('rail-home').getAttribute('aria-current')).toBe('page');
  });
});
