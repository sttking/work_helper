// Purpose: invariant — the agent is told of an answer only when the person asked for it, it ended while the conversation was open, and it
// did not stand in view, of a window in front, for as long as its length takes; what stood there, in the conversation or its tab, is not told.
// Rule: SHL-C25
import { cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { usePassedAnswers } from './passedAnswers';
import { emptySession, type Row, type SessionState } from './reducer';

let top: number;
let focused: boolean;
beforeEach(() => {
  vi.useFakeTimers({ now: 100_000 });
  top = 100;
  focused = true;
  vi.spyOn(document, 'hasFocus').mockImplementation(() => focused);
  document.elementFromPoint = () => null;
  document.body.innerHTML = '<div data-row="t1-a"></div>';
  document.querySelector('[data-row]')!.getBoundingClientRect = () => new DOMRect(0, top, 600, 200);
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
  document.body.innerHTML = '';
});

const row = (turn: string, key: string, entry: object): Row => ({ key: `${turn}-${key}`, workflowId: turn, entry }) as unknown as Row;
const turn = (id: string, asked: object = {}) => [row(id, 'u', { type: 'userMessage', id: `${id}-u`, text: 'How much?', ...asked }),
  row(id, 'a', { type: 'agentMessage', id: `${id}-a`, text: 'x'.repeat(50) })];
const at = (workflowId: string | null, ...entries: Row[]): SessionState => ({ ...emptySession, workflowId, entries });
function watch(state: SessionState) {
  const hook = renderHook(({ now }) => usePassedAnswers(now, true), { initialProps: { now: state } });
  return { to: (now: SessionState) => hook.rerender({ now }), told: () => hook.result.current()?.map((answer) => answer.id) };
}

test('an answer that stood in view long enough is not told; one that did not is, until it does', () => {
  const screen = watch(at('t1', ...turn('t1')));
  screen.to(at(null, ...turn('t1')));
  vi.advanceTimersByTime(1000);
  expect(screen.told()).toEqual(['t1']);
  vi.advanceTimersByTime(1500);
  expect(screen.told()).toBeUndefined();
});

test.each<[string, () => void]>([
  ['scrolled out of view', () => { top = 5000; }],
  ['behind another window', () => { focused = false; }],
  ['under something else', () => { document.elementFromPoint = () => document.body; }],
])('an answer %s stays one that passed', (_, put) => {
  put();
  const screen = watch(at('t1', ...turn('t1')));
  screen.to(at(null, ...turn('t1')));
  vi.advanceTimersByTime(30_000);
  expect(screen.told()).toEqual(['t1']);
});

test('turns that reach the screen whole, after a lost connection, are told in the order they were asked; older ones read in later are not', () => {
  top = 5000;
  const screen = watch(at(null, ...turn('t1')));
  const now = [...turn('t1'), ...turn('t2'), ...turn('t3')];
  screen.to(at(null, ...now));
  screen.to(at(null, ...turn('t0'), ...now));
  vi.advanceTimersByTime(5000);
  expect(screen.told()).toEqual(['t2', 't3']);
});

test('news, a turn still running and what ended before the conversation was opened are not told', () => {
  top = 5000;
  const old = turn('t0');
  const news = turn('t1', { origin: 'report' });
  const screen = watch(at(null, ...old));
  screen.to(at('t1', ...old, ...news));
  screen.to(at('t2', ...old, ...news, ...turn('t2')));
  vi.advanceTimersByTime(5000);
  expect(screen.told()).toBeUndefined();
});
