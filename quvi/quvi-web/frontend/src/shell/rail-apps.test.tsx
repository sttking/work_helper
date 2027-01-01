import { cleanup, createEvent, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';

// invariant — the sidebar's app rows are exactly the apps the server says stand on it (the first screen, pinned, recent), each under what it is there for, never every app
// the person can open; the rest are found under Explore. The console reads the rail from its own address, not by reading
// every app. A person moves their pins only, and chooses how many recent apps stand.
// Rule: QAP-C7

const listed = (id: string, name: string, place = 'recent', pinned = place === 'pinned') =>
  ({ id, name, icon: 'file', rail: 'main', bundleHash: 'a'.repeat(64), group: 'mine', starred: place === 'first', pinned, place });
const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });

let calls: string[];
let posts: { url: string; body: unknown }[];
let rail: unknown[];
let recentApps: number;
let refuse: boolean;

beforeEach(() => {
  calls = [];
  posts = [];
  recentApps = 5;
  refuse = false;
  rail = [listed('ledger', 'Ledger'), listed('notes', 'Notes')];
  window.localStorage.clear();
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push(url);
    if (init?.method === 'POST' && (url === '/api/app-pins/order' || url === '/api/settings')) {
      posts.push({ url, body: JSON.parse(String(init.body)) });
      return refuse ? new Response('{}', { status: 500 }) : json({});
    }
    if (url === '/health') return json({ status: 'UP' });
    if (url.startsWith('/api/apps/rail')) return json({ items: rail, recentApps });
    if (url.startsWith('/api/apps?')) return json({ items: rail, total: 2, page: 1, size: 20, folders: [], counts: { all: 2, mine: 2, shared: 0, product: 0, organization: 0 } });
    if (url === '/api/me') return json({ id: 'bo', name: 'Bo', roles: [], universeIds: [] });
    return json({});
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

const railApps = () => Array.from(document.querySelectorAll('.gnb-nav a[href^="/app/"]')).map((a) => a.getAttribute('href'));

test('the rail draws exactly the rail items of the server, in its order', async () => {
  render(<App />);

  await waitFor(() => expect(railApps()).toEqual(['/app/ledger', '/app/notes']));
  // a person who stands in no Universe has a rail like anyone, and asking for it names none
  expect(calls).toContain('/api/apps/rail');
  // no read of the whole list for the rail
  expect(calls.some((c) => /^\/api\/apps(\?|$)/.test(c))).toBe(false);
  expect(screen.getByTestId('rail-explore').getAttribute('href')).toBe('/apps');
});

test('Explore opens the list of apps in place, and the screen is titled for it', async () => {
  render(<App />);
  (await screen.findByTestId('rail-explore')).click();

  await waitFor(() => expect(window.location.pathname).toBe('/apps'));
  expect(await screen.findByTestId('apps-list')).toBeTruthy();
  expect(document.title).toContain('Explore');
  expect(screen.getByTestId('rail-explore').getAttribute('aria-current')).toBe('page');
});

const names = (testId: string) => within(screen.getByTestId(testId)).getAllByRole('link').map((a) => a.querySelector('.gnb-item-text')?.textContent);

test('the app of the first screen stands on top saying so, then the pinned and the recent under their titles', async () => {
  rail = [listed('home', 'Home', 'first'), listed('ledger', 'Ledger', 'pinned'), listed('pick', 'Pick', 'pinned', false), listed('notes', 'Notes')];
  render(<App />);

  await waitFor(() => expect(railApps()).toEqual(['/app/home', '/app/ledger', '/app/pick', '/app/notes']));
  expect(within(screen.getByTestId('rail-first-app')).getByRole('img', { name: 'Opens when you sign in' })).toBeTruthy();
  expect(screen.getByRole('group', { name: 'Pinned' })).toBeTruthy();
  expect(screen.getByRole('group', { name: 'Recent' })).toBeTruthy();
  expect(names('rail-pinned')).toEqual(['Ledger', 'Pick']);
  expect(names('rail-recent')).toEqual(['Notes']);
});

test('a pin moves with Alt and an arrow and by dragging; a recent app and a market pick do not move', async () => {
  rail = [listed('a', 'A', 'pinned'), listed('b', 'B', 'pinned'), listed('c', 'C', 'pinned'), listed('pick', 'Pick', 'pinned', false), listed('notes', 'Notes')];
  render(<App />);
  const link = async (name: string) => screen.findByRole('link', { name });

  fireEvent.keyDown(await link('A'), { key: 'ArrowDown', altKey: true });
  await waitFor(() => expect(posts).toEqual([{ url: '/api/app-pins/order', body: { appIds: ['b', 'a', 'c'] } }]));
  expect((await link('Pick')).getAttribute('draggable')).toBe('false');
  expect((await link('Notes')).getAttribute('draggable')).toBe('false');

  // the server of this test keeps no order: after the write the rail is read again as a, b, c
  await waitFor(() => expect(names('rail-pinned')).toEqual(['A', 'B', 'C', 'Pick']));
  const dataTransfer = { setData: () => undefined, clearData: () => undefined, effectAllowed: '', dropEffect: '' };
  fireEvent.dragStart(await link('C'), { dataTransfer });
  const over = createEvent.dragOver(await link('A'), { dataTransfer });
  // jsdom lays nothing out: every box is 0 high, so a pointer above 0 is the upper half
  Object.defineProperty(over, 'clientY', { value: -1 });
  fireEvent(await link('A'), over);
  fireEvent.drop(await link('A'), { dataTransfer });
  await waitFor(() => expect(posts.at(-1)?.body).toEqual({ appIds: ['c', 'a', 'b'] }));
});

test('a finger moves a pin after holding it, opening nothing; one that slides at once scrolls and moves nothing', async () => {
  rail = [listed('a', 'A', 'pinned'), listed('b', 'B', 'pinned')];
  render(<App />);
  const a = await screen.findByRole('link', { name: 'A' });
  const b = await screen.findByRole('link', { name: 'B' });
  // jsdom lays nothing out: the finger is said to be over B, and every box is 0 high
  const at = document.elementFromPoint;
  document.elementFromPoint = () => b;
  try {
    const down = { touches: [{ clientX: 5, clientY: 5 }] };
    const along = { touches: [{ clientX: 5, clientY: 60 }] };
    fireEvent.touchStart(a, down);
    expect(fireEvent.touchMove(a, along)).toBe(true);
    expect(fireEvent.touchEnd(a)).toBe(true);
    expect(posts).toEqual([]);

    fireEvent.touchStart(a, down);
    await waitFor(() => expect(a.className).toContain('is-dragged'));
    // prevented: the sidebar does not scroll, and no click follows
    expect(fireEvent.touchMove(a, along)).toBe(false);
    expect(fireEvent.touchEnd(a)).toBe(false);
    await waitFor(() => expect(posts).toEqual([{ url: '/api/app-pins/order', body: { appIds: ['b', 'a'] } }]));
  } finally {
    document.elementFromPoint = at;
  }
});

test('an order the server refused is told and the server’s own order stands again', async () => {
  rail = [listed('a', 'A', 'pinned'), listed('b', 'B', 'pinned')];
  refuse = true;
  render(<App />);

  fireEvent.keyDown(await screen.findByRole('link', { name: 'B' }), { key: 'ArrowUp', altKey: true });
  expect(await screen.findByText('The order could not be changed.')).toBeTruthy();
  await waitFor(() => expect(names('rail-pinned')).toEqual(['A', 'B']));
});

test('the number of recent apps is chosen at their title, which stays when none are wanted', async () => {
  rail = [];
  recentApps = 0;
  render(<App />);
  const recent = await screen.findByTestId('rail-recent');
  fireEvent.click(within(recent).getByRole('button', { name: 'Number of recent apps' }));
  expect(within(recent).getByTestId('rail-recent-0').getAttribute('aria-checked')).toBe('true');

  fireEvent.click(within(recent).getByTestId('rail-recent-8'));
  await waitFor(() => expect(posts).toEqual([{ url: '/api/settings', body: { recentApps: '8' } }]));
});
