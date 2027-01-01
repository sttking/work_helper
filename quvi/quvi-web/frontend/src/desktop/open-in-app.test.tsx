import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { Shell } from '../shell/Shell';
import type { AppVersions } from './api';
import { DesktopApp } from './DesktopApp';
import { appAddress, arriveAnew, arrivesForApp, canOpenInApp, opensInApp, setOpensInApp } from './openInApp';

// invariant — [앱에서 열기] stands only in a browser on a PC the deployment has an app for, hands the app a path and its server and
// nothing else, and opens the app by itself only for a person who chose that and has just come from outside.
// Rule: SHL-C36

const WINDOWS = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/140.0.0.0 Safari/537.36';
const MAC = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/18.0 Safari/605.1.15';
const ANDROID = 'Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/140.0.0.0 Mobile Safari/537.36';
const file = { file: 'f', size: 1 };
const BOTH: AppVersions = { desktop: { version: '1.0.0', windows: file, mac: file } };

const as = (userAgent: string, maxTouchPoints = 0) => {
  Object.defineProperty(navigator, 'userAgent', { configurable: true, value: userAgent });
  Object.defineProperty(navigator, 'maxTouchPoints', { configurable: true, value: maxTouchPoints });
};
const came = (type: string, referrer = '') => {
  arriveAnew();
  vi.spyOn(performance, 'getEntriesByType').mockReturnValue([{ type } as unknown as PerformanceEntry]);
  vi.spyOn(document, 'referrer', 'get').mockReturnValue(referrer);
};

beforeEach(() => {
  window.localStorage.clear();
  window.history.replaceState(null, '', '/session/c1');
  as(WINDOWS);
  Object.defineProperty(window, 'matchMedia', {
    configurable: true, writable: true, value: () => ({ matches: false, addEventListener() {}, removeEventListener() {} }),
  });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => new Response(JSON.stringify(url === '/native/versions' ? BOTH : url === '/api/sessions' ? { items: [] } : {}), { status: 200 })));
});
afterEach(() => {
  cleanup();
  setOpensInApp(false);
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  delete (navigator as unknown as Record<string, unknown>).userAgent;
  delete (navigator as unknown as Record<string, unknown>).maxTouchPoints;
  delete (window as { matchMedia?: unknown }).matchMedia;
  delete (window as { quringNative?: unknown }).quringNative;
});

describe('where it can be opened', () => {
  test('a PC with an installer, or a release page', () => {
    expect(canOpenInApp(BOTH)).toBe(true);
    expect(canOpenInApp({ desktop: null, releasePage: 'https://github.com/acme/app/releases' })).toBe(true);
    as(MAC);
    expect(canOpenInApp(BOTH)).toBe(true);
  });

  test('not where no installer is out for this PC', () => {
    expect(canOpenInApp({ desktop: null })).toBe(false);
    expect(canOpenInApp({ desktop: null, phone: { version: '1.0.0', android: file } })).toBe(false);
    expect(canOpenInApp({ desktop: { version: '1.0.0', windows: null, mac: file } })).toBe(false);
  });

  test('not on a phone or a tablet, and not inside the app', () => {
    as(ANDROID);
    expect(canOpenInApp(BOTH)).toBe(false);
    as(MAC, 5);
    expect(canOpenInApp(BOTH)).toBe(false);
    as(WINDOWS);
    (window as { quringNative?: unknown }).quringNative = { version: '1.0.0' };
    expect(canOpenInApp(BOTH)).toBe(false);
  });
});

test('the address carries the screen and its server', () => {
  window.history.replaceState(null, '', '/app/sales?view=full#/orders/3');
  const u = new URL(appAddress()!);
  expect(`${u.protocol}//${u.host}`).toBe('quring://open');
  expect(Object.fromEntries(u.searchParams)).toEqual({ path: '/app/sales?view=full#/orders/3', server: window.location.origin });
  window.history.replaceState(null, '', '/quvi-bot/secret-card?id=1');
  expect(appAddress()).toBeNull();
});

describe('opening the app by itself', () => {
  test('only with the choice on, once per document', () => {
    came('navigate');
    expect(arrivesForApp()).toBe(false);
    setOpensInApp(true);
    came('navigate', 'https://mail.example/');
    expect(arrivesForApp()).toBe(true);
    expect(arrivesForApp()).toBe(false);
  });

  test('not for a reload, a step back or a page opened from this site, but after its sign-in', () => {
    setOpensInApp(true);
    for (const type of ['reload', 'back_forward']) {
      came(type);
      expect(arrivesForApp()).toBe(false);
    }
    came('navigate', `${window.location.origin}/session/c2`);
    expect(arrivesForApp()).toBe(false);
    came('navigate', `${window.location.origin}/login?returnTo=%2Fsession%2Fc1`);
    expect(arrivesForApp()).toBe(true);
  });

  test('not on the screen that installs the app', () => {
    setOpensInApp(true);
    came('navigate');
    window.history.replaceState(null, '', '/native');
    expect(arrivesForApp()).toBe(false);
  });
});

test('the button says what to do when no app opened, and the choice made there is taken back on the app screen', async () => {
  // jsdom goes nowhere for a scheme it does not know.
  vi.spyOn(console, 'error').mockImplementation(() => undefined);
  render(<Shell path="/session/c1" title="" apps={[]}><div /></Shell>);
  fireEvent.click(await screen.findByTestId('open-in-app'));
  const dialog = screen.getByTestId('open-in-app-dialog');
  expect(dialog.querySelector('a[href="/native"]')).toBeTruthy();
  fireEvent.click(screen.getByRole('switch'));
  expect(opensInApp()).toBe(true);
  cleanup();

  render(<DesktopApp />);
  const kept = await screen.findByRole<HTMLInputElement>('switch');
  expect(kept.checked).toBe(true);
  fireEvent.click(kept);
  await waitFor(() => expect(opensInApp()).toBe(false));
});
