import { act, cleanup, createEvent, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { ANSWER_PX, PRESS_MS, useBubbleMenu } from './bubbleMenu';

// invariant — on a touch screen a long press opens the bubble's menu and a drag to the right answers; a scroll, a short drag, a drag to
// the left and one from the edge of the screen (the browser's way back) do neither, and a mouse never drags a bubble.

const answered = vi.fn();
function Bubble({ text = 'words', answers = true }: { text?: string; answers?: boolean }) {
  const menu = useBubbleMenu(text, answers ? { label: 'Reply', run: answered } : undefined);
  return <><div data-testid="bubble" {...menu.bubble}>{text}<a href="#x">link</a></div>{menu.menu}</>;
}
const bubble = () => screen.getByTestId('bubble');

/** jsdom 의 PointerEvent 가 없거나 좌표를 버려도 같은 값이 가게 한다. */
function point(type: 'pointerDown' | 'pointerMove' | 'pointerUp' | 'pointerCancel', x: number, y: number, el: Element = bubble(), pointerType = 'touch') {
  const event = createEvent[type](el, { bubbles: true });
  for (const [key, value] of Object.entries({ clientX: x, clientY: y, pointerType, isPrimary: true })) Object.defineProperty(event, key, { value });
  fireEvent(el, event);
}
function drag(from: [number, number], to: [number, number], pointerType = 'touch') {
  point('pointerDown', ...from, bubble(), pointerType);
  point('pointerMove', (from[0] + to[0]) / 2, (from[1] + to[1]) / 2, bubble(), pointerType);
  point('pointerMove', ...to, bubble(), pointerType);
  point('pointerUp', ...to, bubble(), pointerType);
}

beforeEach(() => { vi.useFakeTimers(); });
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  answered.mockClear();
});

test('a finger held still opens the menu, and Reply there answers', () => {
  render(<Bubble />);
  point('pointerDown', 100, 100);
  point('pointerMove', 104, 103);
  expect(screen.queryByRole('menu')).toBeNull();
  act(() => { vi.advanceTimersByTime(PRESS_MS); });
  expect(screen.getAllByRole('menuitem').map((i) => i.textContent)).toEqual(['Copy', 'Reply']);
  point('pointerUp', 100, 100);
  expect(answered).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('menuitem', { name: 'Reply' }));
  expect(answered).toHaveBeenCalledTimes(1);
});

test('a drag to the right answers once let go, the bubble following the finger and going back', () => {
  render(<Bubble />);
  point('pointerDown', 100, 100);
  point('pointerMove', 140, 102);
  expect(bubble().style.transform).toBe('translateX(40px)');
  point('pointerMove', 400, 102);
  expect(bubble().style.transform).toBe('translateX(80px)');
  expect(answered).not.toHaveBeenCalled();
  point('pointerUp', 400, 102);
  expect(answered).toHaveBeenCalledTimes(1);
  expect(bubble().style.transform).toBe('');
  act(() => { vi.advanceTimersByTime(PRESS_MS); });
  expect(screen.queryByRole('menu')).toBeNull();
});

test.each<[string, [number, number], [number, number], string?]>([
  ['a scroll', [100, 100], [110, 300]],
  ['a drag to the left', [300, 100], [100, 100]],
  ['a drag let go too early', [100, 100], [100 + ANSWER_PX - 1, 100]],
  ['a drag from the edge of the screen', [10, 100], [200, 100]],
  ['a mouse', [100, 100], [300, 100], 'mouse'],
])('%s does not answer', (_, from, to, pointerType) => {
  render(<Bubble />);
  drag(from, to, pointerType);
  act(() => { vi.advanceTimersByTime(PRESS_MS); });
  expect(answered).not.toHaveBeenCalled();
  expect(screen.queryByRole('menu')).toBeNull();
  expect(bubble().style.transform).toBe('');
});

test('a drag the browser took for itself is dropped', () => {
  render(<Bubble />);
  point('pointerDown', 100, 100);
  point('pointerMove', 200, 100);
  point('pointerCancel', 200, 100);
  point('pointerUp', 200, 100);
  expect(answered).not.toHaveBeenCalled();
});

test('a message that takes no answer still opens its menu, and is not dragged', () => {
  render(<Bubble answers={false} />);
  drag([100, 100], [300, 100]);
  expect(bubble().style.transform).toBe('');
  fireEvent.contextMenu(bubble());
  expect(screen.getAllByRole('menuitem').map((i) => i.textContent)).toEqual(['Copy']);
});

test('a link keeps the browser\'s own menu, pressed long or right-clicked', () => {
  render(<Bubble />);
  const link = screen.getByRole('link');
  point('pointerDown', 100, 100, link);
  act(() => { vi.advanceTimersByTime(PRESS_MS); });
  expect(fireEvent.contextMenu(link)).toBe(true);
  expect(screen.queryByRole('menu')).toBeNull();
});

// With words selected the menu acts on those alone; the browser keeps its own where the selection is not this bubble's to answer with.
describe('words selected in a bubble', () => {
  const picked = vi.fn();
  const copied = vi.fn(async (_: string) => undefined);
  function Selectable({ answers = true }: { answers?: boolean }) {
    const menu = useBubbleMenu('one two three', { label: 'Reply', run: answered, runPicked: answers ? picked : undefined });
    return <><div data-testid="bubble" {...menu.bubble}><p>one two</p><p>three</p></div><p data-testid="next">after</p>{menu.menu}</>;
  }
  function select(from: Node, start: number, to: Node, end: number) {
    window.getSelection()!.setBaseAndExtent(from, start, to, end);
  }
  const words = () => bubble().querySelector('p')!.firstChild!;
  function rightDown() {
    const event = createEvent.pointerDown(bubble(), { bubbles: true });
    for (const [key, value] of Object.entries({ button: 2, pointerType: 'mouse' })) Object.defineProperty(event, key, { value });
    fireEvent(bubble(), event);
  }

  beforeEach(() => Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: copied } }));
  afterEach(() => {
    window.getSelection()!.removeAllRanges();
    picked.mockClear();
    copied.mockClear();
  });

  test('are what Copy copies and Reply answers', () => {
    render(<Selectable />);
    select(words(), 4, words(), 7);
    rightDown();
    fireEvent.contextMenu(bubble());
    fireEvent.click(screen.getByRole('menuitem', { name: 'Copy' }));
    expect(copied).toHaveBeenCalledWith('two');
    fireEvent.click(screen.getByRole('menuitem', { name: 'Reply' }));
    expect(picked).toHaveBeenCalledWith('two');
    expect(answered).not.toHaveBeenCalled();
  });

  test('count as inside when a triple click ends at the start of what follows', () => {
    render(<Selectable />);
    select(bubble().querySelectorAll('p')[1].firstChild!, 0, screen.getByTestId('next'), 0);
    fireEvent.contextMenu(bubble());
    fireEvent.click(screen.getByRole('menuitem', { name: 'Reply' }));
    expect(picked).toHaveBeenCalledWith('three');
  });

  test('keep the browser\'s menu when they run past the bubble, or the message is answered only whole', () => {
    const { unmount } = render(<Selectable />);
    select(words(), 4, screen.getByTestId('next').firstChild!, 3);
    expect(fireEvent.contextMenu(bubble())).toBe(true);
    expect(screen.queryByRole('menu')).toBeNull();
    unmount();
    render(<Selectable answers={false} />);
    select(words(), 4, words(), 7);
    expect(fireEvent.contextMenu(bubble())).toBe(true);
    expect(screen.queryByRole('menu')).toBeNull();
  });

  test('do not count when the right press itself selected them', () => {
    render(<Selectable />);
    rightDown();
    select(words(), 4, words(), 7);
    fireEvent.contextMenu(bubble());
    fireEvent.click(screen.getByRole('menuitem', { name: 'Reply' }));
    expect(answered).toHaveBeenCalledTimes(1);
    expect(picked).not.toHaveBeenCalled();
  });
});
