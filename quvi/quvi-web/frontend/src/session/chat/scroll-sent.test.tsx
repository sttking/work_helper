// invariant — the list goes down to what the person sent in many small steps, not in one; what arrives on the way neither restarts nor
// overshoots it; the person's own scroll ends it where it is. Opening a conversation and a person who asked for less motion see none.
import { act, cleanup, fireEvent, render } from '@testing-library/react';
import { useLayoutEffect, useRef } from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { useScrollFollow } from './scroll';

const VIEW = 600;
const FRAME = 1000 / 60;

let height: number;
let top: number;
let less: boolean;
let frames: Map<number, FrameRequestCallback>;
let clock: number;
let scroll: ReturnType<typeof useScrollFollow>;

function List({ rows }: { rows: number }) {
  const area = useRef<HTMLDivElement>(null);
  const content = useRef<HTMLDivElement>(null);
  scroll = useScrollFollow(area, content, true);
  useLayoutEffect(() => scroll.follow(), [rows]);
  return <div ref={area} data-testid="area"><div ref={content} /></div>;
}

/** Runs frames and tells where the list stood after each. */
const run = (count: number) => Array.from({ length: count }, () => {
  clock += FRAME;
  const due = [...frames.values()];
  frames.clear();
  act(() => due.forEach((f) => f(clock)));
  return top;
});
const steps = (from: number, stood: number[]) => stood.map((y, i) => y - (i === 0 ? from : stood[i - 1]));
const bottom = () => height - VIEW;

beforeEach(() => {
  height = 3000;
  top = 0;
  less = false;
  clock = 0;
  frames = new Map();
  let id = 0;
  vi.stubGlobal('requestAnimationFrame', (f: FrameRequestCallback) => { frames.set(++id, f); return id; });
  vi.stubGlobal('cancelAnimationFrame', (n: number) => frames.delete(n));
  vi.stubGlobal('matchMedia', () => ({ matches: less }));
  vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(VIEW);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(() => height);
  vi.spyOn(Element.prototype, 'scrollTop', 'get').mockImplementation(() => top);
  vi.spyOn(Element.prototype, 'scrollTop', 'set').mockImplementation((to: number) => { top = Math.max(0, Math.min(to, bottom())); });
  Element.prototype.scrollTo = function (this: Element, to?: unknown) { this.scrollTop = (to as { top: number }).top; } as typeof Element.prototype.scrollTo;
});
afterEach(() => {
  cleanup();
  delete (Element.prototype as { scrollTo?: unknown }).scrollTo;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

/** A list standing at the bottom, into which a message `tall` high was just sent. */
function sent(tall: number) {
  const view = render(<List rows={1} />);
  expect(top).toBe(bottom());
  const from = top;
  act(() => scroll.toSent());
  height += tall;
  view.rerender(<List rows={2} />);
  return { ...view, from };
}

test('a long message is gone down to in small steps and within half a second', () => {
  const { from } = sent(700);
  expect(top).toBe(from);
  const moved = steps(from, run(30));
  expect(top).toBe(bottom());
  expect(Math.min(...moved)).toBeGreaterThanOrEqual(0);
  expect(Math.max(...moved)).toBeLessThan(700 / 5);
  expect(frames.size).toBe(0);
});

test('a place far up takes hardly longer', () => {
  sent(20_000);
  run(42);
  expect(top).toBe(bottom());
});

test('an answer that begins on the way bends the movement, and is followed at once after it', () => {
  const { from, rerender } = sent(700);
  const before = run(10);
  height += 200;
  rerender(<List rows={3} />);
  expect(top).toBe(before[9]);
  const after = run(35);
  expect(top).toBe(bottom());
  const moved = steps(from, [...before, ...after]);
  expect(Math.min(...moved)).toBeGreaterThanOrEqual(0);
  expect(Math.max(...moved)).toBeLessThan(700 / 5);
  height += 40;
  rerender(<List rows={4} />);
  expect(top).toBe(bottom());
});

test('an answer that never stops growing is caught up with', () => {
  sent(700);
  for (let i = 0; i < 70; i++) {
    height += 10;
    run(1);
  }
  expect(frames.size).toBe(0);
});

test('the wheel, a finger or a scroll without either stops it there, and what arrives next pulls nobody down', () => {
  const up = (area: HTMLElement) => { top -= 100; fireEvent.scroll(area); };
  for (const stop of [
    (area: HTMLElement) => { fireEvent.wheel(area, { deltaY: -100 }); up(area); },
    (area: HTMLElement) => { fireEvent.touchStart(area); up(area); fireEvent.touchEnd(area); },
    () => { top -= 80; run(1); },
  ]) {
    const { getByTestId, rerender } = sent(700);
    run(8);
    stop(getByTestId('area'));
    const there = top;
    run(20);
    height += 300;
    rerender(<List rows={3} />);
    run(20);
    expect(top).toBe(there);
    expect(scroll.shown).toBe(true);
    cleanup();
    height = 3000;
    top = 0;
  }
});

test('older lines put above on the way do not end it', () => {
  sent(700);
  run(8);
  height += 5000;
  top += 5000;
  run(40);
  expect(top).toBe(bottom());
});

test('with less motion asked for, and when a conversation opens, the list stands there at once', () => {
  less = true;
  sent(700);
  expect(top).toBe(bottom());
  expect(frames.size).toBe(0);
});
