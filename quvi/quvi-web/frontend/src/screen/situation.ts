import { useEffect, useRef } from 'react';
import { PHONE } from '../shell/workPane';

// What stands on this page now. It goes to the agent with the person's words, typed or spoken, and is the answer when the agent asks
// again while it works. Names and states only: nothing a person types into a field, and nothing outside this product.

export interface ScreenAsk { about: string; conversation?: string; end?: 'approved' | 'rejected' | 'answered' | 'closed'; secondsAgo: number }

export interface Screen {
  device?: 'pc' | 'phone';
  view?: { kind: 'conversation' | 'app' | 'other'; id?: string; name?: string; shown?: 'normal' | 'fill' | 'fullscreen'; state?: string };
  canvas?: { open: boolean; tabs: string[]; front?: string; state?: string };
  cards?: { kind: 'confirmation' | 'question'; about: string }[];
  dialog?: string;
  /** The desktop app's own windows; absent where this page cannot know of them. */
  desktop?: { open: ScreenAsk[]; ended: ScreenAsk[] };
  /** Answers to what the person asked that went by without standing in view long enough to be read. */
  passedAnswers?: { id: string; question: string; secondsAgo: number }[];
}

/** What `window.quringNative.asks.now()` answers (quvi-desktop `NativeAsks`). */
interface NativeAsks {
  open: { about: string; conversation?: string; since: number }[];
  ended: { about: string; conversation?: string; end: ScreenAsk['end']; at: number }[];
}

type Part = () => Partial<Screen> | null;

/** Words never wait longer than this for the desktop app. */
const APP_MS = 300;
/** So much of what a page says of itself goes along. */
const STATE_MAX = 1_000;

const parts = new Set<Part>();

/** A mounted screen tells its part until it calls the returned. What is told later stands over what was told before. */
export function tellScreen(part: Part): () => void {
  parts.add(part);
  return () => { parts.delete(part); };
}

/** `tellScreen` for as long as the component stands; `part` is read when it is asked for, as last drawn. */
export function useTellScreen(part: Part): void {
  const now = useRef(part);
  now.current = part;
  useEffect(() => tellScreen(() => now.current()), []);
}

/** What was said on this page, by the turn that answers it: only this page is worked for that turn, however many the person has open. */
const said = new Map<string, string[]>();
const plain = (text: string) => text.replace(/\s+/g, '');

/** Said here into a running turn that has not been seen to take them, by conversation. The next turn opens with them. */
const waiting = new Map<string, { turn: string; text: string }[]>();
/** The rows such words became, so that the same words said twice are two. */
const landed = new Set<string>();

let opened: (sessionId: string, turn: string) => void = () => undefined;
/** @param tell called once this page knows that its words opened a turn */
export function onOpenedHere(tell: typeof opened): void {
  opened = tell;
}

export function saidHere(sessionId: string, turn: string, text: string, joined: boolean): void {
  said.set(turn, [...said.get(turn) ?? [], plain(text)]);
  if (joined) waiting.set(sessionId, [...waiting.get(sessionId) ?? [], { turn, text: plain(text) }]);
  // What the turn asked before words joined it stays with the page it asked.
  else opened(sessionId, turn);
}

/** The person took back words that waited. */
export function unsaidHere(sessionId: string, text: string): void {
  const left = waiting.get(sessionId) ?? [];
  const at = left.map((w) => w.text).lastIndexOf(plain(text));
  if (at >= 0) keepWaiting(sessionId, left.filter((_, i) => i !== at));
}

export const waitsHere = (sessionId: string): boolean => waiting.has(sessionId);

function keepWaiting(sessionId: string, left: { turn: string; text: string }[]): void {
  if (left.length === 0) waiting.delete(sessionId);
  else waiting.set(sessionId, left);
}

/**
 * Where words that waited landed: in the turn they were said into, or at the head of the one after it, which is then this page's too.
 *
 * @param rows what people said, in order
 * @param working the running turn has begun its work, so all it opens with stands in `rows`
 */
export function landWords(sessionId: string, running: string, rows: { id: string; turn: string; text: string; joined?: boolean }[], working: boolean): void {
  if (!waiting.has(sessionId)) return;
  for (const row of rows) {
    const left = waiting.get(sessionId) ?? [];
    const key = `${sessionId} ${row.turn} ${row.id}`;
    if (landed.has(key)) continue;
    const at = left.findIndex((w) => w.text === plain(row.text) && (w.turn === row.turn ? row.joined === true : row.turn === running));
    if (at < 0) continue;
    landed.add(key);
    if (left[at].turn !== row.turn) said.set(row.turn, [...said.get(row.turn) ?? [], left[at].text]);
    keepWaiting(sessionId, left.filter((_, i) => i !== at));
  }
  // Only the next turn takes them over: the same words in a later one were said anew, perhaps on another page.
  if (working) keepWaiting(sessionId, (waiting.get(sessionId) ?? []).filter((w) => w.turn === running));
}

/** @param words all that people said to that turn, the last one last */
export function isSaidHere(turn: string, words: string[]): boolean {
  const here = said.get(turn);
  // Words added on another page take the turn along to that page.
  return here !== undefined && (words.length <= here.length || plain(words[words.length - 1]) === here[here.length - 1]);
}

function here(): Screen {
  const phone = typeof window.matchMedia === 'function' && window.matchMedia(PHONE).matches;
  return Object.assign({ device: phone ? 'phone' : 'pc' }, ...[...parts].map((part) => part()));
}

/** At once in a browser; in the desktop app once the app has told of its own windows, or has not in time. */
export function screenNow(): Screen | Promise<Screen> {
  const bridge = (window as { quringNative?: { asks?: { now(): Promise<NativeAsks | null> } } }).quringNative?.asks;
  if (typeof bridge?.now !== 'function') return here();
  let timer: ReturnType<typeof setTimeout>;
  const late = new Promise<null>((resolve) => { timer = setTimeout(() => resolve(null), APP_MS); });
  return Promise.race([bridge.now().catch(() => null), late]).then((asks) => {
    clearTimeout(timer);
    return { ...here(), ...(asks ? { desktop: windowsOf(asks) } : {}) };
  });
}

function windowsOf(asks: NativeAsks): Screen['desktop'] {
  const ago = (at: number) => Math.max(0, Math.round((Date.now() - at) / 1000));
  return {
    open: asks.open.map(({ since, ...ask }) => ({ ...ask, secondsAgo: ago(since) })),
    ended: asks.ended.map(({ at, ...ask }) => ({ ...ask, secondsAgo: ago(at) })),
  };
}

/** What an app or a page last told of itself with `ui/update-model-context`, as text. */
export function stateText(from: unknown): string | undefined {
  const { content, structuredContent } = (from ?? {}) as { content?: unknown; structuredContent?: unknown };
  const text = (Array.isArray(content) ? content : [])
    .map((c: { type?: unknown; text?: unknown } | null) => (c?.type === 'text' && typeof c.text === 'string' ? c.text : '')).filter(Boolean).join('\n');
  return (text || (structuredContent === undefined ? '' : JSON.stringify(structuredContent))).slice(0, STATE_MAX) || undefined;
}
