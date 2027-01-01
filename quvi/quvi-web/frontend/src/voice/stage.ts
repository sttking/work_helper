import type { Page } from './page';

// The app the person has before them, for the voice, which stands above every screen. Null on a screen that is no app.

let shown: Page | null = null;
const listeners = new Set<() => void>();

/** Called by the app's screen while the app is connected. */
export function showPage(page: Page): () => void {
  shown = page;
  listeners.forEach((l) => l());
  return () => {
    if (shown !== page) return;
    shown = null;
    listeners.forEach((l) => l());
  };
}

export const pageShown = (): Page | null => shown;

export function onPageShown(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}
