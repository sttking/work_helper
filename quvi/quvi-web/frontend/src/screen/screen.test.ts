// Purpose: invariant — what a person says takes along what stands on their screen at that moment, and the agent that asks again
// while it works is answered once by the page the person is on, whether that page shows the conversation or not. What it has done to
// the screen is done on the page the words were said on alone.
// Rule: SHL-C25, SHL-C30
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { StreamEvent } from '../session/types';

const wire = vi.hoisted(() => ({ fetch: vi.fn() }));
vi.mock('../auth/token', () => ({ authFetch: wire.fetch }));

import { sendMessage } from '../session/api';
import { applyEvent, emptySession } from '../session/reducer';
import { pressedForVoice } from '../voice/asked';
import { answerScreenLooks, followScreenLooks, leaveScreenLooks } from './looks';
import { screenNow, stateText, tellScreen } from './situation';

const bodies = (path: string) => wire.fetch.mock.calls.filter(([url]) => String(url).endsWith(path)).map(([, init]) => JSON.parse(init.body));
const settle = () => vi.advanceTimersByTimeAsync(0);
const native = (now: () => Promise<unknown>) => { (window as { quringNative?: unknown }).quringNative = { asks: { now } }; };
let untell: () => void;

beforeEach(() => {
  vi.useFakeTimers({ now: 100_000 });
  wire.fetch.mockImplementation(async () => new Response('{"workflowId":"w1","mode":"started"}'));
  untell = tellScreen(() => ({ view: { kind: 'app', id: 'a1', name: 'Board', shown: 'fill' } }));
});
afterEach(() => {
  untell();
  leaveScreenLooks('c1');
  delete (window as { quringNative?: unknown }).quringNative;
  vi.useRealTimers();
  vi.clearAllMocks();
});

it('words take along the screen as it is when they are said', async () => {
  const gone = tellScreen(() => ({ dialog: 'Delete the app' }));
  await sendMessage('c1', 'one');
  gone();
  await sendMessage('c1', 'two');
  const [one, two] = bodies('/messages');
  expect(one.screen).toEqual({ device: 'pc', view: { kind: 'app', id: 'a1', name: 'Board', shown: 'fill' }, dialog: 'Delete the app' });
  expect(two.screen.dialog).toBeUndefined();
});

it('in the desktop app they tell of its own windows, those just answered included', async () => {
  native(async () => ({ open: [], ended: [{ about: 'Run on dev1', conversation: 'Deploy', end: 'approved', at: 95_000 }] }));
  const sent = sendMessage('c1', 'one');
  await settle();
  await sent;
  expect(bodies('/messages')[0].screen.desktop).toEqual({ open: [], ended: [{ about: 'Run on dev1', conversation: 'Deploy', end: 'approved', secondsAgo: 5 }] });
});

it('what stands on such a window is told to the agent that looks and never with the words: with the names of the PC, or the reading without them, as the server asks', async () => {
  const read = vi.fn(async (id?: number) => [{ id: 3, about: 'Open a folder', shown: true, lines: id === 3 ? ['Which?', 'plan.xlsx'] : ['Which?'], buttons: [], ...(id === 3 ? {} : { onAsking: ['names'] }) }]);
  const asks = { now: async () => ({ open: [{ about: 'Open a folder', since: 0 }], ended: [] }), read, readForAgent: async () => [{ about: 'Open a folder', shown: true, lines: ['Which?'], buttons: [{ name: 'Open' }] }] };
  (window as { quringNative?: unknown }).quringNative = { asks };
  const sent = sendMessage('c1', 'one');
  await settle();
  await sent;
  expect(JSON.stringify(bodies('/messages')[0])).not.toContain('Which?');
  const look = async (id: string, name?: string) => {
    let state = applyEvent(emptySession, { seq: 1, type: 'workflow.started', workflowId: 'w1' } as StreamEvent, 0);
    state = applyEvent(state, { seq: 2, type: 'node.started', workflowId: 'w1', node: { type: 'canvasLook', id, mode: 'screen', name, state: 'open' } } as unknown as StreamEvent, 0);
    answerScreenLooks('c1', state);
    await vi.advanceTimersByTimeAsync(10);
    return JSON.parse(bodies('/answers').at(-1).answer).shape;
  };
  expect((await look('look-window', 'pc-names')).desktopWindows).toEqual([{ about: 'Open a folder', shown: true, lines: ['Which?', 'plan.xlsx'], buttons: [] }]);
  read.mockClear();
  expect(await look('look-window-without')).toMatchObject({ withoutPcNames: true, desktopWindows: [{ lines: ['Which?'], buttons: [{ name: 'Open' }] }] });
  (window as { quringNative?: unknown }).quringNative = { asks: { ...asks, readForAgent: undefined } };
  const older = await look('look-window-older');
  expect(older.desktopWindowsUnread).toEqual(['Open a folder']);
  expect(older).not.toHaveProperty('desktopWindows');
  expect(read).not.toHaveBeenCalled();
});

it('in a browser the agent that looks is told them over the server, by the same setting, and nothing where the app does not tell', async () => {
  const grant = { id: 3, about: 'Open a folder', shown: true, lines: ['Which?'], buttons: [], onAsking: ['names'] };
  let passed: (ask: { window?: number }) => object = ({ window: id }) => ({ linked: true, reads: true, windows: [id === 3 ? { ...grant, lines: ['Which?', 'plan.xlsx'], onAsking: undefined } : grant] });
  wire.fetch.mockImplementation(async (url: string, init: RequestInit) => new Response(String(url).endsWith('/desktop-asks') ? JSON.stringify(passed(JSON.parse(String(init.body)))) : '{}'));
  const look = async (id: string, name?: string) => {
    let state = applyEvent(emptySession, { seq: 1, type: 'workflow.started', workflowId: 'w1' } as StreamEvent, 0);
    state = applyEvent(state, { seq: 2, type: 'node.started', workflowId: 'w1', node: { type: 'canvasLook', id, mode: 'screen', name, state: 'open' } } as unknown as StreamEvent, 0);
    answerScreenLooks('c1', state);
    await vi.advanceTimersByTimeAsync(3_000);
    return JSON.parse(bodies('/answers').at(-1).answer).shape;
  };
  expect(await look('tab-names', 'pc-names')).toMatchObject({ desktopWindowsBeside: true, desktopWindows: [{ about: 'Open a folder', lines: ['Which?', 'plan.xlsx'] }] });
  const without = await look('tab-without');
  expect(without).toMatchObject({ withoutPcNames: true, desktopWindows: [{ lines: ['Which?'] }] });
  expect(JSON.stringify(without)).not.toContain('plan.xlsx');
  passed = () => ({ linked: true, reads: true });
  expect(await look('tab-silent')).not.toHaveProperty('desktopWindows');
});

it('words do not wait for a desktop app that does not answer', async () => {
  native(() => new Promise(() => undefined));
  const sent = sendMessage('c1', 'one');
  await vi.advanceTimersByTimeAsync(300);
  await sent;
  expect(bodies('/messages')[0].screen).not.toHaveProperty('desktop');
});

const started: StreamEvent = { seq: 1, type: 'workflow.started', workflowId: 'w1' } as StreamEvent;
const asks = (id: string, mode = 'screen', state = 'open', seq = 2) => ({ seq, type: 'node.started', workflowId: 'w1', node: { type: 'canvasLook', id, mode, state } }) as unknown as StreamEvent;
const after = (...events: StreamEvent[]) => events.reduce((state, e) => applyEvent(state, e, 0), emptySession);

it('answers the running turn once, and only what is asked of the screen', async () => {
  const state = after(started, asks('look-a'), asks('look-b', 'look', 'open', 3), asks('look-c', 'screen', 'stale', 4));
  answerScreenLooks('c1', state);
  answerScreenLooks('c1', state);
  await settle();
  const answers = bodies('/answers');
  expect(answers.map((a) => a.questionId)).toEqual(['look-a']);
  expect(JSON.parse(answers[0].answer)).toMatchObject({ ok: true, shape: { view: { kind: 'app', name: 'Board' } } });
});

it('works the page the words were said on, once, and no other page', async () => {
  const step = (id: string, workflowId: string) => ({ seq: 9, type: 'node.started', workflowId, node: { type: 'canvasLook', id, mode: 'screen', actions: [{ action: 'look' }], state: 'open' } }) as unknown as StreamEvent;
  const word = (seq: number, workflowId: string, text: string) => ({ seq, type: 'message.completed', workflowId, message: { type: 'userMessage', id: `u${seq}`, text } }) as unknown as StreamEvent;
  const turn = (workflowId: string) => ({ seq: 1, type: 'workflow.started', workflowId }) as StreamEvent;
  const answers = async () => { await vi.advanceTimersByTimeAsync(5_000); return bodies('/answers').map((a) => a.questionId); };

  answerScreenLooks('c1', after(turn('w8'), word(2, 'w8', 'open the apps'), step('look-other', 'w8')));
  expect(await answers()).toEqual([]);

  wire.fetch.mockImplementation(async () => new Response('{"workflowId":"w9","mode":"started"}'));
  await sendMessage('c1', 'open the apps');
  const mine = after(turn('w9'), word(2, 'w9', 'open  the apps'), step('look-mine', 'w9'));
  answerScreenLooks('c1', mine);
  answerScreenLooks('c1', mine);
  expect(await answers()).toEqual(['look-mine']);
  expect(JSON.parse(bodies('/answers')[0].answer)).toMatchObject({ ok: true, shape: { did: { ok: true }, items: [], view: { name: 'Board' } } });

  answerScreenLooks('c1', after(turn('w9'), word(2, 'w9', 'open the apps'), word(3, 'w9', 'no, the market'), step('look-moved-on', 'w9')));
  expect(await answers()).toEqual(['look-mine']);
});

it('has the voice opened only by the page on which its card was pressed', async () => {
  const open = (id: string, card: string) => after(started, { seq: 9, type: 'node.started', workflowId: 'w1', node: { type: 'canvasLook', id, mode: 'screen', actions: [{ action: 'voice', card, meeting: true }], state: 'open' } } as unknown as StreamEvent);
  answerScreenLooks('c1', open('look-voice-other', 'pressed-elsewhere'));
  await settle();
  expect(bodies('/answers')).toEqual([]);

  pressedForVoice('mine', Promise.resolve(true));
  answerScreenLooks('c1', open('look-voice', 'mine'));
  answerScreenLooks('c1', open('look-voice', 'mine'));
  await settle();
  expect(bodies('/answers').map((a) => a.questionId)).toEqual(['look-voice']);
  expect(JSON.parse(bodies('/answers')[0].answer)).toMatchObject({ ok: true, shape: { voice: 'off', reason: 'not-offered' } });
});

const event = (seq: number, type: string, workflowId: string, more: object = {}) => ({ seq, type, workflowId, ...more }) as unknown as StreamEvent;
const word = (seq: number, workflowId: string, text: string, joined?: boolean) => event(seq, 'message.completed', workflowId, { message: { type: 'userMessage', id: `u${seq}`, text, joined } });
const step = (seq: number, workflowId: string) => event(seq, 'node.started', workflowId, { node: { type: 'canvasLook', id: `${workflowId}-step`, mode: 'screen', actions: [{ action: 'look' }], state: 'open' } });
const waits = (texts: string[]) => event(1, 'words.waiting', '', { texts });
const joins = (workflowId: string) => wire.fetch.mockImplementation(async () => new Response(JSON.stringify({ workflowId, mode: 'joined' })));
const worked = async () => { await vi.advanceTimersByTimeAsync(5_000); return bodies('/answers').map((a) => a.questionId); };

// incident (2026-12-30): the agent waited in vain for the screen it asked to be opened, for its asking had come before the answer to the
// words that opened its turn, and nothing came after it.
it('works what the turn asked before the page was told that its words opened that turn', async () => {
  let reply: (r: Response) => void = () => undefined;
  wire.fetch.mockImplementation((url: string) => (String(url).endsWith('/messages') ? new Promise((resolve) => { reply = resolve; }) : Promise.resolve(new Response('{}'))));
  const sent = sendMessage('c5', 'open the apps');
  const asked = after(event(1, 'workflow.started', 't5'), word(2, 't5', 'open the apps'), step(3, 't5'));
  answerScreenLooks('c5', asked);
  expect(await worked()).toEqual([]);
  reply(new Response('{"workflowId":"t5","mode":"started"}'));
  await sent;
  expect(await worked()).toEqual(['t5-step']);
  answerScreenLooks('c5', asked);
  expect(await worked()).toEqual(['t5-step']);
});

it('what was asked meanwhile is let go once it is not open any more', async () => {
  let reply: (r: Response) => void = () => undefined;
  wire.fetch.mockImplementation((url: string) => (String(url).endsWith('/messages') ? new Promise((resolve) => { reply = resolve; }) : Promise.resolve(new Response('{}'))));
  const sent = sendMessage('c6', 'open the apps');
  const asked = after(event(1, 'workflow.started', 't6'), word(2, 't6', 'open the apps'), step(3, 't6'));
  answerScreenLooks('c6', asked);
  answerScreenLooks('c6', applyEvent(asked, event(4, 'workflow.completed', 't6', { status: 'interrupted' }), 0));
  reply(new Response('{"workflowId":"t6","mode":"started"}'));
  await sent;
  expect(await worked()).toEqual([]);
});

it('words that waited and opened the next turn are worked on the page they were said on', async () => {
  joins('t1');
  await sendMessage('c2', 'open the second');
  let state = after(event(1, 'workflow.started', 't1'), word(2, 't1', 'hello'), waits(['open the second']), event(3, 'workflow.completed', 't1', { status: 'interrupted' }));
  answerScreenLooks('c2', state);
  for (const e of [event(4, 'workflow.started', 't2'), word(5, 't2', 'open the second'), step(6, 't2')]) {
    state = applyEvent(state, e, 0);
    answerScreenLooks('c2', state);
  }
  expect(await worked()).toEqual(['t2-step']);
});

it('words the running turn took in, or another page said, do not take the next turn along', async () => {
  joins('t3');
  await sendMessage('c3', 'open the second');
  const taken = after(event(1, 'workflow.started', 't3'), word(2, 't3', 'hello'), word(3, 't3', 'open the second', true), event(4, 'workflow.completed', 't3', { status: 'completed' }));
  answerScreenLooks('c3', taken);
  answerScreenLooks('c3', [event(5, 'workflow.started', 't4'), word(6, 't4', 'open the second'), step(7, 't4')].reduce((s, e) => applyEvent(s, e, 0), taken));

  await sendMessage('c4', 'open the first');
  answerScreenLooks('c4', after(event(4, 'workflow.started', 't4'), word(5, 't4', 'open the first'), word(6, 't4', 'no, the market', true), step(8, 't4')));
  expect(await worked()).toEqual([]);
});

it('a page that left the conversation goes on to the turn its waiting words open', async () => {
  let feed!: (e: StreamEvent) => void;
  joins('t5');
  await sendMessage('c5', 'open the second');
  wire.fetch.mockImplementation(async (url: string, init?: RequestInit) => (!String(url).endsWith('/stream') ? new Response('{}') : new Response(new ReadableStream({
    start(c) {
      feed = (e) => c.enqueue(new TextEncoder().encode(`id: ${(e as { seq: number }).seq}\ndata: ${JSON.stringify(e)}\n\n`));
      init?.signal?.addEventListener('abort', () => c.error(new Error('aborted')));
    },
  }))));
  followScreenLooks('c5');
  await vi.advanceTimersByTimeAsync(1_000);
  for (const e of [event(1, 'workflow.started', 't5'), word(2, 't5', 'hello'), waits(['open the second']), event(3, 'workflow.completed', 't5', { status: 'interrupted' }),
    event(4, 'workflow.started', 't6'), word(5, 't6', 'open the second'), step(6, 't6')]) feed(e);
  expect(await worked()).toEqual(['t6-step']);
  feed(event(7, 'workflow.completed', 't6', { status: 'completed' }));
  await vi.advanceTimersByTimeAsync(10_000);
  expect(wire.fetch.mock.calls.filter(([url]) => String(url).endsWith('/stream'))).toHaveLength(1);
});

it('goes on answering a turn whose conversation the person left, and stops at its end', async () => {
  const line = (e: StreamEvent) => `id: ${(e as { seq: number }).seq}\ndata: ${JSON.stringify(e)}\n\n`;
  let feed!: (e: StreamEvent) => void;
  wire.fetch.mockImplementation(async (url: string, init?: RequestInit) => {
    if (!String(url).endsWith('/stream')) return new Response('{}');
    return new Response(new ReadableStream({
      start(c) {
        feed = (e) => c.enqueue(new TextEncoder().encode(line(e)));
        init?.signal?.addEventListener('abort', () => c.error(new Error('aborted')));
      },
    }));
  });
  followScreenLooks('c1');
  leaveScreenLooks('c1');
  await vi.advanceTimersByTimeAsync(1_000);
  expect(wire.fetch).not.toHaveBeenCalled();
  followScreenLooks('c1');
  await vi.advanceTimersByTimeAsync(1_000);
  feed(started);
  feed(asks('look-left'));
  await vi.advanceTimersByTimeAsync(10);
  expect(bodies('/answers').map((a) => a.questionId)).toEqual(['look-left']);
  feed({ seq: 5, type: 'workflow.completed', workflowId: 'w1', status: 'completed' } as StreamEvent);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(wire.fetch.mock.calls.filter(([url]) => String(url).endsWith('/stream'))).toHaveLength(1);
});

it('a conversation deleted while its turn runs is not opened again, and one whose stream broke is', async () => {
  const opens = () => wire.fetch.mock.calls.filter(([url]) => String(url).endsWith('/stream')).length;
  wire.fetch.mockImplementation(async () => new Response('{}', { status: 404 }));
  followScreenLooks('c1');
  await vi.advanceTimersByTimeAsync(60_000);
  expect(opens()).toBe(1);
  wire.fetch.mockImplementation(async () => new Response('{}', { status: 502 }));
  followScreenLooks('c1');
  await vi.advanceTimersByTimeAsync(10_000);
  expect(opens()).toBeGreaterThan(2);
});

it('what a page says of itself goes along as text, cut short', () => {
  expect(stateText({ content: [{ type: 'text', text: 'Filter: open' }, { type: 'image', data: 'x' }] })).toBe('Filter: open');
  expect(stateText({ structuredContent: { filter: 'open' } })).toBe('{"filter":"open"}');
  expect(stateText({ content: [{ type: 'text', text: 'x'.repeat(5_000) }] })).toHaveLength(1_000);
  expect(stateText(null)).toBeUndefined();
  expect(screenNow()).toMatchObject({ device: 'pc' });
});
