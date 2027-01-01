// How big the letters and what is laid out by them stand, on this device. The root's font size carries it: windows, pointers and places are
// counted in the same pixels as before, which a zoom of the root would part from each other. Pages in frames have sizes of their own and are
// zoomed (tokens.css). Apart from the zoom of the browser, which no page can read or set.

export const SIZES = [80, 90, 100, 110, 125, 150] as const;
const NORMAL = 100;
const KEY = 'quvi.screenSize';
const listeners = new Set<() => void>();

const fits = (n: number) => Math.min(SIZES[SIZES.length - 1], Math.max(SIZES[0], Math.round(n)));

function kept(): number {
  try {
    const n = Number(window.localStorage.getItem(KEY));
    return n > 0 ? fits(n) : NORMAL;
  } catch {
    return NORMAL;
  }
}

let current = kept();

function draw(): void {
  const root = document.documentElement.style;
  if (current === NORMAL) {
    root.removeProperty('font-size');
    root.removeProperty('--screen-size');
  } else {
    root.fontSize = `${current}%`;
    root.setProperty('--screen-size', String(current / NORMAL));
  }
}
draw();

export const sizeNow = (): number => current;

export function onSize(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

function setSize(next: number): void {
  if (next === current) return;
  current = next;
  draw();
  try {
    if (next === NORMAL) window.localStorage.removeItem(KEY);
    else window.localStorage.setItem(KEY, String(next));
  } catch {
    // Kept until the page goes.
  }
  listeners.forEach((l) => l());
}

export type SizeDid = 'ok' | 'there' | 'at-end' | 'wrong-action';

/** @param asked `bigger`, `smaller`, `normal`, or a percentage, which is brought within what there is */
export function sizeByWords(asked: string): SizeDid {
  const percent = /^(\d{1,3})\s*%?$/.exec(asked);
  let next: number;
  if (asked === 'bigger') next = SIZES.find((s) => s > current) ?? current;
  else if (asked === 'smaller') next = [...SIZES].reverse().find((s) => s < current) ?? current;
  else if (asked === 'normal') next = NORMAL;
  else if (percent) next = fits(Number(percent[1]));
  else return 'wrong-action';
  if (next === current) return asked === 'normal' || (percent && Number(percent[1]) === current) ? 'there' : 'at-end';
  setSize(next);
  return 'ok';
}

/** How much bigger a frame draws its page than the page counts. */
export const zoomOf = (frame: HTMLElement): number => (frame.offsetWidth > 0 ? frame.getBoundingClientRect().width / frame.offsetWidth : 1);

// The browser's own key for the usual size, which it goes on to take as well.
window.addEventListener('keydown', (e) => { if ((e.ctrlKey || e.metaKey) && !e.shiftKey && !e.altKey && e.code === 'Digit0') setSize(NORMAL); });
