import { useLayoutEffect, useRef, useState, useSyncExternalStore, type RefObject } from 'react';
import { needStrip, onNativeView, roomOf, standingNativeView } from '../desktop/nativeView';
import { onDock, standingDock } from '../session/dock';
import type { Place } from './place';

// Keeps the voice's logo and panel off the cards that wait for the person, and off a view that the desktop app draws above the page.

export interface Box { left: number; top: number; right: number; bottom: number }

/** Where the panel stands instead of at the logo. One edge holds, so that it grows away from the card. */
export interface PanelSpot { left: number; width: number; top?: number; bottom?: number; maxHeight: number; room: 'full' | 'tight' | 'low' }

export interface Clear { /** How far above its own place the logo stands. */ lift: number; panel: PanelSpot | null; /** The room for the panel at the logo, where that is less than it may take. */ height?: number; /** Where the logo stands instead, its upper left corner. */ at?: Place }

const EDGE = 8;
const GAP = 10;
const PANEL_WIDTH = 380;
const PANEL_EDGE = 12;
/** The panel with everything written in it and one line of what the person said. Taken for its height before it has it, so that it does not move while somebody speaks. */
const FULL = 180;
/** The same with as many lines of it as are shown at once, in the largest type. */
const WHOLE = 360;
/** The panel with one line of what is said. */
const TIGHT = 116;

const meets = (a: Box, b: Box) => a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;

/**
 * @param logo the logo at its own place, or where the person put it
 * @param placed whether the person put it there: it stays then, and only the panel gives way
 */
export function clearOf(card: Box, logo: Box, placed: boolean, view: { width: number; height: number }): Clear {
  const size = logo.bottom - logo.top;
  const covers = !placed && meets(logo, card);
  const lift = covers ? logo.bottom - Math.max(EDGE + size, card.top - GAP) : 0;
  const at = { ...logo, top: logo.top - lift, bottom: logo.bottom - lift };

  const width = Math.min(PANEL_WIDTH, view.width - 2 * PANEL_EDGE);
  const wanted = placed && logo.left < view.width / 2 ? logo.left : logo.right - width;
  const left = Math.max(PANEL_EDGE, Math.min(wanted, view.width - PANEL_EDGE - width));
  const under = placed && logo.top < view.height / 2;
  const usual = under ? { left, right: left + width, top: at.bottom + GAP, bottom: at.bottom + GAP + FULL }
    : { left, right: left + width, top: at.top - GAP - FULL, bottom: at.top - GAP };
  if (!meets(usual, card) && usual.top >= 0 && usual.bottom <= view.height) {
    const inLine = card.left < usual.right && usual.left < card.right;
    const height = under ? (inLine && card.top >= usual.bottom ? card.top - GAP : view.height - EDGE) - usual.top
      : usual.bottom - (inLine && card.bottom <= usual.top ? card.bottom + GAP : EDGE);
    return { lift, panel: null, ...(height < WHOLE ? { height } : {}) };
  }

  const spots: PanelSpot[] = [];
  const add = (x: number, w: number, top: number, bottom: number, above: boolean) => {
    const maxHeight = bottom - top;
    spots.push({ left: x, width: w, ...(above ? { bottom: view.height - bottom } : { top }), maxHeight, room: maxHeight >= FULL ? 'full' : maxHeight >= TIGHT ? 'tight' : 'low' });
  };
  const atRight = at.left + size / 2 > view.width / 2;
  const besideWidth = Math.min(width, atRight ? at.left - GAP - PANEL_EDGE : view.width - PANEL_EDGE - at.right - GAP);
  for (const above of [true, false]) {
    const top = above ? EDGE : card.bottom + GAP;
    const bottom = above ? card.top - GAP : view.height - EDGE;
    if (!meets(at, { left, right: left + width, top, bottom })) add(left, width, top, bottom, above);
    else {
      if (above) add(left, width, top, at.top - GAP, above);
      else add(left, width, at.bottom + GAP, bottom, above);
      add(atRight ? at.left - GAP - besideWidth : at.right + GAP, besideWidth, top, bottom, above);
    }
  }
  const panel = spots.find((s) => s.room === 'full') ?? spots.find((s) => s.room === 'tight')
    ?? spots.reduce((a, b) => (b.maxHeight > a.maxHeight ? b : a));
  return { lift, panel };
}

const LOGO = 56;
const LOGO_RIGHT = 20;
/** The head row that the app's asks leave free (quvi-desktop's core/panel.ts, HEAD). */
const HEAD = 62;
/** What the app's view leaves at the bottom for the panel with everything in it. */
export const STRIP = FULL + 2 * PANEL_EDGE;

/** Beside a view of the app that takes `room`: the logo in the head row, unless the person put it off the room, and the panel on the strip under the view. */
export function clearOfView(room: Box, place: Place | null, view: { width: number }): Clear {
  const width = Math.min(PANEL_WIDTH, view.width - 2 * PANEL_EDGE);
  const panel: PanelSpot = { left: view.width - PANEL_EDGE - width, width, bottom: PANEL_EDGE, maxHeight: FULL, room: 'full' };
  const stays = place !== null && !meets({ left: place.x, top: place.y, right: place.x + LOGO, bottom: place.y + LOGO }, room);
  return { lift: 0, panel, ...(stays ? {} : { at: { x: view.width - LOGO_RIGHT - LOGO, y: (HEAD - LOGO) / 2 } }) };
}

const NOWHERE: Clear = { lift: 0, panel: null };

/** Where the voice stands now, measured again whenever the cards or what is around them change. */
export function useClear(root: RefObject<HTMLElement | null>, place: Place | null, there: boolean, hasPanel: boolean): Clear {
  const area = useSyncExternalStore(onNativeView, standingNativeView);
  const dock = useSyncExternalStore(onDock, standingDock);
  const [clear, setClear] = useState(NOWHERE);
  const lifted = useRef(0);
  lifted.current = clear.lift;
  useLayoutEffect(() => {
    if (!area || !there || !hasPanel) return undefined;
    needStrip(STRIP);
    return () => needStrip(0);
  }, [area, there, hasPanel]);
  useLayoutEffect(() => {
    if (area && there) {
      const measure = () => {
        const next = clearOfView(roomOf(area), place, { width: window.innerWidth });
        setClear((was) => (JSON.stringify(was) === JSON.stringify(next) ? was : next));
      };
      measure();
      window.addEventListener('resize', measure);
      return () => window.removeEventListener('resize', measure);
    }
    if (!dock || !there) {
      setClear(NOWHERE);
      return undefined;
    }
    const measure = () => {
      const card = dock.getBoundingClientRect();
      const logo = root.current?.getBoundingClientRect();
      if (!logo) return;
      const own = { left: logo.left, right: logo.right, top: logo.top + lifted.current, bottom: logo.bottom + lifted.current };
      // A line of cards that is not drawn covers nothing.
      const next = card.height === 0 ? NOWHERE : clearOf(card, own, place !== null, { width: window.innerWidth, height: window.innerHeight });
      setClear((was) => (JSON.stringify(was) === JSON.stringify(next) ? was : next));
    };
    measure();
    window.addEventListener('resize', measure);
    // What stands beside the cards moves them without changing their size.
    const sizes = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(measure);
    for (const el of [dock, dock.parentElement, ...(dock.parentElement?.children ?? [])]) if (el) sizes?.observe(el);
    return () => {
      window.removeEventListener('resize', measure);
      sizes?.disconnect();
    };
  }, [area, dock, place, there, root]);
  return clear;
}
