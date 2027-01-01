import { useSyncExternalStore } from 'react';
import { leaveCopy, onWaitingCopy, waitingCopy } from './copies';

// What a browser lets a page do on the person's own press alone. The one that is asked for waits as a button (`PressBar`), and their Enter
// or click on it does it.

export type Pressed = 'full_screen' | 'window';
interface Wanted { what: Pressed; run: () => unknown }

let wanted: Wanted | null = null;
const listeners = new Set<() => void>();
function set(next: Wanted | null): void {
  if (wanted === next) return;
  wanted = next;
  listeners.forEach((l) => l());
}

export const leavePress = (): void => set(null);
export function askPress(what: Pressed, run: () => unknown): void {
  // The button for a copy stands in the same place: the last one asked for is there.
  leaveCopy();
  set({ what, run });
}
onWaitingCopy(() => { if (waitingCopy()) leavePress(); });
/** Called in the press itself: a moment later the browser no longer counts it. */
export function press(): void {
  const now = wanted;
  leavePress();
  now?.run();
}

const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
};
export const useWantedPress = (): Pressed | null => useSyncExternalStore(subscribe, () => wanted?.what ?? null);
