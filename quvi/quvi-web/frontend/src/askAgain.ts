import { useEffect, useRef } from 'react';

export const ASK_AGAIN_MS = 5_000;

/**
 * Asks again by itself, a while after each read that did not give the whole. `unread` is a new object for every such read — the same
 * one would start no second wait — and null once the whole was read.
 */
export function useAskAgain(unread: object | null, ask: () => void): void {
  const now = useRef(ask);
  now.current = ask;
  useEffect(() => {
    if (unread === null) return;
    const timer = window.setTimeout(() => now.current(), ASK_AGAIN_MS);
    return () => window.clearTimeout(timer);
  }, [unread]);
}
