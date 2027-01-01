import '@reader/finder.js';
import { useEffect, useRef, useSyncExternalStore, type RefObject } from 'react';
import { zoomOf } from './size';

// Words found on the screen and marked there, on what the person asked the voice or the agent. The browser's own search cannot be asked
// for by a page, and the desktop app's bar belongs to its key. What stands in the frame of an app or of the Canvas is found by the script
// put there (apps-reader/finder.js): what it answers is the page's word, and no more than data.

export type Where = 'page' | 'canvas' | 'app';
const WHERE: readonly Where[] = ['page', 'canvas', 'app'];
/** Places a person speaks of without a word that stands there: "where the table was". `question` is what they asked themselves. */
export const KINDS = ['table', 'picture', 'code', 'file', 'question'] as const;
export type PlaceKind = (typeof KINDS)[number];

/** `at` counts from 1 over the whole screen. */
export interface Found { words: string; kind?: PlaceKind; count: number; at: number; where?: Where; line?: string; more?: true; drawn?: true; unread?: true }
export type FindDid = { kind: 'ok'; found: Found } | { kind: 'none'; found: Found } | { kind: 'not-here' };

interface Ask { words: string; kind?: PlaceKind; at: number | 'near' }
interface Answer { count: number; at: number; line: string; more: boolean; drawn: boolean; top?: number; height?: number }

const frames = new Map<Where, () => HTMLIFrameElement | null>();

/** The frame is searched for as long as it `stands` on the screen. */
export function useFindable(where: Exclude<Where, 'page'>, frame: RefObject<HTMLIFrameElement | null>, stands: boolean): void {
  const now = useRef(frame);
  now.current = frame;
  useEffect(() => {
    if (!stands) return undefined;
    const get = () => now.current.current;
    frames.set(where, get);
    return () => { if (frames.get(where) === get) frames.delete(where); };
  }, [where, stands]);
}

/** `asked`: in the conversation on the screen, whose newest words are then the asking itself and no find. */
interface Finding { words: string; kind?: PlaceKind; asked: boolean; counts: Map<Where, number>; at: number; path: string }
let finding: Finding | null = null;
let told: Found | null = null;
const listeners = new Set<() => void>();
function tell(next: Found | null): void {
  told = next;
  listeners.forEach((l) => l());
}

export function useFound(): Found | null {
  return useSyncExternalStore((l) => {
    listeners.add(l);
    return () => listeners.delete(l);
  }, () => told);
}

/** One after the other: a later one must not be answered by an earlier. */
let before: Promise<unknown> = Promise.resolve();
function inTurn<T>(run: () => Promise<T>): Promise<T> {
  const done = before.then(run);
  before = done.catch(() => undefined);
  return done;
}

/** @param asked by words written in the conversation on the screen */
export function find(words: string, asked = false, kind?: PlaceKind): Promise<FindDid> {
  return inTurn(async () => {
    await clear();
    // What a long conversation has not drawn is drawn (session/chat/recent.ts), and focus stays where the finding goes.
    window.dispatchEvent(new Event('quring:find'));
    const unread = !await pastIsThere();
    const answers = new Map<Where, Answer>();
    for (const where of WHERE) {
      const answer = await ask(where, { words, kind, at: -1 }, asked);
      if (answer) answers.set(where, answer);
    }
    const counts = new Map([...answers].map(([where, { count }]) => [where, count]));
    const all = [...answers.values()];
    const count = all.reduce((n, a) => n + a.count, 0);
    const rest = {
      ...(all.some((a) => a.more) ? { more: true as const } : {}), ...(all.some((a) => a.drawn) ? { drawn: true as const } : {}),
      ...(unread || (frames.size > 0 && [...frames.keys()].some((where) => !answers.has(where))) ? { unread: true as const } : {}),
    };
    if (count === 0) {
      window.dispatchEvent(new Event('quring:find-end'));
      return { kind: 'none', found: { words, ...(kind ? { kind } : {}), count, at: 0, ...rest } };
    }
    finding = { words, kind, asked, counts, at: 0, path: window.location.pathname };
    // What the person looks at goes first: the app or the Canvas, and in it what is in view.
    // A place spoken of as "where the table was" is one of the conversation.
    const first = (kind ? [...WHERE] : [...WHERE].reverse()).find((where) => (counts.get(where) ?? 0) > 0)!;
    return { kind: 'ok', found: await stand(first, 'near', rest) };
  });
}

/** To the one after or before; after the last comes the first. */
export function step(by: 1 | -1): Promise<FindDid> {
  return inTurn(async () => {
    if (!finding || finding.path !== window.location.pathname) return { kind: 'not-here' };
    const total = [...finding.counts.values()].reduce((n, c) => n + c, 0);
    let at = (finding.at - 1 + by + total) % total;
    for (const where of WHERE) {
      const count = finding.counts.get(where) ?? 0;
      if (at < count) return { kind: 'ok', found: await stand(where, at, { ...(told?.more ? { more: true as const } : {}) }) };
      at -= count;
    }
    return { kind: 'not-here' };
  });
}

export function endFind(): Promise<boolean> {
  return inTurn(clear);
}

async function clear(): Promise<boolean> {
  const was = finding !== null;
  finding = null;
  tell(null);
  if (!was) return false;
  window.dispatchEvent(new Event('quring:find-end'));
  await Promise.all(WHERE.map((where) => ask(where, { words: '', at: -1 })));
  return true;
}

/** Stands on one of them; the others stay marked. */
async function stand(where: Where, at: number | 'near', rest: Partial<Found>): Promise<Found> {
  const now = finding!;
  for (const other of WHERE) {
    if (other !== where && (now.counts.get(other) ?? 0) > 0 && told?.where === other) await ask(other, { words: now.words, kind: now.kind, at: -1 }, now.asked);
  }
  const answer = await ask(where, { words: now.words, kind: now.kind, at }, now.asked);
  // The screen went on meanwhile, and another number may stand there now.
  if (answer) now.counts.set(where, answer.count);
  const ahead = WHERE.slice(0, WHERE.indexOf(where)).reduce((n, w) => n + (now.counts.get(w) ?? 0), 0);
  now.at = ahead + (answer?.at ?? -1) + 1;
  const found: Found = {
    words: now.words, ...(now.kind ? { kind: now.kind } : {}), count: [...now.counts.values()].reduce((n, c) => n + c, 0), at: now.at, where, ...(answer?.line ? { line: answer.line } : {}), ...rest,
  };
  if (answer && where !== 'page') bringUp(frames.get(where)?.() ?? null, answer);
  tell(found);
  return found;
}

/** An app's frame may be taller than the window: the console scrolls to where the word stands in it. */
function bringUp(frame: HTMLIFrameElement | null, { top = 0, height = 0 }: Answer): void {
  for (let up = frame?.parentElement ?? null; frame && up; up = up.parentElement) {
    if (up.scrollHeight <= up.clientHeight + 1 || !/auto|scroll/.test(getComputedStyle(up).overflowY)) continue;
    const zoom = zoomOf(frame);
    const at = frame.getBoundingClientRect().top + top * zoom;
    const box = up.getBoundingClientRect();
    if (at < box.top || at + height * zoom > box.bottom) up.scrollTo({ top: up.scrollTop + at - (box.top + box.bottom) / 2, behavior: 'instant' });
  }
}

const ANSWERS_MS = 3_000;

function ask(where: Where, what: Ask, asked = false): Promise<Answer | null> {
  const style = getComputedStyle(document.documentElement);
  const color = (name: string) => style.getPropertyValue(name).trim();
  const whole = { type: 'quring-find', ...what, colors: { all: `color-mix(in srgb, ${color('--fill-warning')} 40%, transparent)`, now: color('--fill-brand'), nowText: color('--text-on-brand') } };
  if (where === 'page') {
    const [root, passed] = [document.querySelector('main'), asked ? sinceAsked() : []];
    let got: unknown;
    passed.forEach((el) => el.setAttribute('data-find', 'off'));
    window.dispatchEvent(new CustomEvent('quring-find', { detail: { ask: whole, root, answer: (answer: unknown) => { got = answer; } } }));
    passed.forEach((el) => el.removeAttribute('data-find'));
    return Promise.resolve(answerOf(got));
  }
  const page = frames.get(where)?.()?.contentWindow;
  if (!page) return Promise.resolve(null);
  const { port1, port2 } = new MessageChannel();
  return new Promise((resolve) => {
    const end = (got: Answer | null) => {
      clearTimeout(timer);
      port1.close();
      resolve(got);
    };
    const timer = setTimeout(() => end(null), ANSWERS_MS);
    port1.onmessage = (e: MessageEvent) => end(answerOf(e.data));
    // The document of an app has no origin to name.
    page.postMessage(whole, '*', [port2]);
  });
}

function sinceAsked(): Element[] {
  const rows = [...document.querySelectorAll('.chat-message-area [data-row]')];
  const mine = rows.filter((row) => row.querySelector('.message-user') !== null).at(-1);
  return mine ? rows.slice(rows.indexOf(mine)) : [];
}

const MAX_COUNT = 2_000;
const MAX_LINE = 400;

function answerOf(from: unknown): Answer | null {
  const { count, at, line, more, drawn, top, height } = (from ?? {}) as Record<string, unknown>;
  const whole = (n: unknown): n is number => typeof n === 'number' && Number.isInteger(n);
  if (!whole(count) || count < 0 || count > MAX_COUNT || !whole(at) || at < -1 || at >= Math.max(count, 0)) return null;
  const number = (n: unknown) => (typeof n === 'number' && Number.isFinite(n) ? n : undefined);
  return { count, at, line: typeof line === 'string' ? line.slice(0, MAX_LINE) : '', more: more === true, drawn: drawn === true, top: number(top), height: number(height) };
}

const PAST_MS = 8_000;
const POLL_MS = 50;

/** A conversation brings its earlier part by itself, page by page. False when it still does. */
async function pastIsThere(): Promise<boolean> {
  const comes = () => document.querySelector('[data-past="comes"]') !== null;
  for (const until = performance.now() + PAST_MS; comes() && performance.now() < until;) await new Promise((resolve) => { setTimeout(resolve, POLL_MS); });
  return !comes();
}
