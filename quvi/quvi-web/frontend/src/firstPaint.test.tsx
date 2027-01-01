import { act, cleanup, render, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from './App';
import { getSettings, openingSettings, saveSettings } from './settings/api';
import { getTheme, setTheme } from './theme';

// incident — 2026-12-24: dark mode was saved to the account but every reload came back light, because the server cannot tell whose page
// a browser opens. The screen keeps a copy of the account's language and theme where a page request carries it, and repaints when the
// page was painted otherwise.
// Rule: UX-I16

let applied: Record<string, unknown>;
let answerSettings: () => Promise<void>;

const fetchMock = vi.fn(async (url: string) => {
  if (url === '/api/settings') await answerSettings();
  return new Response(JSON.stringify(answer(url)), { status: 200 });
});

function answer(url: string): unknown {
  if (url === '/api/settings') return { settings: {}, applied };
  if (url.startsWith('/api/apps/rail') || url.startsWith('/api/sessions?')) return { items: [] };
  if (url === '/api/apps/host') return { origin: '' };
  return {};
}

const kept = () => document.cookie.split('; ').find((c) => c.startsWith('quring_first_paint='));

beforeEach(() => {
  applied = { language: 'en', theme: 'dark', timeDisplay: 'absolute', clock: '24h' };
  answerSettings = async () => undefined;
  document.cookie = 'quring_first_paint=; Path=/; Max-Age=0';
  document.documentElement.lang = '';
  setTheme('light');
  vi.stubGlobal('fetch', fetchMock);
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  window.history.replaceState(null, '', '/session/c1');
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  setTheme('light');
});

test('what the account applies is kept for the next page, on a read and on a save', async () => {
  await getSettings();
  expect(kept()).toBe('quring_first_paint=en.dark');
  applied = { ...applied, theme: 'light' };
  await saveSettings({ theme: 'light' });
  expect(kept()).toBe('quring_first_paint=en.light');
});

test('an answer without the values keeps nothing', async () => {
  applied = {};
  await getSettings();
  expect(kept()).toBeUndefined();
});

test('a page painted light is repainted with the dark theme the account keeps', async () => {
  render(<App />);
  await waitFor(() => expect(document.documentElement.dataset.theme).toBe('dark'));
});

test('a theme the person picks while the settings are being read is not taken back', async () => {
  applied = { ...applied, theme: 'light' };
  let release = () => undefined as void;
  answerSettings = () => new Promise<void>((resolve) => { release = resolve; });
  render(<App />);
  await waitFor(() => expect(fetchMock.mock.calls.some(([u]) => u === '/api/settings')).toBe(true));
  act(() => setTheme('dark'));
  await act(async () => { release(); await new Promise((r) => setTimeout(r, 20)); });
  expect(getTheme()).toBe('dark');
});

test('a desktop app before 0.5.0 keeps no copy and drops one kept before, so its own calls stay signed in', async () => {
  document.cookie = 'quring_first_paint=ko.light; Path=/';
  vi.stubGlobal('quringNative', { version: '0.4.1' });
  await getSettings();
  expect(kept()).toBeUndefined();
});

// incident — 2026-12-30: a person who had set English met Korean each time they opened the desktop app. No copy was kept there, so
// every page was painted in the deployment's language, and nothing painted it again.
test('the desktop app keeps the copy, and a page painted in another language is opened again once', async () => {
  vi.stubGlobal('quringNative', { version: '0.6.33' });
  document.documentElement.lang = 'ko';
  expect((await openingSettings()).repaint).toBe(true);
  expect(kept()).toBe('quring_first_paint=en.dark');
  // The server painted it so again: that is not to go on for ever.
  expect((await openingSettings()).repaint).toBe(false);
});

test('a page already in the language, and one where the copy does not stay, are not opened again', async () => {
  document.documentElement.lang = 'en';
  expect((await openingSettings()).repaint).toBe(false);
  document.cookie = 'quring_first_paint=; Path=/; Max-Age=0';
  document.documentElement.lang = 'ko';
  const cookie = vi.spyOn(document, 'cookie', 'get').mockReturnValue('');
  expect((await openingSettings()).repaint).toBe(false);
  cookie.mockRestore();
});
