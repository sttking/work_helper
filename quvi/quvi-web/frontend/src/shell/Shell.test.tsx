import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { navigate } from './router';

let featuresOff: string[] | undefined;
function answer(url: string): unknown {
  if (url === '/api/me') return { id: 'ada', name: 'Ada', roles: [], featuresOff };
  if (url === '/health') return { status: 'UP' };
  if (url.startsWith('/api/apps/rail')) return { items: [{ id: 'hello', name: 'Hello', icon: 'wave', rail: 'main', bundleHash: 'h1', group: 'mine', starred: false, pinned: false, place: 'recent' }] };
  if (url === '/api/apps/host') return { origin: '' };
  // 단축키 시험이 여는 설정 화면이 읽는 둘 — 빈 답이면 화면이 그리다 깨진다.
  if (url === '/api/settings') return { settings: {}, applied: { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat: 'off' } };
  if (url === '/api/auth/account') return { loginId: 'ada', name: 'Ada', passwordSignIn: true, authenticator: { enabled: false, requiredByPolicy: false, recoveryCodesLeft: 0 }, adminActions: [] };
  if (url.startsWith('/api/sessions?')) return { items: [{ id: 'c1', title: 'monthly close', state: 'idle', updatedAt: 1, unread: true }] };
  if (url === '/api/market') {
    return {
      items: [{ id: '7', kind: 'APP', name: 'hello', maintainer: { id: 'user1' }, latest: { number: 1, title: 'Hello', bundleHash: 'h1' },
        picks: 1, openProposals: 0, mine: { alias: 'hello', follows: true, carried: 1, hidden: false }, uses: [] }],
      adminOf: [], skillsOpen: true, ownSkills: [],
    };
  }
  return {};
}

beforeEach(() => {
  featuresOff = undefined;
  window.localStorage.clear();
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('fetch', vi.fn(async (url: string) => new Response(JSON.stringify(answer(url)), { status: 200 })));
  // jsdom has no ResizeObserver; the app screen opened from the market needs one.
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('the sidebar lists the apps and the work pane the conversations the person can open', async () => {
  render(<App />);

  expect((await screen.findByTestId('work-c1')).getAttribute('href')).toBe('/session/c1');
  expect((await screen.findAllByText('Hello')).length).toBeGreaterThan(0);
  expect(screen.getByRole('img', { name: 'Unread' })).toBeTruthy();
});

// Rule: PID-I43
test('what a Group turned off has no entry, and its address says so instead of opening it', async () => {
  featuresOff = ['MESSAGES', 'MARKET'];
  window.history.replaceState(null, '', '/apps/market');
  render(<App />);

  await waitFor(() => expect(screen.queryByTestId('rail-messages')).toBeNull());
  expect(screen.queryByTestId('explore-market')).toBeNull();
  expect(screen.getByTestId('explore-mine')).toBeTruthy();
  expect(screen.getByText(/turned this feature off/)).toBeTruthy();
  act(() => navigate('/messages'));
  expect(await screen.findByText(/turned this feature off/)).toBeTruthy();
});

test('a plain click on a screen link swaps the screen without loading the page, and back returns', async () => {
  render(<App />);
  const link = await screen.findByTestId('work-c1');
  const before = window.history.length;

  fireEvent.click(link);
  expect(window.location.pathname).toBe('/session/c1');
  expect(window.history.length).toBe(before + 1);
  expect(link.getAttribute('aria-current')).toBe('page');

  // back 의 popstate 는 비동기다 — 정한 시간만큼 기다리면 시험이 몰릴 때 그보다 늦게 와 가끔 떨어진다.
  await act(async () => { window.history.back(); });
  await waitFor(() => expect(window.location.pathname).toBe('/'));
});

test('a click with a modifier key is left to the browser', async () => {
  render(<App />);
  const link = await screen.findByTestId('work-c1');
  // after the shell has had its workflow, keep jsdom from trying to load the page itself
  window.addEventListener('click', (e) => e.preventDefault(), { once: true });
  const event = new MouseEvent('click', { bubbles: true, cancelable: true, ctrlKey: true });
  link.dispatchEvent(event);
  expect(window.location.pathname).toBe('/');
});

test('the toggle folds the rail and this browser remembers it; the old key still folds it once', async () => {
  const { unmount } = render(<App />);
  fireEvent.click(await screen.findByLabelText('Fold the menu'));
  expect(document.documentElement.classList.contains('gnb-collapsed')).toBe(true);
  expect(window.localStorage.getItem('gnbCollapsed')).toBe('1');
  unmount();
  expect(document.documentElement.classList.contains('gnb-collapsed')).toBe(false);

  render(<App />);
  expect(document.documentElement.classList.contains('gnb-collapsed')).toBe(true);
  cleanup();

  window.localStorage.clear();
  window.localStorage.setItem('quvi.rail.folded', '1');
  render(<App />);
  expect(document.documentElement.classList.contains('gnb-collapsed')).toBe(true);
});

test('deleting a conversation asks first, then drops it from the list', async () => {
  render(<App />);
  await screen.findByTestId('work-c1');
  fireEvent.click(screen.getByLabelText('Delete monthly close'));
  const confirm = await waitFor(() => {
    const button = document.querySelector<HTMLButtonElement>('.confirm-dialog__confirm');
    expect(button).toBeTruthy();
    return button!;
  });
  expect(document.querySelector('.confirm-dialog')?.textContent).toContain("'monthly close'");
  fireEvent.click(confirm);
  await waitFor(() => expect(screen.queryByTestId('work-c1')).toBeNull());
  expect(vi.mocked(fetch).mock.calls.some(([url]) => url === '/api/sessions/c1/delete')).toBe(true);
});

test('Explore opens the market at its app tab, finds by name and opens a picked app', async () => {
  render(<App />);
  fireEvent.click(await screen.findByTestId('rail-explore'));
  expect(window.location.pathname).toBe('/apps');
  fireEvent.click(await screen.findByTestId('explore-market'));
  expect(window.location.pathname).toBe('/apps/market');
  expect(screen.getByTestId('rail-explore').getAttribute('aria-current')).toBe('page');
  expect((await screen.findByTestId('market-tab-app')).getAttribute('aria-selected')).toBe('true');
  fireEvent.change(await screen.findByLabelText('Search by name'), { target: { value: 'nothing' } });
  expect(document.querySelector('.explore')?.textContent).toContain('Nothing matches');
  fireEvent.change(screen.getByLabelText('Search by name'), { target: { value: 'hel' } });
  fireEvent.click(screen.getByTestId('market-7'));
  fireEvent.click(await screen.findByTestId('market-open'));
  expect(window.location.pathname).toBe('/app/hello');
});

test('the shell answers `/` on every screen: the work pane\'s search, which stands beside a conversation', async () => {
  window.localStorage.setItem('gnbCollapsed', '1');
  window.history.replaceState(null, '', '/settings');
  render(<App />);
  await screen.findByTestId('to-check');

  fireEvent.keyDown(document.body, { key: '/', code: 'Slash' });
  await waitFor(() => expect(document.activeElement?.id).toBe('workSearch'));
  expect(window.location.pathname).toBe('/');
  expect(document.documentElement.classList.contains('gnb-collapsed')).toBe(true);
});
