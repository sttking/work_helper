import type { Root } from 'react-dom/client';

const fading = new Set<() => void>();
const ends = new Set<() => void>();

/** Removes a dialog drawn outside the app's tree once it has faded. Its page can be gone first — a test file's is. */
export function takeDown(root: Root, host: HTMLElement, afterMs: number): void {
  const finish = () => {
    clearTimeout(timer);
    fading.delete(finish);
    if (typeof window === 'undefined') return;
    root.unmount();
    host.remove();
  };
  const timer = setTimeout(finish, afterMs);
  fading.add(finish);
}

/** `end` runs whenever {@link takeDownNow} does — for what draws outside the app's tree on timers of its own. */
export function endsWithPage(end: () => void): void {
  ends.add(end);
}

/** Takes down, without waiting, every dialog still fading and all else drawn outside the app's tree — for a page about to go away (`test-setup.ts`). */
export function takeDownNow(): void {
  [...fading, ...ends].forEach((finish) => finish());
}
