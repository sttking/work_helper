import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { forgetToken } from '../auth/token';
import { LinkUnavailable, errorIdOf, reasonOf } from './LinkUnavailable';
import { ResultFileScreen } from './ResultFileScreen';

const replace = vi.fn();
const assign = vi.fn();
let routes: Record<string, () => Response>;
let calls: { url: string; init?: RequestInit }[];

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

beforeEach(() => {
  calls = [];
  routes = {};
  forgetToken();
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/files/rows/abc.def', search: '' });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    const route = Object.keys(routes).find((r) => url.startsWith(r));
    return route ? routes[route]() : json({}, 404);
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  replace.mockReset();
  assign.mockReset();
});

test('a reason in the address is drawn only when it is a known one', () => {
  expect(reasonOf('?reason=gone')).toBe('gone');
  expect(reasonOf('?reason=<script>')).toBe('failed');
  expect(reasonOf('')).toBe('failed');
});

test('the link screen says why the link did not open and offers home', () => {
  render(<LinkUnavailable reason="refused" />);
  expect(screen.getByRole('heading').textContent).toBeTruthy();
  expect(screen.getByRole('link').getAttribute('href')).toBe('/');
});

test('the link screen shows the error ID of the failure, and never a value not shaped like one', () => {
  expect(errorIdOf('?reason=failed&errorId=req-1')).toBe('req-1');
  expect(errorIdOf('?errorId=call%20me')).toBeNull();
  expect(errorIdOf('')).toBeNull();
  render(<LinkUnavailable reason="failed" errorId="req-1" />);
  expect(screen.getByText(/req-1/)).toBeTruthy();
});

test('a signed-in person trades the access token for a ticket and comes back to the same address with it', async () => {
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/result-files/ticket'] = () => json({ ticket: 'a.b' });
  render(<ResultFileScreen />);
  await waitFor(() => expect(replace).toHaveBeenCalledWith('/files/rows/abc.def?ticket=a.b'));
  const asked = calls.find((c) => c.url === '/api/result-files/ticket');
  expect(new Headers(asked?.init?.headers).get('Authorization')).toBe('Bearer tok');
  expect(JSON.parse(String(asked?.init?.body))).toEqual({ kind: 'rows', token: 'abc.def' });
});

test('a server that cannot be reached is said as such, not as a refusal', async () => {
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/result-files/ticket'] = () =>
    new Response('{}', { status: 503, headers: { 'Content-Type': 'application/json', 'X-Request-Id': 'req-2' } });
  render(<ResultFileScreen />);
  await waitFor(() => expect(screen.getByRole('heading')).toBeTruthy());
  expect(screen.getByText(/req-2/)).toBeTruthy();
  expect(replace).not.toHaveBeenCalled();
});

test('a person with no sign-in session goes to sign in and returns to this address', async () => {
  routes['/api/auth/token'] = () => json({}, 401);
  // The ticket endpoint answers 401 to a request with no access token (ResultFileController).
  routes['/api/result-files/ticket'] = () => json({}, 401);
  render(<ResultFileScreen />);
  await waitFor(() => expect(assign).toHaveBeenCalledWith('/login?returnTo=%2Ffiles%2Frows%2Fabc.def'));
});

test('a Notification response link opens a conversation whose first message carries its token', async () => {
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/notification-response', search: '?t=pay.sig' });
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/sessions'] = () => json({ id: 'conv-1' });
  const { NotificationResponseScreen } = await import('./NotificationResponseScreen');
  render(<NotificationResponseScreen />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions')).toBe(true));
  const created = calls.find((c) => c.url === '/api/sessions');
  expect(JSON.parse(String(created?.init?.body)).firstMessage).toContain('pay.sig');
});

test('a link with no usable token says so and opens no conversation', async () => {
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/notification-response', search: '?t=' });
  const { NotificationResponseScreen } = await import('./NotificationResponseScreen');
  render(<NotificationResponseScreen />);
  await waitFor(() => expect(screen.getByRole('heading')).toBeTruthy());
  expect(calls.some((c) => c.url === '/api/sessions')).toBe(false);
});

test('an old report address with no id says reports are apps now and points at the Apps list', async () => {
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/report', search: '' });
  const { ReportMoved, REPORT_PATH, reportIdOf } = await import('./ReportMoved');
  expect(['/report', '/report/12', '/report/12/'].every((p) => REPORT_PATH.test(p))).toBe(true);
  expect(REPORT_PATH.test('/reports')).toBe(false);
  expect(reportIdOf('/report/12')).toBe('12');
  expect(reportIdOf('/report')).toBeNull();
  render(<ReportMoved />);
  expect(screen.getByRole('link').getAttribute('href')).toBe('/apps');
  expect(calls.some((c) => c.url.startsWith('/api/report-moves/'))).toBe(false);
});

test('a moved report\'s old address opens the app it became', async () => {
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/report/12', search: '' });
  const replaced = vi.spyOn(window.history, 'replaceState');
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/report-moves/12'] = () => json({ appId: 'report-12' });
  const { ReportMoved } = await import('./ReportMoved');
  render(<ReportMoved />);
  await waitFor(() => expect(replaced).toHaveBeenCalledWith(null, '', '/app/report-12'));
  replaced.mockRestore();
});

test('a report not moved, or moved to an app this person does not see, says reports are apps now', async () => {
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/report/13', search: '' });
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/report-moves/13'] = () => json({ code: 'report.notMoved' }, 404);
  const { ReportMoved } = await import('./ReportMoved');
  render(<ReportMoved />);
  await waitFor(() => expect(screen.getByRole('link').getAttribute('href')).toBe('/apps'));
});

test('an old operator address names what was opened in the first message, and opens a conversation', async () => {
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/admin/inbox/42', search: '', hash: '' });
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/sessions'] = () => json({ id: 'conv-2' });
  const { OldScreenLink, OLD_SCREEN_PATH, firstMessageFor } = await import('./OldScreenLink');
  expect(['/admin/inbox/42', '/admin/prospector', '/admin/users', '/voc'].every((p) => OLD_SCREEN_PATH.test(p))).toBe(true);
  expect(OLD_SCREEN_PATH.test('/administer')).toBe(false);
  expect(firstMessageFor('/admin/inbox/42')).toContain('#42');
  expect(firstMessageFor('/admin/prospector')).toContain('ReadProspector');
  expect(firstMessageFor('/voc')).toContain('ListMyVocs');
  expect(firstMessageFor('/admin/users')).toContain('/admin/users');
  render(<OldScreenLink />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions')).toBe(true));
});

test('an old address of an Admin app screen goes to that screen only for a person who holds its role', async () => {
  const { adminAppTarget, firstMessageFor } = await import('./OldScreenLink');
  const sl = ['SL_APPROVER'];
  expect(adminAppTarget('/admin/semantic-layer', '', sl)).toBe('/app/admin#/admin/semantic-layer');
  expect(adminAppTarget('/admin/semantic-layer/', '?table=orders', sl)).toBe('/app/admin#/admin/semantic-layer?table=orders');
  expect(adminAppTarget('/admin/trace/workflows/wf-1', '?back=x', ['AUDITOR'])).toBe('/app/admin#/admin/trace/workflows/wf-1?back=x');
  expect(adminAppTarget('/admin/api-keys', '', ['SYSTEM_ADMIN'])).toBe('/app/admin#/admin/api-keys');
  // The Admin app has no screen at /semantic-layer itself, so the address becomes the one it draws, query kept.
  expect(adminAppTarget('/semantic-layer', '', sl)).toBe('/app/admin#/admin/semantic-layer');
  expect(adminAppTarget('/semantic-layer', '?table=orders', sl)).toBe('/app/admin#/admin/semantic-layer?table=orders');
  // A sub-address with its own narrower gate is judged by it, not by the screen above it.
  expect(adminAppTarget('/admin/trace/slow-log', '', ['AUDITOR'])).toBeNull();
  expect(adminAppTarget('/admin/semantic-layer', '', ['ACCESS_ADMIN'])).toBeNull();
  expect(adminAppTarget('/admin/semantic-layer', '', undefined)).toBeNull();
  // Screens the Admin app left out, and a path that only starts with a screen's name, stay conversations.
  expect(adminAppTarget('/admin/code-mappings', '', ['SYSTEM_ADMIN'])).toBeNull();
  expect(adminAppTarget('/admin/traces', '', ['SYSTEM_ADMIN'])).toBeNull();
  expect(firstMessageFor('/admin/inbox')).toContain('ReadIssues');
});

test('a person with the role opens the Admin app screen in place of a new conversation, query kept', async () => {
  vi.stubGlobal('location', { ...window.location, replace, assign, pathname: '/admin/semantic-layer', search: '?table=orders', hash: '' });
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/me'] = () => json({ id: 'u1', name: 'user1', roles: ['SL_EDITOR'] });
  routes['/api/sessions'] = () => json({ id: 'conv-3' });
  const replaced = vi.spyOn(window.history, 'replaceState');
  const { OldScreenLink } = await import('./OldScreenLink');
  render(<OldScreenLink />);
  await waitFor(() => expect(replaced).toHaveBeenCalledWith(null, '', '/app/admin#/admin/semantic-layer?table=orders'));
  expect(calls.some((c) => c.url === '/api/sessions')).toBe(false);
  replaced.mockRestore();
});

test('a person without the role, or on a screen the Admin app left out, gets a conversation as before', async () => {
  routes['/api/auth/token'] = () => json({ accessToken: 'tok', expiresIn: 60 });
  routes['/api/me'] = () => json({ id: 'u1', name: 'user1', roles: ['ACCESS_ADMIN'] });
  routes['/api/sessions'] = () => json({ id: 'conv-4' });
  const { OldScreenLink } = await import('./OldScreenLink');
  for (const pathname of ['/admin/semantic-layer', '/admin/code-mappings']) {
    calls = [];
    vi.stubGlobal('location', { ...window.location, replace, assign, pathname, search: '', hash: '' });
    render(<OldScreenLink />);
    await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions')).toBe(true));
    cleanup();
  }
});
