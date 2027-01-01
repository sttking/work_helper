// invariant: a "3 minutes ago" beside a message moves on by itself — the row it stands in is not redrawn by what happens elsewhere.
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { setTimePrefs } from '../time';
import { SaidAt } from './Said';

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h' });
});

test('a relative time moves on without its row being redrawn, and stops asking once it is gone', () => {
  vi.useFakeTimers();
  setTimePrefs({ timeDisplay: 'relative', clock: '24h' });
  const { unmount } = render(<SaidAt at={Date.now() - 60_000} />);
  expect(screen.getByText('1 minute ago')).toBeTruthy();
  act(() => { vi.advanceTimersByTime(120_000); });
  expect(screen.getByText('3 minutes ago')).toBeTruthy();
  unmount();
  expect(vi.getTimerCount()).toBe(0);
});
