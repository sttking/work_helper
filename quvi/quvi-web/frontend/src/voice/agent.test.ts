// Purpose: contract — the answer given back is the one to the words asked, figures filled in, and work that was stopped gives none.
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { StreamEvent } from '../session/types';
import { openAgent, type Agent } from './agent';

const api = vi.hoisted(() => ({ create: vi.fn(), send: vi.fn(), interrupt: vi.fn(), stream: vi.fn(), answer: vi.fn(), works: vi.fn(), cards: vi.fn() }));
vi.mock('../session/api', () => ({
  createSession: api.create, sendMessage: api.send, interruptWorkflow: api.interrupt, readStream: api.stream, answerQuestion: api.answer, announceSessionsChanged: vi.fn(),
  listSubSessions: api.works, listWaitingCards: api.cards,
}));

const by = (text: string) => ({ text, spoken: `[mark] ${text}` });
let agent: Agent;
let chat: string | null;
let seq: number;
let feed: Record<string, (event: StreamEvent) => void>;
const opened = vi.fn();
const onApp = vi.fn();
const settle = () => vi.advanceTimersByTimeAsync(0);
const emit = (session: string, event: Partial<StreamEvent>) => feed[session]({ seq: ++seq, type: '', ...event });
const begins = (turn: string, session = 'c1') => emit(session, { type: 'workflow.started', workflowId: turn });
const says = (turn: string, text: string, session = 'c1') => emit(session, { type: 'message.completed', workflowId: turn, message: { type: 'agentMessage', id: `${turn}-a`, text } });
const hears = (turn: string, text: string, more: object = {}, session = 'c1') => emit(session, { type: 'message.completed', workflowId: turn, message: { type: 'userMessage', id: `${turn}-${++seq}`, text, ...more } });
const ends = (turn: string, status = 'completed', session = 'c1') => emit(session, { type: 'workflow.completed', workflowId: turn, status });

beforeEach(() => {
  vi.useFakeTimers();
  [seq, feed, chat] = [0, {}, null];
  let [sessions, turns] = [0, 0];
  api.create.mockImplementation(async () => ({ id: `c${++sessions}` }));
  api.send.mockImplementation(async () => ({ workflowId: `w${++turns}`, mode: 'started' }));
  api.interrupt.mockResolvedValue({});
  api.stream.mockImplementation((id: string, _after: number, onEvent: (e: StreamEvent) => void, signal: AbortSignal) => {
    feed[id] = onEvent;
    return new Promise<void>((resolve) => { signal.addEventListener('abort', () => resolve()); });
  });
  api.answer.mockResolvedValue({});
  onApp.mockResolvedValue({ ok: true });
  api.works.mockResolvedValue([]);
  api.cards.mockResolvedValue([]);
  agent = openAgent({ defaultChat: () => chat, onOpened: opened, onApp });
});
afterEach(() => { agent.close(); vi.useRealTimers(); vi.clearAllMocks(); });

it('gives the answer with the figures the server filled in, and goes on in the same conversation', async () => {
  const first = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  begins('w1');
  emit('c1', { type: 'node.completed', workflowId: 'w1', node: { type: 'dataResponse', id: 'dr_1', text: 'Sales were 1,234.' } });
  says('w1', 'In short: [[data_response:dr_1]] That is less.');
  ends('w1');
  expect(await first.outcome).toEqual({ kind: 'done', answer: 'In short:\nSales were 1,234.\nThat is less.' });
  const second = agent.ask(by('b'), vi.fn(), vi.fn());
  await settle();
  begins('w2');
  says('w2', 'Two.');
  ends('w2');
  expect(await second.outcome).toEqual({ kind: 'done', answer: 'Two.' });
  expect(opened.mock.calls).toEqual([['c1']]);
});

it('finds a turn that ended before the server named it', async () => {
  api.send.mockImplementation(async () => { begins('w9'); hears('w9', 'a'); says('w9', 'Quick.'); ends('w9'); return { workflowId: '', mode: 'started' }; });
  expect(await agent.ask(by('a'), vi.fn(), vi.fn()).outcome).toEqual({ kind: 'done', answer: 'Quick.' });
});

it('gives nothing of stopped work, and says the next words only once that turn has ended', async () => {
  const first = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  begins('w1');
  first.stop();
  expect(await first.outcome).toEqual({ kind: 'stopped' });
  const second = agent.ask(by('b'), vi.fn(), vi.fn());
  await settle();
  expect(api.interrupt).toHaveBeenCalledWith('c1');
  expect(api.send).toHaveBeenCalledTimes(1);
  says('w1', 'Old.');
  ends('w1', 'interrupted');
  await settle();
  expect(api.send).toHaveBeenLastCalledWith('c1', 'b', [], { appScreen: true, spoken: '[mark] b' });
  begins('w2');
  says('w2', 'New.');
  ends('w2');
  expect(await second.outcome).toEqual({ kind: 'done', answer: 'New.' });
});

it('leaves a conversation whose stopped turn does not end', async () => {
  const first = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  first.stop();
  void agent.ask(by('b'), vi.fn(), vi.fn());
  await vi.advanceTimersByTimeAsync(10_000);
  expect(api.send).toHaveBeenLastCalledWith('c2', 'b', [], { appScreen: true, spoken: '[mark] b' });
});

it('stops work that was called off while its words were on the way', async () => {
  let sent!: (said: { workflowId: string }) => void;
  api.send.mockReturnValue(new Promise((r) => { sent = r; }));
  const asked = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  asked.stop();
  await settle();
  expect(api.interrupt).not.toHaveBeenCalled();
  sent({ workflowId: 'w1' });
  await settle();
  expect(api.interrupt).toHaveBeenCalledWith('c1');
});

it('tells once of a card that waits, and when it waits no more', async () => {
  const onWaiting = vi.fn();
  agent.ask(by('a'), onWaiting, vi.fn());
  await settle();
  begins('w1');
  const card = (state: string) => emit('c1', { type: 'node.started', workflowId: 'w1', node: { type: 'confirmation', id: 'k', tool: 'Send', summary: ['To Kim'], state } });
  card('waiting');
  card('waiting');
  card('approved');
  expect(onWaiting.mock.calls).toEqual([[{ id: 'k', kind: 'confirmation', text: 'To Kim' }], [null]]);
});

it('says why nothing came, and tries another conversation after one that takes no words', async () => {
  api.send.mockRejectedValueOnce(new Error('gone'));
  expect(await agent.ask(by('a'), vi.fn(), vi.fn()).outcome).toEqual({ kind: 'failed', reason: 'gone' });
  const next = agent.ask(by('b'), vi.fn(), vi.fn());
  await settle();
  expect(api.send).toHaveBeenLastCalledWith('c2', 'b', [], { appScreen: true, spoken: '[mark] b' });
  begins('w1', 'c2');
  ends('w1', 'failed', 'c2');
  expect(await next.outcome).toEqual({ kind: 'failed', reason: 'failed' });
});

it('has the app do what the agent asks of it, once, and nothing for work that was dropped or for a Canvas', async () => {
  const asked = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  begins('w1');
  const look = (id: string, mode: string) => emit('c1', { type: 'node.started', workflowId: 'w1', node: { type: 'canvasLook', id, mode, actions: [], state: 'open' } });
  look('k1', 'app');
  look('k1', 'app');
  look('k2', 'control');
  await settle();
  expect(onApp).toHaveBeenCalledTimes(1);
  expect(api.answer.mock.calls).toEqual([['c1', 'k1', '{"ok":true}']]);
  const isStopped = onApp.mock.calls[0][1] as () => boolean;
  expect(isStopped()).toBe(false);
  asked.stop();
  expect(isStopped()).toBe(true);
  look('k3', 'app');
  await settle();
  expect(onApp).toHaveBeenCalledTimes(1);
});

const gives = (turn: string, input: object) => emit('home', { type: 'node.completed', workflowId: turn, node: { type: 'toolCall', id: `${turn}-${++seq}`, name: 'mcp__relay__EditSessions', state: 'ok', input: JSON.stringify(input) } });
const reports = (turn: string, sessionId: string, status = 'completed') => hears(turn, 'News', { origin: 'report', reports: [{ sessionId, status }] }, 'home');

/** The default chat is asked and gives the work to the session `s1`. */
async function handedOn() {
  chat = 'home';
  api.works.mockResolvedValue([{ id: 's1', task: 'T', openedByWorkflowId: 'w1' }, { id: 's0', task: 'T', openedByWorkflowId: 'w0' }]);
  const [onWaiting, later] = [vi.fn(), vi.fn()];
  const asked = agent.ask(by('a'), onWaiting, later);
  await settle();
  begins('w1', 'home');
  hears('w1', 'a', {}, 'home');
  gives('w1', { operation: 'open', task: 'T' });
  says('w1', 'Given on.', 'home');
  ends('w1', 'completed', 'home');
  expect(await asked.outcome).toEqual({ kind: 'done', answer: 'Given on.', handedOn: true });
  await settle();
  return { asked, onWaiting, later };
}

it('asks the default chat, and brings what the session it gave the work to comes to, and nothing of other work', async () => {
  const { later } = await handedOn();
  expect(api.create).not.toHaveBeenCalled();
  expect(opened.mock.calls).toEqual([['home']]);
  begins('r0', 'home');
  reports('r0', 's0');
  says('r0', 'Other.', 'home');
  ends('r0', 'completed', 'home');
  begins('r1', 'home');
  reports('r1', 's1');
  says('r1', 'It is 1,234.', 'home');
  expect(later).not.toHaveBeenCalled();
  ends('r1', 'completed', 'home');
  expect(later.mock.calls).toEqual([[{ answer: 'It is 1,234.', over: true }]]);
  begins('r2', 'home');
  reports('r2', 's1');
  emit('home', { type: 'workflow.completed', workflowId: 'r2', status: 'completed', quiet: true });
  expect(later.mock.calls.slice(1)).toEqual([[{ answer: null, over: true }]]);
});

it('says that work ended when the default chat had no word on it', async () => {
  const { later } = await handedOn();
  begins('r1', 'home');
  reports('r1', 's1');
  emit('home', { type: 'workflow.completed', workflowId: 'r1', status: 'completed', quiet: true });
  expect(later.mock.calls).toEqual([[{ answer: '', over: true }]]);
});

it('gives an answer once that tells of the next words and of earlier work', async () => {
  const { later } = await handedOn();
  const next = agent.ask(by('b'), vi.fn(), vi.fn());
  await settle();
  begins('w2', 'home');
  hears('w2', 'b', {}, 'home');
  reports('w2', 's1');
  says('w2', 'Both.', 'home');
  ends('w2', 'completed', 'home');
  expect(await next.outcome).toEqual({ kind: 'done', answer: 'Both.' });
  expect(later.mock.calls).toEqual([[{ answer: null, over: true }]]);
});

it('says that a write of the other session waits for the person', async () => {
  const { onWaiting } = await handedOn();
  const card = { type: 'confirmation', id: 'k', tool: 'Send', summary: ['To Kim'], state: 'waiting' };
  api.cards.mockResolvedValue([{ sessionId: 's0', card: { ...card, id: 'x' } }, { sessionId: 's1', card }]);
  await vi.advanceTimersByTimeAsync(20_000);
  expect(onWaiting.mock.calls).toEqual([[{ id: 'k', kind: 'confirmation', text: 'To Kim' }]]);
  api.cards.mockResolvedValue([]);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(onWaiting).toHaveBeenLastCalledWith(null);
});

it('says that a write waits which the other session puts up after it gave a result, once, for the work it was given last', async () => {
  const first = await handedOn();
  begins('r1', 'home');
  reports('r1', 's1');
  says('r1', 'So far.', 'home');
  ends('r1', 'completed', 'home');
  expect(first.later).toHaveBeenLastCalledWith({ answer: 'So far.', over: true });
  const card = (id: string) => ({ sessionId: 's1', card: { type: 'confirmation', id, tool: 'Send', summary: ['To Kim'], state: 'waiting' } });
  api.cards.mockResolvedValue([card('k')]);
  await vi.advanceTimersByTimeAsync(20_000);
  expect(first.onWaiting.mock.calls).toEqual([[{ id: 'k', kind: 'confirmation', text: 'To Kim' }]]);
  api.cards.mockResolvedValue([]);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(first.onWaiting).toHaveBeenLastCalledWith(null);

  const onWaiting = vi.fn();
  const next = agent.ask(by('b'), onWaiting, vi.fn());
  await settle();
  begins('w2', 'home');
  hears('w2', 'b', {}, 'home');
  gives('w2', { operation: 'say', sessionId: 's1' });
  says('w2', 'Passed on.', 'home');
  ends('w2', 'completed', 'home');
  expect(await next.outcome).toMatchObject({ handedOn: true });
  await settle();
  first.onWaiting.mockClear();
  api.cards.mockClear();
  api.cards.mockResolvedValue([card('l')]);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(onWaiting.mock.calls).toEqual([[{ id: 'l', kind: 'confirmation', text: 'To Kim' }]]);
  expect(first.onWaiting).not.toHaveBeenCalled();
  expect(api.cards).toHaveBeenCalledTimes(1);
});

it('stops the session the work was given to, not the default chat, and brings nothing more', async () => {
  const { asked, later } = await handedOn();
  begins('p1', 'home');
  asked.stop();
  await settle();
  expect(api.interrupt.mock.calls).toEqual([['s1']]);
  reports('p1', 's1', 'interrupted');
  says('p1', 'Stopped.', 'home');
  ends('p1', 'completed', 'home');
  expect(later).not.toHaveBeenCalled();
});

it('does not stop a turn a second time that was stopped on the screen', async () => {
  const first = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  begins('w1');
  first.stop(true);
  expect(await first.outcome).toEqual({ kind: 'stopped' });
  await settle();
  expect(api.interrupt).not.toHaveBeenCalled();
});

it('leaves alone a turn of the person that its words joined, and takes the answer of the turn that took them', async () => {
  chat = 'home';
  api.send.mockResolvedValue({ workflowId: 'p1', mode: 'joined' });
  const first = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  begins('p1', 'home');
  hears('p1', 'typed', {}, 'home');
  emit('home', { type: 'words.waiting', workflowId: 'p1', texts: ['a'] });
  says('p1', 'To the typed.', 'home');
  ends('p1', 'completed', 'home');
  await settle();
  begins('p2', 'home');
  hears('p2', 'a', {}, 'home');
  says('p2', 'To the spoken.', 'home');
  ends('p2', 'completed', 'home');
  expect(await first.outcome).toEqual({ kind: 'done', answer: 'To the spoken.' });
  const second = agent.ask(by('b'), vi.fn(), vi.fn());
  await settle();
  second.stop();
  await settle();
  expect(api.interrupt).not.toHaveBeenCalled();
});

/** Words 'a' that joined the person's turn p1, which ended without taking them. */
async function untaken(more: string[] = []) {
  chat = 'home';
  api.send.mockResolvedValue({ workflowId: 'p1', mode: 'joined' });
  const asked = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  begins('p1', 'home');
  hears('p1', 'typed', {}, 'home');
  emit('home', { type: 'words.waiting', workflowId: 'p1', texts: ['a', ...more] });
  return { asked, passes: () => { ends('p1', 'completed', 'home'); begins('p2', 'home'); hears('p2', 'a', {}, 'home'); } };
}

it('stops the turn its words opened after the one they had joined ended without them, and the session that turn opened', async () => {
  const { asked, passes } = await untaken();
  passes();
  gives('p2', { operation: 'open', task: 'T' });
  api.works.mockResolvedValue([{ id: 's2', task: 'T', openedByWorkflowId: 'p2' }]);
  asked.stop();
  await settle();
  expect(api.interrupt.mock.calls).toEqual([['home']]);
  ends('p2', 'interrupted', 'home');
  await settle();
  expect(api.interrupt.mock.calls).toEqual([['home'], ['s2']]);
});

it('stops that turn as it begins when the work was dropped while its words waited, and holds up no words meanwhile', async () => {
  const { asked, passes } = await untaken();
  asked.stop();
  await settle();
  expect(api.interrupt).not.toHaveBeenCalled();
  void agent.ask(by('b'), vi.fn(), vi.fn());
  await settle();
  expect(api.send).toHaveBeenCalledTimes(2);
  passes();
  await settle();
  expect(api.interrupt.mock.calls).toEqual([['home']]);
});

it('leaves alone a turn its words opened together with typed ones, and one that took them while it ran', async () => {
  const { asked, passes } = await untaken(['typed too']);
  asked.stop();
  await settle();
  passes();
  hears('p2', 'typed too', { joined: true }, 'home');
  await settle();
  const second = agent.ask(by('b'), vi.fn(), vi.fn());
  await settle();
  // A turn that began by itself holds no words but these.
  begins('p3', 'home');
  hears('p3', 'b', { joined: true }, 'home');
  second.stop();
  await settle();
  expect(api.interrupt).not.toHaveBeenCalled();
});

it('finds the work a page before this one sent, and gives up quietly on what is not there', async () => {
  chat = 'c1';
  const first = agent.ask(by('a'), vi.fn(), vi.fn());
  await settle();
  begins('w1');
  const sent = first.at()!;
  expect(sent).toMatchObject({ session: 'c1', text: 'a', turn: 'w1' });
  agent.close();

  agent = openAgent({ defaultChat: () => chat, onOpened: opened, onApp });
  const [again, old] = [agent.follow(sent, vi.fn(), vi.fn()), agent.follow({ ...sent, turn: 'w0' }, vi.fn(), vi.fn())];
  await settle();
  begins('w1');
  hears('w1', 'a');
  says('w1', 'Done.');
  ends('w1');
  expect(await again.outcome).toEqual({ kind: 'done', answer: 'Done.' });
  await vi.advanceTimersByTimeAsync(15_000);
  expect(await old.outcome).toEqual({ kind: 'lost' });
  expect(api.send).toHaveBeenCalledOnce();
  expect(await agent.follow({ ...sent, session: 'other' }, vi.fn(), vi.fn()).outcome).toEqual({ kind: 'lost' });
});

it('finds words by themselves that were on their way when the page went, sends them no second time, and says when they never came', async () => {
  chat = 'c1';
  let answers!: (said: object) => void;
  api.send.mockImplementation(() => new Promise((resolve) => { answers = resolve; }));
  const first = agent.ask(by('a'), vi.fn(), vi.fn());
  expect(first.at()).toBeUndefined();
  const isTaken = vi.fn();
  void first.sending.then(isTaken);
  await settle();
  const sent = first.at()!;
  expect(sent).toMatchObject({ session: 'c1', text: 'a', turn: undefined });
  expect(isTaken).not.toHaveBeenCalled();
  answers({ workflowId: 'w1', mode: 'started' });
  await settle();
  expect(isTaken).toHaveBeenCalledOnce();
  agent.close();

  agent = openAgent({ defaultChat: () => chat, onOpened: opened, onApp });
  const [again, never] = [agent.follow(sent, vi.fn(), vi.fn()), agent.follow({ ...sent, text: 'b' }, vi.fn(), vi.fn())];
  await settle();
  begins('w1');
  hears('w1', 'a');
  says('w1', 'Done.');
  ends('w1');
  expect(await again.outcome).toEqual({ kind: 'done', answer: 'Done.' });
  await vi.advanceTimersByTimeAsync(15_000);
  expect(await never.outcome).toMatchObject({ kind: 'failed' });
  expect(api.send).toHaveBeenCalledOnce();
});
