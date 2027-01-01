import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { isScreenPath, movedPath } from './router';

// invariant — a conversation opens at `/`, `/new` and `/session/<id>`, an app at `/app/<id>`, and the old `/c`, `/c/<id>` and `/a/<id>`
// move to them in place.
// Rule: SHL-C2

const fetchMock = vi.fn(async (url: string) => new Response(JSON.stringify(answer(url)), { status: 200 }));

function answer(url: string): unknown {
  if (url === '/health') return { status: 'UP' };
  if (url.startsWith('/api/apps/hello')) return { id: 'hello', name: 'Hello', icon: 'wave', rail: 'main', bundleHash: 'h1', group: 'mine', starred: false, pinned: false };
  if (url.startsWith('/api/apps/rail')) return { items: [] };
  if (url === '/api/apps/host') return { origin: '' };
  if (url.startsWith('/api/sessions?')) return { items: [] };
  if (url === '/api/settings') return { settings: {}, applied: { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h' } };
  if (url === '/api/auth/account') return { loginId: 'ada', name: 'Ada', passwordSignIn: true, authenticator: { enabled: false, requiredByPolicy: false, recoveryCodesLeft: 0 }, adminActions: [] };
  if (url === '/api/auth/account/clients') return { clients: [] };
  if (url.startsWith('/api/secret-cards?')) return { card: { card: { tool: 'EditResources' }, changes: [] }, answered: false };
  return {};
}

const asked = (url: string) => fetchMock.mock.calls.some(([u]) => u === url);

beforeEach(() => {
  window.localStorage.clear();
  fetchMock.mockClear();
  vi.stubGlobal('fetch', fetchMock);
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('the root is the new conversation while the default chat is off', async () => {
  window.history.replaceState(null, '', '/');
  render(<App />);
  expect(await screen.findByRole('textbox')).toBeTruthy();
  expect(screen.getByTestId('rail-home').getAttribute('aria-current')).toBe('page');
});

test('/session/<id> opens that conversation', async () => {
  window.history.replaceState(null, '', '/session/c1');
  render(<App />);
  await waitFor(() => expect(asked('/api/sessions/c1')).toBe(true));
});

test('/app/<id> opens that app', async () => {
  window.history.replaceState(null, '', '/app/hello');
  render(<App />);
  await waitFor(() => expect(document.querySelector('iframe')?.getAttribute('src')).toContain('/apps-run/h1/'));
});

test('/quvi-bot/secret-card opens the card of the link, its token still in the address', async () => {
  window.history.replaceState(null, '', '/quvi-bot/secret-card?card=tok.en');
  render(<App />);
  expect(await screen.findByTestId('secret-card')).toBeTruthy();
  await waitFor(() => expect(asked('/api/secret-cards?card=tok.en')).toBe(true));
  expect(window.location.pathname + window.location.search).toBe('/quvi-bot/secret-card?card=tok.en');
  expect(document.title).toBe('Confirmation card · QUVI');
});

test('a kernel screen keeps its address', async () => {
  window.history.replaceState(null, '', '/settings');
  render(<App />);
  expect(await screen.findByTestId('settings-none')).toBeTruthy();
});

test('the old address keeps its query — /c?q= still fills the new conversation', async () => {
  window.history.replaceState(null, '', '/c?q=sales');
  render(<App />);
  await waitFor(() => expect((screen.getByRole('textbox') as HTMLTextAreaElement).value).toBe('sales'));
  expect(window.location.pathname).toBe('/');
});

test.each([
  ['/c', '/', ''],
  ['/c/c1', '/session/c1', ''],
  ['/a/hello', '/app/hello', ''],
])('the old address %s moves to %s in place', async (from, to, search) => {
  window.history.replaceState(null, '', from);
  const before = window.history.length;
  render(<App />);
  await waitFor(() => expect(window.location.pathname).toBe(to));
  expect(window.location.search).toBe(search);
  // 주소창을 바꾼다 — 뒤로 가기에 옛 주소가 남아 다시 넘기지 않는다.
  expect(window.history.length).toBe(before);
});

test('an old address met by back within the document moves too', async () => {
  window.history.replaceState(null, '', '/c/c1');
  window.history.pushState(null, '', '/settings');
  render(<App />);
  await screen.findByTestId('settings-none');
  await act(async () => { window.history.back(); });
  await waitFor(() => expect(window.location.pathname).toBe('/session/c1'));
});

test('only the new addresses are screens of the shell; an old one is left to the server, which moves it', () => {
  for (const path of ['/', '/new', '/session/c1', '/app/hello', '/apps', '/apps/market', '/settings', '/audit-log', '/quvi-bot/secret-card']) {
    expect(isScreenPath(path), path).toBe(true);
  }
  for (const path of ['/c', '/c/c1', '/a/hello', '/session', '/app', '/apps-run/h1/index.html', '/api/apps']) {
    expect(isScreenPath(path), path).toBe(false);
  }
  expect(movedPath('/c/a%20b')).toBe('/session/a%20b');
  expect(movedPath('/chat')).toBe('/');
  expect(movedPath('/chat/c1')).toBe('/session/c1');
  expect(movedPath('/session/c1')).toBeNull();
});
