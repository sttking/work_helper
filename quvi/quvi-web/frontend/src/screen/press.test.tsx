// Purpose: invariant — asked in words, the page covers the monitor or another window opens at once where the app or the browser lets it; where a press is wanted
// nothing is told as done, and the one button that stands does it within the press.
// Rule: QAP-C42
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { navigate } from '../shell/router';
import { waitingCopy } from './copies';
import { act as does, shownNow } from './hands';
import { frameNow } from './frame';
import { PressBar } from './PressBar';

let covered: Element | null;
let gives: boolean;
let opened: ReturnType<typeof vi.fn>;
beforeEach(() => {
  [covered, gives] = [null, false];
  Object.defineProperty(document, 'fullscreenEnabled', { configurable: true, get: () => true });
  Object.defineProperty(document, 'fullscreenElement', { configurable: true, get: () => covered });
  document.documentElement.requestFullscreen = vi.fn(async () => { if (!gives) throw new TypeError('no press'); covered = document.documentElement; });
  document.exitFullscreen = vi.fn(async () => { covered = null; });
  opened = vi.fn(() => null);
  vi.stubGlobal('open', opened);
  window.history.replaceState(null, '', '/session/s1');
  render(<><main><a href="/audit-log">Audit log</a><button data-looks="keeps">Unfold</button></main><PressBar /></>);
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  delete (window as { quringNative?: unknown }).quringNative;
  for (const key of ['fullscreenEnabled', 'fullscreenElement']) Reflect.deleteProperty(document, key);
});
const full = (value: string) => does({ action: 'arrange', ref: 'full_screen', value });
const bar = () => screen.queryByTestId('press-bar');

it('covers the monitor on one press where the browser wants one, and leaves it without', async () => {
  expect(await full('on')).toMatchObject({ ok: false, reason: 'their-press', wants: 'full_screen' });
  expect(frameNow().full_screen).toBe('off');
  gives = true;
  fireEvent.click(bar()!.querySelector('button')!);
  await waitFor(() => expect(frameNow().full_screen).toBe('on'));
  expect(bar()).toBeNull();
  expect(await full('off')).toEqual({ ok: true });
  expect(await full('off')).toMatchObject({ ok: false, reason: 'there' });
});

it('covers it at once where no press is wanted', async () => {
  gives = true;
  expect(await full('on')).toEqual({ ok: true });
  expect(bar()).toBeNull();
});

it('opens this screen or a link in another window: by a press in a browser, at once in the desktop app', async () => {
  expect(await does({ action: 'new_window' })).toMatchObject({ ok: false, reason: 'their-press', wants: 'window' });
  expect(opened).not.toHaveBeenCalled();
  fireEvent.click(bar()!.querySelector('button')!);
  expect(opened).toHaveBeenLastCalledWith(`${window.location.origin}/session/s1`, '_blank', 'noopener');

  (window as { quringNative?: unknown }).quringNative = { platform: 'desktop' };
  const [link, button] = shownNow().items;
  expect(await does({ action: 'new_window', ref: link.ref })).toEqual({ ok: true });
  expect(opened).toHaveBeenLastCalledWith(`${window.location.origin}/audit-log`, '_blank', 'noopener');
  expect(await does({ action: 'new_window', ref: button.ref })).toMatchObject({ ok: false, reason: 'wrong-action' });
  expect(opened).toHaveBeenCalledTimes(2);
});

it('takes the button away with the screen it was asked on', async () => {
  await does({ action: 'new_window' });
  expect(bar()).not.toBeNull();
  navigate('/audit-log');
  await waitFor(() => expect(bar()).toBeNull());
});

it('leaves one button on the screen, the last one asked for', async () => {
  vi.stubGlobal('navigator', Object.assign(Object.create(window.navigator), { clipboard: { writeText: () => Promise.reject(new DOMException('no press')) } }));
  await does({ action: 'new_window' });
  expect(await does({ action: 'copy', ref: 'address' })).toMatchObject({ reason: 'press' });
  expect(bar()).toBeNull();
  await does({ action: 'new_window' });
  expect(waitingCopy()).toBeNull();
  expect(bar()).not.toBeNull();
});
