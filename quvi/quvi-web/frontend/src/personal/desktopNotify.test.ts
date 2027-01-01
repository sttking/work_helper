import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { canCall, notifyCall } from './desktopNotify';

// boundary — the desktop app's bridge: its main window rings with the app's own notification, which leads to the
// conversation; a second window's bridge has a `notify` that does nothing, so that window must not offer to ring.

const host = window as { quringNative?: unknown };

beforeEach(() => { vi.stubGlobal('Notification', undefined); });
afterEach(() => {
  delete host.quringNative;
  vi.unstubAllGlobals();
});

test('the main window rings through the app without the browser\'s permission', () => {
  const notify = vi.fn();
  host.quringNative = { version: '1.0.0', notify, workspace: {} };

  expect(canCall()).toBe(true);
  notifyCall('c1', 'news', '/session/a');
  notifyCall('c2', 'news', '/session/a');
  expect(notify).toHaveBeenCalledWith(expect.objectContaining({ body: 'news', url: '/session/a' }));
  const [one, two] = notify.mock.calls.map(([n]) => (n as { tag: string }).tag);
  expect(one, 'a later call does not take the earlier one away').not.toBe(two);
});

test('a second window does not offer to ring', () => {
  host.quringNative = { version: '1.0.0', notify: vi.fn() };
  expect(canCall()).toBe(false);
});
