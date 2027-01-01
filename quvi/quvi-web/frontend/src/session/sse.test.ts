import { expect, test } from 'vitest';
import { parseSse } from './sse';

test('events are cut at blank lines and a half event waits for the next chunk', () => {
  const first = parseSse('id: 1\ndata: {"seq":1,"type":"ping"}\n\nid: 2\ndata: {"seq":2,"ty');
  expect(first.events.map((e) => e.seq)).toEqual([1]);

  const second = parseSse(first.rest + 'pe":"ping"}\n\n');
  expect(second.events.map((e) => e.seq)).toEqual([2]);
  expect(second.rest).toBe('');
});

test('a broken or shapeless event is skipped and the stream goes on', () => {
  const { events } = parseSse('data: {nope\n\ndata: {"x":1}\n\n: comment\n\ndata: {"seq":3,"type":"ping"}\n\n');
  expect(events.map((e) => e.seq)).toEqual([3]);
});
