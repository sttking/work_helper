// Purpose: domain — what the person did on the screen is told apart from what the voice had the page do.
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { OnScreen, shows } from './onScreen';

const moved = vi.fn();
const at = (part: string, more = {}) => ({ structuredContent: { part, ...more } });
let screen: OnScreen;
beforeEach(() => { vi.useFakeTimers(); screen = new OnScreen(at('a'), moved); });
afterEach(() => { vi.useRealTimers(); vi.clearAllMocks(); });

it('takes only where the person stopped, and tells it to the model as theirs', () => {
  for (const part of ['b', 'c', 'd']) { screen.says(at(part)); vi.advanceTimersByTime(300); }
  expect(moved).not.toHaveBeenCalled();
  vi.advanceTimersByTime(500);
  expect(moved.mock.calls).toEqual([[{ part: 'd' }]]);
  expect(screen.look().result).toMatchObject({ shows: '{"part":"d"}', changedLastBy: 'the person', personDidLast: '{"part":"d"}' });
  expect([screen.news(), screen.news()]).toEqual(['{"part":"d"}', '']);
});

it('does not take for the person\'s what comes with a call of the voice, also a little after it', async () => {
  await screen.during({ part: 'b' }, Promise.resolve());
  vi.advanceTimersByTime(300);
  screen.says(at('b', { sum: 3 }));
  screen.says(at('b', { sum: 3 }));
  vi.advanceTimersByTime(1_000);
  expect(moved).not.toHaveBeenCalled();
  expect(screen.look().result).toMatchObject({ changedLastBy: 'you, or nobody' });
});

it('gives way to a person who presses while the voice has the page do something', async () => {
  let done!: () => void;
  const call = screen.during({ part: 'b' }, new Promise<void>((r) => { done = r; }));
  screen.says(at('f'));
  screen.says(at('b'));
  done();
  await call;
  vi.advanceTimersByTime(500);
  expect(moved.mock.calls).toEqual([[{ part: 'f' }]]);
});

it('knows a step by all that was asked for being shown', () => {
  expect([shows({ part: 'a', region: 'x' }, { part: 'a' }), shows({ region: 'x' }, { part: 'a' }), shows({ part: 'a' }, {})]).toEqual([true, false, false]);
});
