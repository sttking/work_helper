import { useEffect, useRef, useState, type RefObject } from 'react';

function byKeyboard(rail: HTMLElement): boolean {
  const at = document.activeElement;
  if (at === null || !rail.contains(at)) return false;
  try {
    return at.matches(':focus-visible');
  } catch {
    return true;
  }
}

/**
 * How many messages to check the rail makes room for. While the person has the pointer on the rail, or the keyboard in it, the
 * number stays as it was, so that a message that comes or goes moves nothing they are about to press; it catches up when they leave.
 *
 * @param rows undefined until they are first read, which is never held back
 * @param busy the person is using the rail whatever the pointer does — a phone's panel lies open
 */
export function useKeptRows(rail: RefObject<HTMLElement | null>, rows: number | undefined, busy: boolean): number {
  const [over, setOver] = useState(false);
  const [keyed, setKeyed] = useState(false);
  const kept = useRef<number | undefined>(undefined);
  useEffect(() => {
    const el = rail.current;
    if (el === null) return;
    const enter = () => setOver(true);
    const leave = () => setOver(false);
    // The element that takes the focus is known only after the one before has lost it.
    const focus = () => queueMicrotask(() => setKeyed(byKeyboard(el)));
    el.addEventListener('pointerenter', enter);
    el.addEventListener('pointerleave', leave);
    el.addEventListener('focusin', focus);
    el.addEventListener('focusout', focus);
    return () => {
      el.removeEventListener('pointerenter', enter);
      el.removeEventListener('pointerleave', leave);
      el.removeEventListener('focusin', focus);
      el.removeEventListener('focusout', focus);
    };
  }, [rail]);
  if (kept.current === undefined || !(over || keyed || busy)) kept.current = rows;
  return kept.current ?? 0;
}
