import type { KeyboardEvent } from 'react';

// A finger is the main pointer and nothing hovers: the keyboard is the one on the screen, which has no Shift+Enter to break a
// line with. A laptop with a touch screen, and a tablet with a mouse, hover.
const ON_SCREEN_KEYBOARD = '(hover: none) and (pointer: coarse)';

/** Ctrl/Cmd+Enter: what is written goes in now, not when the running answer is ready for it. */
export function entersNow(e: KeyboardEvent): boolean {
  return (e.ctrlKey || e.metaKey) && enterSends(e);
}

/**
 * Whether this key press sends what is written. keyCode 229: the macOS Korean IME's last syllable still composing — sending then
 * leaks it into the next message.
 */
export function enterSends(e: KeyboardEvent): boolean {
  if (e.key !== 'Enter' || e.shiftKey || e.altKey || e.nativeEvent.isComposing || e.keyCode === 229) return false;
  return !(typeof window.matchMedia === 'function' && window.matchMedia(ON_SCREEN_KEYBOARD).matches);
}
