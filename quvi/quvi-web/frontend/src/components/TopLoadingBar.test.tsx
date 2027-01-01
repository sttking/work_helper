import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { TopLoadingBar } from './TopLoadingBar';

afterEach(() => {
  cleanup();
});

test('renders nothing when idle', () => {
  render(<TopLoadingBar active={false} />);
  expect(screen.queryByTestId('top-loading-bar')).toBeNull();
});

test('shows loading bar while active, then fills and fades out on completion', () => {
  vi.useFakeTimers();
  try {
    const { rerender } = render(<TopLoadingBar active />);
    const bar = screen.getByTestId('top-loading-bar');
    expect(bar.getAttribute('data-state')).toBe('loading');
    expect(bar.getAttribute('aria-busy')).toBe('true');

    rerender(<TopLoadingBar active={false} />);
    expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('finishing');

    act(() => { vi.advanceTimersByTime(180); });
    expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('fading');

    act(() => { vi.advanceTimersByTime(220); });
    expect(screen.queryByTestId('top-loading-bar')).toBeNull();
  } finally {
    vi.useRealTimers();
  }
});

test('transitions through failed state and disappears without freezing on error', () => {
  vi.useFakeTimers();
  try {
    const { rerender } = render(<TopLoadingBar active />);
    expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('loading');

    rerender(<TopLoadingBar active={false} failed />);
    expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('failed');

    act(() => { vi.advanceTimersByTime(260); });
    expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('fading');

    act(() => { vi.advanceTimersByTime(220); });
    expect(screen.queryByTestId('top-loading-bar')).toBeNull();
  } finally {
    vi.useRealTimers();
  }
});
