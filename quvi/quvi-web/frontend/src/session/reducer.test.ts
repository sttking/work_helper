import { expect, test } from 'vitest';
import { applyEvent, emptySession, isRetracted, isThinking, latestCutOff, retractFrom, runningTool, toolElapsedMs, type SessionState } from './reducer';
import type { StreamEvent } from './types';

function fold(events: StreamEvent[], now = 0): SessionState {
  return events.reduce((s, e) => applyEvent(s, e, now), emptySession);
}

const started: StreamEvent[] = [
  { seq: 1, type: 'workflow.started', workflowId: 't1' },
  { seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'RunQuery', state: 'run', startedAt: 1000 } },
];

test('a replayed event that was already seen changes nothing', () => {
  const once = fold(started);
  const twice = started.reduce((s, e) => applyEvent(s, e, 0), once);
  expect(twice).toBe(once);
});

test('a running tool shows until its item completes, and a progress signal is dropped with it', () => {
  const running = fold([...started, { seq: 3, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 5000, at: 6000 }], 7000);
  expect(runningTool(running)?.id).toBe('tc1');
  expect(running.signals.tc1).toEqual({ elapsedMs: 5000, receivedAt: 7000 });

  const done = applyEvent(running, {
    seq: 4, type: 'node.completed', workflowId: 't1',
    node: { type: 'toolCall', id: 'tc1', name: 'RunQuery', state: 'fail', stopReason: 'person' },
  }, 8000);
  expect(runningTool(done)).toBeNull();
  expect(done.signals).toEqual({});
  expect(done.entries).toHaveLength(1);
});

test('a tool left in run state after its turn ended is not running', () => {
  const ended = fold([...started, { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'interrupted' }]);
  expect(runningTool(ended)).toBeNull();
  expect(ended.workflowId).toBeNull();
});

test('the model is thinking while a turn runs with no tool and no open question', () => {
  expect(isThinking(fold([{ seq: 1, type: 'workflow.started', workflowId: 't1' }]))).toBe(true);
  expect(isThinking(fold(started))).toBe(false);
  expect(isThinking(fold([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'question', id: 'q1', kind: 'ask', prompt: '?', state: 'open' } },
  ]))).toBe(false);
  expect(isThinking(emptySession)).toBe(false);
});

// Locks: a question the turn does not wait on leaves the turn working, and stays open when the turn ends.
test('an async question neither stops the turn from thinking nor closes with it', () => {
  const asked = fold([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.completed', workflowId: 't1', node: { type: 'question', id: 'q1', kind: 'ask', prompt: '?', state: 'open', async: true } },
  ]);
  expect(isThinking(asked)).toBe(true);
  const ended = applyEvent(asked, { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'completed' }, 0);
  expect(ended.entries[0].entry).toMatchObject({ state: 'open' });
});

test('elapsed counts on from the last signal, or from the start time before any signal', () => {
  const tool = { type: 'toolCall' as const, id: 'tc1', name: 'x', state: 'run' as const, startedAt: 1000 };
  expect(toolElapsedMs(tool, undefined, 4000)).toBe(3000);
  expect(toolElapsedMs(tool, { elapsedMs: 5000, receivedAt: 7000 }, 9000)).toBe(7000);
});

test('deltas append to the message text; unknown events and unknown items are kept without failing', () => {
  const s = fold([
    { seq: 1, type: 'message.started', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: '', phase: 'final' } },
    { seq: 2, type: 'message.delta', messageId: 'a1', text: 'Hel' },
    { seq: 3, type: 'message.delta', messageId: 'a1', text: 'lo' },
    { seq: 4, type: 'something.new' },
    { seq: 5, type: 'node.started', workflowId: 't1', node: { type: 'hologram' } },
  ]);
  expect((s.entries[0].entry as { text: string }).text).toBe('Hello');
  expect(s.entries).toHaveLength(2);
  expect(s.lastSeq).toBe(5);
});

// 질문 고치기 — 화면은 서버가 다시 읽어 줄 때와 같은 모양으로 그 자리를 접는다: 말은 물러난 표시를 달고 남고, 그 밖의 항목은 빠진다.
const twoTurns: StreamEvent[] = [
  { seq: 1, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'first' } },
  { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'one' } },
  { seq: 3, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'second' } },
  { seq: 4, type: 'node.completed', workflowId: 't2', node: { type: 'toolCall', id: 'tc2', name: 'RunQuery', state: 'ok' } },
  { seq: 5, type: 'message.completed', workflowId: 't2', message: { type: 'agentMessage', id: 'a2', text: 'two' } },
];

test('taking back from a message marks it and what follows, drops the nodes there, and leaves what came before', () => {
  const cut = retractFrom(fold(twoTurns), 'u2');
  expect(cut.entries.map((r) => [r.entry.id, isRetracted(r)])).toEqual([['u1', false], ['a1', false], ['u2', true], ['a2', true]]);
});

test('what the stopped workflow still sends after the cut arrives taken back, and a new workflow does not', () => {
  const cut = retractFrom(fold([...twoTurns, { seq: 6, type: 'workflow.started', workflowId: 't2' }]), 'u2');
  const late = [
    { seq: 7, type: 'node.completed', workflowId: 't2', node: { type: 'notice', id: 'n1', level: 'warn', text: 'stopped' } },
    { seq: 8, type: 'message.completed', workflowId: 't2', message: { type: 'agentMessage', id: 'a3', text: 'late' } },
    { seq: 9, type: 'message.completed', workflowId: 't3', message: { type: 'userMessage', id: 'u3', text: 'second, edited' } },
  ] satisfies StreamEvent[];
  const s = late.reduce((st, e) => applyEvent(st, e, 0), cut);
  expect(s.entries.map((r) => [r.entry.id, isRetracted(r)]))
    .toEqual([['u1', false], ['a1', false], ['u2', true], ['a2', true], ['a3', true], ['u3', false]]);
});

// 다른 화면에서 질문을 고쳤다 — 이 화면도 옛 질문과 답을 살아 있는 것으로 보이지 않는다.
test('a cut made on another screen folds the same place here, and an earlier answer shared below it stays', () => {
  const shared = { seq: 6, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1b', text: 'shared late' } };
  const s = fold([...twoTurns, shared, { seq: 7, type: 'messages.retracted', entryId: 'u2', workflowIds: ['t2'] },
    { seq: 8, type: 'message.completed', workflowId: 't2', message: { type: 'agentMessage', id: 'a3', text: 'late' } },
    { seq: 9, type: 'message.completed', workflowId: 't3', message: { type: 'userMessage', id: 'u3', text: 'second, edited' } }]);
  expect(s.entries.map((r) => [r.entry.id, isRetracted(r)])).toEqual([['u1', false], ['a1', false], ['u2', true], ['a2', true],
    ['a1b', false], ['a3', true], ['u3', false]]);
});

test('a cut at a message that joined a turn keeps what that turn had above it', () => {
  const s = fold([...twoTurns,
    { seq: 6, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2b', text: 'also this' } },
    { seq: 7, type: 'node.completed', workflowId: 't2', node: { type: 'toolCall', id: 'tc3', name: 'RunQuery', state: 'ok' } },
    { seq: 8, type: 'messages.retracted', entryId: 'u2b', workflowIds: [] }]);
  expect(s.entries.map((r) => [r.entry.id, isRetracted(r)]))
    .toEqual([['u1', false], ['a1', false], ['u2', false], ['tc2', false], ['a2', false], ['u2b', true]]);
});

test('taking back an entry this screen does not have changes nothing', () => {
  const s = fold(twoTurns);
  expect(retractFrom(s, 'nope')).toBe(s);
});

test('the data agent steps of a call are the last ones sent, a signal without steps keeps them, and they outlive the call and the turn', () => {
  const steps = [{ step: 'sqlAgent', tool: 'sql.execute', status: 'active', durationMs: 10 }];
  const waiting = fold([...started, { seq: 3, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 3000, steps }]);
  expect(waiting.steps.tc1).toEqual(steps);

  const more = [...steps, { step: 'sqlAgent', tool: 'tables.schema', status: 'completed', durationMs: 20 }];
  const later = applyEvent(waiting, { seq: 4, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 6000, steps: more }, 0);
  expect(later.steps.tc1).toEqual(more);
  expect(applyEvent(later, { seq: 5, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 9000 }, 0).steps.tc1).toEqual(more);

  const ended = applyEvent(applyEvent(later, {
    seq: 6, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok' },
  }, 0), { seq: 7, type: 'workflow.completed', workflowId: 't1' }, 0);
  expect(ended.signals).toEqual({});
  expect(ended.steps.tc1).toEqual(more);
});

test('a data response an earlier turn made, sent again by a later turn, leaves the earlier turn\'s card as it was', () => {
  const first = { type: 'dataResponse' as const, id: 'dr_1', text: 'Sales.', parts: [{ text: 'Sales' }, { text: '1', expression: 'x' }] };
  const s = fold([
    { seq: 1, type: 'node.completed', workflowId: 't1', node: first },
    { seq: 2, type: 'node.completed', workflowId: 't2', node: { type: 'dataResponse', id: 'dr_1', text: 'Sales.' } },
  ]);
  expect(s.entries).toHaveLength(1);
  expect(s.entries[0]).toMatchObject({ workflowId: 't1', entry: first });
});

// Rule: CCH-I30a
test('a turn the server cut off or a person stopped ends with one notice at that place, only the cut-off one offers to continue, and a replay adds no second', () => {
  const cut: StreamEvent = { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'interrupted', error: { code: 'workflow.restarted' } };
  const after = fold([...started, cut]);
  expect(after.workflowId).toBeNull();
  expect(after.entries.filter((e) => e.entry.type === 'notice')).toHaveLength(1);
  expect(latestCutOff(after.entries, false)?.code).toBe('workflow.restarted');
  expect(latestCutOff(after.entries, true)).toBeNull();
  expect(applyEvent(after, cut, 0)).toBe(after);

  const stop: StreamEvent = { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'interrupted' };
  const stopped = fold([...started, stop]);
  expect(stopped.entries.map((e) => [e.workflowId, e.entry.type, (e.entry as { code?: string }).code]))
    .toEqual([['t1', 'toolCall', undefined], ['t1', 'notice', 'workflow.stopped']]);
  expect(applyEvent(stopped, stop, 0)).toBe(stopped);
  expect(latestCutOff(stopped.entries, false)).toBeNull();
});

test('the continue offer stands only while the cut-off line is the last thing said', () => {
  const cut: StreamEvent = { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'interrupted', error: { code: 'workflow.owner_lost' } };
  const spoken = applyEvent(fold([...started, cut]), {
    seq: 4, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u9', text: 'again' },
  }, 0);
  expect(latestCutOff(spoken.entries, false)).toBeNull();
});
