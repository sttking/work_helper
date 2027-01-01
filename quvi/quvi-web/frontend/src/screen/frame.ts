import { useEffect, useRef } from 'react';
import { saveSettings } from '../settings/api';
import { getTheme, getThemeId, setTheme } from '../theme';
import { monitorCovered, monitorOffered, setMonitor } from './monitor';
import { sizeByWords, sizeNow } from './size';

// The parts of the frame around a screen that stand in one of two ways and can be put back, worked on the person's words in place of their
// press on the button for it. Each part says itself how it stands and how it is changed, for as long as it is drawn.

export const PARTS = {
  work_pane: ['open', 'closed'],
  sidebar: ['open', 'closed'],
  canvas_size: ['wide', 'normal'],
  app_view: ['fill', 'normal'],
  full_screen: ['on', 'off'],
  theme: ['dark', 'light'],
  captions: ['on', 'off'],
  small_window: ['on', 'off'],
} as const satisfies Record<string, readonly [string, string]>;
export type Part = keyof typeof PARTS;
export type Way<P extends Part> = (typeof PARTS)[P][number];

/** The part that stands in more ways than two: `bigger`, `smaller`, `normal` or a percentage. */
const SIZE = 'size';

/** The other way than the one it stands in. */
export const OTHER = 'other';
/** Written on nothing the person works on, so a dialog does not hold them. */
const OVER_DIALOGS: readonly string[] = ['theme', 'captions', 'small_window'];

interface Held { now: () => string; to: (way: string) => unknown }
/** `not-here`: the screen they are on has no such part. `press`: the browser does it on their own press, and the button for it stands. */
export type FrameDid = 'ok' | 'there' | 'stayed' | 'held' | 'not-here' | 'wrong-action' | 'failed' | 'at-end' | 'press';

/** Rejects when it could not be kept; the screen then stands as before. The account keeps it for every device. */
export async function pickTheme(next: Way<'theme'>): Promise<void> {
  const before = getThemeId();
  setTheme(next);
  try {
    await saveSettings({ theme: next });
  } catch (e) {
    setTheme(before);
    throw e;
  }
}

const held = new Map<string, Held>([['theme', { now: getTheme, to: (way) => pickTheme(way as Way<'theme'>) }],
  ['full_screen', { now: () => (monitorCovered() ? 'on' : 'off'), to: (way) => setMonitor(way as Way<'full_screen'>) }]]);

/** `way`: how it stands as last drawn; null while it is not there. */
export function useFramePart<P extends Part>(part: P, way: Way<P> | null, to: (way: Way<P>) => void): void {
  const drawn = useRef({ way, to });
  drawn.current = { way, to };
  const here = way !== null;
  useEffect(() => {
    if (!here) return undefined;
    const one: Held = { now: () => drawn.current.way ?? '', to: (next) => drawn.current.to(next as Way<P>) };
    held.set(part, one);
    return () => { if (held.get(part) === one) held.delete(part); };
  }, [part, here]);
}

/** The part, where it is on the screen. An app that fills the window hides the sidebar, which stays drawn under it. */
function hereNow(part: string): Held | undefined {
  if (part === 'full_screen' && !monitorOffered()) return undefined;
  return part === 'sidebar' && held.get('app_view')?.now() === 'fill' ? undefined : held.get(part);
}

/** How the parts that are here stand. */
export function frameNow(): Partial<Record<Part | typeof SIZE, string>> {
  return { ...Object.fromEntries([...held].filter(([part]) => hereNow(part)).map(([part, { now }]) => [part, now()])), [SIZE]: `${sizeNow()}%` };
}

/** The screen is drawn within this. */
const DRAWN_MS = 2_000;
/** What a screen takes back at once, as a pane for which there is no room, has gone by then. */
const STANDS_MS = 150;
const POLL_MS = 20;
const wait = (ms: number) => new Promise((resolve) => { setTimeout(resolve, ms); });

/** What it answers is read from the screen as it stands afterwards. */
export async function arrange(part: string, asked: string): Promise<FrameDid> {
  if (part === SIZE) return sizeByWords(asked);
  const ways: readonly string[] | undefined = Object.hasOwn(PARTS, part) ? PARTS[part as Part] : undefined;
  if (!ways || (asked !== OTHER && !ways.includes(asked))) return 'wrong-action';
  const stands = () => hereNow(part)?.now();
  const was = stands();
  if (was === undefined) return 'not-here';
  const way = asked === OTHER ? ways[was === ways[0] ? 1 : 0] : asked;
  if (was === way) return 'there';
  if (!OVER_DIALOGS.includes(part) && document.querySelector('[aria-modal="true"]')) return 'held';
  try {
    if (await held.get(part)!.to(way) === 'press') return 'press';
  } catch {
    return 'failed';
  }
  const end = performance.now() + DRAWN_MS;
  while (stands() !== way && performance.now() < end) await wait(POLL_MS);
  await wait(STANDS_MS);
  return stands() === way ? 'ok' : 'stayed';
}
