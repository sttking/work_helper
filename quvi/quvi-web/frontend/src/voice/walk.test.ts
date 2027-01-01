// Purpose: flow — an app is gone through to its last step without a word from anybody, whatever is said meanwhile, and stops only when
// asked to.
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { ModelEvents } from './model';
import type { SoundEvents } from './sound';
import { Talk } from './talk';
import { isWalk, Walk } from './walk';

let ear: SoundEvents;
let model: ModelEvents;
let marks: ((played: boolean) => void)[];
let told: string[];
let shown: number[];
let states: string[];
let walk: Walk;
let talk: Talk;

beforeEach(async () => {
  vi.useFakeTimers();
  [marks, told, shown, states] = [[], [], [], []];
  const steps = [1, 2, 3].map((n) => ({ title: `Step ${n}`, args: { n } }));
  walk = new Walk({ label: 'Tour', steps }, {
    show: async ({ n }) => { shown.push(n as number); return { result: `words ${n}` }; },
    tell: (text) => talk.tell(text), idle: () => talk.idle, leave: () => talk.leave(), onState: (s) => states.push(s),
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
      return { hear: nothing, speechStart: nothing, speechEnd: nothing, note: nothing, close: nothing, answerTool: nothing, tell: (text) => told.push(text) };
    },
    instructions: '', tools: [walk.tool], onState: nothing, onEnd: nothing, onIdle: (after) => walk.idle(after), onSpokenTo: () => walk.spokenTo(),
    runTool: async (name, args) => (isWalk(name) ? walk.run(args) : { result: {} }),
  });
});
afterEach(() => vi.useRealTimers());

const settled = () => vi.advanceTimersByTimeAsync(0);
const played = async () => { marks.splice(0).forEach((m) => m(true)); await settled(); };
const says = async () => { model.onSound(new ArrayBuffer(2)); model.onTurnEnd(); await played(); };
// Its words and its sound.
const piece = () => marks.splice(0, 2).forEach((m) => m(true));
const asks = () => { ear.onSpeech('began'); ear.onSpeech('goesOn'); ear.onSpeech('over'); };
const calls = async (args: Record<string, unknown>) => { model.onToolCall({ id: 'w', name: 'walk_through', args }); model.onTurnEnd(); await settled(); };

it('opens each step once the last one was heard, to the end', async () => {
  walk.begin();
  await settled();
  expect(told[0]).toContain('Speak to the person, in English, or in the language the person speaks to you');
  model.onSound(new ArrayBuffer(2));
  model.onTurnEnd();
  await settled();
  expect(shown).toEqual([1]);
  await played();
  await says();
  await says();
  expect(shown).toEqual([1, 2, 3]);
  expect(told.map((x) => /words \d/.exec(x)?.[0])).toEqual(['words 1', 'words 2', 'words 3']);
  expect(states).toEqual(['on', 'off']);
});

it('goes back to the step it was in after an answer, once nobody asks more', async () => {
  walk.begin();
  await settled();
  model.onSound(new ArrayBuffer(2));
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  // The end of what it gave up.
  model.onTurnEnd();
  ear.onSpeech('over');
  await says();
  await vi.advanceTimersByTimeAsync(1_000);
  asks();
  await says();
  expect(shown).toEqual([1]);
  await vi.advanceTimersByTimeAsync(2_000);
  expect(shown).toEqual([1, 1]);
  expect(told.at(-1)).toContain('have not said');
  await says();
  expect(shown).toEqual([1, 1, 2]);
  expect(told.at(-1)).not.toContain('have not said');
});

it('goes on to the next step after words that were not for it', async () => {
  walk.begin();
  await settled();
  model.onSound(new ArrayBuffer(2));
  model.onTurnEnd();
  asks();
  model.onToolCall({ id: 'x', name: 'carry_on', args: {} });
  model.onTurnEnd();
  await played();
  expect(shown).toEqual([1, 2]);
});

it('stops when asked to and goes on when asked to', async () => {
  walk.begin();
  await settled();
  asks();
  await calls({ action: 'stop' });
  await says();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(shown).toEqual([1]);
  expect(states).toEqual(['on', 'paused']);
  asks();
  await calls({ action: 'go_on' });
  await says();
  expect(shown).toEqual([1, 1, 2]);
  asks();
  await calls({ action: 'start', step: 'Step 3' });
  await says();
  expect(shown).toEqual([1, 1, 2, 3]);
  expect(states.at(-1)).toBe('off');
});

it('does not lead a model that says nothing through all of it', async () => {
  walk.begin();
  await vi.advanceTimersByTimeAsync(120_000);
  expect(shown).toEqual([1]);
  expect(states).toEqual(['on', 'paused']);
});

it('asks again for a step that was asked for by voice and ended without a word, and does not pass it over', async () => {
  asks();
  await calls({ action: 'start' });
  model.onTurnEnd();
  await settled();
  expect(shown).toEqual([1]);
  expect(told).toHaveLength(1);
  model.onTurnEnd();
  await settled();
  expect(shown).toEqual([1]);
  expect(states).toEqual(['on', 'paused']);
});

it('ends its sentence, then goes on from the step the person went to, and hears nothing more of the one it left', async () => {
  walk.begin();
  await settled();
  model.onSaid?.('One, ');
  model.onSound(new ArrayBuffer(2));
  model.onSaid?.('and two.');
  model.onSound(new ArrayBuffer(2));
  model.onSaid?.(' And so on.');
  model.onSound(new ArrayBuffer(2));
  walk.moved({ n: 3 });
  piece();
  await settled();
  expect(shown).toEqual([1]);
  piece();
  await settled();
  expect(shown).toEqual([1, 3]);
  expect(told.at(-1)).toContain('away from "Step 1"');
  // The rest of the turn it left, which ends once the new words reached the model.
  model.onSound(new ArrayBuffer(2));
  model.onInterrupted();
  model.onTurnEnd();
  expect(marks).toHaveLength(0);
  await says();
  expect(told).toHaveLength(2);
  expect(states).toEqual(['on', 'off']);
});

it('does not wait long for a sentence to end', async () => {
  walk.begin();
  await settled();
  model.onSaid?.('On and on');
  model.onSound(new ArrayBuffer(2));
  walk.moved({ n: 2 });
  await vi.advanceTimersByTimeAsync(2_500);
  expect(shown).toEqual([1, 2]);
});

it('says all of the step the person went to when what it was saying came to its end by itself', async () => {
  walk.begin();
  await settled();
  // All of its turn has come, the full stop after its last sound.
  model.onSaid?.('One, two');
  model.onSound(new ArrayBuffer(2));
  model.onSaid?.('.');
  model.onTurnEnd();
  walk.moved({ n: 2 });
  await vi.advanceTimersByTimeAsync(1_000);
  await played();
  expect(shown).toEqual([1, 2]);
  await vi.advanceTimersByTimeAsync(1_000);
  model.onSound(new ArrayBuffer(2));
  await vi.advanceTimersByTimeAsync(1_000);
  expect(marks).toHaveLength(1);
  model.onTurnEnd();
  expect(shown).toEqual([1, 2]);
  await played();
  expect(shown).toEqual([1, 2, 3]);
});

it('answers first when somebody asks something and goes elsewhere on the screen, then goes on from there', async () => {
  walk.begin();
  await settled();
  model.onSound(new ArrayBuffer(2));
  asks();
  walk.moved({ n: 3 });
  model.onInterrupted();
  await says();
  expect(shown).toEqual([1]);
  await vi.advanceTimersByTimeAsync(2_000);
  expect(shown).toEqual([1, 3]);
  expect(told.at(-1)).not.toContain('have not said');
});

it('stays where it is when the person changes something within the step, and waits where they went while it is stopped', async () => {
  walk.begin();
  await settled();
  model.onSound(new ArrayBuffer(2));
  walk.moved({ n: 1, region: 'Seoul' });
  walk.moved({ region: 'Busan' });
  await vi.advanceTimersByTimeAsync(3_000);
  expect(shown).toEqual([1]);
  asks();
  await calls({ action: 'stop' });
  await says();
  walk.moved({ n: 3 });
  await vi.advanceTimersByTimeAsync(3_000);
  expect(shown).toEqual([1]);
  const { result } = await walk.run({ action: 'go_on' });
  expect(shown).toEqual([1, 3]);
  expect(JSON.stringify(result)).toContain('Speak of it now');
  expect(JSON.stringify(result)).toContain('away from');
});

it.each([
  ['speaks', () => model.onSound(new ArrayBuffer(2))],
  ['calls something', () => model.onToolCall({ id: 'x', name: 'other', args: {} })],
])('goes to the step the person went to before the model had begun, once it %s, and skips nothing', async (_, begins) => {
  walk.begin();
  await settled();
  walk.moved({ n: 2 });
  await settled();
  expect(shown).toEqual([1]);
  begins();
  await settled();
  expect(shown).toEqual([1, 2]);
  model.onSound(new ArrayBuffer(2));
  model.onInterrupted();
  model.onTurnEnd();
  await settled();
  expect(marks).toHaveLength(0);
  expect(shown).toEqual([1, 2]);
  expect(told).toHaveLength(2);
  await says();
  expect(shown).toEqual([1, 2, 3]);
});

it.each([
  ['ends its turn without a word', async () => { model.onTurnEnd(); await settled(); }],
  ['says nothing at all', () => vi.advanceTimersByTimeAsync(4_000)],
])('goes to the step the person went to when the model %s, and does not ask for the one it left', async (_, silence) => {
  walk.begin();
  await settled();
  walk.moved({ n: 3 });
  await silence();
  expect(shown).toEqual([1, 3]);
  expect(told).toHaveLength(2);
  expect(told[1]).toContain('away from "Step 1"');
  await says();
  expect(states).toEqual(['on', 'off']);
});

it('answers somebody who speaks after going elsewhere before the model had begun, then goes on from there', async () => {
  walk.begin();
  await settled();
  walk.moved({ n: 3 });
  asks();
  await says();
  expect(shown).toEqual([1]);
  await vi.advanceTimersByTimeAsync(2_000);
  expect(shown).toEqual([1, 3]);
});
