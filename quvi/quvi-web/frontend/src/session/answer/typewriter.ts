import { useEffect, useRef, useState } from 'react';

// web_quvi chat-js/chat/stream-handler.js — the streamed text is typed out frame by frame instead of landing in chunks.

const BASE_INTERVAL_MS = 15;
// Counted by elapsed time alone, 60fps gives 1–3 characters a frame (about 200 a second) and a faster stream stays behind
// until the end. Taking 1/CATCH_UP_FRAMES of the backlog as well keeps it near CATCH_UP_FRAMES frames' worth of the stream.
const CATCH_UP_FRAMES = 20;

/** How many characters of `queue` to type now, `elapsedMs` after the last typing; 0 waits for the next frame. */
export function typewriterTake(queue: string, elapsedMs: number): number {
  const length = queue.length;
  let interval = BASE_INTERVAL_MS;
  if (length > 100) interval = 5;
  else if (length > 50) interval = 8;
  if (length === 0 || elapsedMs < interval) return 0;
  let take = Math.min(length, Math.max(1, Math.floor(elapsedMs / interval), Math.ceil(length / CATCH_UP_FRAMES)));
  // Cutting between a surrogate pair paints a broken character for a frame.
  if (take < length && isHighSurrogate(queue.charCodeAt(take - 1))) take++;
  return take;
}

function isHighSurrogate(code: number): boolean {
  return code >= 0xd800 && code <= 0xdbff;
}

/**
 * The part of `text` to show. While `live`, text that grows at its end is typed out; text that is already there on the first
 * render shows at once (a conversation opened mid-answer does not retype what was streamed before), and a settled answer or
 * a text that changed rather than grew shows whole.
 */
export function useTypewriter(text: string, live: boolean): string {
  const [shown, setShown] = useState(text);
  const shownRef = useRef(text);
  const target = useRef(text);
  const frame = useRef<number | null>(null);
  const last = useRef(0);
  target.current = text;

  const show = (next: string) => {
    shownRef.current = next;
    setShown(next);
  };

  useEffect(() => {
    if (!live || !text.startsWith(shownRef.current)) {
      if (frame.current !== null) cancelAnimationFrame(frame.current);
      frame.current = null;
      if (shownRef.current !== text) show(text);
      return;
    }
    if (frame.current !== null || shownRef.current.length === text.length) return;
    last.current = performance.now();
    const loop = () => {
      const now = performance.now();
      const queue = target.current.slice(shownRef.current.length);
      const take = typewriterTake(queue, now - last.current);
      if (take > 0) {
        show(shownRef.current + queue.slice(0, take));
        last.current = now;
      }
      frame.current = queue.length > take ? requestAnimationFrame(loop) : null;
    };
    frame.current = requestAnimationFrame(loop);
  }, [text, live]);

  useEffect(() => () => {
    if (frame.current !== null) cancelAnimationFrame(frame.current);
    frame.current = null;
  }, []);

  return shown;
}
