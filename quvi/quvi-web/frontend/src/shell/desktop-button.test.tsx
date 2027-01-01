import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { Icon } from '../components/Icon';
import { t } from '../i18n';
import { Shell } from './Shell';

// The download button of the desktop app shows only where a release exists to download, or a release page to get it from.
let versions: () => Response | Promise<Response>;

beforeEach(() => {
  window.localStorage.clear();
  Object.defineProperty(window, 'matchMedia', {
    configurable: true,
    writable: true,
    value: () => ({ matches: false, addEventListener() {}, removeEventListener() {} }),
  });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/native/versions') return versions();
    return new Response(JSON.stringify(url === '/api/sessions' ? { items: [] } : {}), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  delete (window as { matchMedia?: unknown; quringNative?: unknown }).matchMedia;
  delete (window as { quringNative?: unknown }).quringNative;
});

const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });
const shell = (path = '/session/c1') => render(<Shell path={path} title="" apps={[]}><div /></Shell>);
const glyph = (name: string) => render(<Icon name={name} />).container.innerHTML;
const asked = () => vi.mocked(fetch).mock.calls.some(([url]) => url === '/native/versions');

describe('where no release is published', () => {
  for (const [name, answer] of [
    ['an answer of desktop null', () => json({ desktop: null })],
    ['an answer without a desktop field', () => json({})],
    ['a release page that is not an https address', () => json({ desktop: null, releasePage: 'javascript:alert(1)' })],
    ['a failed read', () => new Response('', { status: 500 })],
    ['an unreachable server', () => Promise.reject(new TypeError('Failed to fetch'))],
  ] as const) {
    test(`${name} leaves the button out`, async () => {
      versions = answer;
      shell();
      await waitFor(() => expect(asked()).toBe(true));
      await new Promise((r) => setTimeout(r, 0));
      expect(screen.queryByTestId('open-desktop')).toBeNull();
    });
  }
});

describe('where the button belongs', () => {
  test('a published release shows it', async () => {
    versions = () => json({ desktop: { version: '1.0.3', windows: null, mac: null } });
    shell();
    const button = await screen.findByTestId('open-desktop');
    expect(button.getAttribute('aria-label')).toBe(t('desktop.title'));
    expect(button.innerHTML).toBe(glyph('download'));
  });

  // Rule: SHL-A2
  test('a release page named instead of a source shows it', async () => {
    versions = () => json({ desktop: null, releasePage: 'https://github.com/acme/app/releases' });
    shell();
    expect(await screen.findByTestId('open-desktop')).toBeTruthy();
  });

  test('the download screen itself keeps it even with no release', async () => {
    versions = () => json({ desktop: null });
    shell('/native');
    expect(screen.getByTestId('open-desktop').getAttribute('aria-current')).toBe('page');
  });

  test('inside the desktop app it shows without waiting for the read', () => {
    (window as { quringNative?: unknown }).quringNative = { version: '1.0.3' };
    versions = () => new Promise<Response>(() => {});
    shell();
    expect(screen.getByTestId('open-desktop')).toBeTruthy();
  });

  // Rule: SHL-C5
  test('inside the desktop app it reads as the app\'s information, not as a download', () => {
    (window as { quringNative?: unknown }).quringNative = { version: '1.0.3' };
    versions = () => json({ desktop: { version: '1.0.3', windows: null, mac: null } });
    shell();
    const button = screen.getByTestId('open-desktop');
    expect(button.getAttribute('aria-label')).toBe(t('desktop.about'));
    expect(button.getAttribute('data-tooltip')).toBe(t('desktop.about'));
    expect(button.innerHTML).toBe(glyph('info'));
  });
});

describe('a new version the desktop app has received', () => {
  const inApp = (update?: object) => { (window as { quringNative?: unknown }).quringNative = { version: '1.0.3', update }; };
  beforeEach(() => { versions = () => json({ desktop: null }); });

  // Rule: SHL-C16
  test('shows the button to restart into it, and takes it away when the version is withdrawn', async () => {
    let tell: (version: string | null) => void = () => {};
    const restart = vi.fn();
    inApp({ onWaiting: (cb: typeof tell) => { tell = cb; cb(null); }, restart, unsent() {} });
    shell();
    expect(screen.queryByTestId('app-update')).toBeNull();
    act(() => tell('1.1.0'));
    expect(screen.getByTestId('app-update').getAttribute('aria-label')).toContain('1.1.0');
    fireEvent.click(screen.getByTestId('app-update'));
    expect(restart).toHaveBeenCalledTimes(1);
    act(() => tell(null));
    expect(screen.queryByTestId('app-update')).toBeNull();
  });

  test('an app from before the button has none', () => {
    inApp();
    shell();
    expect(screen.queryByTestId('app-update')).toBeNull();
  });
});
