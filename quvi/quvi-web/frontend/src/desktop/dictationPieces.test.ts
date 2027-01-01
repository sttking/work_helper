// Purpose: invariant — a recording of any length is cut into pieces small enough to send, at a pause where there is one, and the pieces
// put end to end are the recording: no sample missing, none twice. Of people who take turns no piece holds a longer silence between words,
// where a model leaves words out: only silence is taken out, and what was said next stays with what was said before.
import { expect, test } from 'vitest';
import { BREATH, loudness, PieceCutter, RATE, To16k, wav, type Sounding } from './dictationPieces';

/** Made-up speech: a buzz that swells and fades at the pace of syllables. `breath` is how loud the room is. */
function speech(seconds: number, breath = 0.001): number[] {
  return Array.from({ length: Math.round(seconds * RATE) }, (_, i) => {
    const s = i / RATE;
    const syllable = 0.55 + 0.45 * Math.sin(2 * Math.PI * 4 * s);
    return 0.3 * syllable * Math.sin(2 * Math.PI * 180 * s) + breath * Math.sin(i * 12.9898);
  });
}
const silence = (seconds: number, breath = 0.001) =>
  Array.from({ length: Math.round(seconds * RATE) }, (_, i) => breath * Math.sin(i * 12.9898));
const pcm = (sound: number[]) => Int16Array.from(sound, (v) => Math.round(v * 32_767));

function cut(sound: Int16Array, batch = 341): Int16Array[] {
  const pieces: Int16Array[] = [];
  const cutter = new PieceCutter((p) => pieces.push(p));
  for (let i = 0; i < sound.length; i += batch) cutter.push(sound.subarray(i, i + batch));
  cutter.end();
  return pieces;
}
/** The pieces end to end are the sound. */
function same(pieces: Int16Array[], sound: Int16Array): boolean {
  let at = 0;
  for (const p of pieces) {
    if (p.some((v, i) => v !== sound[at + i])) return false;
    at += p.length;
  }
  return at === sound.length;
}

test('a long recording is cut in the pauses, and the pieces are the recording', () => {
  const sound = pcm([...speech(17), ...silence(0.8), ...speech(6), ...silence(0.6), ...speech(12), ...silence(0.5), ...speech(3)]);
  const pieces = cut(sound);
  expect(same(pieces, sound)).toBe(true);
  // 17.0–17.8 is the first pause after 15 s; from there 23.8+... the next one after 15 s more is at 35.4–35.9.
  const ends = [pieces[0].length / RATE, (pieces[0].length + pieces[1].length) / RATE];
  expect(ends[0]).toBeGreaterThan(17);
  expect(ends[0]).toBeLessThan(17.8);
  expect(ends[1]).toBeGreaterThan(36.4);
  expect(ends[1]).toBeLessThan(36.9);
  expect(pieces.length).toBe(3);
});

test('a pause is found over the noise of a room too', () => {
  const pieces = cut(pcm([...speech(16, 0.03), ...silence(0.7, 0.03), ...speech(5, 0.03)]));
  expect(pieces[0].length / RATE).toBeGreaterThan(16);
  expect(pieces[0].length / RATE).toBeLessThan(16.7);
});

test('without a pause it is cut between syllables, before a piece passes 30 seconds', () => {
  const sound = pcm(speech(95));
  const pieces = cut(sound);
  expect(same(pieces, sound)).toBe(true);
  for (const p of pieces) expect(p.length).toBeLessThanOrEqual(30 * RATE);
  for (const p of pieces.slice(0, -1)) {
    expect(p.length).toBeGreaterThanOrEqual(15 * RATE);
    expect(loudness(p.subarray(-RATE / 100))).toBeLessThan(0.05); // 말소리는 0.2 안팎
  }
});

test('ten minutes stay in pieces a front server with nginx defaults takes', () => {
  const minute = pcm([...speech(40), ...silence(1), ...speech(19)]);
  const sound = new Int16Array(minute.length * 10);
  for (let i = 0; i < 10; i++) sound.set(minute, i * minute.length);
  const pieces = cut(sound, 4096);
  expect(pieces.reduce((n, p) => n + p.length, 0)).toBe(sound.length);
  for (const p of pieces) expect(wav(p).size).toBeLessThan(1024 * 1024);
});

/** As a meeting is cut: at each pause, with what sounded in every piece. */
function turns(sound: Int16Array): { sound: Int16Array; sounding: Sounding }[] {
  const pieces: { sound: Int16Array; sounding: Sounding }[] = [];
  const cutter = new PieceCutter((piece, sounding) => pieces.push({ sound: piece, sounding }), BREATH);
  for (let i = 0; i < sound.length; i += 341) cutter.push(sound.subarray(i, i + 341));
  cutter.end();
  return pieces;
}
const quieter = (sound: number[], by: number) => sound.map((v) => v * by);

/** How long the longest stretch without a sound is, in seconds. */
function longestRest(sound: Int16Array): number {
  let longest = 0;
  let run = 0;
  for (let i = 0; i + 320 <= sound.length; i += 320) {
    run = loudness(sound.subarray(i, i + 320)) < 0.005 ? run + 0.02 : 0;
    longest = Math.max(longest, run);
  }
  return longest;
}

for (const [name, pause, count, rest] of [['a second', 1.1, 1, 0.75], ['three seconds', 3, 1, 0.75], ['seven seconds', 7, 3, 1.2], ['a breath within a sentence', 0.4, 1, 0.45]] as const) {
  test(`people who take turns with ${name} between them: ${count} piece(s), every word kept and no long silence between`, () => {
    const pieces = turns(pcm([...speech(4), ...silence(pause), ...speech(3), ...silence(pause), ...speech(2)]));
    expect(pieces).toHaveLength(count);
    for (const { sound } of pieces) expect(longestRest(sound)).toBeLessThan(rest);
    // Each piece says how long something sounded in it, without the silence around.
    const sounded = pieces.reduce((sum, p) => sum + p.sounding.ms, 0) / 1000;
    expect(sounded).toBeGreaterThan(7);
    expect(sounded).toBeLessThan(9.2);
    // And where it stood in the recording, the silence that was taken out counted in.
    const last = pieces[pieces.length - 1].sounding;
    expect(last.from + last.span).toBeGreaterThan((9 + 2 * pause) * 1000 - 100);
    if (count === 3) expect(Math.abs(last.from - (7 + 2 * pause) * 1000)).toBeLessThan(150);
  });
}

test('somebody far from the microphone is heard as sounding beside a loud one, and nothing of it is taken for silence', () => {
  const pieces = turns(pcm([...speech(4), ...silence(1), ...quieter(speech(5), 0.08), ...silence(1), ...speech(3)]));
  expect(pieces).toHaveLength(1);
  expect(pieces[0].sounding.ms).toBeGreaterThan(10_500);
  expect(pieces[0].sound.length / RATE).toBeGreaterThan(13);
});

test('what is neither speech nor plainly silence is not taken out: the piece is cut there', () => {
  const pieces = turns(pcm([...silence(3, 0.0005), ...speech(4), ...silence(1, 0.0022), ...speech(3)]));
  expect(pieces).toHaveLength(2);
  expect(pieces.reduce((n, p) => n + p.sound.length, 0) / RATE).toBeGreaterThan(8);
});

test('a room without a word is not cut for its pauses, and has sounded for no time', () => {
  const pieces = turns(pcm(silence(40, 0.004)));
  expect(pieces.length).toBeLessThanOrEqual(3);
  for (const { sounding } of pieces) expect(sounding.ms).toBe(0);
});

test('a recording that never spoke is one piece', () => {
  expect(cut(pcm(speech(2)))).toHaveLength(1);
  expect(cut(new Int16Array(0))).toHaveLength(0);
});

for (const rate of [48_000, 44_100, 16_000, 96_000]) {
  test(`a microphone of ${rate} Hz is heard at 16 kHz without a seam between batches`, () => {
    const tone = (hz: number) => Float32Array.from({ length: rate / 4 }, (_, i) => 0.5 * Math.sin((2 * Math.PI * hz * i) / rate));
    const heard = (hz: number, batch: number) => {
      const to16k = new To16k(rate);
      const sound = tone(hz);
      const out: number[] = [];
      for (let i = 0; i < sound.length; i += batch) out.push(...to16k.push(sound.subarray(i, i + batch)));
      return out;
    };
    const small = heard(440, 1024);
    expect(small).toEqual(heard(440, rate));
    expect(Math.abs(small.length - RATE / 4)).toBeLessThan(40);
    let worst = 0;
    for (let i = 100; i < small.length; i++) worst = Math.max(worst, Math.abs(small[i] / 32_767 - 0.5 * Math.sin((2 * Math.PI * 440 * i) / RATE)));
    expect(worst).toBeLessThan(0.01);
    // What 16 kHz cannot carry must not come back as another tone.
    if (rate > 40_000) expect(loudness(Int16Array.from(heard(11_000, 1024).slice(100)))).toBeLessThan(0.005);
  });
}

const bytesOf = (blob: Blob) => new Promise<ArrayBuffer>((resolve) => {
  const r = new FileReader();
  r.onload = () => resolve(r.result as ArrayBuffer);
  r.readAsArrayBuffer(blob);
});

test('a piece is a WAV of 16 kHz, 16-bit, one channel', async () => {
  const blob = wav(Int16Array.from([1, -2, 3]));
  expect(blob.type).toBe('audio/wav');
  const bytes = await bytesOf(blob);
  const v = new DataView(bytes);
  expect(String.fromCharCode(...new Uint8Array(bytes, 0, 4), ...new Uint8Array(bytes, 8, 8))).toBe('RIFFWAVEfmt ');
  expect([v.getUint32(4, true), v.getUint16(20, true), v.getUint16(22, true), v.getUint32(24, true), v.getUint16(34, true), v.getUint32(40, true)])
    .toEqual([42, 1, 1, 16_000, 16, 6]);
  expect([v.getInt16(44, true), v.getInt16(46, true), v.getInt16(48, true)]).toEqual([1, -2, 3]);
});
