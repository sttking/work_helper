// Purpose: invariant — what was handed on comes back whatever is said meanwhile, unless somebody asked to drop it; then nothing of it is said.
import { renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { Agent, Later, Outcome, OnWaiting } from './agent';
import { Errands, type ErrandsState } from './errands';
import type { ModelEvents } from './model';
import type { SoundEvents } from './sound';
import { useAnswering } from '../screen/answering';
import { Talk } from './talk';
import { WAITING, type WaitingWords } from './waiting';

interface Work { text: string; spoken: string; ends: (outcome: Outcome) => void; waits: OnWaiting; later: (later: Later) => void; stopped: boolean }

let ear: SoundEvents;
let model: ModelEvents;
let marks: ((played: boolean) => void)[];
let told: string[];
let followed: string[];
let agentNow: Agent;
let answers: unknown[];
let works: Work[];
let state: ErrandsState;
let talk: Talk;
let errands: Errands;
let more: { cut: boolean; next: string[] }[];
let waiting: WaitingWords;
let joined: boolean;

beforeEach(async () => {
  vi.useFakeTimers();
  [marks, told, answers, works, followed, more] = [[], [], [], [], [], []];
  const ask: Agent['ask'] = ({ text, spoken }, waits, later) => {
    let ends!: (outcome: Outcome) => void;
    const outcome = new Promise<Outcome>((r) => { ends = r; });
    const work: Work = { text, spoken, ends, waits, later, stopped: false };
    works.push(work);
    return { outcome, stop: () => { work.stopped = true; ends({ kind: 'stopped' }); }, sending: Promise.resolve(), at: () => ({ session: 's', text, turn: `turn of ${text}`, joined, given: [] }) };
  };
  waiting = WAITING;
  joined = false;
  agentNow = {
    ask,
    follow: (sent, waits, later) => {
      followed.push(sent.turn ?? '');
      return ask({ text: sent.text, spoken: '' }, waits, later);
    },
    close: vi.fn(),
  };
  errands = new Errands({
    agent: agentNow,
    brief: async (request, said, with_) => { more.push(with_); return { text: request, spoken: said.map((u) => u.text.trim()).join(' | ') }; }, tell: (text) => talk.tell(text), idle: () => talk.idle, waiting: () => waiting, onState: (s) => { state = s; },
  });
  const nothing = () => undefined;
  talk = await Talk.open({
    openSound: async (events) => {
      ear = events;
      return { play: nothing, mute: nothing, level: () => ({ heard: 0, played: 0 }), stop: nothing, resume: nothing, close: nothing,
        drop: () => marks.splice(0).forEach((m) => m(false)), played: () => new Promise((resolve) => marks.push(resolve)) };
    },
    openModel: async (_, events) => {
      model = events;
      return { hear: nothing, speechStart: nothing, speechEnd: nothing, note: nothing, close: nothing,
        answerTool: (_id, _name, result) => answers.push(result), tell: (text) => told.push(text) };
    },
    instructions: '', tools: errands.tools, onState: nothing, onEnd: nothing, onIdle: (after) => { errands.idle(after); }, onSpokenTo: () => errands.spokenTo(), onGivenUp: (name, args) => errands.notBegun(name, args),
    runTool: async (name, args, said) => errands.run(name, args, said),
  });
});
afterEach(() => { errands.end(); talk.close(); vi.useRealTimers(); });

/** What was said is waited for, since its writing comes late. */
const settle = () => vi.advanceTimersByTimeAsync(600);
const speaks = () => model.onSound(new ArrayBuffer(2));
const heard = async () => { model.onTurnEnd(); marks.splice(0).forEach((m) => m(true)); await settle(); };
const says = async () => { speaks(); await heard(); };
async function calls(name: string, args: Record<string, unknown>) {
  model.onToolCall({ id: 'c', name, args });
  await settle();
  await says();
}
const asks = (request: string, instead?: boolean) => calls('ask_agent', { requests: [request], ...(instead ? { instead } : {}) });
const done = async (at: number, answer: string) => { works[at].ends({ kind: 'done', answer }); await settle(); };
/** Somebody says something over whatever is being said, long enough to be heard. */
function speech() {
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  ear.onSpeech('over');
}

it('hands on the words of the person as they said them, those that are written down late included, and none twice', async () => {
  speech();
  model.onHeard?.('My screen ');
  model.onToolCall({ id: 'c', name: 'ask_agent', args: { requests: ['The screen the user sees is wrong'] } });
  await vi.advanceTimersByTimeAsync(100);
  expect(works).toEqual([]);
  model.onHeard?.('is not what you see');
  await settle();
  await says();
  expect(works[0]).toMatchObject({ text: 'The screen the user sees is wrong', spoken: 'My screen is not what you see' });
  await done(0, 'Yes.');
  await says();
  speech();
  model.onHeard?.('And now?');
  await asks('Look again');
  expect(works[1]).toMatchObject({ text: 'Look again', spoken: 'And now?' });
});

it('says at once that it looks, and tells the result by itself with the figures as they came', async () => {
  await asks('Why did March fall?');
  expect(answers).toEqual([expect.objectContaining({ handedOn: true })]);
  expect(state).toEqual({ open: 1, waits: false });
  expect(told).toEqual([]);
  await done(0, 'Sales were 1,234.');
  expect(told).toHaveLength(1);
  expect(told[0]).toContain('"Sales were 1,234."');
  expect(state.open).toBe(0);
});

it('brings the result after another question and after talk that was not meant for it', async () => {
  await asks('a');
  speaks();
  speech();
  model.onToolCall({ id: 'n', name: 'carry_on', args: {} });
  await heard();
  speech();
  speaks();
  await done(0, 'Late.');
  expect(told).toEqual([]);
  await heard();
  await vi.advanceTimersByTimeAsync(2_000);
  expect(works[0].stopped).toBe(false);
  expect(told).toEqual([expect.stringContaining('"Late."')]);
});

it('tells the rest once more when a question broke into the result, and not a third time', async () => {
  await asks('a');
  await done(0, 'Long.');
  for (const expected of [2, 2]) {
    speaks();
    speech();
    await says();
    await vi.advanceTimersByTimeAsync(2_000);
    expect(told).toHaveLength(expected);
  }
  expect(told[1]).toContain('You were interrupted');
});

it('says nothing of work that was dropped, nor of a result that was being told', async () => {
  await asks('a');
  await calls('stop_agent', {});
  expect(works[0].stopped).toBe(true);
  await done(0, 'Old.');
  expect(told).toEqual([]);

  await asks('b');
  await done(1, 'New.');
  speaks();
  speech();
  await calls('stop_agent', {});
  await vi.advanceTimersByTimeAsync(60_000);
  expect(told).toEqual([expect.stringContaining('"New."')]);
});

it('has another voice tell a result from its beginning, also one that was being told once more', async () => {
  await asks('a');
  await done(0, 'A.');
  speaks();
  errands.anew();
  await heard();
  expect(told).toHaveLength(2);
  expect(told[1]).toBe(told[0]);
  // Broken into by a question, it is being told once more when the voice is changed.
  speaks();
  speech();
  await says();
  await vi.advanceTimersByTimeAsync(2_000);
  expect(told[2]).toContain('You were interrupted');
  speaks();
  errands.anew();
  await heard();
  expect(told[3]).toBe(told[0]);
  await says();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(told).toHaveLength(4);
});

it('drops what was handed on for a changed request', async () => {
  await asks('a');
  await asks('b', true);
  expect(works.map((w) => [w.text, w.stopped])).toEqual([['a', true], ['b', false]]);
  await done(1, 'B.');
  expect(told).toEqual([expect.stringContaining('"B."')]);
});

it('drops only what was handed on last for a changed mind: what was asked before goes on and is told', async () => {
  await asks('a');
  await asks('b');
  await asks('c', true);
  expect(works.map((w) => [w.text, w.stopped])).toEqual([['a', false]]);
  expect(state.open).toBe(2);
  await done(0, 'A.');
  await says();
  expect(works.map((w) => w.text)).toEqual(['a', 'c']);
  await done(1, 'C.');
  await says();
  expect(told).toEqual([expect.stringContaining('"A."'), expect.stringContaining('"C."')]);
});

it('does not hand on again what is still open when the mind is changed back to it', async () => {
  await asks('a');
  await asks('b');
  await asks('a', true);
  expect(answers.at(-1)).toEqual(expect.objectContaining({ underWay: true }));
  expect(state.open).toBe(1);
  expect(works.map((w) => [w.text, w.stopped])).toEqual([['a', false]]);
});

it('still tells a result that waited to be told when the work after it is changed', async () => {
  await asks('a');
  await asks('b');
  speaks();
  await done(0, 'A.');
  expect(told).toEqual([]);
  await asks('c', true);
  await vi.advanceTimersByTimeAsync(2_000);
  expect(works.map((w) => [w.text, w.stopped])).toEqual([['a', false], ['b', true], ['c', false]]);
  expect(told).toEqual([expect.stringContaining('"A."')]);
});

it('drops a result that is being told for a changed mind, and not the older work of another session', async () => {
  await asks('a');
  await handsOn(0);
  await asks('b');
  await done(1, 'B.');
  speaks();
  speech();
  await asks('c', true);
  expect(works.map((w) => [w.text, w.stopped])).toEqual([['a', false], ['b', true], ['c', false]]);
  await vi.advanceTimersByTimeAsync(10_000);
  expect(told).toEqual([expect.stringContaining('is not done'), expect.stringContaining('"B."')]);
});

it('hands on one thing after the other, and the same thing once', async () => {
  await asks('a');
  await asks('a');
  await asks('b');
  expect(answers[1]).toEqual(expect.objectContaining({ underWay: true }));
  expect(works.map((w) => w.text)).toEqual(['a']);
  await done(0, 'A.');
  await says();
  expect(works.map((w) => w.text)).toEqual(['a', 'b']);
});

it('says that a card waits for the person, and not after it was answered', async () => {
  await asks('a');
  works[0].waits({ id: 'k', kind: 'confirmation', text: 'Send to Kim' });
  expect(state.waits).toBe(true);
  expect(told).toEqual([expect.stringContaining('You cannot confirm')]);
  await says();
  speaks();
  works[0].waits({ id: 'l', kind: 'confirmation', text: 'Send to Lee' });
  works[0].waits(null);
  await heard();
  expect(told).toHaveLength(1);
  expect(state).toEqual({ open: 1, waits: false });
});

it('says once that long work takes longer, and why work came to nothing', async () => {
  await asks('a');
  await vi.advanceTimersByTimeAsync(20_000);
  expect(told).toEqual([expect.stringContaining('takes a little longer')]);
  await says();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(told).toHaveLength(1);
  works[0].ends({ kind: 'failed', reason: 'no model' });
  await settle();
  expect(told[1]).toContain('"no model"');
});

const handsOn = async (at: number) => { works[at].ends({ kind: 'done', answer: 'Given to a session.', handedOn: true }); await settle(); await says(); };

it('goes on with the next request while another session works, and tells what comes of that, also what comes after its end', async () => {
  await asks('a');
  await handsOn(0);
  expect(told).toEqual([expect.stringContaining('is not done')]);
  await asks('a');
  expect(answers.at(-1)).toEqual(expect.objectContaining({ underWay: true }));
  await asks('b');
  expect(works.map((w) => w.text)).toEqual(['a', 'b']);
  expect(state.open).toBe(2);
  works[0].later({ answer: '1,234 made.', over: true });
  await says();
  works[0].later({ answer: null, over: true });
  works[0].later({ answer: 'Checks passed.', over: true });
  await says();
  expect(told.slice(1)).toEqual([expect.stringContaining('"1,234 made."'), expect.stringContaining('"Checks passed."')]);
  expect(state.open).toBe(1);
});

it('drops the last work of another session for a changed mind, and all of it when told to stop', async () => {
  await asks('a');
  await handsOn(0);
  await asks('b');
  await handsOn(1);
  await asks('c', true);
  expect(works.map((w) => w.stopped)).toEqual([false, true, false]);
  await calls('stop_agent', {});
  expect(answers.at(-1)).toEqual(expect.objectContaining({ dropped: 2 }));
  expect(works.map((w) => w.stopped)).toEqual([true, true, true]);
  works[0].later({ answer: 'Late.', over: true });
  await vi.advanceTimersByTimeAsync(60_000);
  expect(told).toHaveLength(2);
  expect(state.open).toBe(0);
});

// incident 2026-12-29 — asked to stop an answer that was typed for, the voice dropped nothing and said that it had stopped.
it('stops the answer on the screen only when that one is meant, and leaves handed-on work alone', async () => {
  const stop = vi.fn(async () => true);
  const shown = renderHook(({ turn }) => useAnswering(turn === null ? null : { turn, stop }), { initialProps: { turn: 'typed' as string | null } });
  await asks('a');
  await calls('stop_agent', { what: 'my_voice' });
  expect(answers.at(-1)).toMatchObject({ quiet: true, underWay: 1 });
  expect([works[0].stopped, stop.mock.calls.length]).toEqual([false, 0]);
  await calls('stop_agent', { what: 'screen_answer' });
  expect(stop).toHaveBeenCalledOnce();
  expect([works[0].stopped, answers.at(-1)]).toEqual([false, expect.objectContaining({ stopped: true })]);

  stop.mockResolvedValue(false);
  await calls('stop_agent', { what: 'screen_answer' });
  expect(answers.at(-1)).toMatchObject({ stopped: false, next: expect.stringContaining('did not take it') });

  shown.rerender({ turn: null });
  await calls('stop_agent', { what: 'screen_answer' });
  expect(answers.at(-1)).toMatchObject({ stopped: false, next: expect.stringContaining('No answer runs') });
  shown.unmount();
});

it.each([['is that of its own work', false], ['was typed for and its own work joined', true]])('stops an answer that %s as the button does, and drops that work only once the server took it', async (_, isJoined) => {
  joined = isJoined;
  const stop = vi.fn(async () => false);
  const shown = renderHook(() => useAnswering({ turn: 'turn of a', stop }));
  await asks('a');
  await calls('stop_agent', { what: 'screen_answer' });
  expect(stop).toHaveBeenCalledOnce();
  expect([works[0].stopped, state.open, answers.at(-1)]).toEqual([false, 1, expect.objectContaining({ stopped: false })]);

  stop.mockResolvedValue(true);
  await calls('stop_agent', { what: 'screen_answer' });
  expect(stop).toHaveBeenCalledTimes(2);
  expect([works[0].stopped, state.open, answers.at(-1)]).toEqual([true, 0, expect.objectContaining({ stopped: true })]);
  expect(told).toEqual([]);
  shown.unmount();
});

/** Somebody says something and the voice answers it itself. */
async function chats(words: string) {
  speech();
  model.onHeard?.(words);
  await says();
}

it('gives the agent all that was said and not handed on, however much it is, and says so when some of it is left out', async () => {
  const words = [1, 2, 3, 4, 5, 6, 7].map((n) => `Thing ${n}`);
  for (const one of words) await chats(one);
  await asks('a');
  expect(works[0].spoken).toBe(words.join(' | '));
  expect(more[0].cut).toBe(false);
  await done(0, 'A.');
  await says();
  await chats('Old');
  await chats('x'.repeat(5_995));
  await chats('Newest');
  await asks('b');
  expect(works[1].spoken).toContain('Newest');
  expect(works[1].spoken).not.toContain('Old');
  expect(more[1].cut).toBe(true);
});

it('tells the agent of one thing which others of the same breath follow by themselves', async () => {
  speech();
  model.onHeard?.('Sum up the minutes and find the holidays');
  model.onToolCall({ id: 'c', name: 'ask_agent', args: { requests: ['Sum up the minutes', 'Find the holidays', 'Find the holidays'] } });
  await settle();
  await says();
  expect(works.map((w) => w.text)).toEqual(['Sum up the minutes']);
  expect(more[0].next).toEqual(['Find the holidays']);
  await done(0, 'Summed up.');
  await says();
  expect(works.map((w) => [w.text, w.spoken])).toEqual([['Sum up the minutes', 'Sum up the minutes and find the holidays'], ['Find the holidays', '']]);
});

it('reminds the voice of what it was about to hand on when the person spoke on, once, with what it handed on since', async () => {
  speech();
  model.onHeard?.('Close the tabs that are done');
  // They go on before the call comes.
  ear.onSpeech('began');
  model.onToolCall({ id: 'c1', name: 'ask_agent', args: { requests: ['Close the tabs that are done'] } });
  ear.onSpeech('over');
  model.onHeard?.('And why is the map slow?');
  await asks('Why is the map slow?');
  expect(works.map((w) => w.text)).toEqual(['Why is the map slow?']);
  expect(told).toEqual([expect.stringMatching(/"Close the tabs that are done"\. Since then you handed on: "Why is the map slow\?"/)]);
  await says();
  await done(0, 'It is big.');
  await says();
  expect(told).toHaveLength(2);
});

it('does not remind it of what it handed on itself after all, nor once told to leave it', async () => {
  const cutShort = (request: string) => {
    speech();
    ear.onSpeech('began');
    model.onToolCall({ id: 'c1', name: 'ask_agent', args: { requests: [request] } });
    ear.onSpeech('over');
  };
  cutShort('a');
  await asks('a');
  expect(told).toEqual([]);
  cutShort('b');
  await calls('stop_agent', {});
  expect(told).toEqual([]);
});

it('gives the agent what waited for its turn when the voice ends, and nothing it was given already', async () => {
  await asks('a');
  await asks('b');
  await asks('c');
  expect(works.map((w) => w.text)).toEqual(['a']);
  errands.end();
  await settle();
  expect(works.map((w) => [w.text, w.stopped])).toEqual([['a', false], ['b', false], ['c', false]]);
});

const chooses = (words: Partial<WaitingWords>) => { waiting = { ...waiting, ...words }; errands.waitsAnew(); };
const stillSaid = () => told.filter((t) => t.includes('takes a little longer')).length;

it('says as often as it was chosen that work goes on, of work another session has as well, and only while it goes on', async () => {
  chooses({ stillAfterMs: 60_000, stillEveryMs: 60_000 });
  await asks('a');
  await vi.advanceTimersByTimeAsync(55_000);
  expect(stillSaid()).toBe(0);
  for (const times of [1, 2]) {
    await vi.advanceTimersByTimeAsync(60_000);
    expect(stillSaid()).toBe(times);
    await says();
  }
  await handsOn(0);
  await vi.advanceTimersByTimeAsync(61_000);
  expect(stillSaid()).toBe(3);
  await says();
  works[0].later({ answer: 'Made.', over: true });
  await says();
  await vi.advanceTimersByTimeAsync(300_000);
  expect(stillSaid()).toBe(3);
});

it('holds what was chosen while work is under way at once, counted from then on', async () => {
  await asks('a');
  await vi.advanceTimersByTimeAsync(15_000);
  chooses({ stillAfterMs: 60_000 });
  await vi.advanceTimersByTimeAsync(59_000);
  expect(told).toEqual([]);
  await vi.advanceTimersByTimeAsync(2_000);
  expect(stillSaid()).toBe(1);
  await says();
  chooses({ stillEveryMs: 30_000 });
  await vi.advanceTimersByTimeAsync(31_000);
  expect(stillSaid()).toBe(2);
  await says();
  chooses({ stillAfterMs: null });
  await vi.advanceTimersByTimeAsync(300_000);
  expect(stillSaid()).toBe(2);
});

it('with no words of waiting still tells what waits for the person, what came and what failed', async () => {
  chooses({ takingOn: false, stillAfterMs: null, stillEveryMs: 30_000 });
  model.onToolCall({ id: 'c', name: 'ask_agent', args: { requests: ['a'] } });
  await settle();
  expect(answers).toEqual([expect.objectContaining({ handedOn: true, next: expect.stringContaining('Say nothing') })]);
  model.onTurnEnd();
  await vi.advanceTimersByTimeAsync(120_000);
  expect(told).toEqual([]);
  works[0].waits({ id: 'k', kind: 'confirmation', text: 'Send to Kim' });
  await says();
  await done(0, 'Sent.');
  await says();
  await asks('b');
  works[1].ends({ kind: 'failed', reason: 'no model' });
  await settle();
  expect(told).toEqual([expect.stringContaining('You cannot confirm'), expect.stringContaining('"Sent."'), expect.stringContaining('"no model"')]);
});

it('goes on after a reload with what was under way, what waited and what was not told, and says nothing twice', async () => {
  await asks('a');
  await says();
  works[0].ends({ kind: 'done', answer: 'Given to another session.', handedOn: true });
  await settle();
  await says();
  await asks('b');
  await asks('c');
  const over = JSON.parse(JSON.stringify(errands.handOver())) as NonNullable<Errands['unfinished']>;
  expect(over.errands.map(({ request, sent, told: isTold }) => [request, sent?.turn, isTold])).toEqual([['a', 'turn of a', true], ['b', 'turn of b', false], ['c', undefined, false]]);

  await says();
  errands.end();
  [works, told, followed] = [[], [], []];
  const again = new Errands({ agent: agentNow, brief: async (request) => ({ text: request, spoken: '' }), tell: (text) => told.push(text), idle: () => true, waiting: () => waiting, onState: (s) => { state = s; } });
  again.goOn({ ...over, news: ['News that was not told.'] });
  await settle();
  expect(told).toEqual(['News that was not told.']);
  again.idle('said');
  works[0].ends({ kind: 'done', answer: 'Given to another session.', handedOn: true });
  await settle();
  expect(told).toHaveLength(1);
  works[1].ends({ kind: 'lost' });
  await settle();
  expect(told).toHaveLength(1);
  expect([followed, works.map((w) => w.text)]).toEqual([['turn of a', 'turn of b'], ['a', 'b', 'c']]);
  works[0].later({ answer: 'It is ready.', over: true });
  expect(told.at(-1)).toContain('It is ready.');
  again.end();
});

it('hands over a result that was broken into or cut off, and none that was told to its end', async () => {
  await asks('a');
  await done(0, 'Sales were 1,234.');
  expect(errands.unfinished?.news).toEqual([expect.stringContaining('1,234')]);
  speaks();
  speech();
  // The answer to what was said over it.
  speaks();
  errands.endTelling();
  expect(errands.unfinished?.news).toEqual([expect.stringMatching(/^You were interrupted.*1,234/s)]);
  await heard();
  await vi.advanceTimersByTimeAsync(2_000);
  await says();
  expect(errands.unfinished).toBeNull();
});

it('sends and tells nothing more once it was handed over, for the next page does', async () => {
  await asks('a');
  await asks('b');
  const [sent, before] = [works.length, told.length];
  expect(errands.handOver()?.errands.map((e) => e.request)).toEqual(['a', 'b']);
  await done(0, 'Done.');
  expect([works.length, told.length]).toEqual([sent, before]);
});

it('hands over what the person spoke on before it was handed on', async () => {
  errands.notBegun('ask_agent', { requests: ['Why is the map slow?'] });
  expect(errands.handOver()).toEqual({ errands: [], news: [expect.stringContaining('"Why is the map slow?"')] });
});

it('sends nothing once more when the voice ends after a reload: neither what was handed over nor what the page before sent', async () => {
  await asks('a');
  await asks('b');
  const over = JSON.parse(JSON.stringify(errands.handOver())) as NonNullable<Errands['unfinished']>;
  errands.end();
  await settle();
  expect(works.map((w) => w.text)).toEqual(['a']);

  [works, followed] = [[], []];
  const again = new Errands({ agent: agentNow, brief: async (request) => ({ text: request, spoken: '' }), tell: () => undefined, idle: () => true, waiting: () => waiting, onState: () => undefined });
  const sent = { session: 's', text: 'x', turn: 'turn of x', joined: false, given: [] };
  again.goOn({ ...over, errands: [over.errands[0], { request: 'x', said: [], sent, told: false }, over.errands[1]] });
  await settle();
  again.end();
  await settle();
  // Only what no page had sent is given to the agent now.
  expect([followed, works.map((w) => w.text)]).toEqual([['turn of a'], ['a', 'b']]);
});
