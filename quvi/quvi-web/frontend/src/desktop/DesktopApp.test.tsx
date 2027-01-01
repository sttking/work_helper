import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { isScreenPath } from '../shell/router';
import type { AppVersions } from './api';
import { DesktopApp } from './DesktopApp';

// incident — a download button for a file no release carries, and a version read from the wrong app, are wrong with no error
// to show for it.

let answer: AppVersions | number = { desktop: null };
let downloadAnswer = new Response('MZ', { status: 200 });

beforeEach(() => {
  document.documentElement.lang = 'ko';
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/native/versions') {
      return typeof answer === 'number' ? new Response('{}', { status: answer }) : new Response(JSON.stringify(answer), { status: 200 });
    }
    if (url === '/native/download/windows') return downloadAnswer;
    if (url === '/health') return new Response(JSON.stringify({ status: 'UP' }), { status: 200 });
    if (url === '/api/apps') return new Response(JSON.stringify({ items: [] }), { status: 200 });
    if (url === '/api/apps/host') return new Response(JSON.stringify({ origin: '' }), { status: 200 });
    if (url.startsWith('/api/sessions')) return new Response(JSON.stringify({ items: [] }), { status: 200 });
    return new Response('{}', { status: 200 });
  }));
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  delete (window as { quringNative?: unknown }).quringNative;
});

test('offers each released file behind the sign-in, with its version and size, and says which are not out yet', async () => {
  answer = { desktop: { version: '1.2.0', windows: { file: 'Setup-1.2.0.exe', size: 80 * 1024 * 1024 }, mac: null } };
  render(<DesktopApp />);
  await waitFor(() => expect(screen.getAllByText('내려받기').length).toBe(1));
  expect(screen.getByText('내려받기').tagName).toBe('BUTTON');
  expect(screen.getByText('버전 1.2.0 · 80.0 MB')).toBeTruthy();
  expect(screen.getByText('아직 올라온 버전이 없습니다')).toBeTruthy();
});

test('offers the phone app only where it is released, with its own version', async () => {
  answer = { desktop: null, phone: { version: '0.3.0', android: { file: 'quring-0.3.0.apk', size: 40 * 1024 * 1024 } } };
  render(<DesktopApp />);
  expect(await screen.findByText('버전 0.3.0 · 40.0 MB')).toBeTruthy();
  cleanup();
  answer = { desktop: null };
  render(<DesktopApp />);
  await screen.findByText('아직 받을 수 있는 설치 파일이 없습니다');
  expect(screen.queryByText('Android')).toBeNull();
});

test('with no installer at all it says so once, leads back to the agent and folds how to install', async () => {
  answer = { desktop: null };
  render(<DesktopApp />);
  expect(await screen.findByText('아직 받을 수 있는 설치 파일이 없습니다')).toBeTruthy();
  expect(screen.queryByText('아직 올라온 버전이 없습니다')).toBeNull();
  expect(screen.getByText(/브라우저에서 쓰면 됩니다/)).toBeTruthy();
  expect(screen.getByRole('link', { name: '에이전트로 돌아가기' }).getAttribute('href')).toBe('/');
  const notes = screen.getByTestId('desktop-notes') as HTMLDetailsElement;
  expect(notes.open).toBe(false);
  expect(notes.textContent).toMatch(/\[추가 정보\] → \[실행\]/);
  expect(notes.textContent).toMatch(/시스템 설정 › 개인정보 보호 및 보안/);
});

test('a release that carries neither installer reads the same as no release', async () => {
  answer = { desktop: { version: '1.2.0', windows: null, mac: null } };
  render(<DesktopApp />);
  expect(await screen.findByText('아직 받을 수 있는 설치 파일이 없습니다')).toBeTruthy();
});

test('says how to open an unsigned app on each system, unfolded once an installer is out', async () => {
  answer = { desktop: { version: '1.2.0', windows: { file: 'Setup-1.2.0.exe', size: 2 }, mac: null } };
  render(<DesktopApp />);
  await screen.findByText('내려받기');
  expect(screen.queryByTestId('desktop-notes')).toBeNull();
  expect(screen.getByText('처음 설치할 때')).toBeTruthy();
  expect(screen.getByText(/\[추가 정보\] → \[실행\]/)).toBeTruthy();
  expect(screen.getByText(/시스템 설정 › 개인정보 보호 및 보안/)).toBeTruthy();
});

test('names the app\'s own version when it is opened inside one', async () => {
  answer = { desktop: null };
  (window as { quringNative?: unknown }).quringNative = { platform: 'desktop', version: '1.0.3' };
  render(<DesktopApp />);
  expect(screen.getByText('지금 이 앱은 1.0.3 입니다')).toBeTruthy();
});

const files = { windows: { file: 'Setup.exe', size: 2 }, mac: { file: 'App.dmg', size: 2 } };
const phone = { version: '0.3.0', android: { file: 'quring-0.3.0.apk', size: 40 * 1024 * 1024 } };
const inApp = (version: string, waiting: string | null = null) => {
  (window as { quringNative?: unknown }).quringNative = {
    version,
    update: { byItself: true, onWaiting: (cb: (v: string | null) => void) => cb(waiting), restart() {}, unsent() {} },
  };
};
const noInstallers = () => {
  for (const name of ['Windows', 'macOS']) expect(screen.queryByText(name)).toBeNull();
  expect(screen.queryByTestId('desktop-notes')).toBeNull();
  expect(screen.queryByText('처음 설치할 때')).toBeNull();
  expect(screen.queryByText('아직 받을 수 있는 설치 파일이 없습니다')).toBeNull();
};

// Rule: SHL-C5
test.each([
  ['the newest version', '1.2.0', null, { version: '1.2.0', ...files }],
  ['a version above the released one', '1.10.0', null, { version: '1.9.0', ...files }],
  ['an older version that has received the new one', '1.0.3', '1.2.0', { version: '1.2.0', ...files }],
  ['a deployment with nothing released', '1.0.3', null, null],
  ['a release that carries neither installer', '1.0.3', null, { version: '1.2.0', windows: null, mac: null }],
])('inside the desktop app, %s leaves the installers out and keeps the phone app', async (_, version, waiting, desktop) => {
  answer = { desktop, phone };
  inApp(version, waiting);
  render(<DesktopApp />);
  noInstallers();
  expect(await screen.findByText('버전 0.3.0 · 40.0 MB')).toBeTruthy();
  noInstallers();
  expect(screen.getByText(`지금 이 앱은 ${version} 입니다`)).toBeTruthy();
  expect(screen.queryByTestId('desktop-update') !== null).toBe(waiting !== null);
});

// Rule: SHL-C5 — an app that cannot replace itself sends the person here for the installer.
test.each([['1.2.0', '1.10.0'], ['1.2.0-rc.1', '1.2.0']])('inside the desktop app %s, a newer %s it has not received can be installed by hand', async (here, released) => {
  answer = { desktop: { version: released, ...files } };
  inApp(here);
  render(<DesktopApp />);
  expect((await screen.findAllByRole('button', { name: '내려받기' })).length).toBe(2);
  expect(screen.getAllByText(`버전 ${released} · 0.0 MB`).length).toBe(2);
  expect(screen.getByText('처음 설치할 때')).toBeTruthy();
});

// Rule: SHL-A2
test('inside the desktop app the release page stays, the only way to a new version there', async () => {
  answer = { desktop: null, releasePage: 'https://github.com/acme/app/releases' };
  inApp('1.0.3');
  render(<DesktopApp />);
  expect(await screen.findByRole('link', { name: '릴리스 페이지 열기' })).toBeTruthy();
  expect(screen.getByText('처음 설치할 때')).toBeTruthy();
});

test('a failed read shows its reason where the list would be, not an empty list', async () => {
  answer = 500;
  render(<DesktopApp />);
  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.queryByText('내려받기')).toBeNull();
});

// Rule: SHL-C16
test('a version the app has received is offered above the downloads, and pressing it restarts the app', async () => {
  answer = { desktop: null };
  const restart = vi.fn();
  (window as { quringNative?: unknown }).quringNative = {
    version: '1.0.3',
    update: { byItself: true, onWaiting: (cb: (v: string | null) => void) => cb('1.1.0'), restart, unsent() {} },
  };
  render(<DesktopApp />);
  expect(await screen.findByText('새 버전 1.1.0 을 받아 두었습니다')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '업데이트하고 다시 시작' }));
  expect(restart).toHaveBeenCalledTimes(1);
});

// Rule: SHL-C16
test.each([[true, 1], [false, 0]])('the tip promising a restart by itself stands only where the app does it (%s)', async (byItself, tips) => {
  answer = { desktop: null };
  (window as { quringNative?: unknown }).quringNative = {
    version: '1.0.3',
    update: { byItself, onWaiting: (cb: (v: string | null) => void) => cb('1.1.0'), restart() {}, unsent() {} },
  };
  render(<DesktopApp />);
  await screen.findByText('새 버전 1.1.0 을 받아 두었습니다');
  expect(screen.getByTestId('desktop-update').querySelectorAll('.info-tip').length).toBe(tips);
});

// Rule: SHL-C16
test('what keeps the new version out now, and the update this version came in by, can be read', async () => {
  answer = { desktop: null };
  (window as { quringNative?: unknown }).quringNative = {
    version: '1.0.3',
    update: {
      byItself: true, restart() {}, unsent() {},
      onWaiting: (cb: (v: string | null, holds?: readonly string[]) => void) => cb('1.1.0', ['열린 터미널 1개', '보내지 않은 글']),
      updated: { version: '1.0.3', at: Date.now(), changes: ['새 화면이 생겼습니다.'] },
    },
  };
  render(<DesktopApp />);
  expect(await screen.findByText('지금 기다리는 까닭: 열린 터미널 1개, 보내지 않은 글')).toBeTruthy();
  expect(screen.getByText('1.0.3 버전으로 업데이트됐습니다')).toBeTruthy();
  expect(screen.getByText('새 화면이 생겼습니다.')).toBeTruthy();
});

// Rule: SHL-A2 — a deployment that names only a release page gets one link to it in place of the server's downloads.
test('a release page named instead of a source is one link that opens it in a new tab, with the first-open notes kept', async () => {
  answer = { desktop: null, releasePage: 'https://github.com/acme/app/releases' };
  render(<DesktopApp />);
  const link = await screen.findByRole('link', { name: '릴리스 페이지 열기' });
  expect(link.getAttribute('href')).toBe('https://github.com/acme/app/releases');
  expect(link.getAttribute('target')).toBe('_blank');
  expect(link.getAttribute('rel')).toContain('noopener');
  expect(screen.queryByText('내려받기')).toBeNull();
  expect(screen.queryByText('아직 올라온 버전이 없습니다')).toBeNull();
  expect(screen.getByText(/\[추가 정보\] → \[실행\]/)).toBeTruthy();
  expect(screen.getByText(/시스템 설정 › 개인정보 보호 및 보안/)).toBeTruthy();
  expect(document.body.textContent).not.toContain('앱이 스스로 받아');
  expect(screen.getAllByText(/새 버전도 릴리스 페이지에서 받아 설치합니다/).length).toBe(2);
});

test('with a release source the notes still say the app updates itself', async () => {
  answer = { desktop: null, releasePage: null };
  render(<DesktopApp />);
  await screen.findByText('아직 받을 수 있는 설치 파일이 없습니다');
  expect(screen.queryByRole('link', { name: '릴리스 페이지 열기' })).toBeNull();
  expect(screen.getByText(/\[실행\]을 누르세요\. 새 버전은 앱이 스스로 받아, 앱 창을 보고 있지 않을 때 다시 켜져 바뀝니다\./)).toBeTruthy();
});

// Rule: SHL-C2 — the installed app opens `/native`, and a plain click on a link to it swaps only the screen.
test('/native is a screen of the shell, in the rail\'s account row', async () => {
  answer = { desktop: null };
  expect(isScreenPath('/native')).toBe(true);
  expect(isScreenPath('/native/download/windows')).toBe(false);
  window.history.replaceState(null, '', '/native');
  render(<App />);
  expect(await screen.findByTestId('desktop-app')).toBeTruthy();
  expect(screen.getByTestId('open-desktop').getAttribute('aria-current')).toBe('page');
});

test('saves the installer through the signed-in request, under the name the list gave, and says when it failed', async () => {
  answer = { desktop: { version: '1.2.0', windows: { file: 'Setup-1.2.0.exe', size: 2 }, mac: null } };
  const saved: string[] = [];
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => undefined }));
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { saved.push(this.download); });
  render(<DesktopApp />);
  await waitFor(() => expect(screen.getAllByText('내려받기').length).toBe(1));

  screen.getByText('내려받기').click();
  await waitFor(() => expect(saved).toEqual(['Setup-1.2.0.exe']));

  downloadAnswer = new Response('{}', { status: 404 });
  await waitFor(() => expect(screen.getByText('내려받기').closest('button')!.hasAttribute('disabled')).toBe(false));
  screen.getByText('내려받기').click();
  await waitFor(() => expect(document.body.textContent).toContain('내려받지 못했습니다. 잠시 뒤 다시 시도하세요.'));
  click.mockRestore();
});
