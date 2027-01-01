import { act, cleanup, createEvent, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AppScreen } from '../AppScreen';
import { navigate, usePath } from '../shell/router';
import { Waits } from '../shell/waits';
import { appViewOf, withAppView } from './appView';

// invariant — an app may be shown alone, filling the browser window or the whole monitor, and there is always a way back that needs
// no keyboard; the change of view loads the app's document no second time; a full screen asked by an address waits for the person's
// press, and one the browser does not give leaves the app filling the window; leaving the app's screen gives the monitor back.
// Rule: QAP-C23

const app = { id: 'sales', name: 'Sales', icon: 'chart', rail: 'main', bundleHash: 'a'.repeat(64) };
let monitor: Element | null;
let gives: boolean;

function setMonitor(el: Element | null) {
  monitor = el;
  document.dispatchEvent(new Event('fullscreenchange'));
}

function Screen({ waits = 0 }: { waits?: number }) {
  const path = usePath();
  return <Waits.Provider value={waits}>{path === '/app/sales' ? <AppScreen app={app} appsOrigin="" /> : <p>elsewhere</p>}</Waits.Provider>;
}

const view = () => document.querySelector('.app-screen')?.getAttribute('data-view');
const frame = () => document.querySelector('iframe');
const settle = () => act(async () => { await Promise.resolve(); await Promise.resolve(); });

function choose(name: string) {
  fireEvent.click(screen.getByRole('button', { name: 'View' }));
  fireEvent.click(screen.getByTestId(name));
}

beforeEach(() => {
  monitor = null;
  gives = true;
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  Object.defineProperty(document, 'fullscreenEnabled', { configurable: true, get: () => true });
  Object.defineProperty(document, 'fullscreenElement', { configurable: true, get: () => monitor });
  document.documentElement.requestFullscreen = vi.fn(async () => {
    if (!gives) throw new TypeError('Permissions check failed');
    setMonitor(document.documentElement);
  });
  document.exitFullscreen = vi.fn(async () => setMonitor(null));
  window.history.replaceState(null, '', '/app/sales#/q1');
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

test('an address says the view, and anything else is the view as before', () => {
  expect(withAppView('/app/sales', 'normal')).toBe('/app/sales');
  expect(withAppView('/app/sales', 'fullscreen')).toBe('/app/sales?view=fullscreen');
  expect([undefined, 'kiosk', 'fill'].map(appViewOf)).toEqual(['normal', 'normal', 'fill']);
});

test('the app fills the window and comes back by the button and by Esc, in the same document and at the same place in it', () => {
  render(<Screen />);
  const before = frame();
  const src = before!.getAttribute('src');

  choose('app-view-fill');
  expect(view()).toBe('fill');
  expect(`${window.location.search}${window.location.hash}`).toBe('?view=fill#/q1');
  fireEvent.click(screen.getByTestId('app-view-leave'));
  expect(view()).toBe('normal');
  expect(`${window.location.search}${window.location.hash}`).toBe('#/q1');

  choose('app-view-fill');
  fireEvent.keyDown(document.body, { key: 'Escape' });
  expect(view()).toBe('normal');
  expect(frame()).toBe(before);
  expect(frame()!.getAttribute('src')).toBe(src);
  expect(document.documentElement.requestFullscreen).not.toHaveBeenCalled();
});

// incident — 2026-12-29: chosen with the mouse, the menu went away under it, the browser told of no leaving, and the controls stayed over the app.
test('the controls fold again when the menu that opened the view went away under the mouse', () => {
  vi.useFakeTimers();
  try {
    render(<Screen />);
    const mouseOver = (el: Element) => {
      // jsdom drops the pointer's type.
      const over = createEvent.pointerOver(el);
      Object.defineProperty(over, 'pointerType', { value: 'mouse' });
      fireEvent(el, over);
    };
    fireEvent.click(screen.getByRole('button', { name: 'View' }));
    mouseOver(screen.getByTestId('app-view-fill'));
    fireEvent.click(screen.getByTestId('app-view-fill'));
    const handle = () => screen.getByTestId('app-view-handle').getAttribute('aria-expanded');
    act(() => { vi.advanceTimersByTime(5000); });
    expect(handle()).toBe('true');

    mouseOver(frame()!);
    expect(handle()).toBe('false');
    mouseOver(screen.getByTestId('app-view-handle'));
    expect(handle()).toBe('true');
  } finally {
    vi.useRealTimers();
  }
});

test('the full screen covers the document, not the frame, and the browser\'s own way out returns to where it was opened', async () => {
  render(<Screen />);
  choose('app-view-fullscreen');
  await settle();
  expect(monitor).toBe(document.documentElement);
  expect(view()).toBe('fullscreen');

  act(() => setMonitor(null));
  expect(view()).toBe('normal');

  choose('app-view-fill');
  fireEvent.click(screen.getByTestId('app-view-monitor'));
  await settle();
  expect(view()).toBe('fullscreen');
  act(() => setMonitor(null));
  expect(view()).toBe('fill');
});

test('an address asking for the full screen fills the window until the person presses, and a press on the controls is not that press', async () => {
  window.history.replaceState(null, '', '/app/sales?view=fullscreen');
  render(<Screen />);
  expect(view()).toBe('fill');
  expect(document.documentElement.requestFullscreen).not.toHaveBeenCalled();

  fireEvent.click(screen.getByTestId('app-view-handle'));
  expect(document.documentElement.requestFullscreen).not.toHaveBeenCalled();
  fireEvent.click(document.body);
  await settle();
  expect(view()).toBe('fullscreen');
});

test('a full screen the browser refuses leaves the app filling the window, and is not asked for again', async () => {
  gives = false;
  window.history.replaceState(null, '', '/app/sales?view=fullscreen');
  render(<Screen />);
  fireEvent.click(document.body);
  await settle();
  expect(view()).toBe('fill');
  fireEvent.click(document.body);
  expect(document.documentElement.requestFullscreen).toHaveBeenCalledTimes(1);
});

test('where a page can have no full screen, only filling the window is offered', () => {
  Object.defineProperty(document, 'fullscreenEnabled', { configurable: true, get: () => false });
  window.history.replaceState(null, '', '/app/sales?view=fullscreen');
  render(<Screen />);
  expect(view()).toBe('fill');
  expect(screen.queryByTestId('app-view-monitor')).toBeNull();
  fireEvent.click(document.body);
  expect(document.documentElement.requestFullscreen).not.toHaveBeenCalled();
  fireEvent.click(screen.getByTestId('app-view-leave'));
  expect(view()).toBe('normal');
});

test('going to another screen gives the monitor back', async () => {
  render(<Screen />);
  choose('app-view-fullscreen');
  await settle();
  act(() => navigate('/messages'));
  await waitFor(() => expect(monitor).toBeNull());
  expect(screen.getByText('elsewhere')).toBeTruthy();
});

test('what waits for the person is told while the sidebar is away, and pressing it brings the sidebar back', () => {
  window.history.replaceState(null, '', '/app/sales?view=fill');
  render(<Screen waits={2} />);
  const told = screen.getByTestId('app-view-waits');
  expect(told.textContent).toContain('2');
  fireEvent.click(told);
  expect(view()).toBe('normal');
  expect(screen.queryByTestId('app-view-waits')).toBeNull();
});
