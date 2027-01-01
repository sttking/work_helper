import { useLayoutEffect, type RefObject } from 'react';
import { moves } from '../../motion';
import { carryList, COMPOSER_RESIZED } from './composerMotion';

/**
 * Tells the conversation how much of its foot is covered by what stands below the message area (`--chat-under`, layout.css), so
 * it can run behind it. `area` must be a child of `body`.
 */
export function useUnderComposer(body: RefObject<HTMLElement | null>, area: RefObject<HTMLElement | null>) {
  useLayoutEffect(() => {
    const el = body.current;
    const list = area.current;
    if (!el || !list || typeof ResizeObserver === 'undefined') return;
    let told = 0;
    let frame = 0;
    const tell = (smooth = false) => {
      const first = below().find((n) => n.offsetHeight > 0);
      // Measured from the first one's top: the area's own height already includes what it runs behind.
      const under = first ? Math.max(0, Math.floor(el.getBoundingClientRect().bottom - first.getBoundingClientRect().top)) : 0;
      if (under === told) return;
      // Where the list stood before this change: what came below has already taken its height from the area.
      const left = list.scrollHeight - list.scrollTop - list.clientHeight;
      const atBottom = left <= 2 || left - (under - told) <= 2;
      const by = under - told;
      told = under;
      el.style.setProperty('--chat-under', `${under}px`);
      // In the same frame, or the last words are seen going under the message box and coming back.
      if (!atBottom) return;
      list.scrollTop = list.scrollHeight;
      const content = list.firstElementChild;
      if (smooth && content && moves() && typeof content.animate === 'function') carryList(content, by);
    };
    const below = () => {
      const all = [...el.children] as HTMLElement[];
      return all.slice(all.indexOf(list) + 1);
    };
    // A frame later — setting it inside the callback resizes the area again and the browser reports a ResizeObserver loop.
    const soon = () => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => tell());
    };
    const sizes = new ResizeObserver(soon);
    const watch = () => {
      sizes.disconnect();
      sizes.observe(el);
      below().forEach((n) => sizes.observe(n));
    };
    const rows = new MutationObserver(() => { watch(); tell(); });
    rows.observe(el, { childList: true });
    // The message box tells of its own size before it is painted, so the conversation sets out with it and not a frame later.
    const resized = (e: Event) => tell((e as CustomEvent<{ smooth: boolean }>).detail.smooth);
    el.addEventListener(COMPOSER_RESIZED, resized);
    watch();
    tell();
    return () => {
      cancelAnimationFrame(frame);
      el.removeEventListener(COMPOSER_RESIZED, resized);
      sizes.disconnect();
      rows.disconnect();
      el.style.removeProperty('--chat-under');
    };
  }, [body, area]);
}
