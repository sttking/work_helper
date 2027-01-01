// The words a person sees in an app, read by the script quring-web puts ahead of the app's own (`apps-reader/reader.js`). The app is not
// asked and needs nothing for it. What comes back is the app's words, and code of the app could have made them up: data, never more.

import { zoomOf } from '../screen/size';

/** The reader itself takes a second at most: an app that has not answered by now is busy, or was served without the reader. */
const READ_MS = 3_000;

export interface PageText {
  /** Line by line, from the top; `inView` where the person need not scroll and nothing covers it. */
  lines: { text: string; inView: boolean }[];
  /** The app holds more than was read. */
  cut: boolean;
}

/** Null when the app could not be read. */
export function readPage(frame: HTMLIFrameElement | null): Promise<PageText | null> {
  const page = frame?.contentWindow;
  if (!frame || !page) return Promise.resolve(null);
  const at = frame.getBoundingClientRect();
  const zoom = zoomOf(frame);
  const seen = { left: -at.left / zoom, top: -at.top / zoom, right: (window.innerWidth - at.left) / zoom, bottom: (window.innerHeight - at.top) / zoom };
  const { port1, port2 } = new MessageChannel();
  return new Promise((resolve) => {
    const end = (text: PageText | null) => {
      clearTimeout(timer);
      port1.close();
      resolve(text);
    };
    const timer = setTimeout(() => end(null), READ_MS);
    port1.onmessage = (e: MessageEvent) => end(textOf(e.data));
    // An app's document has no origin to name. The question holds nothing but the size of the window.
    page.postMessage({ type: 'quring-read-page', seen }, '*', [port2]);
  });
}

function textOf(from: unknown): PageText | null {
  const { lines, cut } = (from ?? {}) as { lines?: unknown; cut?: unknown };
  if (!Array.isArray(lines)) return null;
  return {
    lines: lines.filter((line): line is [string, unknown] => Array.isArray(line) && typeof line[0] === 'string').map(([text, inView]) => ({ text, inView: inView === 1 })),
    cut: cut === true,
  };
}

/** So much is told at once; what is in view goes first. */
const VIEW_MAX = 6_000;
const REST_MAX = 3_000;
const FOUND_MAX = 6_000;
/** A line that fits seldom says enough by itself: the ones beside it go along. */
const AROUND = 3;

function upTo(max: number, lines: string[]): { text: string; whole: boolean } {
  let left = max;
  const taken = lines.findIndex((line) => (left -= line.length + 1) < 0);
  // One line longer than all there is room for is still told as far as it goes.
  if (taken === 0) return { text: lines[0].slice(0, max), whole: false };
  return { text: lines.slice(0, taken < 0 ? undefined : taken).join('\n'), whole: taken < 0 };
}

/** What a model is told of the page. */
export function pageWords({ lines, cut }: PageText, more = 'There is more than is told here. Call on_screen with find to look for something in all of it.'): Record<string, unknown> {
  const view = upTo(VIEW_MAX, lines.filter((line) => line.inView).map((line) => line.text));
  const rest = upTo(REST_MAX, lines.filter((line) => !line.inView).map((line) => line.text));
  return {
    inView: view.text || 'No words',
    ...(rest.text ? { scrolledAwayOrCovered: rest.text } : {}),
    ...(view.whole && rest.whole && !cut ? {} : { more }),
  };
}

const plain = (text: string) => text.normalize('NFC').toLowerCase().replace(/\s+/g, '');

/** The lines that hold the words, with those beside them. Words that stand nowhere together are looked for one by one. */
export function findWords({ lines, cut }: PageText, words: string): Record<string, unknown> {
  const hits = (wanted: string[]) => lines.flatMap((line, i) => (wanted.some((one) => plain(line.text).includes(one)) ? [i] : []));
  const whole = plain(words);
  const single = words.split(/\s+/).map(plain).filter((one) => one.length > 0);
  const together = whole ? hits([whole]) : [];
  const found = together.length > 0 ? together : hits(single);
  if (found.length === 0) return { found: 'Nothing holds these words', ...(cut ? { more: 'It is longer than what was read. Say that you looked in a part of it only.' } : {}) };
  const near = [...new Set(found.flatMap((i) => Array.from({ length: 2 * AROUND + 1 }, (_, k) => i - AROUND + k)))].filter((i) => i >= 0 && i < lines.length).sort((a, b) => a - b);
  const { text, whole: all } = upTo(FOUND_MAX, near.flatMap((i, k) => [...(k > 0 && near[k - 1] !== i - 1 ? ['...'] : []), lines[i].text]));
  return { found: text, ...(all ? {} : { more: 'More lines hold these words. Look for longer ones.' }) };
}
