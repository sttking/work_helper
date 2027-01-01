import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { formatDateTime, setTimePrefs } from '../time';
import { ShellAnnouncement } from './ShellAnnouncement';
import { UpdateHistoryModal } from './UpdateHistoryModal';

/**
 * invariant — the live Announcement stands over every screen of the frame until the person closes it, and stays closed
 * in that browser until it changes; one past its end is not drawn. The update history lists `start · group` over each
 * message, and says so when it is empty or could not be read.
 *
 * Rule: ANN-C2, ANN-C3
 */

let announcement: unknown;
let updates: [number, unknown];

beforeEach(() => {
  announcement = {};
  updates = [200, { items: [] }];
  window.localStorage.clear();
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h' });
  window.history.replaceState(null, '', '/app/none');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/api/auth/token') return new Response(JSON.stringify({ accessToken: 'tok', expiresIn: 300 }), { status: 200 });
    if (url === '/api/announcement') return new Response(JSON.stringify(announcement), { status: 200 });
    if (url === '/api/announcement/updates') return new Response(JSON.stringify(updates[1]), { status: updates[0] });
    if (url === '/health') return new Response(JSON.stringify({ status: 'UP' }), { status: 200 });
    if (url === '/api/apps/none') return new Response('{}', { status: 404 });
    if (url === '/api/apps' || url === '/api/sessions') return new Response(JSON.stringify({ items: [] }), { status: 200 });
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const reads = () => vi.mocked(fetch).mock.calls.filter(([url]) => url === '/api/announcement').length;

// 읽은 답이 화면에 닿을 때까지 — 띠가 서지 않는 것을 보려면 읽기가 끝난 뒤여야 한다.
const settled = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });

const live = (over: Record<string, unknown> = {}) => ({
  message: 'Maintenance at 22:00', level: 'info', updatedAt: '2026-12-16T02:00:00Z',
  expiresAt: new Date(Date.now() + 3_600_000).toISOString(), ...over,
});

test('the frame shows the live Announcement as text', async () => {
  announcement = live({ message: '<b>Maintenance</b> at 22:00' });
  render(<App />);
  const banner = await screen.findByText('<b>Maintenance</b> at 22:00');
  expect(banner.closest('.announcement-banner')?.querySelector('b')).toBeNull();
});

test('closing it is remembered by its last change, and a changed one shows again', async () => {
  announcement = live();
  const first = render(<ShellAnnouncement />);
  fireEvent.click(await screen.findByRole('button', { name: 'Close Announcement' }));
  expect(screen.queryByText('Maintenance at 22:00')).toBeNull();
  expect(window.localStorage.getItem('announcementDismissed')).toBe('2026-12-16T02:00:00Z');
  first.unmount();

  render(<ShellAnnouncement />);
  await waitFor(() => expect(reads()).toBe(2));
  await settled();
  expect(screen.queryByText('Maintenance at 22:00')).toBeNull();
  cleanup();

  announcement = live({ message: 'Maintenance at 23:00', updatedAt: '2026-12-16T03:00:00Z' });
  render(<ShellAnnouncement />);
  expect(await screen.findByText('Maintenance at 23:00')).toBeTruthy();
});

test('a warning one is announced at once, and one past its end or with no words is not drawn', async () => {
  announcement = live({ level: 'warning' });
  render(<ShellAnnouncement />);
  expect((await screen.findByRole('alert')).textContent).toContain('Maintenance at 22:00');
  cleanup();

  announcement = live({ expiresAt: new Date(Date.now() - 1000).toISOString() });
  render(<ShellAnnouncement />);
  await waitFor(() => expect(reads()).toBe(2));
  await settled();
  expect(screen.queryByText('Maintenance at 22:00')).toBeNull();
  cleanup();

  announcement = {};
  const { container } = render(<ShellAnnouncement />);
  await waitFor(() => expect(reads()).toBe(3));
  await settled();
  expect(container.querySelector('.announcement-banner')).toBeNull();
});

test('the update history lists start · group over each message, latest first as the server sent them', async () => {
  updates = [200, { items: [
    { id: 7, groupName: 'Release notes', message: 'Answers fold their SQL.', startsAt: '2026-12-10T01:00:00Z' },
    { id: 3, message: 'Charts copy as images.', startsAt: '2026-11-20T01:00:00Z' },
  ] }];
  render(<UpdateHistoryModal onClose={() => {}} />);
  const dialog = await screen.findByTestId('update-history');
  await within(dialog).findByText('Answers fold their SQL.');
  const rows = dialog.querySelectorAll('.update-history-row');
  expect(rows).toHaveLength(2);
  expect(rows[0].querySelector('.settings-field__desc')?.textContent)
    .toBe(`${formatDateTime(Date.parse('2026-12-10T01:00:00Z'))} · Release notes`);
  expect(rows[1].querySelector('.settings-field__desc')?.textContent).toBe(formatDateTime(Date.parse('2026-11-20T01:00:00Z')));
  expect(rows[1].querySelector('.settings-field__body')?.textContent).toBe('Charts copy as images.');
});

test('the update history says when there is nothing yet and when it could not be read', async () => {
  render(<UpdateHistoryModal onClose={() => {}} />);
  expect(await screen.findByText('No updates yet.')).toBeTruthy();
  cleanup();

  updates = [500, { code: 'internal', message: 'boom' }];
  render(<UpdateHistoryModal onClose={() => {}} />);
  expect(await screen.findByText('Could not load the update history: HTTP 500')).toBeTruthy();
});
