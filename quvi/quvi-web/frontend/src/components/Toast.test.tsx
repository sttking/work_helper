import { act, fireEvent } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { onAlert, showAlert } from './Toast';

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => {
  act(() => { vi.runAllTimers(); });
  vi.useRealTimers();
});

const toasts = () => Array.from(document.querySelectorAll('.toast'));

// Locks: every toast leaves by itself after 6 seconds, whatever its type, and the close button removes it at once.
test('a toast removes itself after six seconds, an error too', () => {
  act(() => {
    showAlert('Saved.');
    showAlert('Could not save.', 'error');
  });
  expect(toasts().map((t) => t.getAttribute('role'))).toEqual(['alert', 'status']);

  act(() => { vi.advanceTimersByTime(5500); });
  expect(toasts()).toHaveLength(2);

  act(() => { vi.advanceTimersByTime(900); });
  expect(toasts()).toEqual([]);
});

test('the close button removes the toast without waiting', () => {
  act(() => { showAlert('Kept until closed', 'info', 0); });
  act(() => { fireEvent.click(document.querySelector('.toast__close')!); });
  act(() => { vi.advanceTimersByTime(300); });
  expect(toasts()).toEqual([]);
});

// Locks: toasts stand newest on top, at most three at once, and pressing one that points somewhere removes it at once.
test('the newest stands on top, a fourth pushes the oldest out, and a link toast leaves when pressed', () => {
  act(() => {
    ['one', 'two', 'three'].forEach((m) => showAlert(m, 'info', 0));
    showAlert('Ada mentioned you', 'info', 0, { href: '/session/c1' });
  });
  act(() => { vi.advanceTimersByTime(300); });
  expect(toasts().map((t) => t.textContent)).toEqual(['Ada mentioned you', 'three', 'two']);

  const link = document.querySelector<HTMLAnchorElement>('.toast__message[href]')!;
  expect(link.getAttribute('href')).toBe('/session/c1');
  const stay = (e: Event) => e.preventDefault(); // the shell swaps the screen here; jsdom cannot navigate
  document.addEventListener('click', stay);
  act(() => { fireEvent.click(link); });
  document.removeEventListener('click', stay);
  expect(toasts().map((t) => t.textContent)).toEqual(['three', 'two']);

  act(() => { document.querySelectorAll('.toast__close').forEach((b) => fireEvent.click(b)); });
});

// Locks: a toast with a button stays long enough to press it, the button does its work once and takes the toast along, and what
// showAlert returns takes the toast away.
test('a toast with a button stays twenty seconds, and the button works once', () => {
  const again = vi.fn();
  const told = () => showAlert('Voice was cut off', 'info', null, { detail: 'Turn it on again', action: { label: 'Turn on again', onPress: again } });
  const button = () => document.querySelector('.toast__action')!;

  act(() => { told(); });
  act(() => { vi.advanceTimersByTime(19_500); });
  expect(toasts()).toHaveLength(1);
  act(() => { vi.advanceTimersByTime(900); });
  expect(toasts()).toEqual([]);

  act(() => { told(); });
  act(() => { fireEvent.click(button()); });
  act(() => { fireEvent.click(button()); });
  expect(again).toHaveBeenCalledTimes(1);
  act(() => { vi.advanceTimersByTime(300); });
  expect(toasts()).toEqual([]);

  let away!: () => void;
  act(() => { away = told(); });
  act(() => { away(); });
  act(() => { vi.advanceTimersByTime(300); });
  expect(toasts()).toEqual([]);
});

// Locks: a notice that is no failure can still be read out at once, and a second window is told so with both of its lines.
test('an urgent notice of any type is an alert, and is told on in one text', () => {
  const told = vi.fn();
  const stop = onAlert(told);
  act(() => {
    showAlert('Voice was cut off', 'info', null, { detail: 'Turn it on again', urgent: true });
    showAlert('Saved.');
  });
  stop();
  expect(toasts().map((t) => t.getAttribute('role'))).toEqual(['status', 'alert']);
  expect(told.mock.calls).toEqual([['Voice was cut off. Turn it on again', 'info', true], ['Saved.', 'success', false]]);
});

// Locks: a toast whose page is already gone leaves quietly — its timer must not fail what runs after it.
test('a toast that outlives its page draws nothing', () => {
  act(() => { showAlert('Saved.'); });
  document.body.replaceChildren();
  vi.stubGlobal('document', undefined);
  try {
    expect(() => vi.advanceTimersByTime(6300)).not.toThrow();
  } finally {
    vi.unstubAllGlobals();
  }
});
