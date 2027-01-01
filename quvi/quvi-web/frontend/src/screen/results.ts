import { useEffect, useRef, type RefObject } from 'react';
import { isClosedToAgents } from './closed';

// The pages in which results stand in the conversation. The voice reads those before the person, and marks their buttons.

export interface ResultPage { name: string; frame: HTMLIFrameElement }

/** So many at once are read, those nearest the bottom, where the newest stand. */
const MOST = 3;

const pages = new Set<() => ResultPage | null>();

/** `box` holds the frame for as long as the component stands. */
export function useResultPage(name: string, box: RefObject<HTMLElement | null>): void {
  const now = useRef(name);
  now.current = name;
  useEffect(() => {
    const page = () => {
      const frame = box.current?.querySelector('iframe');
      return frame ? { name: now.current, frame } : null;
    };
    pages.add(page);
    return () => { pages.delete(page); };
  }, [box]);
}

/** From the top down. `more`: so many others stand in the conversation, further up or down. */
export function resultPages(): { seen: ResultPage[]; more: number } {
  // Under a dialog the person works with that alone.
  if (document.querySelector('[aria-modal="true"]')) return { seen: [], more: 0 };
  const all = [...pages].flatMap((page) => page() ?? []).filter(({ frame }) => !isClosedToAgents(frame));
  const seen = all.map((page) => ({ page, at: page.frame.getBoundingClientRect() }))
    .filter(({ at }) => at.height > 0 && at.bottom > 0 && at.top < window.innerHeight).sort((a, b) => a.at.top - b.at.top).slice(-MOST).map(({ page }) => page);
  return { seen, more: all.length - seen.length };
}
