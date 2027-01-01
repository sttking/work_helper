// Purpose: invariant — of a meeting nothing that was heard is silently missing: words stand in order, what could not be written down is marked, and
// a page that goes leaves behind where to go on.
// Rule: QAP-C32
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { RATE } from '../desktop/dictationPieces';
import { DictationRefused } from '../desktop/transcribe';
import { Meeting, unfinished, type MeetingState } from './meeting';
import { transcriptOf } from './minutes';
import { OwnChat } from './ownChat';

const m = vi.hoisted(() => ({ keep: vi.fn(), transcribe: vi.fn(), mic: vi.fn(), pc: vi.fn(), picture: vi.fn(), pictures: vi.fn(), stops: vi.fn(), sound: undefined as unknown as (s: Int16Array) => void, played: undefined as unknown as (s: Int16Array) => void, pcEnds: () => {} }));
vi.mock('./pictures', () => ({ openPictures: m.pictures }));
vi.mock('./pcSound', () => ({ openPcSound: m.pc }));
vi.mock('../session/api', () => ({ keepVoiceTalk: m.keep, ApiError: class extends Error {}, createSession: vi.fn() }));
vi.mock('../desktop/dictationMic', () => ({ openMic: m.mic }));
vi.mock('../desktop/transcribe', async (real) => ({ ...await real<object>(), transcribe: m.transcribe }));

const BLOCK = RATE / 2;
// Made once: a long meeting is hundreds of them.
const SPOKEN = Int16Array.from({ length: BLOCK }, (_, n) => (n % 2 ? 6_000 : -6_000));
const PAUSE = new Int16Array(BLOCK);
let turn = 0;
/** So many seconds of speech, each with a pause at its end, or of silence. */
async function hear(seconds: number, loud = true, played = false) {
  const mine = turn;
  for (let i = 0; i < seconds * 2; i++) {
    await vi.advanceTimersByTimeAsync(500);
    // A test cut off by its time limit runs on: it is not to speak into the meeting of the next one.
    if (turn !== mine) throw new Error('this test is over');
    const spoken = i % 2 === 0 ? SPOKEN : PAUSE;
    m.sound(loud ? spoken : PAUSE);
    if (played) m.played(spoken);
  }
}
/** As many words as so long a piece holds. */
const said = (text: string) => `${text} ${'and so on '.repeat(12)}`;
const short = (text: string) => text.split(' and so on')[0];
const kept = () => {
  const rows = new Map<string, { by: string; text: string }[]>();
  for (const [, id, lines] of m.keep.mock.calls) rows.set(id, lines);
  return [...rows.values()].flat().map(({ by, text }) => (by === 'gap' ? 'gap' : short(text)));
};
let state: MeetingState;
let words: string[];
const opened: Meeting[] = [];
const open = async (from: Parameters<typeof Meeting.open>[0] = 'issue 7') => {
  const meeting = await Meeting.open(from, {
    conversation: async () => 'c1', own: new OwnChat(), onWords: (text) => words.push(short(text)), onState: (s) => { state = s; }, keepPicture: m.picture,
  });
  opened.push(meeting);
  return meeting;
};

beforeEach(() => {
  turn++;
  vi.useFakeTimers();
  vi.clearAllMocks();
  localStorage.clear();
  words = [];
  let n = 0;
  m.keep.mockResolvedValue(undefined);
  m.transcribe.mockReset().mockImplementation(async () => said(`piece ${++n}`));
  m.pc.mockReset().mockImplementation(async (onSound: typeof m.sound, onEnded: () => void) => { m.played = onSound; m.pcEnds = onEnded; return { stop: async () => undefined, drop: vi.fn(), hasOwn: true }; });
  m.mic.mockReset().mockImplementation(async (onSound: typeof m.sound) => { m.sound = onSound; return { stop: async () => undefined, drop: vi.fn() }; });
});
// One that is still open would write its words into the next test.
afterEach(async () => {
  for (const meeting of opened.splice(0)) meeting.leave();
  await vi.advanceTimersByTimeAsync(10_000);
  vi.useRealTimers();
});

it('keeps every piece in order, the last one at the end', async () => {
  const meeting = await open();
  await hear(40);
  expect(kept().length).toBeGreaterThan(0);
  expect(await meeting.end()).toBe(true);
  expect(kept()).toEqual(['piece 1', 'piece 2', 'piece 3']);
  expect(words).toEqual(['piece 1', 'piece 2']);
});

it('tries a piece again before it goes on to the next, and says that it does', async () => {
  const meeting = await open();
  m.transcribe.mockRejectedValueOnce(new DictationRefused('offline', false));
  await hear(17);
  expect(state).toMatchObject({ failing: true, waiting: 1 });
  await hear(20);
  expect(state.failing).toBe(false);
  await meeting.end();
  expect(kept()).toEqual(['piece 1', 'piece 2', 'piece 3']);
});

it('marks what the server will not write down, and gives silence to no model', async () => {
  const meeting = await open();
  m.transcribe.mockRejectedValueOnce(new DictationRefused('too large', true));
  await hear(17);
  await hear(40, false);
  await meeting.end();
  expect(kept()[0]).toBe('gap');
  expect(m.transcribe.mock.calls.length).toBeLessThanOrEqual(2);
});

it('asks once more for words that are missing, and marks what sounded and still has none', async () => {
  const meeting = await open();
  // Lost at first and there at the second time; half of it never; nothing at all, twice in a row; and words again.
  for (const text of ['', said('found'), 'half', '', '', '', '', '', said('after')]) m.transcribe.mockResolvedValueOnce(text);
  for (let i = 0; i < 5; i++) {
    await hear(6);
    await hear(5, false);
  }
  await meeting.end();
  expect(kept()).toEqual(['found', 'half', 'gap', 'after']);
  const [, , lines] = m.keep.mock.calls.at(-1)!;
  // Three pieces of three seconds that sounded, in one line, at the time the first of them began.
  expect(lines[2].text).toContain('9');
  expect(lines[2].at).toBe(lines[1].at);
  expect(m.transcribe.mock.calls.every(([, , verbatim]) => verbatim === true)).toBe(true);
});

it('takes a cough for no words that are missing', async () => {
  const meeting = await open();
  m.transcribe.mockResolvedValue('');
  await hear(1);
  await hear(4, false);
  await meeting.end();
  expect(m.transcribe).toHaveBeenCalledTimes(1);
  expect(kept()).toEqual([]);
});

it('takes the microphone again after the computer slept, and marks the time', async () => {
  const meeting = await open();
  await hear(5);
  await vi.advanceTimersByTimeAsync(60_000);
  expect(m.mic.mock.calls.length).toBeGreaterThan(1);
  await hear(5);
  await meeting.end();
  expect(kept()).toEqual(['piece 1', 'gap', 'piece 2']);
});

it('leaves behind where its words stand, and none of them, and goes on from there marking the time between', async () => {
  const first = await open();
  await hear(20);
  await vi.advanceTimersByTimeAsync(5_000);
  first.leave();
  const record = unfinished()!;
  expect(record).toMatchObject({ about: 'issue 7', rows: [{ at: 'c1' }] });
  expect(localStorage.getItem('quring.voice.meeting')).not.toContain('piece');
  await vi.advanceTimersByTimeAsync(30_000);
  const again = await open(record);
  await hear(5);
  await again.end();
  expect(kept()).toEqual(['piece 1', 'gap', 'piece 2']);
  expect(again.record.rows).toHaveLength(2);
});

it('leaves a meeting behind of which nothing was written down yet, and marks the time since it began', async () => {
  const first = await open();
  expect(unfinished()).toMatchObject({ about: 'issue 7', rows: [] });
  m.transcribe.mockRejectedValue(new DictationRefused('offline', false));
  await hear(20);
  // A page that is loaded anew gets no further turn: what it left is what stands there now.
  const record = unfinished()!;
  expect(record.rows).toEqual([]);
  first.leave();
  await vi.advanceTimersByTimeAsync(10_000);
  m.keep.mockClear();
  m.transcribe.mockReset().mockResolvedValue(said('after'));
  const again = await open(record);
  await hear(5);
  await again.end();
  expect(kept()).toEqual(['gap', 'after']);
  expect(m.keep.mock.calls.at(-1)![2][0].at).toBeLessThan(record.began + 1_000);
});

it('leaves nothing behind when the microphone is refused, however long the question for it stood', async () => {
  let refuse!: (e: Error) => void;
  m.mic.mockImplementationOnce(() => new Promise((_, reject) => { refuse = reject; }));
  const opening = open();
  const refused = expect(opening).rejects.toThrow('denied');
  await vi.advanceTimersByTimeAsync(20_000);
  refuse(new Error('denied'));
  await refused;
  expect(unfinished()).toBeNull();
});

it('writes the two sides of a call down apart, and leaves out of it what the voice itself says', async () => {
  const meeting = await open();
  await meeting.hearPc(vi.fn());
  await hear(10, false, true);
  meeting.speaksItself(true);
  await hear(8, false, true);
  meeting.speaksItself(false);
  await hear(4, false, true);
  await hear(10, true, false);
  await meeting.end();
  const lines = m.keep.mock.calls.at(-1)![2] as { by: string; at: number }[];
  expect(new Set(lines.map((l) => l.by))).toEqual(new Set(['far', 'room']));
  // The voice's eight seconds are silence there, whose length stays: what the others say next has its own time.
  const far = lines.filter((l) => l.by === 'far');
  expect(far).toHaveLength(2);
  expect((far[1].at - far[0].at) / 1000).toBeCloseTo(18, 0);
});

it('goes on with the microphone when the sound of the PC ends', async () => {
  const meeting = await open();
  const told = vi.fn();
  await meeting.hearPc(told);
  await hear(3, false, true);
  m.pcEnds();
  expect(told).toHaveBeenCalled();
  expect(state.pc).toBe(false);
  await hear(3);
  await meeting.end();
  expect(kept()).toHaveLength(2);
});

it('puts a picture among the words where it was shown, and takes no more once one is refused', async () => {
  let keep!: (picture: Blob, at: number) => Promise<string | null>;
  let shows!: (name: string, at: number) => void;
  m.pictures.mockImplementation(async (k, s) => { keep = k; shows = s; return { stop: m.stops }; });
  m.picture.mockResolvedValueOnce('screen-1.jpg').mockRejectedValue(new Error('images are closed'));
  const meeting = await open();
  const told = vi.fn();
  await meeting.takePictures(told);
  await hear(5);
  shows((await keep(new Blob(), 1))!, Date.now());
  expect(state.pictures).toBe(1);
  await hear(5);
  expect(await keep(new Blob(), 2)).toBeNull();
  expect(told).toHaveBeenCalledTimes(1);
  expect(m.stops).toHaveBeenCalled();
  expect(state.pictures).toBeNull();
  await meeting.end();
  expect(kept()).toEqual(expect.arrayContaining(['screen-1.jpg', 'piece 1']));
});

it('stays unfinished while its last words are not kept', async () => {
  const meeting = await open();
  await hear(3);
  m.keep.mockRejectedValue(new TypeError('offline'));
  expect(await meeting.end()).toBe(false);
  m.keep.mockResolvedValue(undefined);
  expect(await meeting.end()).toBe(true);
  expect(kept()).toEqual(['piece 1']);
});

it('names the sides in the file only when both were heard apart', () => {
  const line = (by: 'room' | 'far', at: number) => ({ by, text: 'x', at });
  expect(transcriptOf({ about: '', began: 0 }, [line('room', 1)])).not.toContain(': x');
  expect(transcriptOf({ about: '', began: 0 }, [line('room', 1), line('far', 2)]).match(/: x/g)).toHaveLength(2);
});

it('marks a piece the server never writes down, and keeps those after it', async () => {
  const meeting = await open();
  let bad: unknown;
  // The first piece is told by its first sample.
  m.transcribe.mockImplementation(async (sound: Blob) => {
    const head = new Uint8Array(await new Promise<ArrayBuffer>((resolve) => { const r = new FileReader(); r.onload = () => resolve(r.result as ArrayBuffer); r.readAsArrayBuffer(sound); }));
    const mark = head[44] + head[45] * 256;
    bad ??= mark;
    if (mark === bad) throw new DictationRefused('blocked', false);
    return said('written');
  });
  m.sound(Int16Array.from({ length: BLOCK }, () => 1_234));
  await hear(200);
  expect(kept().slice(0, 3)).toEqual(['gap', 'written', 'written']);
  const done = meeting.end();
  await vi.advanceTimersByTimeAsync(30_000);
  expect(await done).toBe(true);
  expect(kept().filter((text) => text === 'gap')).toHaveLength(1);
});

it('gives no piece up because the server comes and goes', async () => {
  const meeting = await open();
  let away = true;
  let n = 0;
  m.transcribe.mockImplementation(async () => { if (away) throw new DictationRefused('offline', false); n++; away = true; return said('written'); });
  await hear(60);
  away = false;
  await hear(40);
  expect(n).toBe(1);
  await hear(60);
  expect(kept()).not.toContain('gap');
  m.transcribe.mockResolvedValue(said('written'));
  await hear(20);
  await meeting.end();
  expect(new Set(kept())).toEqual(new Set(['written']));
});

it('writes all of it down at the end when the server was away for long, however long that takes', async () => {
  const meeting = await open();
  m.transcribe.mockRejectedValue(new DictationRefused('offline', false));
  await hear(300);
  // All of them together take longer than the end waits for any one.
  m.transcribe.mockImplementation(() => new Promise((resolve) => { setTimeout(() => resolve(said('written')), 8_000); }));
  const done = meeting.end();
  await vi.advanceTimersByTimeAsync(300_000);
  expect(await done).toBe(true);
  expect(kept().length).toBeGreaterThan(10);
  expect(new Set(kept())).toEqual(new Set(['written']));
});

it('ends when the server stays away, and marks what is missing', async () => {
  const meeting = await open();
  m.transcribe.mockRejectedValue(new DictationRefused('offline', false));
  await hear(60);
  const done = meeting.end();
  await vi.advanceTimersByTimeAsync(65_000);
  expect(await done).toBe(true);
  expect(new Set(kept())).toEqual(new Set(['gap']));
});

it('marks the time the microphone gave nothing until the end', async () => {
  const meeting = await open();
  await hear(5);
  m.mic.mockRejectedValue(new Error('unplugged'));
  await vi.advanceTimersByTimeAsync(60_000);
  await meeting.end();
  expect(kept()).toEqual(['piece 1', 'gap']);
});

it('is one file in the order it was said', () => {
  const text = transcriptOf({ about: 'issue 7', began: 0 }, [{ by: 'room', text: 'second', at: 9_000 }, { by: 'room', text: 'first', at: 1_000 }, { by: 'gap', text: 'missing', at: 5_000 }]);
  expect(text.split('\n').slice(3).map((l) => l.replace(/^\[.*?\] /, ''))).toEqual(['first', '(missing)', 'second']);
  expect(text).toContain('issue 7');
});
