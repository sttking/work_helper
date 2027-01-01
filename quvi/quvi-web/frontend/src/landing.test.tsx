import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from './App';
import { forgetToken } from './auth/token';
import { landingOf } from './landing';
import { prefsUnread } from './personal/prefs';

// invariant — a person who signs in lands on their starred app when it can be opened, whether or not they stand in a Universe; when it cannot (deleted, unshared, its
// needs unmet) the root draws a notice with the apps they can open and a way to start a conversation instead of a blank
// screen, the star stays until they take it off there, and a person with no star lands on the conversation screen. Only the
// document that lands on the root opens the star — a screen opened by its own address stays where it is. The root asks the server
// for the starred app alone, never for every app the person can open. A person has one star, and no request about an app names a Universe.
// Rule: QAP-C5

const NOTES = { id: 'notes', name: 'Notes', icon: 'file', rail: 'main', bundleHash: 'a'.repeat(64), group: 'mine', starred: false, pinned: false };
const LEDGER = { id: 'ledger', name: 'Ledger', icon: 'table', rail: 'main', bundleHash: 'b'.repeat(64), group: 'mine', starred: false, pinned: false };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

let calls: { url: string; init?: RequestInit }[];

function serve(opts: { apps: unknown[]; starred: string | null; universe?: number | null; startAppView?: string }) {
  const universe = opts.universe === undefined ? 1 : opts.universe;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url === '/health') return json({ status: 'UP' });
    // the person's whole list is only ever asked a page at a time; one app by its id; the rail by its own address
    if (url.startsWith('/api/apps/rail')) return json({ items: opts.apps });
    if (url.startsWith('/api/apps?') || url === '/api/apps') {
      return json({ items: opts.apps, total: opts.apps.length, page: 1, size: 20, folders: [], counts: { all: opts.apps.length, mine: opts.apps.length, shared: 0, product: 0, organization: 0 } });
    }
    const one = /^\/api\/apps\/([^/?]+)/.exec(url);
    if (one && one[1] !== 'host') {
      const found = opts.apps.find((a) => (a as { id: string }).id === one[1]);
      return found ? json(found) : json({}, 404);
    }
    if (url === '/api/app-stars') return json(init?.method === 'POST' ? JSON.parse(String(init.body)) : opts.starred === null ? {} : { appId: opts.starred });
    if (url === '/api/app-stars/delete') return new Response(null, { status: 204 });
    if (url === '/api/settings' && opts.startAppView) return json({ settings: {}, applied: { startAppView: opts.startAppView } });
    if (url === '/api/me') return json({ id: 'bo', name: 'Bo', roles: [], universeIds: [1, 2], ...(universe === null ? {} : { defaultUniverseId: universe }) });
    return json({});
  }));
}

beforeEach(() => {
  calls = [];
  forgetToken();
  prefsUnread();
  window.localStorage.clear();
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

const conversation = () => document.querySelector('[data-testid="question-form"]');

test('the star decides the first screen, first matching row', () => {
  expect(landingOf(null, null)).toEqual({ kind: 'conversation' });
  expect(landingOf('notes', NOTES)).toEqual({ kind: 'open', appId: 'notes' });
  expect(landingOf('notes', null)).toEqual({ kind: 'guide', appId: 'notes' });
  // the server may know the app by another spelling of its id — it is opened by the id the server gave
  expect(landingOf('NOTES', NOTES)).toEqual({ kind: 'open', appId: 'notes' });
});

test('a starred app that can be opened is what the root opens, replacing the root in history', async () => {
  serve({ apps: [NOTES, LEDGER], starred: 'notes' });
  render(<App />);

  await waitFor(() => expect(window.location.pathname).toBe('/app/notes'));
  expect(await screen.findByRole('heading', { name: 'Notes' })).toBeTruthy();
  expect(conversation()).toBeNull();
  // the root asked for the starred app alone: no page of the list was read for it
  expect(calls.some((c) => /^\/api\/apps(\?|$)/.test(c.url))).toBe(false);
  expect(calls.some((c) => c.url.startsWith('/api/apps/notes'))).toBe(true);
});

// Rule: QAP-C23
test('the app opens at sign-in in the view the settings give', async () => {
  serve({ apps: [NOTES], starred: 'notes', startAppView: 'fill' });
  render(<App />);
  await waitFor(() => expect(`${window.location.pathname}${window.location.search}`).toBe('/app/notes?view=fill'));
  await waitFor(() => expect(document.querySelector('.app-screen')?.getAttribute('data-view')).toBe('fill'));
});

test('a starred app that cannot be opened draws the notice, the apps that can be opened and a way to start a conversation, and keeps the star', async () => {
  serve({ apps: [LEDGER], starred: 'notes' });
  render(<App />);

  const guide = await screen.findByTestId('app-guide');
  expect(guide.textContent).toContain('The app of your first screen cannot be opened');
  await waitFor(() => expect(guide.querySelector('a[href="/app/ledger"]')?.textContent).toBe('Ledger'));
  // the guide lists the first page of the server's list and leads to the whole of it
  expect(guide.querySelector('a[href="/apps"]')).not.toBeNull();
  expect(calls.some((c) => /^\/api\/apps(\?|$)/.test(c.url) && c.init?.method === undefined)).toBe(true);
  expect(window.location.pathname).toBe('/');
  expect(calls.some((c) => c.url === '/api/app-stars/delete')).toBe(false);

  fireEvent.click(screen.getByRole('button', { name: 'Start a conversation' }));
  await waitFor(() => expect(conversation()).not.toBeNull());
  expect(calls.some((c) => c.url === '/api/app-stars/delete')).toBe(false);
});

test('the guide is never blank when the person can open no app', async () => {
  serve({ apps: [], starred: 'notes' });
  render(<App />);

  const guide = await screen.findByTestId('app-guide');
  await waitFor(() => expect(guide.textContent).toContain('You have no app to open right now.'));
  expect(screen.getByRole('button', { name: 'Start a conversation' })).toBeTruthy();
});

test('the star is taken off from the guide, and the conversation screen follows', async () => {
  serve({ apps: [LEDGER], starred: 'notes' });
  render(<App />);
  await screen.findByTestId('app-guide');

  fireEvent.click(screen.getByRole('button', { name: 'Remove from first screen' }));

  await waitFor(() => expect(conversation()).not.toBeNull());
  const unstar = calls.find((c) => c.url === '/api/app-stars/delete')!;
  expect(JSON.parse(String(unstar.init?.body))).toEqual({});
});

test('a person with no star lands on the conversation screen', async () => {
  serve({ apps: [NOTES], starred: null });
  render(<App />);

  await waitFor(() => expect(conversation()).not.toBeNull());
  expect(window.location.pathname).toBe('/');
  expect(screen.queryByTestId('app-guide')).toBeNull();
});

test('a star the server cannot give is no reason for a blank screen', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/api/app-stars') return new Response('{}', { status: 500 });
    if (url.startsWith('/api/apps/notes')) return json(NOTES);
    if (url === '/api/me') return json({ id: 'bo', roles: [], universeIds: [1], defaultUniverseId: 1 });
    return json({});
  }));
  render(<App />);

  await waitFor(() => expect(conversation()).not.toBeNull());
});

test('a screen opened by its own address is not replaced by the star', async () => {
  serve({ apps: [NOTES, LEDGER], starred: 'notes' });
  window.history.replaceState(null, '', '/app/ledger');
  render(<App />);

  expect(await screen.findByRole('heading', { name: 'Ledger' })).toBeTruthy();
  expect(window.location.pathname).toBe('/app/ledger');
});

test('the star is put on and taken off the open app with one button, and moving it names the app alone', async () => {
  serve({ apps: [NOTES, LEDGER], starred: 'notes' });
  window.history.replaceState(null, '', '/app/ledger');
  render(<App />);

  const button = await screen.findByTestId('app-star');
  expect(button.getAttribute('aria-pressed')).toBe('false');
  fireEvent.click(button);

  await waitFor(() => expect(screen.getByTestId('app-star').getAttribute('aria-pressed')).toBe('true'));
  const put = calls.find((c) => c.url === '/api/app-stars' && c.init?.method === 'POST')!;
  expect(JSON.parse(String(put.init?.body))).toEqual({ appId: 'ledger' });

  fireEvent.click(screen.getByTestId('app-star'));
  await waitFor(() => expect(screen.getByTestId('app-star').getAttribute('aria-pressed')).toBe('false'));
  expect(calls.some((c) => c.url === '/api/app-stars/delete')).toBe(true);
});

test('a person who stands in no Universe lands on the starred app and is offered the star like anyone', async () => {
  serve({ apps: [NOTES, LEDGER], starred: 'notes', universe: null });
  render(<App />);

  await waitFor(() => expect(window.location.pathname).toBe('/app/notes'));
  expect(await screen.findByRole('heading', { name: 'Notes' })).toBeTruthy();
  expect(screen.getByTestId('app-star').getAttribute('aria-pressed')).toBe('true');
  // the star can be moved, too
  window.history.pushState(null, '', '/app/ledger');
  window.dispatchEvent(new PopStateEvent('popstate'));
  const button = await screen.findByRole('button', { name: 'Set as first screen' });
  fireEvent.click(button);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/app-stars' && c.init?.method === 'POST')).toBe(true));
});

test('no request about an app, a star, a pin or the rail names a Universe', async () => {
  serve({ apps: [NOTES, LEDGER], starred: 'notes' });
  render(<App />);
  await waitFor(() => expect(window.location.pathname).toBe('/app/notes'));
  await screen.findByRole('heading', { name: 'Notes' });
  await waitFor(() => expect(calls.some((c) => c.url.startsWith('/api/apps/rail'))).toBe(true));

  const aboutApps = calls.filter((c) => /^\/api\/(apps|app-)/.test(c.url));
  expect(aboutApps.length).toBeGreaterThan(0);
  expect(aboutApps.filter((c) => /universe/i.test(c.url) || /universe/i.test(String(c.init?.body ?? '')))).toEqual([]);
});
