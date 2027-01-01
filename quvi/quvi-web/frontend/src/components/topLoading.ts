import { useEffect, useRef, useSyncExternalStore } from 'react';

export interface TopLoadingSnapshot {
  active: boolean;
  failed: boolean;
}

let activeCount = 0;
let batchFailed = false;
let snapshot: TopLoadingSnapshot = { active: false, failed: false };
const listeners = new Set<() => void>();

function emit(): void {
  const nextActive = activeCount > 0;
  const nextFailed = nextActive ? false : batchFailed;
  if (snapshot.active === nextActive && snapshot.failed === nextFailed) return;
  snapshot = { active: nextActive, failed: nextFailed };
  listeners.forEach((l) => l());
}

/**
 * Starts one tracked top-bar loading task and returns an idempotent `done(failed?)` callback.
 * Overlapping tasks share a ref-count so the bar completes only when all active tasks finish.
 */
export function beginTopLoading(): (failed?: boolean) => void {
  let finished = false;
  if (activeCount === 0) batchFailed = false;
  activeCount += 1;
  emit();
  return (failed = false) => {
    if (finished) return;
    finished = true;
    if (failed) batchFailed = true;
    activeCount = Math.max(0, activeCount - 1);
    emit();
  };
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

function getSnapshot(): TopLoadingSnapshot {
  return snapshot;
}

/** Subscribes to the global ref-counted top loading state. */
export function useTopLoadingState(): TopLoadingSnapshot {
  return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
}

/**
 * Ties a component's loading flag to the global top loading bar.
 * When `loading` is false (e.g. cached data), nothing is registered and no bar is shown.
 */
export function useTopLoading(loading: boolean, failed = false): void {
  const failedRef = useRef(failed);
  failedRef.current = failed;
  useEffect(() => {
    if (!loading) return;
    const done = beginTopLoading();
    return () => { done(failedRef.current); };
  }, [loading]);
}

/** Resets global state — for tests only. */
export function resetTopLoading(): void {
  activeCount = 0;
  batchFailed = false;
  snapshot = { active: false, failed: false };
  listeners.forEach((l) => l());
}
