import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AnnouncementBanner } from './AnnouncementBanner';

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

// Locks: a screen left open past the Announcement's end drops it by itself, and an already-ended one is never drawn.
test('the banner leaves when its expiry passes and is not drawn once expired', () => {
  const inAMinute = new Date(Date.now() + 60_000).toISOString();
  const { unmount } = render(<AnnouncementBanner message="Maintenance at 22:00" expiresAt={inAMinute} onDismiss={() => {}} />);
  expect(screen.getByRole('status').textContent).toBe('Maintenance at 22:00');

  act(() => { vi.advanceTimersByTime(60_000); });
  expect(screen.queryByRole('status')).toBeNull();
  unmount();

  render(<AnnouncementBanner message="Maintenance at 22:00" expiresAt={new Date(Date.now() - 1).toISOString()} onDismiss={() => {}} />);
  expect(screen.queryByRole('status')).toBeNull();
});
