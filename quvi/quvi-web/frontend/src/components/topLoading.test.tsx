import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { beginTopLoading, resetTopLoading, useTopLoading, useTopLoadingState } from './topLoading';
import { TopLoadingBar } from './TopLoadingBar';

afterEach(() => {
  cleanup();
  resetTopLoading();
});

function Probe() {
  const { active, failed } = useTopLoadingState();
  return <TopLoadingBar active={active} failed={failed} />;
}

function Loader({ loading, failed = false }: { loading: boolean; failed?: boolean }) {
  useTopLoading(loading, failed);
  return null;
}

test('ref-counts overlapping requests and completes only when all finish', () => {
  render(<Probe />);
  expect(screen.queryByTestId('top-loading-bar')).toBeNull();

  let doneA!: (failed?: boolean) => void;
  let doneB!: (failed?: boolean) => void;
  act(() => {
    doneA = beginTopLoading();
    doneB = beginTopLoading();
  });
  expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('loading');

  // Finishing A (even twice) keeps bar loading while B is still active
  act(() => {
    doneA();
    doneA();
  });
  expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('loading');

  // Finishing B transitions bar to finishing
  act(() => { doneB(); });
  expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('finishing');
});

test('marks batch failed when any overlapping request fails', () => {
  render(<Probe />);

  let doneA!: (failed?: boolean) => void;
  let doneB!: (failed?: boolean) => void;
  act(() => {
    doneA = beginTopLoading();
    doneB = beginTopLoading();
  });

  act(() => { doneA(true); });
  expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('loading');

  act(() => { doneB(false); });
  expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('failed');
});

test('useTopLoading tracks component loading state and cleans up on unmount', () => {
  const { rerender } = render(
    <>
      <Probe />
      <Loader loading={false} />
    </>
  );
  // Cached / non-loading screen shows no bar
  expect(screen.queryByTestId('top-loading-bar')).toBeNull();

  rerender(
    <>
      <Probe />
      <Loader loading />
    </>
  );
  expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('loading');

  // Unmounting Loader while loading finishes the bar cleanly
  rerender(<Probe />);
  expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('finishing');
});
