/**
 * The message box growing and shrinking. The page is laid out at its new size at once and only what is seen moves there, on one spring:
 * the conversation leads, the box follows, and the words go up from beside the `+` to the top of the box.
 */

// Measured on the recording this motion follows (2026-12-30, 60fps): the spring, and how much later each part sets out, in seconds.
const OMEGA = 23;
const DAMPING = 0.9;
const BOX_AFTER = 0.008;
const WORDS_AFTER = 0.02;
const SECONDS = 0.4;
const STEPS = 48;

/** When the caret goes to the new line, in milliseconds — the words are seen to stand by then. */
export const CARET_AFTER = 260;

/** Told on the box when its size changed, before anything is painted (underComposer.ts). */
export const COMPOSER_RESIZED = 'quvi:composer-resized';

function spring(t: number): number {
  if (t <= 0) return 0;
  const swing = OMEGA * Math.sqrt(1 - DAMPING * DAMPING);
  return 1 - Math.exp(-DAMPING * OMEGA * t) * (Math.cos(swing * t) + (DAMPING * OMEGA / swing) * Math.sin(swing * t));
}

const frames = (draw: (t: number) => Keyframe): Keyframe[] =>
  Array.from({ length: STEPS + 1 }, (_, i) => draw(i === STEPS ? Infinity : (i / STEPS) * SECONDS));
const at = (t: number, after = 0) => (t === Infinity ? 1 : spring(t - after));
const TIMING = { duration: SECONDS * 1000, easing: 'linear' };

export interface Stood {
  box: DOMRect;
  words: DOMRect;
}

/** Where the box and its words are seen now, in the middle of a motion too. */
export const standing = (box: HTMLElement, words: HTMLElement): Stood => ({ box: box.getBoundingClientRect(), words: words.getBoundingClientRect() });

const running = new WeakMap<HTMLElement, Animation[]>();

export function stopMotion(box: HTMLElement): void {
  running.get(box)?.forEach((a) => a.cancel());
  running.delete(box);
}

/** Moves the box from where it stood to where it is laid out now. `line` is the height of one line of words. */
export function moveFrom(was: Stood, box: HTMLElement, words: HTMLElement, line: number): void {
  const now = standing(box, words);
  const grown = now.box.height - was.box.height;
  const lifted = was.box.bottom - now.box.bottom;
  const x = (was.words.left - was.box.left) - (now.words.left - now.box.left);
  const y = (was.words.top - was.box.top) - (now.words.top - now.box.top) + grown;
  const margin = parseFloat(getComputedStyle(box).marginTop) || 0;
  const animations = [
    box.animate(frames((t) => {
      const size = at(t, WORDS_AFTER);
      return {
        height: `${was.box.height + grown * size}px`,
        // What the box lacks in height it takes as margin — the page around it is laid out once.
        marginTop: `${margin + grown * (1 - size)}px`,
        transform: `translateY(${lifted * (1 - size) - grown * (at(t, BOX_AFTER) - size)}px)`,
      };
    }), TIMING),
    words.animate(frames((t) => {
      const left = 1 - at(t, WORDS_AFTER);
      // Lines below the first come out as the box opens, never over the buttons.
      const hidden = Math.max(0, Math.min(y * left, now.words.height - line));
      return { transform: `translate(${x * left}px, ${y * left}px)`, clipPath: `inset(0 0 ${hidden}px 0)` };
    }), TIMING),
  ];
  running.set(box, animations);
  animations[0].onfinish = () => running.delete(box);
}

const lists = new WeakMap<Element, { animation: Animation; from: number }>();

/** The conversation, moved up at once by `by`, is seen going there. */
export function carryList(content: Element, by: number): void {
  const before = lists.get(content);
  const left = before && before.animation.playState === 'running'
    ? before.from * (1 - spring(Number(before.animation.currentTime ?? 0) / 1000)) : 0;
  before?.animation.cancel();
  const from = by + left;
  lists.set(content, { from, animation: content.animate(frames((t) => ({ transform: `translateY(${from * (1 - at(t))}px)` })), TIMING) });
}
