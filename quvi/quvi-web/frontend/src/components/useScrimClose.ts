import { useRef } from 'react';
import type { MouseEvent } from 'react';

/**
 * Closes a window by a press that begins and ends on its scrim. Two others also end there and are not meant as one: a text selection
 * dragged out of the window, and the second press of the double click that opened it — the window just drawn covers the button.
 */
export function useScrimClose(close: () => void) {
  const pressedOnScrim = useRef(false);
  return {
    onMouseDown: (ev: MouseEvent) => { pressedOnScrim.current = ev.target === ev.currentTarget && ev.detail <= 1; },
    onClick: (ev: MouseEvent) => { if (ev.target === ev.currentTarget && pressedOnScrim.current) close(); },
  };
}
