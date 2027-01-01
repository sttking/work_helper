// incident (2026-12-28): the person stood at the bottom, an answer came, and the list stayed where it was — after a wheel turned down on the
// way to the words just sent, and after coming back from a work.
// invariant — an answer is followed by whoever stood at the bottom, but no further than where its beginning stands at the top; what the
// agent does next is followed again. Only the person ends the following, and going to the bottom resumes it.
import { act, cleanup, fireEvent, render } from '@testing-library/react';
import { useLayoutEffect, useRef } from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import type { Row } from '../reducer';
import { answerNow } from './answer-now';
import type { Place } from './return-place';
import { useScrollFollow } from './scroll';

const VIEW = 600;
const FRAME = 1000 / 60;
const ABOVE = 16;

/** The rows from the top, each with its height. */
let rows: [string, number][];
let top: number;
let less: boolean;
let clock: number;
let frames: Map<number, FrameRequestCallback>;
let scroll: ReturnType<typeof useScrollFollow>;
let draw: () => void;

const height = () => rows.reduce((sum, [, h]) => sum + h, 0);
const bottom = () => height() - VIEW;
const startOf = (key: string) => rows.slice(0, rows.findIndex(([k]) => k === key)).reduce((sum, [, h]) => sum + h, 0);

function List({ answer, live, at }: { answer: string | null; live: boolean; at: Place | null }) {
  const area = useRef<HTMLDivElement>(null);
  const content = useRef<HTMLDivElement>(null);
  scroll = useScrollFollow(area, content, true, at, { answer, live });
  useLayoutEffect(() => scroll.follow());
  return <div ref={area} data-testid="area"><div ref={content}>{rows.map(([key]) => <div key={key} data-row={key} />)}</div></div>;
}

function open(at: Place | null = null) {
  const list = (answer: string | null, live = true) => <List answer={answer} live={live} at={at} />;
  const view = render(list(null, false));
  view.rerender(list(null));
  draw = () => view.rerender(list(rows.at(-1)![0].startsWith('answer') ? rows.at(-1)![0] : null));
  return view.getByTestId('area');
}
const run = (count: number) => {
  for (let i = 0; i < count; i++) {
    clock += FRAME;
    const due = [...frames.values()];
    frames.clear();
    act(() => due.forEach((f) => f(clock)));
  }
};
/** The last row grows to `to` in pieces, a frame between them; what `area` tells of its scrolling comes a frame late, as in a browser. */
function grows(area: HTMLElement, to: number, piece = 40) {
  const row = rows.at(-1)!;
  while (row[1] < to) {
    row[1] = Math.min(to, row[1] + piece);
    draw();
    fireEvent.scroll(area);
    run(1);
  }
  run(60);
}
const comes = (key: string) => { rows.push([key, 0]); draw(); };

beforeEach(() => {
  rows = [['old', 2000]];
  top = 0;
  less = false;
  clock = 0;
  frames = new Map();
  let id = 0;
  vi.stubGlobal('requestAnimationFrame', (f: FrameRequestCallback) => { frames.set(++id, f); return id; });
  vi.stubGlobal('cancelAnimationFrame', (n: number) => frames.delete(n));
  vi.stubGlobal('matchMedia', () => ({ matches: less }));
  vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(VIEW);
  vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(50);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(height);
  vi.spyOn(Element.prototype, 'scrollTop', 'get').mockImplementation(() => top);
  vi.spyOn(Element.prototype, 'scrollTop', 'set').mockImplementation((to: number) => { top = Math.max(0, Math.min(to, bottom())); });
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
    const key = (this as HTMLElement).dataset.row;
    return { top: key === undefined ? 0 : startOf(key) - top } as DOMRect;
  });
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('a short answer is followed to its end, a long one to where its beginning stands at the top', () => {
  const area = open();
  comes('answer-1');
  grows(area, 300);
  expect(top).toBe(bottom());
  expect(scroll.shown).toBe(false);
  grows(area, 1500);
  expect(top).toBe(startOf('answer-1') - ABOVE);
  expect(scroll.shown).toBe(true);
});

test('an answer that comes whole stops there too, and with less motion at once', () => {
  const area = open();
  comes('answer-1');
  grows(area, 1500, 1500);
  expect(top).toBe(startOf('answer-1') - ABOVE);
  cleanup();
  less = true;
  rows = [['old', 2000]];
  open();
  rows.push(['answer-1', 1500]);
  draw();
  expect(top).toBe(startOf('answer-1') - ABOVE);
});

test('what the agent does after it said something is followed past it, and the next answer stops at its own beginning', () => {
  const area = open();
  comes('answer-1');
  grows(area, 1500);
  comes('tool');
  grows(area, 80);
  expect(top).toBe(bottom());
  comes('answer-2');
  grows(area, 1500);
  expect(top).toBe(startOf('answer-2') - ABOVE);
});

test('what folds above the answer leaves the answer where it stands', () => {
  const area = open();
  comes('answer-1');
  grows(area, 1500);
  rows[0][1] -= 300;
  draw();
  run(5);
  expect(top).toBe(startOf('answer-1') - ABOVE);
});

test('whoever goes to the bottom of it is followed to the bottom from there', () => {
  const area = open();
  comes('answer-1');
  grows(area, 1500);
  act(() => scroll.toBottomNow());
  run(60);
  expect(top).toBe(bottom());
  grows(area, 1900);
  expect(top).toBe(bottom());
});

test('whoever reads on inside it, or above it, is not moved', () => {
  const area = open();
  comes('answer-1');
  grows(area, 1500);
  for (const [by, to] of [[100, startOf('answer-1') + 200], [-100, 500]]) {
    fireEvent.wheel(area, { deltaY: by });
    top = to;
    fireEvent.scroll(area);
    rows.at(-1)![1] += 300;
    draw();
    run(20);
    expect(top).toBe(to);
    expect(scroll.shown).toBe(true);
  }
});

test('a wheel turned down on the way to the words just sent does not end the following', () => {
  const area = open();
  act(() => scroll.toSent());
  comes('mine');
  rows.at(-1)![1] = 700;
  run(8);
  fireEvent.wheel(area, { deltaY: 30 });
  top += 30;
  fireEvent.scroll(area);
  run(60);
  expect(top).toBe(bottom());
  comes('answer-1');
  grows(area, 300);
  expect(top).toBe(bottom());
});

test('a list the browser moved before it told of the wheel or the finger stays there', () => {
  for (const tell of [(area: HTMLElement) => fireEvent.wheel(area, { deltaY: -500 }),
    (area: HTMLElement) => { fireEvent.touchStart(area); fireEvent.touchEnd(area); }]) {
    for (const frame of [0, 8]) {
      const area = open();
      comes('tool');
      rows.at(-1)![1] = 700;
      draw();
      run(frame === 0 ? 60 : frame);
      top -= 200;
      const there = top;
      tell(area);
      fireEvent.scroll(area);
      vi.spyOn(performance, 'now').mockReturnValue(performance.now() + 1000);
      rows.at(-1)![1] += 300;
      draw();
      run(60);
      expect(top).toBe(there);
      cleanup();
      rows = [['old', 2000]];
    }
  }
});

test('a scroll up that a busy page tells of late is still the person\'s', () => {
  const area = open();
  comes('tool');
  let late = performance.now();
  vi.spyOn(performance, 'now').mockImplementation(() => late);
  fireEvent.wheel(area, { deltaY: -500 });
  top -= 500;
  const there = top;
  late += 900;
  rows.at(-1)![1] = 400;
  draw();
  fireEvent.scroll(area);
  run(60);
  expect(top).toBe(there);
});

test('content that grew before the list told of its scroll does not end the following', () => {
  const area = open();
  comes('tool');
  rows.at(-1)![1] = 400;
  fireEvent.scroll(area);
  draw();
  run(60);
  expect(top).toBe(bottom());
});

test('back at the message that was pressed, an answer is followed when that was the bottom, and not from further up', () => {
  rows = [['old', 2000], ['pressed', 100]];
  let area = open({ row: 'pressed', y: 500 });
  expect(top).toBe(bottom());
  comes('answer-1');
  grows(area, 300);
  expect(top).toBe(bottom());
  cleanup();
  rows = [['old', 2000], ['pressed', 100], ['later', 900]];
  area = open({ row: 'pressed', y: 300 });
  const there = top;
  expect(there).toBeLessThan(bottom() - 100);
  comes('answer-1');
  grows(area, 300);
  expect(top).toBe(there);
});

test('the answer is the last thing said, until the agent works on or the person speaks', () => {
  const list = (...types: string[]) => types.map((type, i) => ({ key: `${type}${i}`, workflowId: 't', entry: { type } }) as unknown as Row);
  expect(answerNow(list('userMessage', 'agentMessage'))).toBe('agentMessage1');
  expect(answerNow(list('agentMessage', 'file', 'followUps', 'confirmation'))).toBe('agentMessage0');
  expect(answerNow(list('agentMessage', 'toolCall'))).toBeNull();
  expect(answerNow(list('agentMessage', 'userMessage'))).toBeNull();
  expect(answerNow([])).toBeNull();
});

test('late layout right after opening snaps to the bottom without gliding up and back down', () => {
  let onResize: ResizeObserverCallback | null = null;
  vi.stubGlobal('ResizeObserver', class {
    constructor(cb: ResizeObserverCallback) { onResize = cb; }
    observe() {}
    disconnect() {}
  });
  const area = open();
  expect(top).toBe(bottom());
  rows.at(-1)![1] += 80;
  act(() => { onResize!([{ target: area.firstElementChild! } as ResizeObserverEntry], {} as ResizeObserver); });
  expect(bottom() - top).toBe(0);
  expect(top).toBe(bottom());
});
