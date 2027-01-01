// Purpose: invariant — speech over the sound stops it at once; the sound goes on from where it stopped unless the model answers, and a
// nod never reaches the model.
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { ModelEvents } from './model';
import type { SoundEvents } from './sound';
import { offerCards } from '../screen/cards';
import { Surface } from './surface';
import { type Done, type Hearing, Talk } from './talk';

let talk: Talk;
let states: string[];
let ear: SoundEvents;
let model: ModelEvents;
let did: string[];
let whole: string[];
let noted: string[];
let steps: string[];
let whys: string[];
let times: [string, number][];
let answers: unknown[];
let captions: [string, string][];
let hearing: Hearing[];
let marks: ((played: boolean) => void)[];
/** The microphone was closed for long, so opening it takes a while. */
let isGivenBack: boolean;
const runTool = vi.fn(async (_name: string, _args: Record<string, unknown>): Promise<Done> => ({ result: { ok: true } }));
const onEnd = vi.fn();
const onUnanswered = vi.fn();

beforeEach(async () => {
  vi.useFakeTimers();
  did = [];
  whole = [];
  noted = [];
  steps = [];
  whys = [];
  times = [];
  answers = [];
  captions = [];
  hearing = [];
  marks = [];
  isGivenBack = false;
  const note = (what: string) => () => { did.push(what); };
  states = [];
  talk = await Talk.open({
    openSound: async (events) => {
      ear = events;
      return {
        play: note('play'), mute: (muted) => {
          did.push(muted ? 'closed' : 'open');
          if (!muted && isGivenBack) ear.onTaking?.(true);
        }, level: () => ({ heard: 0.1, played: 0.2 }), stop: note('stop'), resume: note('resume'), close: note('sound closed'),
        drop: () => { did.push('drop'); marks.splice(0).forEach((m) => m(false)); },
        played: () => new Promise((resolve) => marks.push(resolve)),
      };
    },
    openModel: async (_, events) => {
      model = events;
      return {
        hear: (pcm) => did.push(`hear ${pcm[0]}`), speechStart: note('speechStart'), speechEnd: note('speechEnd'),
        tell: (text) => { whole.push(text); did.push(`tell ${text.slice(0, 16)}`); }, answerTool: (id, _name, result, when) => { answers.push(result); did.push(`answer ${id} ${when ?? ''}`.trim()); },
        note: (what, ms, detail) => {
          noted.push(what);
          times.push([what, Math.round(ms ?? 0)]);
          if (detail && 'why' in detail) whys.push(`${what} ${detail.why}`);
          else if (detail) steps.push(`${detail.tool} ${detail.outcome}`);
        }, close: note('model closed'),
      };
    },
    instructions: '', tools: [], runTool, onState: (s) => states.push(s), onEnd, onUnanswered, onCaptions: (c) => captions.push([c.person, c.model]), onHearing: (h) => hearing.push(h),
  });
});
afterEach(() => { vi.useRealTimers(); vi.clearAllMocks(); runTool.mockImplementation(async () => ({ result: { ok: true } })); });

const pcm = (n: number) => Int16Array.of(n);
const sound = () => model.onSound(new ArrayBuffer(2));
const took = () => did.splice(0);
const settled = () => vi.advanceTimersByTimeAsync(0);

/** The model is speaking and somebody speaks over it for long enough to stop it. */
function interrupted() {
  sound();
  ear.onHeard(pcm(1));
  ear.onSpeech('began');
  ear.onHeard(pcm(2));
  ear.onSpeech('goesOn');
  ear.onHeard(pcm(3));
  ear.onSpeech('over');
}

it('changes nothing for a nod, and the model does not hear of it', () => {
  sound();
  ear.onSpeech('began');
  ear.onSpeech('over');
  expect(took()).toEqual(['play']);
});

it('stands still and hears nothing while it rests, and comes back with the microphone as it was', () => {
  sound();
  talk.rest(true);
  sound();
  expect(took()).toEqual(['play', 'stop', 'closed', 'play']);
  talk.rest(false);
  expect(took()).toEqual(['open', 'resume']);
  talk.hearOnlyHeld(true);
  talk.rest(true);
  talk.rest(false);
  expect(took()).toEqual(['closed', 'stop', 'closed', 'closed', 'resume']);
});

it('does not give the model a nod with the next words either', () => {
  sound();
  ear.onSpeech('began');
  for (let i = 0; i < 20; i++) ear.onHeard(pcm(7));
  ear.onSpeech('over');
  took();
  ear.onHeard(pcm(1));
  ear.onSpeech('began');
  ear.onHeard(pcm(2));
  ear.onSpeech('goesOn');
  expect(took()).toEqual(['stop', 'speechStart', 'hear 1', 'hear 2']);
});

it('stops for speech that goes on and gives the model all of it, its beginning too', () => {
  interrupted();
  expect(took()).toEqual(['play', 'stop', 'speechStart', 'hear 1', 'hear 2', 'hear 3', 'speechEnd']);
});

it('answers in place of what it was saying when it was spoken to', () => {
  interrupted();
  took();
  sound();
  sound();
  expect(took()).toEqual(['drop', 'resume', 'play', 'play']);
  model.onTurnEnd();
  expect(took()).toEqual([]);
});

it('goes on where it stopped when the model says it was not spoken to, and plays nothing it says besides', () => {
  interrupted();
  took();
  model.onToolCall({ id: 'c1', name: 'carry_on', args: {} });
  sound();
  model.onTurnEnd();
  expect(took()).toEqual(['answer c1 silent', 'resume']);
  sound();
  expect(took()).toEqual(['play']);
});

it('goes on when the model stays silent, by ending its turn or by saying nothing at all', async () => {
  interrupted();
  took();
  model.onTurnEnd();
  expect(took()).toEqual(['resume']);
  interrupted();
  took();
  await vi.advanceTimersByTimeAsync(3_000);
  expect(took()).toEqual(['resume']);
});

it('has the model say the rest it gave up, once what had come is played', async () => {
  sound();
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  model.onInterrupted();
  ear.onSpeech('over');
  model.onToolCall({ id: 'c1', name: 'carry_on', args: {} });
  await settled();
  expect(took().some((d) => d.startsWith('tell'))).toBe(false);
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(took()).toEqual(['tell You were cut off']);
});

it('gives up the old words for a tool the model runs for the person, and waits however long it takes', async () => {
  let done: (v: { result: { ok: boolean } }) => void = () => undefined;
  runTool.mockReturnValueOnce(new Promise((resolve) => { done = resolve; }));
  interrupted();
  took();
  model.onToolCall({ id: 'c2', name: 'show', args: { tab: 'x' } });
  model.onTurnEnd();
  expect(took()).toEqual(['drop', 'resume']);
  await vi.advanceTimersByTimeAsync(20_000);
  expect(took()).toEqual([]);
  done({ result: { ok: true } });
  await settled();
  expect(runTool).toHaveBeenCalledWith('show', { tab: 'x' }, expect.anything());
  expect(took()).toEqual(['answer c2']);
});

/** The model asked for three steps at once, and the first is being done. */
function threeSteps() {
  const finish: (() => void)[] = [];
  runTool.mockImplementation(() => new Promise((resolve) => { finish.push(() => resolve({ result: { ok: true } })); }));
  for (const id of ['a', 'b', 'c']) model.onToolCall({ id, name: id, args: {} });
  return { begun: () => runTool.mock.calls.map(([name]) => name).join(''), finish: async () => { finish.shift()!(); await settled(); } };
}
const speaks = () => { ear.onSpeech('began'); ear.onSpeech('goesOn'); ear.onSpeech('over'); };

it('does one step at a time, and the model goes on from the last answer only', async () => {
  const steps = threeSteps();
  expect(steps.begun()).toBe('a');
  await steps.finish();
  expect(steps.begun()).toBe('ab');
  await steps.finish();
  await steps.finish();
  expect(took()).toEqual(['answer a silent', 'answer b silent', 'answer c']);
});

it('begins no step once somebody speaks, and leaves out the rest when it was told something else', async () => {
  const steps = threeSteps();
  speaks();
  await steps.finish();
  expect(steps.begun()).toBe('a');
  took();
  model.onToolCall({ id: 'd', name: 'd', args: {} });
  expect(took()).toEqual(['answer b silent', 'answer c silent', 'answer a silent', 'drop', 'resume']);
  expect(steps.begun()).toBe('ad');
});

it('begins the new step only after the one that was being done, whose end must not undo it', async () => {
  const steps = threeSteps();
  speaks();
  model.onToolCall({ id: 'd', name: 'd', args: {} });
  expect(steps.begun()).toBe('a');
  took();
  await steps.finish();
  expect(steps.begun()).toBe('ad');
  expect(took()).toEqual(['answer a silent']);
});

it('goes on with the steps through a nod', async () => {
  const steps = threeSteps();
  ear.onSpeech('began');
  await steps.finish();
  expect(steps.begun()).toBe('a');
  ear.onSpeech('over');
  expect(steps.begun()).toBe('ab');
  expect(took()).toEqual(['answer a silent']);
});

it('goes on with the steps when the words were not for it', async () => {
  const steps = threeSteps();
  speaks();
  await steps.finish();
  took();
  model.onToolCall({ id: 'x', name: 'carry_on', args: {} });
  expect(took()).toEqual(['answer x silent', 'resume', 'answer a silent']);
  expect(steps.begun()).toBe('ab');
});

it('answers a step it gave up even when that ends while somebody speaks again', async () => {
  const steps = threeSteps();
  speaks();
  model.onToolCall({ id: 'd', name: 'd', args: {} });
  ear.onSpeech('began');
  took();
  await steps.finish();
  expect(took()).toEqual(['answer a silent']);
  expect(steps.begun()).toBe('a');
});

it('has the model say the rest it gave up while a step it gave up is still being done', async () => {
  const steps = threeSteps();
  speaks();
  interrupted();
  model.onInterrupted();
  took();
  model.onToolCall({ id: 'x', name: 'carry_on', args: {} });
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(took()).toEqual(['answer x silent', 'resume', 'tell You were cut off']);
  await steps.finish();
  expect(took()).toEqual(['answer a silent']);
});

it('does not begin a step the model took back, nor answers it', async () => {
  const steps = threeSteps();
  model.onToolCancelled?.(['a', 'b']);
  await steps.finish();
  expect(steps.begun()).toBe('ac');
  expect(took()).toEqual([]);
});

it('lets go of the microphone when the connection ends, and says why once', () => {
  model.onClosed('voice.refused');
  model.onClosed('again');
  expect(took()).toEqual(['sound closed', 'model closed']);
  expect(onEnd).toHaveBeenCalledExactlyOnceWith('voice.refused');
});

it('does not lose what the model was about to say to a noise between two things it says', async () => {
  runTool.mockResolvedValueOnce({ result: { ok: true } });
  model.onToolCall({ id: 'c1', name: 'next', args: {} });
  model.onTurnEnd();
  await settled();
  took();
  ear.onSpeech('began');
  ear.onSpeech('over');
  expect(took()).toEqual([]);
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  ear.onSpeech('over');
  model.onToolCall({ id: 'x', name: 'carry_on', args: {} });
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(took()).toEqual(['stop', 'speechStart', 'speechEnd', 'answer x silent', 'resume', 'tell You were cut off']);
});

it('asks the model again when it owes words and says nothing, but not for ever', async () => {
  model.onToolCall({ id: 'c1', name: 'next', args: {} });
  model.onTurnEnd();
  await settled();
  took();
  await vi.advanceTimersByTimeAsync(4_000);
  expect(took()).toEqual(['tell You were cut off']);
  model.onTurnEnd();
  expect(took()).toEqual(['tell You were cut off']);
  await vi.advanceTimersByTimeAsync(60_000);
  expect(took()).toEqual([]);
  expect(noted).toEqual(['step', 'lapsed', 'wentOn', 'lapsed', 'wentOn', 'lapsed']);
});

it('leaves the model silent when it ends its turn on a result', async () => {
  model.onToolCall({ id: 'c1', name: 'stop', args: {} });
  model.onTurnEnd();
  await settled();
  took();
  model.onTurnEnd();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(took()).toEqual([]);
});

it('tells how long nothing was heard, within what it says and between', async () => {
  const runsOut = async () => { marks.splice(0).forEach((m) => m(true)); await settled(); };
  sound();
  await runsOut();
  await vi.advanceTimersByTimeAsync(200);
  sound();
  model.onToolCall({ id: 'c1', name: 'next', args: {} });
  model.onTurnEnd();
  await runsOut();
  await vi.advanceTimersByTimeAsync(900);
  sound();
  expect(noted).toEqual(['gap', 'step', 'pause']);
});

it('shows the words when their sound begins, and not those that were thrown away', async () => {
  const says = (text: string) => { model.onSaid?.(text); sound(); };
  const hears = async () => { marks.splice(0).forEach((m) => m(true)); await settled(); };
  says('First ');
  expect(captions).toEqual([]);
  await hears();
  says('second.');
  await hears();
  expect(captions).toEqual([['', 'First '], ['', 'First second.']]);
  says(' Never heard');
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  ear.onSpeech('over');
  model.onHeard?.('Why?');
  expect(captions).toHaveLength(2);
  says('Because.');
  await hears();
  expect(captions.slice(2)).toEqual([['Why?', ''], ['Why?', 'Because.']]);
});

it('shows words as they are written down, takes them away when they were not for it, and never gives them out as said to it', () => {
  interrupted();
  model.onHeard?.('Lunch');
  model.onHeard?.(' at one?');
  expect(hearing.map((h) => h.unsure)).toEqual(['Lunch', 'Lunch at one?']);
  model.onToolCall({ id: 'x', name: 'carry_on', args: {} });
  expect(hearing.at(-1)).toEqual({ unsure: '', held: false, before: '' });
  expect(captions).toEqual([]);
});

// incident — 2026-12-29: of a long question with a pause in it, only what came after the pause was shown.
it('shows all that was said over a pause, and gives out as said to it only what is known to be', async () => {
  const says = (text: string) => { ear.onSpeech('began'); ear.onSpeech('over'); model.onHeard?.(text); };
  says('Sales of May,');
  says('and of June');
  says('by region?');
  expect(hearing.at(-1)).toEqual({ unsure: 'Sales of May, and of June by region?', held: false, before: '' });
  sound();
  expect(captions).toEqual([['by region?', '']]);
  expect(hearing.at(-1)).toEqual({ unsure: '', held: false, before: 'Sales of May, and of June' });
  // Its writing may still come.
  model.onHeard?.(' Please.');
  expect(captions.at(-1)).toEqual(['by region? Please.', '']);
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  says('Thanks.');
  sound();
  expect(hearing.at(-1)).toEqual({ unsure: '', held: false, before: '' });
});

it('shows words said with the button held as said to it, also while it is asked again for an answer', async () => {
  talk.hearOnlyHeld(true);
  talk.press();
  ear.onSpeech('began');
  talk.letGo();
  await vi.advanceTimersByTimeAsync(200);
  model.onHeard?.('Sales?');
  expect(hearing.at(-1)).toEqual({ unsure: 'Sales?', held: true, before: '' });
  model.onTurnEnd();
  expect(hearing.at(-1)).toEqual({ unsure: 'Sales?', held: true, before: '' });
  sound();
  expect(captions).toEqual([['Sales?', '']]);
});

it('does not show what people say to each other during an answer, though its writing comes late', () => {
  ear.onSpeech('began');
  ear.onSpeech('over');
  model.onHeard?.('Why');
  model.onSaid?.('Because');
  sound();
  model.onHeard?.('?');
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  model.onInterrupted();
  model.onTurnEnd();
  ear.onSpeech('over');
  model.onToolCall({ id: 'x', name: 'carry_on', args: {} });
  model.onHeard?.('Lunch?');
  expect(captions).toEqual([['Why', ''], ['Why?', '']]);
});

it('shows the last words of a turn also when they come after their sound, but not those that were given up', async () => {
  model.onSaid?.('Tea sold ');
  sound();
  model.onSaid?.('best.');
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(captions.at(-1)).toEqual(['', 'Tea sold best.']);
  model.onSaid?.('Mornings ');
  sound();
  model.onSaid?.('are full.');
  model.onInterrupted();
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(captions.at(-1)).toEqual(['', 'Mornings ']);
});

it('shows the words at once while the browser holds the sound back', () => {
  ear.onBlocked?.(true);
  model.onSaid?.('Hello');
  sound();
  expect(captions).toEqual([['', 'Hello']]);
});

it('tells the model which of its words were heard last when it is to go on', async () => {
  model.onSaid?.('Tea sold best. ');
  sound();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  model.onSaid?.('Mornings are full.');
  sound();
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  model.onInterrupted();
  model.onTurnEnd();
  ear.onSpeech('over');
  model.onToolCall({ id: 'x', name: 'carry_on', args: {} });
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(whole.at(-1)).toContain('"Tea sold best. Mornings are full."');
});

/** The button is let go, and the time the microphone stays open for a last syllable is over. */
const letGo = () => { talk.letGo(); vi.advanceTimersByTime(200); };

it('hears nobody but the person who holds the button, however long others speak', () => {
  talk.hearOnlyHeld(true);
  sound();
  took();
  ear.onHeard(pcm(1));
  ear.onSpeech('began');
  ear.onSpeech('goesOn');
  ear.onSpeech('over');
  expect(took()).toEqual([]);
  talk.press();
  expect(took()).toEqual(['stop', 'open']);
  ear.onHeard(pcm(2));
  ear.onSpeech('began');
  // A breath between two words does not end it, letting go does.
  ear.onSpeech('over');
  ear.onHeard(pcm(3));
  expect(took()).toEqual(['speechStart', 'hear 2', 'hear 3']);
  letGo();
  expect(took()).toEqual(['closed', 'speechEnd']);
  sound();
  expect(took()).toEqual(['drop', 'resume', 'play']);
});

it('goes on where it stopped when the button was held without a word, and the model hears of nothing', () => {
  talk.hearOnlyHeld(true);
  sound();
  took();
  talk.press();
  ear.onHeard(pcm(1));
  letGo();
  expect(took()).toEqual(['stop', 'open', 'closed', 'resume']);
});

it('takes a button pressed again at once for the same words', () => {
  talk.hearOnlyHeld(true);
  talk.press();
  ear.onSpeech('began');
  talk.letGo();
  vi.advanceTimersByTime(100);
  talk.press();
  took();
  vi.advanceTimersByTime(1_000);
  expect(took()).toEqual([]);
  expect(states.at(-1)).toBe('hearing');
  letGo();
  expect(took()).toEqual(['closed', 'speechEnd']);
});

it('tells a model that thinks words said with the button held were not for it that they were, once', async () => {
  talk.hearOnlyHeld(true);
  sound();
  talk.press();
  ear.onSpeech('began');
  letGo();
  took();
  model.onToolCall({ id: 'c', name: 'carry_on', args: {} });
  model.onTurnEnd();
  expect(took()).toEqual(['answer c silent', 'tell What you just he']);
  // It says nothing even so: what was being said goes on.
  await vi.advanceTimersByTimeAsync(4_000);
  expect(took()).toEqual(['resume']);
});

it('keeps an answer that comes while the button is held again, and plays it when nothing more is said', () => {
  talk.hearOnlyHeld(true);
  sound();
  talk.press();
  ear.onSpeech('began');
  letGo();
  talk.press();
  took();
  sound();
  expect(took()).toEqual(['drop', 'play']);
  letGo();
  expect(took()).toEqual(['closed', 'resume']);
});

it('ends what somebody was saying when it is set to hear only while the button is held', () => {
  ear.onSpeech('began');
  took();
  talk.hearOnlyHeld(true);
  expect(took()).toEqual(['closed', 'speechEnd']);
  talk.hearOnlyHeld(false);
  expect(took()).toEqual(['open']);
});

it('opens a closed microphone for one question, and closes it when that is over or none came', () => {
  talk.hearOnlyHeld(true);
  sound();
  took();
  talk.ask();
  expect(took()).toEqual(['stop', 'open']);
  ear.onSpeech('began');
  ear.onHeard(pcm(1));
  ear.onSpeech('over');
  expect(took()).toEqual(['speechStart', 'hear 1', 'closed', 'speechEnd']);

  sound();
  took();
  talk.ask();
  vi.advanceTimersByTime(8_000);
  expect(took()).toContain('closed');
});

// Rule: QAP-C21
it('counts the time for one question from when a microphone that was given back hears again', () => {
  talk.hearOnlyHeld(true);
  isGivenBack = true;
  sound();
  took();
  talk.ask();
  vi.advanceTimersByTime(20_000);
  expect(took()).toEqual(['stop', 'open']);
  ear.onTaking?.(false);
  vi.advanceTimersByTime(7_000);
  expect(took()).toEqual([]);
  vi.advanceTimersByTime(1_000);
  expect(took()).toEqual(['closed', 'resume']);
});

// Rule: QAP-C21
it('closes a microphone that is not given again, goes on with what it was saying, and tries again at the next press', () => {
  talk.hearOnlyHeld(true);
  isGivenBack = true;
  sound();
  talk.press();
  took();
  ear.onRefused?.();
  ear.onTaking?.(false);
  expect(took()).toEqual(['closed', 'resume']);
  // The person lets go only now.
  letGo();
  expect(took()).toEqual([]);
  talk.hearOnlyHeld(false);
  ear.onRefused?.();
  expect(took()).toEqual(['open', 'closed']);
  talk.hearOnlyHeld(false);
  expect(took()).toEqual(['open']);
});

it('takes all that is said while the button is held for one thing, with the microphone open before and after', async () => {
  ear.onHeard(pcm(1));
  talk.press();
  ear.onSpeech('began');
  ear.onHeard(pcm(2));
  ear.onSpeech('over');
  ear.onSpeech('began');
  ear.onHeard(pcm(3));
  expect(took()).toEqual(['stop', 'speechStart', 'hear 2', 'hear 3']);
  talk.letGo();
  await vi.advanceTimersByTimeAsync(200);
  expect(took()).toEqual(['speechEnd']);
  sound();
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  took();
  ear.onSpeech('began');
  expect(took()).toEqual(['speechStart']);
});

it('keeps the words that were begun before the button was pressed', async () => {
  ear.onHeard(pcm(1));
  ear.onSpeech('began');
  talk.press();
  ear.onHeard(pcm(2));
  ear.onSpeech('over');
  talk.letGo();
  await vi.advanceTimersByTimeAsync(200);
  expect(took()).toEqual(['speechStart', 'hear 1', 'stop', 'hear 2', 'speechEnd']);
});

it('closes the microphone after the hold when that was asked for during it', async () => {
  talk.press();
  talk.hearOnlyHeld(true);
  took();
  talk.letGo();
  await vi.advanceTimersByTimeAsync(200);
  ear.onSpeech('began');
  expect(took()).not.toContain('speechStart');
});

it('waits longer for an answer to long words, which take the model time to write down', async () => {
  ear.onSpeech('began');
  await vi.advanceTimersByTimeAsync(60_000);
  ear.onSpeech('over');
  took();
  await vi.advanceTimersByTimeAsync(18_000);
  expect(noted).not.toContain('noAnswer');
  await vi.advanceTimersByTimeAsync(2_000);
  expect(noted).toContain('noAnswer');
});

it('finishes writing words down though the person goes on, with what they had said until then', async () => {
  talk.close();
  type Words = { args: Record<string, unknown>; said: { text: string }[]; takenBack: () => boolean };
  const calls: Words[] = [];
  let end!: () => void;
  await Talk.open({
    openSound: async (events) => { ear = events; return { play: () => {}, mute: () => {}, level: () => ({ heard: 0, played: 0 }), stop: () => {}, resume: () => {}, close: () => {}, drop: () => {}, played: async () => true }; },
    openModel: async (_, events) => { model = events; return { hear: () => {}, speechStart: () => {}, speechEnd: () => {}, tell: () => {}, answerTool: (id, _n, _r, when) => did.push(`answer ${id} ${when ?? ''}`.trim()), note: () => {}, close: () => {} }; },
    instructions: '', tools: [], runTool, onState: () => {}, onEnd,
    isOfWords: (name) => name === 'write',
    runWords: (args, said, takenBack) => { calls.push({ args, said, takenBack }); return new Promise((resolve) => { end = () => resolve({ result: { ok: true }, when: 'silent' }); }); },
  });
  const speak = (text: string) => { ear.onSpeech('began'); model.onHeard?.(text); };
  took();
  speak('One.');
  ear.onSpeech('over');
  model.onToolCall({ id: 'w1', name: 'write', args: {} });
  model.onHeard?.(' And its end.');
  speak('Two.');
  expect(calls[0].said).toEqual([{ text: 'One. And its end.' }]);
  end();
  await settled();
  expect(took()).toEqual(['answer w1 silent']);

  ear.onSpeech('over');
  model.onToolCall({ id: 'w2', name: 'write', args: {} });
  model.onToolCancelled?.(['w2']);
  expect(calls[1].said.map((u) => u.text)).toEqual(['One. And its end.', 'Two.']);
  expect(calls[1].takenBack()).toBe(true);
  end();
  await settled();
  expect(took()).toEqual([]);
});

it('does not keep for writing what people said to each other', async () => {
  talk.close();
  let given: { text: string }[] = [];
  await Talk.open({
    openSound: async (events) => { ear = events; return { play: () => {}, mute: () => {}, level: () => ({ heard: 0, played: 0 }), stop: () => {}, resume: () => {}, close: () => {}, drop: () => {}, played: async () => true }; },
    openModel: async (_, events) => { model = events; return { hear: () => {}, speechStart: () => {}, speechEnd: () => {}, tell: () => {}, answerTool: () => {}, note: () => {}, close: () => {} }; },
    instructions: '', tools: [], runTool, onState: () => {}, onEnd, isOfWords: () => true,
    runWords: async (_, said) => { given = said; return { result: {}, when: 'silent' }; },
  });
  ear.onSpeech('began');
  model.onHeard?.('Between us.');
  ear.onSpeech('over');
  model.onToolCall({ id: 'c', name: 'carry_on', args: {} });
  model.onTurnEnd();
  ear.onSpeech('began');
  model.onHeard?.('Write this.');
  ear.onSpeech('over');
  model.onToolCall({ id: 'w', name: 'write', args: {} });
  expect(given).toEqual([{ text: 'Write this.' }]);
});

it('tells the log which tool ran and how it came out, and nothing of what it was given', async () => {
  runTool.mockImplementation(async (name) => (name === 'open_screen' ? { result: { moved: false }, outcome: 'held' } : { result: { error: 'no such month: May' } }));
  model.onToolCall({ id: 'a', name: 'open_screen', args: { name: 'Sales' } });
  await settled();
  model.onToolCall({ id: 'b', name: 'show_month', args: { month: 'May' } });
  await settled();
  expect(steps).toEqual(['open_screen held', 'show_month failed']);
});

it('tells the model to give up a thing that fails again and again, and makes it say so', async () => {
  runTool.mockImplementation(async (name) => (name === 'on_screen' ? { result: { screen: {} }, looks: true } : { result: { ok: false }, outcome: 'gone' }));
  const calls = async (name: string, n: number) => {
    for (let i = 0; i < n; i++) {
      model.onToolCall({ id: `${name}${i}`, name, args: { ref: `i${i}` } });
      await settled();
    }
  };
  await calls('act_on_screen', 3);
  expect(answers.at(-1)).toEqual({ ok: false });
  await calls('act_on_screen', 1);
  expect(answers.at(-1)).toMatchObject({ error: expect.stringContaining('4 times') });
  expect(steps.at(-1)).toBe('act_on_screen repeated');
  took();
  await calls('act_on_screen', 1);
  expect(took()).toEqual(['answer act_on_screen0 silent', 'tell You called act_o']);

  // Looking changes nothing either.
  await calls('on_screen', 4);
  expect(steps.at(-1)).toBe('on_screen repeated');
  interrupted();
  sound();
  await calls('on_screen', 1);
  expect(steps.at(-1)).toBe('on_screen ok');
});

it('reads one card after another however many wait, but not the same one over and over', async () => {
  const leave = offerCards(() => [1, 2, 3, 4, 5, 6].map((n) => ({ kind: 'confirmation' as const, about: `work ${n}`, no: `${n}`, drawn: n === 1, says: { text: `${'x'.repeat(7_000)} end ${n}` } })));
  const surface = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() });
  runTool.mockImplementation((name, args) => surface.run(name, args));
  const read = async (card: string) => {
    model.onToolCall({ id: card, name: 'read_cards', args: { card } });
    await settled();
    return JSON.stringify(answers.at(-1));
  };
  for (const n of [1, 2, 3, 4, 5, 6]) expect(await read(`${n}`)).toContain(`end ${n}`);
  // The same card by another name is the same card.
  for (const name of ['#6', 'work 6', '6']) await read(name);
  expect(steps.at(-1)).toBe('read_cards repeated');
  leave();
});

it('lets a thing that comes out well be done as often as the person wants', async () => {
  runTool.mockImplementation(async () => ({ result: { ok: true } }));
  for (let i = 0; i < 8; i++) {
    model.onToolCall({ id: `s${i}`, name: 'act_on_screen', args: { action: 'scroll', value: 'down' } });
    await settled();
  }
  expect(new Set(steps)).toEqual(new Set(['act_on_screen ok']));
});

it('counts anew when it is given something new to tell, but not when it is told to give up', async () => {
  runTool.mockImplementation(async () => ({ result: { screen: {} }, looks: true }));
  const look = async (id: string) => {
    model.onToolCall({ id, name: 'on_screen', args: {} });
    await settled();
  };
  for (let i = 0; i < 6; i++) {
    talk.tell(`step ${i}`);
    await look(`l${i}`);
  }
  expect(new Set(steps)).toEqual(new Set(['on_screen ok']));

  for (let i = 0; i < 5; i++) await look(`m${i}`);
  expect(steps.slice(-3)).toEqual(['on_screen repeated', 'on_screen repeated', 'on_screen repeated']);
});

/** The person speaks, and the model takes it for them to want the voice off. */
function askedOff() {
  speaks();
  model.onToolCall({ id: 'off', name: 'turn_off', args: {} });
}

it('goes off when it is asked to, once its goodbye was heard, the same way as by the button', async () => {
  askedOff();
  expect(took()).toContain('answer off');
  model.onTurnEnd();
  sound();
  model.onTurnEnd();
  await settled();
  expect(onEnd).not.toHaveBeenCalled();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(onEnd.mock.calls).toEqual([['']]);
  expect(took()).toEqual(expect.arrayContaining(['sound closed', 'model closed']));
  expect(steps).toEqual(['turn_off ok']);
  expect(runTool).not.toHaveBeenCalled();
});

it('goes off without a goodbye when the model says none, or nothing at all', async () => {
  askedOff();
  model.onTurnEnd();
  model.onTurnEnd();
  expect(onEnd.mock.calls).toEqual([['']]);
});

it('goes off when the model stays silent after it was asked to', async () => {
  askedOff();
  await vi.advanceTimersByTimeAsync(4_100);
  expect(onEnd.mock.calls).toEqual([['']]);
  expect(whole).toEqual([]);
});

it('stays on when the person says something else before it is off, but not for a noise', async () => {
  askedOff();
  took();
  interrupted();
  sound();
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(onEnd).not.toHaveBeenCalled();
  askedOff();
  sound();
  ear.onSpeech('began');
  ear.onSpeech('over');
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(onEnd.mock.calls).toEqual([['']]);
});

it('does not go off by itself, as after a result it was given to tell', async () => {
  talk.tell('A result');
  model.onToolCall({ id: 'off', name: 'turn_off', args: {} });
  expect(answers.at(-1)).toMatchObject({ error: expect.any(String) });
  sound();
  model.onTurnEnd();
  marks.splice(0).forEach((m) => m(true));
  await settled();
  expect(onEnd).not.toHaveBeenCalled();
  expect(steps).toEqual(['turn_off not-offered']);
});

/** Somebody says something while nothing else is said or done. */
const asks = () => { ear.onSpeech('began'); ear.onSpeech('over'); };

it('shows that words got no answer when the model gave nothing for them, and neither speaks nor asks it again', async () => {
  asks();
  took();
  await vi.advanceTimersByTimeAsync(3_000);
  expect(onUnanswered).toHaveBeenCalledOnce();
  asks();
  model.onHeard?.('Next stop, City Hall.');
  await vi.advanceTimersByTimeAsync(3_000);
  asks();
  model.onTurnEnd();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(whys).toEqual(['noAnswer silent', 'noAnswer heard', 'notMeant empty']);
  expect(onUnanswered).toHaveBeenCalledTimes(3);
  expect(whole).toEqual([]);
});

it('shows nothing of it where what was being said goes on', async () => {
  interrupted();
  await vi.advanceTimersByTimeAsync(3_000);
  expect(took().at(-1)).toBe('resume');
  expect(onUnanswered).not.toHaveBeenCalled();
});

it('leaves people alone who talk with each other: shows nothing either', async () => {
  asks();
  took();
  model.onToolCall({ id: 'c', name: 'carry_on', args: {} });
  model.onTurnEnd();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(took()).toEqual(['answer c silent', 'resume']);
  expect(onUnanswered).not.toHaveBeenCalled();
  expect(whys).toEqual(['notMeant judged']);
});

it('tells a person who held the button when nothing came for their words', async () => {
  talk.hearOnlyHeld(true);
  talk.press();
  ear.onSpeech('began');
  letGo();
  for (const id of ['c', 'd']) {
    model.onToolCall({ id, name: 'carry_on', args: {} });
    model.onTurnEnd();
  }
  await settled();
  expect(whole).toHaveLength(1);
  expect(onUnanswered).toHaveBeenCalledOnce();
});

it('tells the log how long was spoken, and how long after the last word the answer was heard, a tool in between included', async () => {
  ear.onSpeech('began');
  await vi.advanceTimersByTimeAsync(2_512);
  ear.onSpeech('over');
  await vi.advanceTimersByTimeAsync(700);
  model.onToolCall({ id: 'a', name: 'show', args: {} });
  await settled();
  await vi.advanceTimersByTimeAsync(300);
  sound();
  sound();
  // The ear says that words are over half a second after the last of them.
  expect(times.filter(([what]) => what === 'spoke' || what === 'answered')).toEqual([['spoke', 2_000], ['answered', 1_512]]);
});

it('says nothing of what it does before the model is there, also when it is opened to hear only what is held', async () => {
  const told: string[] = [];
  let connected!: () => void;
  const opening = Talk.open({
    openSound: async () => ({ mute: () => undefined, close: () => undefined }) as never,
    openModel: () => new Promise((resolve) => { connected = () => resolve({ close: () => undefined } as never); }),
    instructions: '', tools: [], onlyHeld: true, runTool, onState: (s: string) => told.push(s), onEnd, onUnanswered, onCaptions: () => undefined,
  } as never);
  await settled();
  expect(told).toEqual([]);
  connected();
  await opening;
  expect(told).toEqual(['listening']);
});

/** Somebody says something, and its writing comes. */
const says = (text: string) => { ear.onSpeech('began'); model.onHeard?.(text); ear.onSpeech('over'); };
const carriesOn = () => { model.onToolCall({ id: 'c', name: 'carry_on', args: {} }); model.onTurnEnd(); };
/** What goes with the next step as said by the person. */
const givenWith = async (text: string) => {
  says(text);
  model.onToolCall({ id: 'a', name: 'ask', args: {} });
  await settled();
  return (runTool.mock.lastCall as unknown as [string, unknown, { text: string }[]])[2].map((u) => u.text);
};

it('gives out nothing of what people said to each other, also when they went on before it was judged', async () => {
  says('Lunch at one?');
  says('Rather at two.');
  says('Fine.');
  carriesOn();
  expect(await givenWith('Sales of May?')).toEqual(['Sales of May?']);
});

it('takes away the words that were judged while the next are being said, and keeps those', async () => {
  says('Lunch at one?');
  ear.onSpeech('began');
  model.onHeard?.('Sales');
  carriesOn();
  expect(hearing.at(-1)).toEqual({ unsure: 'Sales', held: false, before: '' });
  model.onHeard?.(' of May?');
  ear.onSpeech('over');
  model.onToolCall({ id: 'a', name: 'ask', args: {} });
  await settled();
  expect(runTool).toHaveBeenCalledWith('ask', {}, [{ text: 'Sales of May?', did: ['ask'] }]);
  expect(hearing.at(-1)).toEqual({ unsure: '', held: false, before: '' });
});

it('keeps what the model did something for, or was said with the button held, when only the words after it were not for it', async () => {
  says('Sales of May?');
  ear.onSpeech('began');
  model.onToolCall({ id: 's', name: 'show', args: {} });
  model.onHeard?.('Lunch?');
  ear.onSpeech('over');
  carriesOn();
  await settled();
  expect(runTool).toHaveBeenLastCalledWith('show', {}, [{ text: 'Sales of May?', did: ['show'] }]);
  talk.press();
  ear.onSpeech('began');
  model.onHeard?.('By region.');
  letGo();
  says('At one.');
  carriesOn();
  expect(await givenWith('And June?')).toEqual(['Sales of May?', 'By region.', 'And June?']);
});

it('stops in the middle of a sentence when it is to leave at once, throws away the rest of that turn, and is heard again with the next', async () => {
  talk.tell('greet');
  model.onSaid?.('I am');
  sound();
  took();
  expect(talk.leave(true)).toBe(true);
  expect(took()).toContain('drop');
  sound();
  model.onTurnEnd();
  await settled();
  expect(took()).not.toContain('play');
  expect(talk.idle).toBe(true);
  talk.tell('next');
  sound();
  expect(took()).toContain('play');
});
