// The room the desktop app draws a view of its own in (서버's work space). It lies above the whole page, so what floats above every screen stands
// beside it: the voice's logo and the notices in the head row, the voice's panel on a strip at the bottom that the view leaves while the panel is
// there. The app's own asks keep off the same two places (quvi-desktop's core/panel.ts, HEAD and FOOT).

export interface Room { left: number; top: number; right: number; bottom: number }

let standing: HTMLElement | null = null;
let strip = 0;
const listeners = new Set<() => void>();
const tell = () => listeners.forEach((l) => l());

/** Called by the screen that leaves the room, while it stands. */
export function nativeViewStands(area: HTMLElement): () => void {
  standing = area;
  document.documentElement.toggleAttribute('data-native-view', true);
  tell();
  return () => {
    if (standing !== area) return;
    standing = null;
    document.documentElement.toggleAttribute('data-native-view', false);
    tell();
  };
}

export const standingNativeView = (): HTMLElement | null => standing;

/** The height at the bottom of the room that the page needs for itself, in px. */
export function needStrip(height: number): void {
  if (strip === height) return;
  strip = height;
  tell();
}

export const neededStrip = (): number => strip;

export function onNativeView(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

/** All the view could take: from under the head of `area` to the bottom of the window, as wide as the shell's body. */
export function roomOf(area: HTMLElement): Room {
  const column = (area.closest('.shl-body') ?? document.body).getBoundingClientRect();
  return { left: column.left, top: area.getBoundingClientRect().top, right: column.right, bottom: window.innerHeight };
}
