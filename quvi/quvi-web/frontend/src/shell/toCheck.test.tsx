import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import type { Call, SessionSummary, ToCheckRow } from '../session/types';
import { resetSessionNews } from './home';
import { navigate, usePath } from './router';
import { Shell } from './Shell';
import { PHONE, resetWorkPane } from './workPane';

// invariant — the sidebar's messages to check: one row per session, newest first, 「확인 필요」 only while the session waits.
// Opening one leaves its row in place, marked, until the person goes elsewhere; a session being looked at gains no row, and
// takes one when it is left still waiting. Reading takes out words, never a wait. What arrives is toasted unless it is the
// session on the screen, and what was there at the first read is not. What waits in the default chat takes no row: the default
// chat's own place in the rail says so. The answer to the person's own turn takes no row and no
// toast: a person who is away finds it in the tab's title.
// Words an agent said with a call ring only through the call, on the first read as well.
// In the person's quiet hours cards, answers and failures take their rows and ring nothing; what a person says in a room still does.
// Rule: CVL-I15, CVL-I17, CVL-I18, MSG-I25

let queue: ToCheckRow[];
/** 화면이 확인할 메시지를 물은 수와 그 답을 받아 간 수. */
let asked: number;
let taken: number;
let sessions: SessionSummary[];
let posted: { url: string; body: unknown }[];
let visibility: DocumentVisibilityState;
let calls: Call[];
let outcomes: string[];
let quietHours: { from: number; to: number } | undefined;

beforeEach(() => {
  queue = [];
  asked = 0;
  taken = 0;
  sessions = [];
  posted = [];
  calls = [];
  outcomes = [];
  quietHours = undefined;
  visibility = 'visible';
  window.localStorage.clear();
  window.history.replaceState(null, '', '/settings');
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => visibility });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/sessions/to-check') {
      asked++;
      const answer = { items: queue, quietHours };
      return Object.assign(new Response(), { json: async () => { taken++; return answer; } });
    }
    if (url === '/api/sessions/stream') return new Response(new ReadableStream(), { headers: { 'Content-Type': 'text/event-stream' } });
    if (url === '/api/sessions/calls') return new Response(JSON.stringify({ calls }));
    if (url.startsWith('/api/sessions/calls/')) {
      const { outcome } = JSON.parse(String(init?.body)) as { outcome: string };
      outcomes.push(outcome);
      return new Response(JSON.stringify({ ring: outcome === 'rang' }));
    }
    const read = /^\/api\/sessions\/([^/]+)\/read$/.exec(url);
    if (read) {
      const body = JSON.parse(String(init?.body)) as { at?: number };
      posted.push({ url, body });
      const readAt = body.at ?? 1_000;
      queue = queue.filter((row) => row.sessionId !== read[1] || row.why === 'waiting' || row.at > readAt);
      return new Response(JSON.stringify({ readAt }));
    }
    if (url.startsWith('/api/sessions?')) return new Response(JSON.stringify({ items: sessions }));
    return new Response('{}');
  }));
});
afterEach(() => {
  cleanup();
  // 토스트는 문서에 하나라 다음 시험까지 남는다 — 누르면 곧바로 떠난다.
  document.querySelectorAll('a.toast__message').forEach((toast) => fireEvent.click(toast));
  delete (document as { visibilityState?: unknown }).visibilityState;
  resetSessionNews();
  vi.unstubAllGlobals();
  resetWorkPane();
});

function Screen() {
  return <Shell path={usePath()} title="" apps={[]}><p>screen</p></Shell>;
}

const waiting = (sessionId: string, at: number): ToCheckRow => ({ sessionId, title: `Work ${sessionId}`, why: 'waiting', at });
const words = (sessionId: string, at: number): ToCheckRow => ({ sessionId, title: `Work ${sessionId}`, why: 'words', at });
/** 펼친 줄에 보이는 글 — 접었을 때만 서는 느낌표는 뺀다. */
const rows = () => [...document.querySelectorAll('a[data-testid^="to-check-"]')].map((row) =>
  [...row.querySelectorAll('.avatar, .gnb-item-text, .gnb-item-state')].map((part) => part.textContent).join(''));
/** 목록이 바뀌었다는 신호를 내고, 화면이 새 목록을 받아 그릴 때까지 기다린다. */
async function changed() {
  const before = asked;
  act(() => { window.dispatchEvent(new Event('quvi:sessions-changed')); });
  // 신호 전에 떠난 읽기의 답은 옛 목록이다 — 신호 뒤에 물은 것까지 다 받아야 끝이다.
  await waitFor(() => {
    expect(asked).toBeGreaterThan(before);
    expect(taken).toBe(asked);
  });
  await act(async () => undefined);
}
const settled = () => act(async () => { await new Promise((done) => setTimeout(done, 400)); });
const toasts = () => [...document.querySelectorAll('.toast')].map((toast) => toast.textContent);

async function shell(first: ToCheckRow[]) {
  queue = first;
  render(<Screen />);
  if (first.length === 0) await screen.findByText('No messages to check');
  else await screen.findByTestId(`to-check-${first[0].sessionId}`);
}

test('the rows stand newest first with the wait said, and what stood at the first read is not toasted', async () => {
  await shell([words('a', 30), waiting('b', 20), { sessionId: 'd', title: 'x', why: 'waiting', at: 10, defaultChat: true }]);

  expect(rows()).toEqual(['Work a', 'Work bHuman needed']);
  expect(screen.getByTestId('rail-home').textContent).toContain('Human needed');
  expect(toasts()).toEqual([]);
});

test('a wait in the default chat takes no row, there or after it was looked at, and its place says so until it ends', async () => {
  await shell([words('a', 30)]);
  expect(screen.getByTestId('rail-home').textContent).not.toContain('Human needed');
  queue = [{ sessionId: 'd', title: 'x', why: 'waiting', at: 40, defaultChat: true, from: 'b' }, words('a', 30)];
  await changed();
  expect(rows()).toEqual(['Work a']);
  expect(screen.getByTestId('rail-home').textContent).toContain('Human needed');
  expect(toasts()).toEqual([expect.stringContaining('Agent')]);

  act(() => navigate('/session/d'));
  await settled();
  expect(rows()).toEqual(['Work a']);
  queue = [words('a', 30)];
  await changed();
  expect(rows()).toEqual(['Work a']);
  expect(screen.getByTestId('rail-home').textContent).not.toContain('Human needed');
});

test('a card of the session on the screen is not toasted for standing in the default chat too', async () => {
  window.history.replaceState(null, '', '/session/b');
  await shell([]);
  queue = [{ sessionId: 'd', title: 'x', why: 'waiting', at: 40, defaultChat: true, from: 'b' }];
  await changed();
  expect(toasts()).toEqual([]);
});

test('words that are opened keep their row in place, marked, and leave when the person goes elsewhere', async () => {
  await shell([waiting('a', 30), words('b', 20), waiting('c', 10)]);

  fireEvent.click(screen.getByTestId('to-check-b'));
  await settled();

  expect(posted).toEqual([{ url: '/api/sessions/b/read', body: { at: 20 } }]);
  expect(queue.map((row) => row.sessionId)).toEqual(['a', 'c']);
  expect(rows()).toEqual(['Work aHuman needed', 'Work b', 'Work cHuman needed']);
  expect(screen.getByTestId('to-check-b').getAttribute('aria-current')).toBe('page');

  act(() => navigate('/settings'));
  await settled();
  expect(rows()).toEqual(['Work aHuman needed', 'Work cHuman needed']);
});

test('a wait that was only looked at stays; one that was answered drops its words at once and its row on leaving', async () => {
  await shell([waiting('a', 30), waiting('b', 20)]);
  fireEvent.click(screen.getByTestId('to-check-a'));
  await settled();
  act(() => navigate('/settings'));
  await settled();
  expect(rows()).toEqual(['Work aHuman needed', 'Work bHuman needed']);

  fireEvent.click(screen.getByTestId('to-check-a'));
  queue = [waiting('b', 20)];
  await changed();
  expect(rows()).toEqual(['Work a', 'Work bHuman needed']);

  act(() => navigate('/settings'));
  await changed();
  expect(rows()).toEqual(['Work bHuman needed']);
});

test('the session on the screen gains no row and no toast, and takes its row when it is left waiting', async () => {
  window.history.replaceState(null, '', '/session/a');
  await shell([]);
  queue = [waiting('a', 30)];
  await changed();
  expect(rows()).toEqual([]);
  expect(toasts()).toEqual([]);

  act(() => navigate('/settings'));
  await settled();

  expect(rows()).toEqual(['Work aHuman needed']);
  expect(toasts()).toEqual([]);
});

test('what another person says in the session on the screen is read as it comes', async () => {
  window.history.replaceState(null, '', '/session/a');
  await shell([]);
  await settled();
  queue = [words('a', 2_000)];
  await changed();
  await settled();

  expect(posted.at(-1)).toEqual({ url: '/api/sessions/a/read', body: { at: 2_000 } });
  expect(queue).toEqual([]);
});

test('an arrival is toasted once and leads to its session, and a row that starts to wait is one', async () => {
  await shell([]);
  queue = [words('a', 30)];
  await changed();
  await changed();
  expect(toasts()).toEqual([expect.stringContaining('New message · Work a')]);

  queue = [waiting('a', 40)];
  await changed();
  await waitFor(() => expect(toasts()).toHaveLength(2));
  fireEvent.click(document.querySelector('.toast__message')!);
  expect(window.location.pathname).toBe('/session/a');
});

const phone = () => {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: query === PHONE, media: query, addEventListener: () => undefined, removeEventListener: () => undefined,
  }));
  resetWorkPane();
};
const toggle = () => document.getElementById('gnbToggle')!;

test('folded on a wide window, each row keeps its icon and says who and what, and the fold button has no mark of its own', async () => {
  window.localStorage.setItem('gnbCollapsed', '1');
  await shell([waiting('a', 30), { sessionId: 'd', title: 'x', why: 'waiting', at: 20, defaultChat: true }]);

  expect(screen.getByTestId('to-check-a').getAttribute('aria-label')).toBe('Work a · Human needed');
  expect(screen.getByTestId('to-check-a').querySelector('.gnb-wait')).toBeTruthy();
  expect(screen.getByTestId('rail-home').title).toContain('Human needed');
  expect(screen.getByTestId('rail-home').querySelector('.gnb-wait')).toBeTruthy();
  expect(toggle().querySelector('.gnb-badge, .gnb-count')).toBeNull();
  expect(toggle().getAttribute('aria-label')).toBe('Unfold the menu');
});

test('with nothing to check the part is marked empty, so that a folded rail draws neither line nor words', async () => {
  await shell([]);
  expect(screen.getByTestId('to-check').classList.contains('is-empty')).toBe(true);
  queue = [words('a', 30)];
  await changed();
  expect(screen.getByTestId('to-check').classList.contains('is-empty')).toBe(false);
});

test('folded on a phone, the button that unfolds carries how many there are to check', async () => {
  phone();
  await shell([words('a', 30), words('b', 20), { sessionId: 'd', title: 'x', why: 'waiting', at: 10, defaultChat: true }]);
  expect(screen.getByTestId('rail-toggle-count').textContent).toBe('3');
  expect(toggle().getAttribute('aria-label')).toBe('Unfold the menu · 3 messages to check');

  queue = [];
  await changed();
  expect(screen.queryByTestId('rail-toggle-count')).toBeNull();
  expect(toggle().getAttribute('aria-label')).toBe('Unfold the menu');
});

test('a room says how many words are unread from two on, and none while the person looks at it', async () => {
  const room = (sessionId: string, at: number, unread: number): ToCheckRow =>
    ({ sessionId, why: 'words', at, room: { kind: 'direct', name: sessionId, personId: sessionId, unread } });
  await shell([room('one', 30, 1), room('many', 20, 120), room('two', 10, 2)]);
  const unread = (id: string) => screen.getByTestId(`to-check-${id}`).querySelector('[data-testid="to-check-unread"]')?.textContent;

  expect([unread('one'), unread('two'), unread('many')]).toEqual([undefined, '2', '99+']);
  expect(screen.getByTestId('to-check-one').getAttribute('aria-label')).toBe('one');
  expect(screen.getByTestId('to-check-many').getAttribute('aria-label')).toBe('many · 120 unread messages');

  fireEvent.click(screen.getByTestId('to-check-two'));
  await settled();
  expect(unread('two')).toBeUndefined();
});

test('a tab that is not seen is not looking: its open session takes a row, and keeps it when the person comes back', async () => {
  window.history.replaceState(null, '', '/session/a');
  await shell([]);
  // 보고 있던 대화는 잠시 뒤 서버의 지금(1000)까지 읽힌다 — 그 뒤에 온 말이라야 읽지 않은 말이다.
  await waitFor(() => expect(posted.map((p) => p.url)).toEqual(['/api/sessions/a/read']));
  visibility = 'hidden';
  act(() => { document.dispatchEvent(new Event('visibilitychange')); });
  queue = [words('a', 1_030)];
  await changed();
  expect(rows()).toEqual(['Work a']);
  expect(toasts()).toEqual([]);

  visibility = 'visible';
  act(() => { document.dispatchEvent(new Event('visibilitychange')); });
  await waitFor(() => expect(queue).toEqual([]));
  await settled();
  expect(rows()).toEqual(['Work a']);
});

test('the answer to the person\'s own turn is said in the title of a tab they are away from, and nowhere else', async () => {
  document.title = 'Work';
  sessions = [{ id: 'a', title: 'Work a', state: 'running', updatedAt: 1, answeredAt: 5, readAt: 5 }];
  await shell([]);
  await settled();
  vi.spyOn(document, 'hasFocus').mockReturnValue(false);
  sessions = [{ id: 'a', title: 'Work a', state: 'idle', updatedAt: 9, answeredAt: 9, readAt: 5, unread: true }];
  await changed();

  await waitFor(() => expect(document.title).toContain('Answer ready'), { timeout: 5_000 });
  expect(rows()).toEqual([]);
  expect(toasts()).toEqual([]);

  vi.mocked(document.hasFocus).mockReturnValue(true);
  window.dispatchEvent(new Event('focus'));
  expect(document.title).not.toContain('Answer ready');
  vi.restoreAllMocks();
});

test('a room stands among them by its name and with its people\'s face, opens in the messages, and is read there', async () => {
  const room = (sessionId: string, at: number, kind: 'direct' | 'group' | 'notice', name: string): ToCheckRow =>
    ({ sessionId, why: 'words', at, room: { kind, name, personId: kind === 'direct' ? 'bob' : undefined } });
  await shell([room('d1', 30, 'direct', 'Bob'), room('g1', 20, 'group', 'Plans'), room('n1', 15, 'notice', 'News'), words('a', 10)]);

  expect(rows()).toEqual(['BBob', 'Plans', 'News', 'Work a']);
  const drawing = (id: string) => screen.getByTestId(`to-check-${id}`).querySelector('.avatar--room > svg')?.innerHTML;
  expect(drawing('g1')).toBeTruthy();
  expect(drawing('n1'), 'a notice room is told from a group by its face').toBeTruthy();
  expect(drawing('n1')).not.toBe(drawing('g1'));
  fireEvent.click(screen.getByTestId('to-check-d1'));
  await settled();

  expect(window.location.pathname).toBe('/messages/d1');
  expect(posted, 'the room screen marks it, up to the message it shows').toEqual([]);
  expect(screen.getByTestId('to-check-d1').getAttribute('aria-current')).toBe('page');
  expect(screen.getByTestId('rail-messages').getAttribute('aria-current'), 'one place is lit, not two').toBeNull();

  act(() => navigate('/messages/other'));
  await settled();
  expect(screen.getByTestId('rail-messages').getAttribute('aria-current')).toBe('page');
});

test('one more card in the default chat is told, though the default chat already waited', async () => {
  const chat = (at: number): ToCheckRow => ({ sessionId: 'd', title: 'x', why: 'waiting', at, defaultChat: true });
  queue = [chat(10)];
  render(<Screen />);
  await waitFor(() => expect(screen.getByTestId('rail-home').textContent).toContain('Human needed'));
  queue = [chat(20)];
  await changed();
  expect(toasts()).toHaveLength(1);
  queue = [chat(10)];
  await changed();
  expect(toasts()).toHaveLength(1);
});

const longEnough = () => act(async () => { await new Promise((done) => setTimeout(done, 1_000)); });

test('a call that waited when the page opened is toasted once in another place, and leads to its conversation', async () => {
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  calls = [{ id: 'c1', sessionId: 'a', at: 5 }];
  sessions = [{ id: 'a', title: 'Work a', state: 'idle', updatedAt: 5 }];
  await shell([]);
  await changed();
  await longEnough();

  expect(outcomes).toEqual(['rang']);
  expect(toasts()).toEqual([expect.stringContaining('Work a')]);
  fireEvent.click(document.querySelector('.toast__message')!);
  expect(window.location.pathname).toBe('/session/a');
  vi.restoreAllMocks();
});

test('a call to the conversation on the screen rings nothing', async () => {
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  window.history.replaceState(null, '', '/session/a');
  await shell([]);
  calls = [{ id: 'c1', sessionId: 'a', at: 5 }];
  await changed();
  await longEnough();

  expect(outcomes).toEqual(['watching']);
  expect(toasts()).toEqual([]);
  vi.restoreAllMocks();
});

test('words said without a call do not mark the title of a tab the person is away from', async () => {
  document.title = 'Work';
  sessions = [{ id: 'a', title: 'Work a', state: 'idle', updatedAt: 1, answeredAt: 5, readAt: 5 }];
  await shell([]);
  await settled();
  vi.spyOn(document, 'hasFocus').mockReturnValue(false);
  sessions = [{ id: 'a', title: 'Work a', state: 'idle', updatedAt: 9, answeredAt: 9, saidAt: 9, readAt: 5, unread: true }];
  await changed();
  await settled();

  expect(document.title).not.toContain('Answer ready');
  expect(outcomes).toEqual([]);
  vi.restoreAllMocks();
});

/** 앞 시험이 탭 제목에 남긴 표시를 걷고, 그 뒤로는 딴 데 가 있는 사람이 된다. */
const leave = () => {
  const focus = vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  window.dispatchEvent(new Event('focus'));
  focus.mockReturnValue(false);
  return document.title;
};

test('in quiet hours a card and a failure take their rows and ring nothing, then or later; a person\'s message still does', async () => {
  quietHours = { from: Date.now() - 60_000, to: Date.now() + 60_000 };
  render(<Screen />);
  await settled();
  visibility = 'hidden';
  const title = leave();
  queue = [waiting('q1', 10), { sessionId: 'q2', title: 'Nightly', why: 'trigger', at: 20 }];
  await changed();
  expect(rows()).toHaveLength(2);
  expect(toasts()).toEqual([]);
  expect(document.title).toBe(title);

  queue = [...queue, { sessionId: 'r1', why: 'words', at: 30, room: { kind: 'direct', name: 'Kim', personId: 'kim' } }];
  await changed();
  expect(toasts()).toHaveLength(1);
  expect(toasts()[0]).toContain('Kim');

  quietHours = undefined;
  await changed();
  expect(toasts()).toHaveLength(1);
  vi.mocked(document.hasFocus).mockReturnValue(true);
  window.dispatchEvent(new Event('focus'));
  vi.restoreAllMocks();
});

test('in quiet hours the answer to the person\'s own turn does not mark the title', async () => {
  quietHours = { from: Date.now() - 60_000, to: Date.now() + 60_000 };
  sessions = [{ id: 'a', title: 'Work a', state: 'running', updatedAt: 1, answeredAt: 5, readAt: 5 }];
  await shell([]);
  await settled();
  const before = leave();
  sessions = [{ id: 'a', title: 'Work a', state: 'idle', updatedAt: 9, answeredAt: 9, readAt: 5, unread: true }];
  await changed();
  await settled();
  await settled();
  const during = document.title;

  vi.mocked(document.hasFocus).mockReturnValue(true);
  window.dispatchEvent(new Event('focus'));
  vi.restoreAllMocks();
  expect(during).toBe(before);
});

test('words that tag the person say so, on the row and in the toast, though the room was already there', async () => {
  const room = (at: number, tagged?: boolean): ToCheckRow => ({ sessionId: 'r1', why: 'words', at, room: { kind: 'group', name: 'Plans' }, tagged });
  queue = [room(1)];
  render(<Screen />);
  await waitFor(() => expect(rows()).toHaveLength(1));
  expect(screen.queryByTestId('tagged')).toBeNull();
  expect(document.querySelector('a.toast__message')).toBeNull();

  queue = [room(2, true)];
  await changed();
  await waitFor(() => expect(screen.getByTestId('tagged').textContent).toBe('Tagged you'));
  await waitFor(() => expect(document.querySelector('a.toast__message')?.textContent).toContain('You were tagged · Plans'));

  act(() => navigate('/messages/r1'));
  await act(async () => { queue = []; });
  await changed();
  await waitFor(() => expect(screen.queryByTestId('tagged')).toBeNull());
  expect(rows()).toHaveLength(1);
});

// incident — 2026-12-28: the top of the list was faded wherever it was scrolled, so the first message, and the sentence that there is
// none, stood half gone.
test('the top of the messages to check fades only while some of them are scrolled out above', async () => {
  await shell([words('a', 30), words('b', 20)]);
  const list = screen.getByTestId('to-check-list');
  expect(list.hasAttribute('data-before')).toBe(false);

  list.scrollTop = 30;
  fireEvent.scroll(list);
  expect(list.hasAttribute('data-before')).toBe(true);

  list.scrollTop = 0;
  fireEvent.scroll(list);
  expect(list.hasAttribute('data-before')).toBe(false);
});
