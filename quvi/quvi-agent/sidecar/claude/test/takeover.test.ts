// invariant — a turn that goes from one agent to the next is written down whole and once: what the first confirmed is not told
// again, what it did not is, and what could not be kept is said to be missing. An agent that was replaced moves nothing.
//
// Rule: AGH-C10b

import { describe, expect, it } from 'vitest';
import { createSession } from '../src/session.js';
import type { JsonObject } from '../src/wire.js';
import { FakeClaude } from './support/fake-claude.js';
import { SESSION_ID, TestConn, steppingClock } from './support/scenario.js';

const LIFE = 'life-1';

function setup(bounds: { keptMaxEvents?: number; keptMaxChars?: number } = {}) {
  const fake = new FakeClaude();
  const session = createSession({
    query: fake.query,
    env: {},
    cwd: '/work/space',
    newSessionId: () => SESSION_ID,
    newLife: () => LIFE,
    now: steppingClock(),
    ...bounds,
  });
  const agent = () => {
    const conn = new TestConn();
    const send = (o: object) => session.handle(conn, JSON.stringify({ id: 'r', ...o }));
    return {
      conn,
      send,
      open: (extra: object = {}) =>
        send({ op: 'open', conversationId: 'conv-1', orchestratorSessionId: SESSION_ID, relay: { url: 'http://x' }, numbered: true, ...extra }),
      events: () => conn.lines.filter((l) => l.seq != null),
      of: (type: string) => conn.lines.filter((l) => l.type === type),
    };
  };
  const piece = (text: string) =>
    fake.push({ type: 'stream_event', event: { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text } }, parent_tool_use_id: null });
  const message = (id: string) => fake.push({ type: 'stream_event', event: { type: 'message_start', message: { id } }, parent_tool_use_id: null });
  const whole = (id: string, text: string) =>
    fake.push({ type: 'assistant', message: { id, role: 'assistant', content: [{ type: 'text', text }] }, parent_tool_use_id: null });
  const end = () => fake.push({ type: 'result', subtype: 'success', is_error: false, result: 'ok', usage: {} });
  return { fake, session, agent, piece, message, whole, end };
}

const seqs = (events: JsonObject[]) => events.map((e) => e.seq as number);
const upTo = (n: number) => Array.from({ length: n }, (_, i) => i + 1);

describe('a turn handed from one agent to the next', () => {
  it.each([0, 1, 3, 4, 5])('misses nothing and repeats nothing when the first wrote down %i events', async (written) => {
    const { session, agent, message, piece, whole, end } = setup();
    const first = agent();
    await first.open({ ownerEpoch: 1 });
    await first.send({ op: 'say', text: 'go' });
    await message('m');
    await piece('one ');
    await piece('two ');
    expect(seqs(first.events())).toEqual(upTo(5));
    if (written > 0) await first.send({ op: 'ack', seq: written });
    session.detach(first.conn);
    await piece('three');
    await whole('m', 'one two three');

    const second = agent();
    await second.open({ ownerEpoch: 2, life: LIFE, afterSeq: written });
    await end();
    expect(second.of('opened')[0]).toMatchObject({ life: LIFE, attached: true, state: 'running', turnId: 't1' });
    expect(second.of('gap')).toEqual([]);
    const together = [...first.events().slice(0, written), ...second.events()];
    expect(seqs(together)).toEqual(upTo(together.length));
    expect(together.filter((e) => e.type === 'item.delta').map((e) => e.text).join('')).toBe('one two three');
    expect(together.filter((e) => e.type === 'turn.completed')).toHaveLength(1);
  });

  it('is given again what was told and not confirmed, when the first agent died with its confirmation unsent', async () => {
    const { session, agent, message, piece } = setup();
    const first = agent();
    await first.open();
    await first.send({ op: 'say', text: 'go' });
    await message('m');
    await piece('one');
    await first.send({ op: 'ack', seq: 1 });
    session.detach(first.conn);
    // It had written up to 3 before it died.
    const second = agent();
    await second.open({ life: LIFE, afterSeq: 3 });
    expect(seqs(second.events())).toEqual([4]);
  });

  it('does not take a position in another process for one in this', async () => {
    const { session, agent } = setup();
    const first = agent();
    await first.open();
    await first.send({ op: 'say', text: 'go' });
    session.detach(first.conn);
    const second = agent();
    await second.open({ life: 'an-earlier-one', afterSeq: 900 });
    expect(seqs(second.events())).toEqual([1, 2]);
  });
});

describe('what could not be kept', () => {
  it('loses the pieces of a text that stands whole before anything else, and that is no gap', async () => {
    const { session, agent, message, piece, whole } = setup({ keptMaxEvents: 10 });
    const first = agent();
    await first.open();
    await first.send({ op: 'say', text: 'go' });
    await first.send({ op: 'ack', seq: 2 });
    session.detach(first.conn);
    await message('m');
    for (let i = 0; i < 8; i++) await piece('x');
    await whole('m', 'xxxxxxxx');
    await message('n');
    await piece('y');
    const second = agent();
    await second.open({ life: LIFE, afterSeq: 2 });
    expect(second.of('gap')).toEqual([]);
    expect(second.of('item.completed')).toHaveLength(1);
    expect(second.of('item.delta').map((d) => d.text)).toEqual(['y']);
  });

  it.each([{ keptMaxEvents: 10 }, { keptMaxChars: 1_000 }])('is told as a gap that reaches the first event that is there, with %o', async (bounds) => {
    const { session, agent, message, piece } = setup(bounds);
    const first = agent();
    await first.open();
    await first.send({ op: 'say', text: 'go' });
    await first.send({ op: 'ack', seq: 2 });
    session.detach(first.conn);
    await message('m');
    for (let i = 0; i < 40; i++) await piece('x');
    const second = agent();
    await second.open({ life: LIFE, afterSeq: 2 });
    const [gap] = second.of('gap');
    expect(gap).toMatchObject({ from: 3 });
    expect(second.events()[0].seq).toBe((gap.to as number) + 1);
    expect(second.conn.lines.map((l) => l.type).slice(0, 2)).toEqual(['opened', 'gap']);
  });

  it('is told for what an agent that does not number read in between', async () => {
    const { session, agent, message, piece } = setup();
    const first = agent();
    await first.open();
    await first.send({ op: 'say', text: 'go' });
    await first.send({ op: 'ack', seq: 2 });
    session.detach(first.conn);
    const old = agent();
    await old.open({ numbered: undefined });
    await message('m');
    await piece('x');
    session.detach(old.conn);
    await piece('y');
    const next = agent();
    await next.open({ life: LIFE, afterSeq: 2 });
    expect(next.of('gap')).toEqual([{ type: 'gap', from: 3, to: 4 }]);
    expect(seqs(next.events())).toEqual([5]);
  });
});

describe('an agent that does not number', () => {
  it('reads the lines it always read, and none that another agent was told already', async () => {
    const { session, agent, message, piece } = setup();
    const first = agent();
    await first.open();
    await first.send({ op: 'say', text: 'go' });
    session.detach(first.conn);
    await message('m');
    await piece('x');
    const old = agent();
    await old.open({ numbered: undefined });
    expect(old.of('opened')[0]).not.toHaveProperty('life');
    expect(old.conn.lines.slice(1).map((l) => l.type)).toEqual(['item.started', 'item.delta']);
    expect(old.events()).toEqual([]);
  });
});

describe('an agent that was replaced', () => {
  const refused = (id: string) => ({ type: 'error', id, code: 'stale_owner' });

  it('cannot attach again, and its close does not end the turn its successor runs', async () => {
    const { fake, session, agent, message, piece } = setup();
    const first = agent();
    await first.open({ ownerEpoch: 1 });
    await first.send({ op: 'say', text: 'go' });
    const second = agent();
    await second.open({ ownerEpoch: 2, life: LIFE, afterSeq: 2 });
    first.conn.lines.length = 0;
    for (const op of [{ op: 'close' }, { op: 'interrupt' }, { op: 'say', text: 'again' }, { op: 'ack', seq: 2 }, { op: 'refreshTurnCredentials', token: 't' }]) {
      expect(await first.send({ ...op, id: op.op })).toBeUndefined();
      expect(first.conn.lines.pop()).toMatchObject(refused(op.op));
    }
    await first.open({ ownerEpoch: 1, id: 'back' });
    expect(first.conn.lines.pop()).toMatchObject(refused('back'));
    expect(fake.interrupts).toBe(0);
    expect(session.state).toBe('running');
    await message('m');
    await piece('x');
    expect(second.of('item.delta')).toHaveLength(1);
  });

  it('does not make the requests that come right behind an open wait for its answer', async () => {
    const { session, agent } = setup();
    const first = agent();
    await first.open({ ownerEpoch: 1 });
    session.detach(first.conn);
    const second = agent();
    const all = [second.open({ ownerEpoch: 2 }), second.send({ op: 'say', id: 's', text: 'go' }), second.send({ op: 'close', id: 'c' })];
    expect((await Promise.all(all)).at(-1)).toBe('exit');
    expect(second.of('said')).toHaveLength(1);
    expect(second.of('error')).toEqual([]);
  });
});

describe('a confirmation', () => {
  it('of an event that was not told yet is refused', async () => {
    const { agent } = setup();
    const a = agent();
    await a.open();
    await a.send({ op: 'ack', id: 'k', seq: 5 });
    expect(a.of('error')[0]).toMatchObject({ id: 'k', code: 'bad_request' });
  });
});
