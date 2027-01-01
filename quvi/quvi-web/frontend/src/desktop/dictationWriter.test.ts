// Purpose: invariant — pieces are joined in the order they were said whatever order the answers come in, and a piece that fails takes
// nothing from the others.
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { DictationRefused } from './transcribe';
import { DictationWriter } from './dictationWriter';

interface Call { sound: string; ok: (text: string) => void; fail: (final?: boolean) => void; signal: AbortSignal }
let calls: Call[];
let names: Map<Blob, string>;
let writer: DictationWriter;

beforeEach(() => {
  vi.useFakeTimers();
  calls = [];
  names = new Map();
  writer = new DictationWriter((sound, signal) => new Promise((resolve, reject) => {
    calls.push({ sound: names.get(sound)!, ok: resolve, fail: (final = false) => reject(new DictationRefused('no', final)), signal });
  }));
});
afterEach(() => { vi.useRealTimers(); });

const say = (...pieces: string[]) => pieces.forEach((name) => {
  const sound = new Blob([name]);
  names.set(sound, name);
  writer.add(sound);
});
const turn = () => vi.advanceTimersByTimeAsync(0);

test('a piece goes out while the person still speaks, and the answers are joined as they were said', async () => {
  say('a', 'b');
  expect(calls.map((c) => c.sound)).toEqual(['a', 'b']);
  say('c');
  const all = writer.finish();
  calls[2].ok('셋');
  calls[1].ok('');
  calls[0].ok('하나');
  expect(await all).toEqual({ text: '하나 셋', missing: 0, why: undefined });
});

test('a piece that failed while the person speaks is sent again by itself', async () => {
  say('a');
  calls[0].fail();
  await turn();
  expect(calls).toHaveLength(1);
  await vi.advanceTimersByTimeAsync(2_000);
  calls[1].ok('하나');
  expect(await writer.finish()).toEqual({ text: '하나', missing: 0, why: undefined });
});

test('a piece given up on during an outage is sent once more at the end', async () => {
  say('a');
  for (const ms of [2_000, 5_000, 15_000, 60_000]) {
    calls.at(-1)!.fail();
    await vi.advanceTimersByTimeAsync(ms);
  }
  expect(calls).toHaveLength(4);
  const all = writer.finish();
  await turn();
  expect(calls).toHaveLength(5);
  calls[4].ok('하나');
  expect((await all).missing).toBe(0);
});

test('finishing does not sit out the pause before another try', async () => {
  say('a');
  calls[0].fail();
  await turn();
  const all = writer.finish();
  await turn();
  expect(calls).toHaveLength(2);
  calls[1].fail();
  expect(await all).toEqual({ text: '', missing: 1, why: 'no' });
});

test('a failed piece leaves the others written', async () => {
  say('a', 'b', 'c');
  const all = writer.finish();
  calls[0].ok('하나');
  calls[2].ok('셋');
  calls[1].fail();
  await turn();
  calls[3].fail();
  expect(await all).toEqual({ text: '하나 셋', missing: 1, why: 'no' });
});

test('a refusal that would only be repeated is not sent again', async () => {
  say('a');
  calls[0].fail(true);
  await vi.advanceTimersByTimeAsync(60_000);
  expect((await writer.finish()).missing).toBe(1);
  expect(calls).toHaveLength(1);
});

test('after an outage three go at a time, in order', async () => {
  say('a', 'b', 'c', 'd', 'e');
  expect(calls.map((c) => c.sound)).toEqual(['a', 'b', 'c']);
  calls[1].ok('');
  await turn();
  expect(calls.map((c) => c.sound)).toEqual(['a', 'b', 'c', 'd']);
  const all = writer.finish();
  for (const c of [0, 2, 3]) calls[c].ok('');
  await turn();
  calls[4].ok('끝');
  expect((await all).text).toBe('끝');
});

test('a dropped recording cuts what was on its way and sends no more', async () => {
  say('a', 'b', 'c', 'd');
  calls[0].fail();
  await turn();
  writer.drop();
  const sent = calls.length;
  expect(calls.every((c) => c.signal.aborted)).toBe(true);
  await vi.advanceTimersByTimeAsync(60_000);
  expect(calls).toHaveLength(sent);
});
