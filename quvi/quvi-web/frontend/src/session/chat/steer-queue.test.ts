// Ported from web_quvi chat-steer-queue.test.mjs, the cases that still have a counterpart.
// refactor-safety — the waiting row of messages sent into a running answer: a message the answer takes in leaves the row once
// (the same words sent twice wait twice), each conversation has its own row, and only the running turn has waiting messages,
// while a send still on its way stays. The original's cases on the reply's `steer.taken`, resend, give-back and
// hold-while-away have none: the agent reports a taken message on one path only and decides itself what an untaken one becomes.
import { afterEach, expect, test } from 'vitest';
import { steerQueue, waitingRow } from './steer-queue';

const texts = (sessionId: string) => steerQueue.entries(sessionId).map((e) => e.text);

afterEach(() => {
  for (const id of ['s1', 's2']) for (const e of [...steerQueue.entries(id)]) steerQueue.drop(id, e);
});

test('a message the answer takes in leaves the row', () => {
  const e = steerQueue.add('s1', 'show it as a table');
  steerQueue.sentInto('s1', e, 'w1');
  steerQueue.taken('s1', 'show it as a table', 'w1');
  expect(texts('s1')).toEqual([]);
});

test('the same words sent twice wait twice — taking one in leaves the other', () => {
  steerQueue.sentInto('s1', steerQueue.add('s1', 'again'), 'w1');
  steerQueue.sentInto('s1', steerQueue.add('s1', 'again'), 'w1');
  steerQueue.taken('s1', 'again', 'w1');
  expect(texts('s1')).toEqual(['again']);
});

test('taken in before its send answered, it still leaves the row', () => {
  steerQueue.add('s1', 'quick');
  steerQueue.taken('s1', 'quick', 'w1');
  expect(texts('s1')).toEqual([]);
});

test('a message taken in by another turn is not this one', () => {
  steerQueue.sentInto('s1', steerQueue.add('s1', 'again'), 'w2');
  steerQueue.taken('s1', 'again', 'w1');
  expect(texts('s1')).toEqual(['again']);
});

test('each conversation has its own row', () => {
  steerQueue.add('s1', 'a');
  steerQueue.add('s2', 'b');
  steerQueue.taken('s1', 'b', 'w1');
  expect(texts('s1')).toEqual(['a']);
  expect(texts('s2')).toEqual(['b']);
});

test('a turn that begins drops what waited for the one before; a send still on its way stays', () => {
  steerQueue.sentInto('s1', steerQueue.add('s1', 'a'), 'w1');
  steerQueue.add('s1', 'b');
  steerQueue.sentInto('s1', steerQueue.add('s1', 'c'), 'w2');
  steerQueue.settle('s1', 'w2');
  expect(texts('s1')).toEqual(['b', 'c']);
});

test('only the turn that runs now has words waiting, whenever the send answered', () => {
  const row = (running: string | null, told: string[] = []) => waitingRow(told, steerQueue.entries('s1'), running).map((e) => e.text);
  const late = steerQueue.add('s1', 'late');
  expect(row('w1')).toEqual(['late']);
  steerQueue.settle('s1', 'w2');
  steerQueue.sentInto('s1', late, 'w1');
  expect(row('w2')).toEqual([]);
  expect(row(null, ['told'])).toEqual([]);

  steerQueue.sentInto('s1', steerQueue.add('s1', 'no turn named'), undefined);
  expect(row(null)).toEqual([]);
});

test('a message the agent says waits and this screen sent stands once, the same words sent twice twice', () => {
  const row = (told: string[], mine: string[]) => waitingRow(told, mine.map((text) => ({ text })), 'w1').map((e) => e.text);
  expect(row(['a', 'b'], [])).toEqual(['a', 'b']);
  expect(row(['a'], ['a', 'c'])).toEqual(['a', 'c']);
  expect(row(['a'], ['a', 'a'])).toEqual(['a', 'a']);
  expect(row([], ['a'])).toEqual(['a']);
});
