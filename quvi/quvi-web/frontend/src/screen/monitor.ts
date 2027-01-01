import { askPress } from './press';

// The page over the whole monitor. A browser does that on the person's press alone; the desktop app at once.

// An iPhone and some web views have no full screen for a page.
export const monitorOffered = (): boolean => document.fullscreenEnabled === true;
export const monitorCovered = (): boolean => document.fullscreenElement != null;

let onCover: (() => void) | null = null;
/** What the screen that stands changes with it, as an app does that then stands alone. */
export function coversWith(change: () => void): () => void {
  onCover = change;
  return () => { if (onCover === change) onCover = null; };
}

async function cover(): Promise<void> {
  // The whole document, not a part: a dialog, a notice or the voice's state outside the element shown would not be drawn.
  await document.documentElement.requestFullscreen();
  onCover?.();
}

/** `press`: it waits for theirs. */
export async function setMonitor(way: 'on' | 'off'): Promise<'press' | undefined> {
  if (way === 'off') {
    await document.exitFullscreen();
    return undefined;
  }
  try {
    await cover();
    return undefined;
  } catch {
    askPress('full_screen', () => cover().catch(() => undefined));
    return 'press';
  }
}
