// Purpose: invariant — a HEIC picture that is broken, too large or never finishes ends in a reason, and leaves no reader behind.
// Rule: CNM-I27
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { t } from '../../i18n';
import { readShown } from './document';
import type { FromHeicWorker } from './heicPicture';

const made = vi.hoisted(() => [] as { ended: boolean }[]);
let answer: FromHeicWorker | null;

vi.mock('./heic.worker?worker', () => ({
  default: class {
    onmessage: ((e: { data: FromHeicWorker }) => void) | null = null;
    ended = false;
    constructor() { made.push(this); }
    postMessage() { queueMicrotask(() => { if (answer !== null) this.onmessage?.({ data: answer }); }); }
    terminate() { this.ended = true; }
  },
}));

const open = () => readShown('IMG_0001.HEIC', {
  content: async () => new Response(new Uint8Array([1, 2, 3])),
  preview: async () => { throw new Error('the server cannot read one'); },
  frame: async () => ({ path: '' }),
});

beforeEach(() => { made.length = 0; vi.stubGlobal('OffscreenCanvas', class {}); });
afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals(); });

test('it is drawn as a picture, and one made smaller says so', async () => {
  const picture = new Blob(['x'], { type: 'image/webp' });
  answer = { type: 'drawn', picture, reduced: true };
  expect(await open()).toEqual({ kind: 'picture', blob: picture, reduced: true });
  expect(made.every((w) => w.ended)).toBe(true);
});

test('one that cannot be drawn says why', async () => {
  for (const why of ['broken', 'tooHeavy'] as const) {
    answer = { type: 'refused', why };
    await expect(open()).rejects.toThrow(t(`document.${why}`));
  }
  vi.useFakeTimers();
  answer = null;
  const refused = expect(open()).rejects.toThrow(t('document.tooHeavy'));
  await vi.advanceTimersByTimeAsync(30_000);
  await refused;
  expect(made.every((w) => w.ended)).toBe(true);
});
