import { useEffect, useRef, useState } from 'react';
import { authFetch } from '../../auth/token';

// web_quvi chat-js/chat/starter-questions.js: one line every 3.5 s; the leaving line slides up and is put back below once
// its 0.5 s transition is over.
export const ROTATE_MS = 3500;
const LEAVE_MS = 500;

/** `redrawable` is always false here — nothing is drawn, and no screen offers a redraw. */
export interface StarterQuestionList {
  questions: { question: string }[];
  redrawable: boolean;
}

/**
 * The Starter Questions an empty conversation offers. Never fails: what cannot be read is no question, and the screen stands
 * with its heading and composer alone.
 */
export async function starterQuestions(): Promise<string[]> {
  try {
    const res = await authFetch('/api/starter-questions');
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return questionsOf((await res.json()) as Partial<StarterQuestionList>);
  } catch (e) {
    console.warn('Failed to load Starter Questions', e);
    return [];
  }
}

export function questionsOf(data: Partial<StarterQuestionList> | null | undefined): string[] {
  return (data?.questions ?? [])
    .map((item) => (item && item.question ? String(item.question).trim() : ''))
    .filter(Boolean);
}

/**
 * Which line shows, and which is leaving. A new list starts again from its first line. One line does not turn; a hidden
 * tab does not turn either, and goes on where it was when it shows again.
 */
export function useRotation(lines: string[]): { current: number; leaving: number | null } {
  const [current, setCurrent] = useState(0);
  const [leaving, setLeaving] = useState<number | null>(null);
  const at = useRef(0);

  useEffect(() => {
    at.current = 0;
    setCurrent(0);
    setLeaving(null);
    if (lines.length < 2) return;
    let timer: ReturnType<typeof setInterval> | null = null;
    const leaves = new Set<ReturnType<typeof setTimeout>>();
    const next = () => {
      const from = at.current;
      at.current = (from + 1) % lines.length;
      setCurrent(at.current);
      setLeaving(from);
      const done = setTimeout(() => {
        leaves.delete(done);
        setLeaving((l) => (l === from ? null : l));
      }, LEAVE_MS);
      leaves.add(done);
    };
    const stop = () => {
      if (timer) clearInterval(timer);
      timer = null;
    };
    const start = () => {
      stop();
      timer = setInterval(next, ROTATE_MS);
    };
    const onVisibility = () => (document.hidden ? stop() : start());
    if (!document.hidden) start();
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      stop();
      leaves.forEach(clearTimeout);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [lines]);

  return { current, leaving };
}
