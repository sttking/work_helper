import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

// jsdom has no popover: a stand-in for the browser's, there before the part looks for it.
const shown = vi.hoisted(() => {
  const set = new Set<Element>();
  HTMLElement.prototype.showPopover = function show() { set.add(this); };
  HTMLElement.prototype.hidePopover = function hide() { set.delete(this); };
  const matches = Element.prototype.matches;
  Element.prototype.matches = function match(selector: string) {
    return selector === ':popover-open' ? set.has(this) : matches.call(this, selector);
  };
  return set;
});
import { Menu } from './Menu';

const LIST = { width: 160, height: 140 };
let trigger = { top: 0, left: 0 };
const rect = (top: number, left: number, width: number, height: number) => ({ top, left, width, height, right: left + width, bottom: top + height, x: left, y: top }) as DOMRect;

beforeEach(() => {
  window.innerWidth = 1000;
  window.innerHeight = 600;
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function box(this: Element) {
    if (this.classList.contains('menu__trigger')) return rect(trigger.top, trigger.left, 24, 24);
    if (this.classList.contains('menu__list')) return rect(0, 0, LIST.width, LIST.height);
    return rect(100, 0, 260, 300);
  });
});
afterEach(() => { cleanup(); shown.clear(); vi.restoreAllMocks(); });

function open(at: typeof trigger, props: { alignStart?: boolean; up?: boolean } = {}) {
  trigger = at;
  render(<div data-testid="scroller"><Menu {...props} items={[{ label: 'Rename', onSelect: () => {} }, { label: 'Delete', onSelect: () => {} }]} /></div>);
  fireEvent.click(screen.getByRole('button', { name: 'More actions' }));
  return screen.getByRole('menu');
}
const at = (list: HTMLElement) => [list.style.top, list.style.left];

// Incident 2026-12-28: a menu in the sidebar was cut by the scroll box around it, and only its first item could be read.
test('the open list stands over the screen, and leaves it when it closes', () => {
  const list = open({ top: 200, left: 300 });
  expect(shown.has(list)).toBe(true);
  expect(at(list)).toEqual(['228px', '164px']);
  fireEvent.keyDown(list, { key: 'Escape' });
  expect(shown.has(list)).toBe(false);
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'More actions' }));
});

test('the list stays inside the window', () => {
  expect(at(open({ top: 560, left: 300 }))).toEqual(['416px', '164px']);
  cleanup();
  expect(at(open({ top: 200, left: 20 }))).toEqual(['228px', '8px']);
  cleanup();
  expect(at(open({ top: 200, left: 970 }, { alignStart: true }))).toEqual(['228px', '832px']);
  cleanup();
  expect(at(open({ top: 20, left: 300 }, { up: true }))).toEqual(['48px', '164px']);
  cleanup();
  window.innerHeight = 200;
  const list = open({ top: 80, left: 300 });
  expect([list.style.maxHeight, list.style.overflowY]).toEqual(['84px', 'auto']);
});

test('the list follows its trigger while the box around it scrolls, and closes when the trigger is scrolled away', () => {
  const list = open({ top: 200, left: 300 });
  trigger = { top: 150, left: 300 };
  fireEvent.scroll(screen.getByTestId('scroller'));
  expect(at(list)).toEqual(['178px', '164px']);
  trigger = { top: 60, left: 300 };
  fireEvent.scroll(screen.getByTestId('scroller'));
  expect(shown.has(list)).toBe(false);
});

test('a scroll elsewhere on the screen leaves the list alone', () => {
  const list = open({ top: 200, left: 300 });
  trigger = { top: 60, left: 300 };
  const other = document.body.appendChild(document.createElement('div'));
  fireEvent.scroll(other);
  other.remove();
  expect(shown.has(list)).toBe(true);
});
