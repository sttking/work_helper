// The line of cards that waits for the person on this screen, for what floats above every screen and must keep off it. Null while none stands.

let standing: HTMLElement | null = null;
const listeners = new Set<() => void>();

/** Called by the line of cards while it stands. */
export function dockStands(dock: HTMLElement): () => void {
  standing = dock;
  listeners.forEach((l) => l());
  return () => {
    if (standing !== dock) return;
    standing = null;
    listeners.forEach((l) => l());
  };
}

export const standingDock = (): HTMLElement | null => standing;

export function onDock(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}
