import { useCallback, useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { flushSync } from 'react-dom';

/** One drawn line of the conversation: its key, the turn it belongs to, and whether it costs as much as a bubble does. */
export interface Line {
  key: string;
  workflowId: string;
  light: boolean;
}

/** Bubbles drawn at first and added each time the person nears the top. A test that draws the screen makes the page small. */
export const PAGE = { bubbles: 60 };
// Older lines are drawn this far before the top comes into view, so scrolling up does not stop at each page.
const AHEAD_PX = 1500;

/** Where a page of lines ending before `end` starts — at the start of a turn, so a turn is never cut in two. */
export function pageStart(lines: readonly Line[], end: number, page = PAGE.bubbles): number {
  let at = end;
  for (let heavy = 0; at > 0 && heavy < page; at--) if (!lines[at - 1].light) heavy++;
  while (at > 0 && lines[at].workflowId !== '' && lines[at].workflowId === lines[at - 1].workflowId) at--;
  return at;
}

/**
 * Draws a long conversation from its latest lines: the index of the first line to draw. Older ones come a page at a time as the
 * person scrolls up, and all of them when the browser is about to search or print the page, which sees only what is drawn.
 *
 * @param more lines before the first one here are still to arrive — the top of `lines` is not the beginning
 * @param settled the past has arrived. Until then the start follows the end; after that it only moves up, so a line that was
 *   drawn stays
 * @param top an element standing above the first line
 * @param reach a line to draw from the start on, however old; -1 when there is none
 */
export function useRecentFirst(lines: readonly Line[], settled: boolean, area: RefObject<HTMLElement | null>,
  list: RefObject<HTMLElement | null>, top: RefObject<HTMLElement | null>, more = false,
  reach = -1): number {
  // The key of the first line drawn; '' is the very beginning. Null until the past has arrived.
  const [first, setFirst] = useState<string | null>(null);
  const reached = reach < 0 ? lines.length : pageStart(lines, reach + 1);
  const latest = Math.min(pageStart(lines, lines.length), reached);
  const pinned = first === null || first === '' ? -1 : lines.findIndex((l) => l.key === first);
  // A first line that is gone (taken back) leaves the latest page.
  const start = first === '' ? 0 : pinned >= 0 ? pinned : latest;

  useEffect(() => {
    if (settled && first === null && lines.length > 0) setFirst(latest === 0 && !more ? '' : lines[latest].key);
  }, [settled, first, lines, latest, more]);

  // The line to reach came after the first page was drawn.
  useLayoutEffect(() => {
    if (first !== null && reached < start) setFirst(reached === 0 && !more ? '' : lines[reached].key);
  }, [first, reached, start, more, lines]);

  // What stood first on the screen stays where it was when lines are put above it.
  const held = useRef<{ el: Element; y: number } | null>(null);
  const show = useCallback((from: string) => {
    const el = list.current?.firstElementChild;
    held.current = el ? { el, y: el.getBoundingClientRect().top } : null;
    setFirst(from);
  }, [list]);
  useLayoutEffect(() => {
    const was = held.current;
    held.current = null;
    if (was && area.current && was.el.isConnected) area.current.scrollTop += was.el.getBoundingClientRect().top - was.y;
  }, [first, area]);

  const older = start === 0 ? 0 : pageStart(lines, start);
  const olderKey = older === 0 && !more ? '' : lines[older]?.key ?? '';
  useEffect(() => {
    if (!settled || first === null || start === 0 || !top.current || typeof IntersectionObserver === 'undefined') return;
    // A new observer reports at once, so a page that did not fill the screen brings the next.
    const observer = new IntersectionObserver((seen) => {
      if (seen[seen.length - 1].isIntersecting) show(olderKey);
    }, { root: area.current, rootMargin: `${AHEAD_PX}px 0px 0px 0px` });
    observer.observe(top.current);
    return () => observer.disconnect();
  }, [settled, first, start, olderKey, area, top, show]);

  useEffect(() => {
    if (start === 0) return;
    // Before the browser acts on the key or the print — a later draw would be missed by the search already made.
    const all = () => flushSync(() => show(''));
    const onKey = (e: KeyboardEvent) => {
      const key = e.key.toLowerCase();
      if (key === 'f3' || ((e.ctrlKey || e.metaKey) && !e.altKey && (key === 'f' || key === 'g' || e.code === 'KeyF'))) all();
    };
    window.addEventListener('keydown', onKey, true);
    window.addEventListener('beforeprint', all);
    // The desktop app says so itself: its find is also asked for where no key of it reaches this page.
    window.addEventListener('quring:find', all);
    return () => {
      window.removeEventListener('keydown', onKey, true);
      window.removeEventListener('beforeprint', all);
      window.removeEventListener('quring:find', all);
    };
  }, [start === 0, show]);

  return start;
}
