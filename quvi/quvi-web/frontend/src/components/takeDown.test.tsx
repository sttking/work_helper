import { act } from '@testing-library/react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { takeDown, takeDownNow } from './takeDown';

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

function drawn() {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const root = createRoot(host);
  act(() => root.render(<p>closing</p>));
  return { root, host };
}

// Locks: a closed dialog leaves the page once it has faded, and one whose page is already gone leaves quietly.
test('a closed dialog stays while it fades, then leaves the page', () => {
  const { root, host } = drawn();
  takeDown(root, host, 150);
  act(() => { vi.advanceTimersByTime(100); });
  expect(host.isConnected).toBe(true);
  act(() => { vi.advanceTimersByTime(100); });
  expect(host.isConnected).toBe(false);
});

test('a dialog that outlives its page fails nothing', () => {
  const { root, host } = drawn();
  takeDown(root, host, 150);
  vi.stubGlobal('window', undefined);
  expect(() => vi.advanceTimersByTime(200)).not.toThrow();
});

test('a page about to go takes down every fading dialog at once and leaves no timer behind', () => {
  const [a, b] = [drawn(), drawn()];
  takeDown(a.root, a.host, 150);
  takeDown(b.root, b.host, 150);
  act(() => takeDownNow());
  expect(a.host.isConnected).toBe(false);
  expect(b.host.isConnected).toBe(false);
  expect(vi.getTimerCount()).toBe(0);
});
