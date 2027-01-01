import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from './App';
import { forgetToken } from './auth/token';
import { prefsUnread } from './personal/prefs';

// incident — 2026-12-29: right after a deployment the agent answered too slowly, the server listed no app, and the sidebar stood empty until the
// page was reloaded. A list the server could not read is not "no apps": the screen keeps what it last saw, says it is reading, and
// asks again by itself until it has the whole.
// Rule: QAP-C5, QAP-C7, QAP-C8

const app = (id: string, name: string) => ({ id, name, icon: 'table', rail: 'main', bundleHash: 'a'.repeat(64), group: 'mine', starred: false, pinned: true, place: 'pinned' });
const LEDGER = app('ledger', 'Ledger');
const HELLO = { ...app('hello', 'Hello'), group: 'product', shipped: true, pinned: false };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
const page = (items: unknown[], more: object = {}) => ({
  items, total: items.length, page: 1, size: 20, folders: [], openable: items.length,
  counts: { all: items.length, mine: 0, shared: 0, product: 0, organization: 0, managed: 0, hidden: 0 },
  whole: { own: items.length, managed: 0, hidden: 0, filedAside: [] }, ...more,
});

let agentReads: boolean;
let starred: string | null;
let folders: { id: string; name: string; appIds: string[] }[];
let calls: string[];

beforeEach(() => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  agentReads = false;
  starred = null;
  folders = [];
  calls = [];
  forgetToken();
  prefsUnread();
  window.localStorage.clear();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push(`${init?.method ?? 'GET'} ${url}`);
    if (url.startsWith('/api/apps/rail')) return json(agentReads ? { items: [LEDGER] } : { items: [], incomplete: true });
    if (/^\/api\/apps(\?|$)/.test(url)) return json(agentReads ? page([HELLO, LEDGER], { folders }) : page([HELLO], { incomplete: true }));
    if (url === '/api/apps/hello') return json(HELLO);
    if (url === '/api/apps/ledger') return agentReads ? json(LEDGER) : json({ code: 'apps.unread' }, 503);
    if (url === '/api/app-stars') return json(starred === null ? {} : { appId: starred });
    if (url === '/api/me') return json({ id: 'user1', name: 'user1', roles: [], universeIds: [1], defaultUniverseId: 1 });
    return json({});
  }));
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

const at = (path: string) => { window.history.replaceState(null, '', path); render(<App />); };
const wait = (ms: number) => act(async () => { await vi.advanceTimersByTimeAsync(ms); });
const inRail = (name: string) => [...document.querySelectorAll('.gnb a')].some((a) => a.textContent === name);

test('a sidebar whose apps could not be read says so, and fills by itself once they can be', async () => {
  at('/new');
  expect(await screen.findByTestId('rail-apps-unread')).toBeTruthy();

  agentReads = true;
  await wait(6_000);

  await waitFor(() => expect(inRail('Ledger')).toBe(true));
  expect(screen.queryByTestId('rail-apps-unread')).toBeNull();
  const asked = calls.filter((c) => c.includes('/api/apps/rail')).length;
  await wait(20_000);
  expect(calls.filter((c) => c.includes('/api/apps/rail')).length).toBe(asked);
});

test('a sidebar that was read keeps its apps when a later read fails', async () => {
  agentReads = true;
  at('/app/ledger');
  await waitFor(() => expect(inRail('Ledger')).toBe(true));
  const before = calls.filter((c) => c.includes('/api/apps/rail')).length;

  // opening another app reads the sidebar again
  agentReads = false;
  await act(async () => { window.history.pushState(null, '', '/app/hello'); window.dispatchEvent(new PopStateEvent('popstate')); });
  await act(async () => { window.history.pushState(null, '', '/apps'); window.dispatchEvent(new PopStateEvent('popstate')); });
  await wait(1_000);

  expect(calls.filter((c) => c.includes('/api/apps/rail')).length).toBeGreaterThan(before);
  expect(inRail('Ledger')).toBe(true);
});

test('the list screen shows what it has, says it is not the whole and takes no folder change until it is', async () => {
  folders = [{ id: 'f1', name: 'Closing', appIds: ['ledger'] }];
  at('/apps');
  expect(await screen.findByTestId('apps-unread')).toBeTruthy();
  expect(screen.getByTestId('apps-row-hello')).toBeTruthy();
  // a folder is saved as the whole slot: one made over folders that were not read would erase them
  expect(screen.queryByTestId('apps-new-folder')).toBeNull();

  agentReads = true;
  await wait(6_000);

  expect(await screen.findByTestId('apps-row-ledger')).toBeTruthy();
  expect(screen.queryByTestId('apps-unread')).toBeNull();
  expect(screen.getByTestId('apps-new-folder')).toBeTruthy();
});

test('an app opened by its address is not called invisible while it cannot be looked up, and opens once it can', async () => {
  at('/app/ledger');
  await waitFor(() => expect(calls).toContain('GET /api/apps/ledger'));
  await wait(500);
  expect(document.body.textContent).not.toContain('not visible to you');
  expect(document.querySelector('.app-screen')).toBeNull();

  agentReads = true;
  await wait(6_000);

  await waitFor(() => expect(document.querySelector('.app-screen')).not.toBeNull());
});

test('a first-screen app that could not be looked up is not said to be gone', async () => {
  starred = 'ledger';
  at('/');

  await waitFor(() => expect(document.querySelector('[data-testid="question-form"]')).not.toBeNull());
  expect(screen.queryByTestId('app-guide')).toBeNull();
});
