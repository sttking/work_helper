import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { glideTo } from './glide';

// incident (2026-12-30): on a machine that drew late, the conversation took up to 0.8 s to reach the message that was sent. Of a late
// frame the glide took 25 ms only, so all the rest came on top.
// invariant — late frames neither make the glide late nor make it leap.

const ON_TIME = 1000 / 60;
let draw: FrameRequestCallback | null = null;

beforeEach(() => {
  vi.stubGlobal('requestAnimationFrame', (f: FrameRequestCallback) => { draw = f; return 1; });
  vi.stubGlobal('cancelAnimationFrame', () => { draw = null; });
});
afterEach(() => vi.unstubAllGlobals());

/** The steps of a glide over `distance` whose frames are as long as `frame` says, and how long it was seen moving. */
function glide(distance: number, frame: (i: number) => number) {
  const el = { scrollTop: 0, scrollHeight: distance + 500, clientHeight: 500, style: { overflowAnchor: '' } } as unknown as HTMLElement;
  // The browser keeps whole pixels.
  let top = 0;
  Object.defineProperty(el, 'scrollTop', { get: () => top, set: (y: number) => { top = Math.round(y); } });
  let arrived: boolean | null = null;
  glideTo(el, () => distance, Infinity, () => undefined, (did) => { arrived = did; });
  const steps: number[] = [];
  let now = 0;
  let from: number | null = null;
  let ms = 0;
  for (let i = 0; arrived === null && i < 500; i++) {
    const [before, was] = [top, now];
    now += i === 0 ? 0 : frame(i);
    draw!(now);
    if (top !== before) {
      from ??= was;
      ms = now - from;
      steps.push(top - before);
    }
  }
  expect(arrived).toBe(true);
  // The last pixel is the caller's (scroll.ts).
  expect(distance - top).toBeLessThanOrEqual(1);
  return { steps, ms };
}

const calm = (steps: number[], distance: number) => {
  // As far as 25 ms go where the glide is fastest, which is what it went at once before.
  expect(Math.max(...steps)).toBeLessThanOrEqual(Math.ceil(distance * 0.21));
  expect(Math.min(...steps)).toBeGreaterThan(0);
  // It sets out as it does with frames on time or a little late, and gathers speed from there.
  expect(steps[0]).toBeLessThanOrEqual(Math.ceil(distance * 0.11));
  // 31 px in a frame on time and 105 px in a late one after it is the most it ever gathered.
  steps.slice(1).forEach((step, i) => expect(step).toBeLessThanOrEqual(steps[i] * 3.6 + 1));
};

test.each([20, 30, 40, 47, 60])('every frame %i ms long: a long message is reached within 0.55 s, without a leap', (length) => {
  const { steps, ms } = glide(583, () => length);
  expect(ms).toBeLessThanOrEqual(550);
  calm(steps, 583);
});

test.each([[[100, 17, 17]], [[17, 100, 33]], [[50, 17, 83, 33]]])('frames of %j ms by turns: what a late one did not take is made up for by the next', (lengths) => {
  const { steps, ms } = glide(583, (i) => lengths[i % lengths.length]);
  expect(ms).toBeLessThanOrEqual(520);
  calm(steps, 583);
});

test.each([1, 2, 4, 8, 12])('one frame of 300 ms, the %ith: it goes on from there without a leap', (which) => {
  const { steps, ms } = glide(583, (i) => (i === which ? 300 : ON_TIME));
  expect(ms).toBeLessThan(300 + 420);
  calm(steps, 583);
});

test('frames on time go the way they went', () => {
  const { steps, ms } = glide(583, () => ON_TIME);
  expect(ms).toBeLessThan(420);
  expect(steps.slice(0, 8)).toEqual([31, 67, 77, 76, 68, 57, 47, 38]);
});
