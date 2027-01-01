import { useEffect, useLayoutEffect, useRef, type RefObject } from 'react';

const HAS_POPOVER = typeof HTMLElement !== 'undefined' && typeof HTMLElement.prototype.showPopover === 'function';

/** The `popover` of a list placed by `useOnTop`. Without it (an old browser) the list stands where its own CSS puts it. */
export const ON_TOP = HAS_POPOVER ? 'manual' as const : undefined;

const EDGE_PX = 8;

interface Placing {
  /** Line up with the anchor's left edge instead of its right one. */
  start?: boolean;
  /** Above the anchor when there is room, instead of below. */
  up?: boolean;
  gap?: number;
  /** As wide as the anchor. */
  fill?: boolean;
}

/** Beside the anchor and inside the window: the other way when only there is room, scrolling in itself when neither side has enough. */
function place(anchor: HTMLElement, list: HTMLElement, { start = false, up = false, gap = 4, fill = false }: Placing) {
  // Measured at its full height, which would lose how far it is scrolled.
  const { scrollTop } = list;
  list.style.maxHeight = '';
  list.style.overflowY = '';
  const at = anchor.getBoundingClientRect();
  if (fill) list.style.width = `${at.width}px`;
  const { width, height } = list.getBoundingClientRect();
  const above = at.top - gap - EDGE_PX;
  const below = window.innerHeight - at.bottom - gap - EDGE_PX;
  const goesUp = up ? height <= above || above >= below : height > below && above > below;
  const room = Math.max(goesUp ? above : below, 0);
  if (height > room) {
    list.style.maxHeight = `${room}px`;
    list.style.overflowY = 'auto';
  }
  list.scrollTop = scrollTop;
  const left = Math.min(start ? at.left : at.right - width, window.innerWidth - width - EDGE_PX);
  list.style.top = `${goesUp ? at.top - gap - Math.min(height, room) : at.bottom + gap}px`;
  list.style.left = `${Math.max(left, EDGE_PX)}px`;
}

function scrolledAway(anchor: HTMLElement, scrolled: EventTarget | null): boolean {
  const at = anchor.getBoundingClientRect();
  const box = scrolled instanceof Element ? scrolled.getBoundingClientRect() : { top: 0, bottom: window.innerHeight };
  const middle = at.top + at.height / 2;
  return middle < box.top || middle > box.bottom;
}

interface OnTop extends Placing {
  open: boolean;
  anchor: RefObject<HTMLElement | null>;
  /** Carries `popover={ON_TOP}`. */
  list: RefObject<HTMLElement | null>;
  /** The anchor was scrolled out of the box it stands in: close the list. */
  onAway: () => void;
}

/** Stands an open list over the whole screen, beside its anchor: no scroll box, fade or stacking order around the anchor cuts it. */
export function useOnTop(props: OnTop) {
  const latest = useRef(props);
  latest.current = props;
  const { open } = props;

  // After every render, not only on opening: what is around the anchor may have moved it.
  useLayoutEffect(() => {
    const { anchor, list: { current: list } } = latest.current;
    if (!HAS_POPOVER || !list || !anchor.current) return;
    if (!open) {
      if (list.matches(':popover-open')) list.hidePopover();
      return;
    }
    if (!list.matches(':popover-open')) list.showPopover();
    place(anchor.current, list, latest.current);
  });

  useEffect(() => {
    if (!HAS_POPOVER || !open) return;
    const follow = (ev: Event) => {
      const { anchor: { current: anchor }, list: { current: list }, onAway } = latest.current;
      if (!anchor || !list) return;
      if (ev.type === 'scroll') {
        if (!(ev.target as Node).contains(anchor)) return;
        if (scrolledAway(anchor, ev.target)) return onAway();
      }
      place(anchor, list, latest.current);
    };
    window.addEventListener('scroll', follow, true);
    window.addEventListener('resize', follow);
    return () => {
      window.removeEventListener('scroll', follow, true);
      window.removeEventListener('resize', follow);
    };
  }, [open]);
}
