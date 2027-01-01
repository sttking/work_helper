import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { App } from '../App';
import { setPersonalPrefs } from '../personal/prefs';
import { taken, testStream } from '../session/testStream';
import type { SettingsResponse } from '../settings/api';
import type { SessionSummary } from '../session/types';

// invariant — a row of the work pane says what its agent does and follows the person's list stream without a reload: a read on another
// screen clears the dot where it stands, a change re-reads the list; with no stream the list is re-read every 20 s.
// Rule: CVL-I8, CVL-I10, CVL-I12

let sessions: SessionSummary[];
let push: ((event: object) => void) | null;
let streamStatus: number;
let pinFails: boolean;

const isList = (url: unknown) => url === '/api/sessions' || String(url).startsWith('/api/sessions?');
const listReads = () => vi.mocked(fetch).mock.calls.filter(([url, init]) => isList(url) && !init?.method).length;
const posts = (suffix: string) =>
  vi.mocked(fetch).mock.calls.filter(([url, init]) => String(url).endsWith(suffix) && init?.method === 'POST');
const settle = () => act(async () => {
  await new Promise((r) => setTimeout(r, 0));
});

beforeEach(() => {
  sessions = [];
  push = null;
  streamStatus = 200;
  pinFails = false;
  window.localStorage.clear();
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  // The person turned the default chat off: `/` is a new conversation with the list open beside it.
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as unknown as SettingsResponse);
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/sessions/stream') {
      if (streamStatus !== 200) return new Response('{}', { status: streamStatus });
      const encoder = new TextEncoder();
      return new Response(testStream((controller) => {
        push = (event) => controller.enqueue(encoder.encode(`data: ${JSON.stringify(event)}\n\n`));
      }), { status: 200 });
    }
    if (url.endsWith('/stream')) return new Response(new ReadableStream(), { status: 200 });
    const pin = /^\/api\/sessions\/([^/]+)\/(pin|unpin)$/.exec(url);
    if (pin) {
      if (pinFails) return new Response('{}', { status: 500 });
      return new Response(JSON.stringify({ pinned: pin[2] === 'pin' }), { status: 200 });
    }
    const read = /^\/api\/sessions\/([^/]+)\/read$/.exec(url);
    if (read) {
      const at = (JSON.parse(String(init?.body ?? '{}')) as { at?: number }).at;
      return new Response(JSON.stringify({ readAt: at ?? 999 }), { status: 200 });
    }
    const body = isList(url) ? { items: sessions } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const rowOf = (id: string) => document.querySelector<HTMLElement>(`.work-row[data-session-id="${id}"]`)!;
const dotOf = (id: string) => rowOf(id).querySelector('.work-row__dot');
const lineOf = (id: string) => rowOf(id).querySelector<HTMLElement>('[data-testid="work-line"]')!;
const order = () => [...document.querySelectorAll('.work-row')].map((r) => r.getAttribute('data-session-id'));

describe('row shapes', () => {
  test('running shows the spinner and what it does, asking says so, unread shows the dot, an ended one when it ended', async () => {
    sessions = [
      { id: 'run', title: 'run', state: 'running', updatedAt: 4, doing: 'reading the ledger', startedAt: Date.now() - 42_000 },
      { id: 'ask', title: 'ask', state: 'asking', updatedAt: 3, unread: false },
      { id: 'new', title: 'new', state: 'idle', status: 'completed', updatedAt: 2, unread: true, answeredAt: 10, readAt: 5 },
      { id: 'bad', title: 'bad', state: 'idle', status: 'failed', updatedAt: 1, unread: false },
      { id: 'old', title: 'old', state: 'idle', updatedAt: 0, unread: false },
    ];
    render(<App />);
    await screen.findByTestId('work-run');

    expect(rowOf('run').querySelector('.spinner')).toBeTruthy();
    expect(lineOf('run').textContent).toMatch(/^reading the ledger · 0:4\d$/);
    expect(dotOf('run')).toBeNull();
    expect(lineOf('ask').textContent).toBe('Human needed');
    expect(dotOf('new')).toBeTruthy();
    expect(rowOf('new').classList.contains('work-row--unread')).toBe(true);
    expect(lineOf('new').textContent).toMatch(/^Done · /);
    expect(lineOf('bad').textContent).toMatch(/^Failed · /);
    expect(dotOf('old')).toBeNull();
    expect(lineOf('old').dataset.state).toBe('none');
  });
});

describe('the list stream', () => {
  test('session.read clears the dot without a re-read; session.changed re-reads the list', async () => {
    sessions = [{ id: 'a', title: 'a', state: 'idle', updatedAt: 1, unread: true, answeredAt: 10, readAt: 5 }];
    render(<App />);
    await screen.findByTestId('work-a');
    await waitFor(() => expect(push).not.toBeNull());
    expect(dotOf('a')).toBeTruthy();
    const before = listReads();

    await act(async () => {
      push!({ type: 'session.read', sessionId: 'a', readAt: 10 });
      await taken();
      await new Promise((r) => setTimeout(r, 20));
    });
    await waitFor(() => expect(dotOf('a')).toBeNull());
    expect(listReads()).toBe(before);

    sessions = [{ id: 'a', title: 'a', state: 'asking', updatedAt: 2, unread: false, answeredAt: 10, readAt: 10 }];
    await act(async () => {
      push!({ type: 'session.changed', sessionId: 'a' });
      push!({ type: 'session.changed', sessionId: 'a' });
      push!({ type: 'ping' });
      await taken();
      await new Promise((r) => setTimeout(r, 400));
    });
    expect(listReads()).toBe(before + 1);
    expect(lineOf('a').textContent).toBe('Human needed');
  });

  test('a read older than the one shown does not bring the dot back', async () => {
    sessions = [{ id: 'a', title: 'a', state: 'idle', updatedAt: 1, unread: true, answeredAt: 10, readAt: 5 }];
    render(<App />);
    await screen.findByTestId('work-a');
    await waitFor(() => expect(push).not.toBeNull());
    await act(async () => {
      push!({ type: 'session.read', sessionId: 'a', readAt: 10 });
      push!({ type: 'session.read', sessionId: 'a', readAt: 7 });
      await taken();
      await new Promise((r) => setTimeout(r, 20));
    });
    expect(dotOf('a')).toBeNull();
    // a list read that crossed the mark on its way still shows the old readAt — the mark holds
    await act(async () => {
      window.dispatchEvent(new Event('quvi:sessions-changed'));
      await new Promise((r) => setTimeout(r, 20));
    });
    expect(dotOf('a')).toBeNull();
  });

  test('when the stream is not there, the list is still re-read every 20 s', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    streamStatus = 404;
    sessions = [{ id: 'a', title: 'a', state: 'running', updatedAt: 1 }];
    render(<App />);
    await screen.findByTestId('work-a');
    const before = listReads();
    sessions = [{ id: 'a', title: 'a', state: 'idle', updatedAt: 2, unread: true }];
    await act(async () => {
      await vi.advanceTimersByTimeAsync(20_000);
    });
    expect(listReads()).toBeGreaterThan(before);
    expect(rowOf('a').querySelector('.spinner')).toBeNull();
    expect(dotOf('a')).toBeTruthy();
  });
});

describe('pin', () => {
  test('the row pin posts pin, then unpin, and the row moves to the top and back', async () => {
    sessions = [{ id: 'a', title: 'a', state: 'idle', updatedAt: 2 }, { id: 'b', title: 'b', state: 'idle', updatedAt: 1 }];
    render(<App />);
    await screen.findByTestId('work-b');

    fireEvent.click(screen.getByLabelText('Pin b to top'));
    await settle();
    expect(posts('/api/sessions/b/pin')).toHaveLength(1);
    expect(order()).toEqual(['b', 'a']);

    fireEvent.click(screen.getByLabelText('Unpin b'));
    await settle();
    expect(posts('/api/sessions/b/unpin')).toHaveLength(1);
    expect(order()).toEqual(['a', 'b']);
  });

  test('the default chat is not a row: the sidebar opens it', async () => {
    sessions = [
      { id: 'b', title: 'b', state: 'idle', updatedAt: 9 },
      { id: 'chat', title: 'Agent', state: 'idle', updatedAt: 1, pinned: true, defaultChat: true },
    ];
    render(<App />);
    await screen.findByLabelText('Pin b to top');

    expect(order()).toEqual(['b']);
  });

  test('a refused pin goes back and says so', async () => {
    pinFails = true;
    sessions = [{ id: 'b', title: 'b', state: 'idle', updatedAt: 2 }, { id: 'a', title: 'a', state: 'idle', updatedAt: 1 }];
    render(<App />);
    await screen.findByTestId('work-a');
    fireEvent.click(screen.getByLabelText('Pin a to top'));
    await waitFor(() => expect(document.querySelector('.toast')?.textContent).toContain("Couldn't pin the conversation."));
    // 알림은 DOM 에 바로 붙고 목록이 되돌아가는 것은 React 가 조금 뒤에 그린다 — 되돌아가기를 기다린다.
    await waitFor(() => expect(order()).toEqual(['b', 'a']));
  });
});

describe('the read mark', () => {
  test('opening an unread conversation posts its answer time once and clears its dot', async () => {
    sessions = [
      { id: 'a', title: 'a', state: 'idle', updatedAt: 2, unread: true, answeredAt: 10, readAt: 5 },
      { id: 'b', title: 'b', state: 'idle', updatedAt: 1 },
    ];
    render(<App />);
    fireEvent.click(await screen.findByTestId('work-a'));
    await waitFor(() => expect(posts('/api/sessions/a/read')).toHaveLength(1));
    expect(JSON.parse(String(posts('/api/sessions/a/read')[0][1]!.body))).toEqual({ at: 10 });
    await settle();
    expect(dotOf('a')).toBeNull();

    // a list read with nothing unread posts nothing more
    await act(async () => {
      window.dispatchEvent(new Event('quvi:sessions-changed'));
      await new Promise((r) => setTimeout(r, 400));
    });
    expect(posts('/api/sessions/a/read')).toHaveLength(1);
  });
});
