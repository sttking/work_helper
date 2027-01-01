import { useCallback, useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { moves } from '../../motion';
import { glideTo } from './glide';
import type { Place } from './return-place';

// web_quvi chat-js/chat/scroll-manager.js — at the bottom the list follows new content; scrolled up it stays put and the
// "scroll down" button shows. Only the person ends the following: a scroll that a change of height or this code caused says nothing about
// where they want to be, however far from the bottom it leaves the list.

const NEAR_BOTTOM_THRESHOLD_PX = 50;
// Rounding of the scroll position by the browser.
const SAME_PX = 2;
// A scroll this soon after the person's input, or after another such scroll, is theirs — a flick goes on long after the finger left.
const THEIRS_MS = 300;
// The first scroll after an input may be told of much later, on a page that is busy.
const FIRST_MS = 2000;
// How long the list keeps still after a wheel turned up or a key, for the scroll it makes to come. None comes when the wheel was over a
// box that scrolls by itself, and the following goes on.
const STILL_MS = 150;
// Between the top of the conversation and an answer that is kept in sight.
const ABOVE_ANSWER_PX = 16;
// Without an answer to keep, what grows on is followed at once after this, as at rest.
const MOST_MS = 1000;

const bottomOf = (el: HTMLElement) => Math.max(0, el.scrollHeight - el.clientHeight);
const nearBottom = (el: HTMLElement) => bottomOf(el) - el.scrollTop < NEAR_BOTTOM_THRESHOLD_PX;

export interface Answering {
  /** `data-row` of the answer whose beginning stays in sight while the rest of it comes; null follows to the bottom. */
  answer: string | null;
  /** The conversation has opened: what comes from here on is new, and gone down to smoothly. */
  live: boolean;
}

/**
 * @param at the message to stand at instead of the bottom, read on the first draw. It stays in its place, whatever loads around it or
 *   arrives below it, until the person scrolls — or, once the conversation is open, when it stands at the bottom anyway
 * @param answering omitted, the list follows to the bottom, at once
 */
export function useScrollFollow(area: RefObject<HTMLElement | null>, content: RefObject<HTMLElement | null>, hasMessages: boolean,
  at: Place | null = null, answering?: Answering) {
  // `top` is where the message came to stand — not always `at.y`, when the conversation ends too soon below it. `end`: that is the bottom.
  const held = useRef<(Place & { top?: number; end?: boolean }) | null>(at);
  const auto = useRef(at === null);
  // The answer the person went past the beginning of, by going to the bottom themselves.
  const passed = useRef<string | null>(null);
  // What the list looked like when it was last looked at — a scroll away from it with the same heights is nobody's but a person's.
  const seen = useRef({ top: 0, height: 0, view: 0 });
  const input = useRef({ at: -Infinity, unspent: false, pressing: false, stillUntil: -Infinity });
  const again = useRef<ReturnType<typeof setTimeout> | null>(null);
  // Stops the glide; null when none runs.
  const gliding = useRef<(() => void) | null>(null);
  const [shown, setShown] = useState(false);
  const messages = useRef(hasMessages);
  messages.current = hasMessages;
  const now = useRef(answering);
  now.current = answering;
  const live = useRef(false);
  // True once something new came at the end or was sent after opening; until then, late layout (work cards, images, fonts) snaps to the bottom.
  const fresh = useRef(false);

  const look = useCallback((el: HTMLElement) => {
    seen.current = { top: el.scrollTop, height: el.scrollHeight, view: el.clientHeight };
  }, []);

  /** Where the beginning of the answer stands at the top, or null when there is none to keep. */
  const beginning = useCallback((el: HTMLElement) => {
    const key = now.current?.answer ?? null;
    if (!live.current || key === null) return null;
    const row = [...el.querySelectorAll<HTMLElement>('[data-row]')].find((r) => r.dataset.row === key);
    if (!row) return null;
    const covered = parseFloat(getComputedStyle(el).scrollPaddingTop) || 0;
    return Math.max(0, el.scrollTop + row.getBoundingClientRect().top - el.getBoundingClientRect().top - covered - ABOVE_ANSWER_PX);
  }, []);

  const target = useCallback((el: HTMLElement) => {
    const from = passed.current !== null && passed.current === now.current?.answer ? null : beginning(el);
    return from === null ? bottomOf(el) : Math.min(from, bottomOf(el));
  }, [beginning]);

  /** Whoever stands further down than the beginning of the answer has gone past it, and is not taken back up. */
  const passIfBelow = useCallback((el: HTMLElement) => {
    const from = beginning(el);
    if (from !== null && el.scrollTop > from + SAME_PX) passed.current = now.current?.answer ?? null;
  }, [beginning]);

  const update = useCallback(() => {
    const el = area.current;
    const below = el !== null && bottomOf(el) - el.scrollTop > NEAR_BOTTOM_THRESHOLD_PX;
    setShown(below && messages.current && (!auto.current || bottomOf(el) - target(el) > NEAR_BOTTOM_THRESHOLD_PX));
  }, [area, target]);

  const heldTop = useCallback(() => {
    const el = area.current;
    const row = [...el?.querySelectorAll<HTMLElement>('[data-row]') ?? []].find((r) => r.dataset.row === held.current?.row);
    return el && row ? { el, row, top: row.getBoundingClientRect().top - el.getBoundingClientRect().top } : null;
  }, [area]);

  const hold = useCallback(() => {
    const stands = heldTop();
    if (!stands || !held.current) return;
    // A window made smaller meanwhile must not leave the message below its edge.
    const y = Math.min(held.current.y, Math.max(0, stands.el.clientHeight - stands.row.offsetHeight));
    stands.el.scrollTop += stands.top - y;
    held.current.top = heldTop()?.top;
    held.current.end = live.current && nearBottom(stands.el);
  }, [heldTop]);

  // Where the list stands now is not looked at here: a wheel or a finger moves it before the browser tells of either.
  const stopGlide = useCallback(() => {
    gliding.current?.();
    gliding.current = null;
  }, []);

  const glide = useCallback((el: HTMLElement) => {
    stopGlide();
    gliding.current = glideTo(el, () => target(el), now.current ? Infinity : MOST_MS, () => look(el), (arrived) => {
      gliding.current = null;
      if (arrived) el.scrollTop = target(el);
      else auto.current = nearBottom(el);
      look(el);
      update();
    });
  }, [look, stopGlide, target, update]);

  /** Finds the list where nobody left it: whose doing that is decides whether the following goes on. */
  const judge = useCallback((el: HTMLElement) => {
    const was = seen.current;
    const mine = input.current;
    const since = performance.now() - mine.at;
    const acts = mine.pressing || since < (mine.unspent ? FIRST_MS : THEIRS_MS);
    if (acts) {
      mine.at = performance.now();
      mine.unspent = false;
    }
    const near = nearBottom(el);
    if (near) auto.current = true;
    else if (acts || (el.scrollHeight === was.height && el.clientHeight === was.view)) auto.current = false;
    if (acts && near) passIfBelow(el);
    if (now.current) el.style.overflowAnchor = auto.current ? 'none' : '';
    look(el);
  }, [look, passIfBelow]);

  /** To where the following leads, unless the person is doing something with the list. */
  const go = useCallback((smooth: boolean) => {
    const el = area.current;
    if (!el || gliding.current) return;
    // Moved, and the scroll event is still to come.
    if (Math.abs(el.scrollTop - seen.current.top) > SAME_PX) judge(el);
    if (!auto.current || input.current.pressing || performance.now() < input.current.stillUntil) return;
    // The browser's own anchoring would move the list before the glide does.
    if (now.current) el.style.overflowAnchor = 'none';
    const to = target(el);
    if (smooth && live.current && moves() && to - el.scrollTop >= 1) return glide(el);
    if (Math.abs(to - el.scrollTop) >= 1) el.scrollTop = to;
    look(el);
  }, [area, glide, judge, look, target]);

  /** What came is followed — from a held place only when that was the bottom. */
  const come = useCallback((smooth: boolean) => {
    if (held.current?.end) {
      held.current = null;
      auto.current = true;
    }
    if (held.current) hold();
    else go(smooth);
    update();
  }, [go, hold, update]);

  useEffect(() => {
    const el = area.current;
    if (!el) return;
    const mine = input.current;
    const onScroll = () => {
      if (held.current) {
        const { top } = held.current;
        if (top === undefined || Math.abs((heldTop()?.top ?? top) - top) <= SAME_PX) return update();
        held.current = null;
        auto.current = nearBottom(el);
        look(el);
      }
      if (gliding.current) return;
      // Else it tells of where this code took the list, and by now the content may have grown on.
      if (Math.abs(el.scrollTop - seen.current.top) > SAME_PX) judge(el);
      update();
    };
    const acted = () => {
      mine.at = performance.now();
      mine.unspent = true;
    };
    const letGo = () => {
      if (held.current?.top === undefined) return;
      held.current = null;
      auto.current = nearBottom(el);
      update();
    };
    const still = () => {
      stopGlide();
      mine.stillUntil = performance.now() + STILL_MS;
      if (again.current) clearTimeout(again.current);
      again.current = setTimeout(() => {
        go(true);
        update();
      }, STILL_MS + 10);
    };
    const onWheel = (e: WheelEvent) => {
      acted();
      letGo();
      // Turned down it goes the way the list goes.
      if (e.deltaY < 0) still();
    };
    const onKey = () => {
      acted();
      letGo();
      still();
    };
    const onPress = () => {
      acted();
      mine.pressing = true;
      stopGlide();
      letGo();
    };
    const onRelease = () => {
      if (!mine.pressing) return;
      mine.pressing = false;
      mine.at = performance.now();
      go(true);
      update();
    };
    // The scroll bar takes the release for itself; the mouse then comes back with no button down.
    const onMove = (e: MouseEvent) => { if (mine.pressing && e.buttons === 0) onRelease(); };
    el.addEventListener('scroll', onScroll);
    el.addEventListener('wheel', onWheel, { passive: true });
    el.addEventListener('keydown', onKey);
    el.addEventListener('touchstart', onPress, { passive: true });
    el.addEventListener('mousedown', onPress);
    const ends = ['mouseup', 'dragend', 'touchend', 'touchcancel', 'blur'] as const;
    ends.forEach((n) => window.addEventListener(n, onRelease));
    window.addEventListener('mousemove', onMove, { passive: true });
    // Height that grows without an event (words typed out, charts, tables, late rendering) is followed too. The area itself gives way to
    // what stands above the message box, and the last line must not be seen going under it — that is followed at once.
    const observer = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver((changes) => {
      come(fresh.current && !changes.some((c) => c.target === el));
    });
    if (observer && content.current) observer.observe(content.current);
    // With its padding: a head that comes to stand over the list moves its lines by that alone.
    observer?.observe(el, { box: 'border-box' });
    return () => {
      el.removeEventListener('scroll', onScroll);
      el.removeEventListener('wheel', onWheel);
      el.removeEventListener('keydown', onKey);
      el.removeEventListener('touchstart', onPress);
      el.removeEventListener('mousedown', onPress);
      ends.forEach((n) => window.removeEventListener(n, onRelease));
      window.removeEventListener('mousemove', onMove);
      observer?.disconnect();
      if (again.current) clearTimeout(again.current);
      stopGlide();
    };
  }, [area, content, come, go, heldTop, judge, look, stopGlide, update]);

  // An answer that begins where the person already stands further down is not gone back up to.
  const answer = answering?.answer ?? null;
  useLayoutEffect(() => {
    if (area.current) passIfBelow(area.current);
  }, [answer, area, passIfBelow]);

  // After the draw that opened the conversation has been followed at once.
  const opened = answering?.live ?? false;
  useEffect(() => {
    live.current = opened;
    if (!opened) fresh.current = false;
    const el = area.current;
    if (!opened || !el) return;
    passIfBelow(el);
    if (held.current?.top !== undefined) held.current.end = nearBottom(el);
    update();
  }, [opened, area, passIfBelow, update]);

  /**
   * What is drawn changed — followed only while following.
   *
   * @param arrived something new stands at the end; false for older lines put above, which are not gone down for smoothly
   */
  const follow = useCallback((arrived = true) => {
    if (arrived && live.current) fresh.current = true;
    come(fresh.current);
  }, [come]);

  /** The person asked for the bottom — following resumes. */
  const toBottomNow = useCallback((smooth = true) => {
    const el = area.current;
    held.current = null;
    auto.current = true;
    passed.current = now.current?.answer ?? null;
    if (smooth && live.current) fresh.current = true;
    if (el) {
      stopGlide();
      if (smooth && moves()) glide(el);
      else {
        el.scrollTop = bottomOf(el);
        look(el);
      }
    }
    update();
  }, [area, glide, look, stopGlide, update]);

  /** The person sent a message, about to be drawn at the end — the list goes down to it smoothly, and following resumes. */
  const toSent = useCallback(() => toBottomNow(true), [toBottomNow]);

  return { shown, follow, toBottomNow, toSent };
}
