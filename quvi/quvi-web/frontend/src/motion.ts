/** Whether this screen may move things — not for a person who asked for less motion, and not while nobody sees the page. */
export function moves(): boolean {
  return typeof window.matchMedia === 'function' && !window.matchMedia('(prefers-reduced-motion: reduce)').matches && !document.hidden;
}
