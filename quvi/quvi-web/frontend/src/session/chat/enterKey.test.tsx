import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { enterSends } from './enterKey';

// incident — 2026-12 (#12403): the line-break key of a phone's keyboard sent the message. Where the keyboard is on the screen,
// Enter breaks the line and only the button sends.
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const pointer = (finger: boolean) => vi.stubGlobal('matchMedia', (query: string) => ({ matches: finger && query.includes('pointer: coarse') }));

function press(init: object = {}) {
  let sent: boolean | undefined;
  render(<textarea aria-label="box" onKeyDown={(e) => { sent = enterSends(e); }} />);
  fireEvent.keyDown(screen.getByLabelText('box'), { key: 'Enter', ...init });
  return sent;
}

test('with a keyboard of its own, Enter sends', () => {
  pointer(false);
  expect(press()).toBe(true);
});

test('with the keyboard on the screen, Enter does not send', () => {
  pointer(true);
  expect(press()).toBe(false);
});

test.each([{ shiftKey: true }, { altKey: true }, { isComposing: true }, { keyCode: 229 }, { key: 'a' }])('%o never sends', (init) => {
  pointer(false);
  expect(press(init)).toBe(false);
});
