// Rule: a command that only takes long is its call and nothing more; an agent, however its task is told, is a task of its own.
// incident — 2026-12-28: a Bash call that ran for about three seconds got a "subagent" line beside it. The messages are what
// SDK 0.3.354 was seen to send.
import { describe, expect, it } from 'vitest';
import { Translator, type SdkMessage } from '../src/translate.js';

function play(...messages: SdkMessage[]) {
  const t = new Translator('t1', () => 0);
  return messages.flatMap((m) => t.message(m).events).map((e) => ({ type: e.type, ...(e.item as Record<string, unknown>) }));
}

const call = (id: string, name: string, parent: string | null = null): SdkMessage => ({
  type: 'assistant', parent_tool_use_id: parent, message: { id: `m-${id}`, content: [{ type: 'tool_use', id, name, input: {} }] },
});
const started = (id: string, callId: string, rest: object): SdkMessage => ({
  type: 'system', subtype: 'task_started', task_id: id, tool_use_id: callId, description: id, ...rest,
});
const tasks = (items: ReturnType<typeof play>) => items.filter((i) => (i as { type: string }).type === 'task');

describe('what Claude calls a task', () => {
  it('gives no task for a slow command, alone or inside a sub-agent, whether it ends well or not', () => {
    for (const status of ['completed', 'failed', 'stopped']) {
      expect(tasks(play(
        call('c1', 'Bash'),
        started('b1', 'c1', { task_type: 'local_bash', is_backgrounded: false }),
        { type: 'system', subtype: 'task_notification', task_id: 'b1', tool_use_id: 'c1', status },
      ))).toEqual([]);
    }
    expect(tasks(play(
      call('a1', 'Agent'),
      started('s1', 'a1', { task_type: 'local_agent', is_backgrounded: false }),
      call('c1', 'Bash', 'a1'),
      started('b1', 'c1', { task_type: 'local_bash', is_backgrounded: false, parent_task_id: 's1' }),
    )).map((i) => (i as { id?: string }).id)).toEqual(['s1']);
  });

  it('tells a command by its call when the task does not name its kind', () => {
    expect(tasks(play(call('c1', 'Bash'), started('b1', 'c1', {})))).toEqual([]);
  });

  it('keeps a sub-agent a task whichever call began it, and hangs its calls on it', () => {
    const items = play(
      call('m1', 'SendMessage'),
      started('s1', 'm1', { task_type: 'local_agent', is_backgrounded: true }),
      call('c1', 'Bash', 'm1'),
    );
    expect(tasks(items)).toEqual([{ type: 'task', id: 's1', title: 's1', state: 'run', parentId: 'm1' }]);
    expect(items.at(-1)).toMatchObject({ id: 'c1', parentId: 's1' });
  });
});
