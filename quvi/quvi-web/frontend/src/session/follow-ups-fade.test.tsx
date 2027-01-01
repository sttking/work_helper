import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { FollowUps } from './FollowUps';
import type { FollowUpsEntry } from './types';

// invariant — only the end that hides a question fades: a fade over the first or the last one would say there is more.

afterEach(() => { vi.restoreAllMocks(); });

test('fades the end that has more, both in the middle, and neither when all fit', () => {
  let wide = 500;
  vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockImplementation(() => wide);
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(300);
  const draw = (id: string) => <FollowUps entry={{ type: 'followUps', id, questions: ['one', 'two'] } as FollowUpsEntry} leaving={false} onSend={() => true} onEdit={() => {}} />;
  const { rerender } = render(draw('a'));
  const list = screen.getByRole('list');
  const ends = () => [list.hasAttribute('data-before'), list.hasAttribute('data-after')];
  const to = (x: number) => { list.scrollLeft = x; fireEvent.scroll(list); };
  expect(ends()).toEqual([false, true]);
  to(100);
  expect(ends()).toEqual([true, true]);
  to(200);
  expect(ends()).toEqual([true, false]);
  to(0);
  wide = 300;
  rerender(draw('b'));
  expect(ends()).toEqual([false, false]);
});
