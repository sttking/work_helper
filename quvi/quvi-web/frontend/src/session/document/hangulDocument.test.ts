// Purpose: invariant — a Hangul document that locks, breaks, hangs or kills its reader ends in a reason, never in a screen that
// waits for ever; and a page left before its turn is not drawn. The reading itself runs in a real browser: e2e/documents.mjs.
// Rule: CNM-I27
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { t } from '../../i18n';
import { openHangul, type FromHangulWorker, type ToHangulWorker } from './hangulDocument';

type Answer = (asked: ToHangulWorker, say: (m: FromHangulWorker) => void) => void;
const made = vi.hoisted(() => [] as { asked: ToHangulWorker[]; ended: boolean }[]);
let answer: Answer;

vi.mock('./hangul.worker?worker', () => ({
  default: class {
    onmessage: ((e: { data: FromHangulWorker }) => void) | null = null;
    asked: ToHangulWorker[] = [];
    ended = false;
    constructor() { made.push(this); }
    postMessage(m: ToHangulWorker) {
      this.asked.push(m);
      queueMicrotask(() => answer(m, (data) => { if (!this.ended) this.onmessage?.({ data }); }));
    }
    terminate() { this.ended = true; }
  },
}));

const size = { width: 794, height: 1123 };
const opens: Answer = (asked, say) => {
  if (asked.type !== 'open') return say({ type: 'drawn', n: asked.n, svg: `<svg>${asked.n}</svg>`, words: [] });
  say({ type: 'ready' });
  say({ type: 'opened', pages: [size, size, size] });
};
const open = () => openHangul(new Uint8Array([1, 2, 3]), new AbortController().signal);
const stay = new AbortController().signal;

beforeEach(() => {
  made.length = 0;
  vi.stubGlobal('OffscreenCanvas', class {});
  vi.stubGlobal('DecompressionStream', class {});
  vi.stubGlobal('fetch', vi.fn(async () => new Response(new Uint8Array([0, 97, 115, 109]))));
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

test('a locked document and a broken one say which they are, and leave no reader behind', async () => {
  for (const locked of [true, false]) {
    answer = (_, say) => { say({ type: 'ready' }); say({ type: 'refused', locked }); };
    await expect(open()).rejects.toThrow(t(locked ? 'document.locked' : 'document.broken'));
  }
  expect(made.every((w) => w.ended)).toBe(true);
});

test('a document that never finishes opening is given up as too heavy', async () => {
  vi.useFakeTimers();
  answer = (_, say) => say({ type: 'ready' });
  const refused = expect(open()).rejects.toThrow(t('document.tooHeavy'));
  await vi.advanceTimersByTimeAsync(30_000);
  await refused;
  expect(made[0].ended).toBe(true);
});

test('a page that kills the reader fails alone: the others are drawn by a new one', async () => {
  answer = (asked, say) => (asked.type === 'draw' && asked.n === 2 ? say({ type: 'failed', n: 2, crashed: true }) : opens(asked, say));
  const doc = await open();
  await expect(doc.draw(2, stay)).rejects.toThrow();
  expect((await doc.draw(3, stay)).svg).toBe('<svg>3</svg>');
  expect(made.map((w) => w.ended)).toEqual([true, false]);
});

test('a document whose every page kills the reader is not opened for ever', async () => {
  answer = (asked, say) => (asked.type === 'draw' ? say({ type: 'failed', n: asked.n, crashed: true }) : opens(asked, say));
  const doc = await open();
  for (let i = 0; i < 10; i++) await expect(doc.draw(1, stay)).rejects.toThrow();
  expect(made.length).toBe(4);
});

test('pages are drawn one at a time, and one scrolled past before its turn is not drawn', async () => {
  answer = opens;
  const doc = await open();
  const passed = new AbortController();
  const [first, second, third] = [doc.draw(1, stay), doc.draw(2, passed.signal), doc.draw(3, stay)];
  passed.abort();
  await expect(second).rejects.toThrow();
  await Promise.all([first, third]);
  expect(made[0].asked.slice(1)).toEqual([{ type: 'draw', n: 1 }, { type: 'draw', n: 3 }]);
});
