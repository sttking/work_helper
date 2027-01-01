// Purpose: invariant — playing stops within the ramp, goes on from the sample it stopped at, tells of a mark only once what came before
// it was played, and hands back what was played beside what was heard.
import { beforeEach, expect, it, vi } from 'vitest';

interface Processor {
  port: { onmessage: (e: { data: unknown }) => void; postMessage: (m: Record<string, unknown>) => void };
  process: (inputs: Float32Array[][], outputs: Float32Array[][]) => boolean;
}

let sound: Processor;
let told: Record<string, unknown>[];

beforeEach(async () => {
  told = [];
  let Made: (new () => Processor) | undefined;
  vi.stubGlobal('AudioWorkletProcessor', class { port = { onmessage: null, postMessage: (m: Record<string, unknown>) => told.push(m) }; });
  vi.stubGlobal('registerProcessor', (_: string, c: new () => Processor) => { Made = c; });
  vi.resetModules();
  // @ts-expect-error -- a plain script of the audio thread, without types
  await import('./sound.worklet.js');
  sound = new Made!();
});

const tell = (data: unknown) => sound.port.onmessage({ data });
function run(blocks: number, mic = 0): number[] {
  const all: number[] = [];
  for (let b = 0; b < blocks; b++) {
    const out = new Float32Array(128);
    sound.process([[new Float32Array(128).fill(mic)]], [[out]]);
    all.push(...out);
  }
  return all;
}
/** A slow ramp: every sample says where in the sound it is. */
const ramp = (from: number, n: number) => Int16Array.from({ length: n }, (_, i) => from + i).buffer;

it('goes on from where it stopped', () => {
  tell({ sound: ramp(1, 24_000) });
  run(20);
  tell({ gain: 0 });
  const stopping = run(20);
  expect(stopping.slice(960)).toEqual(Array.from({ length: stopping.length - 960 }, () => 0));
  tell({ gain: 1 });
  const again = run(20).slice(960);
  // 20 blocks, then two ramps of 960 samples and what follows, at two samples out for one in.
  const position = Math.round(again[0] * 32_768);
  expect(position).toBeGreaterThan(1280 + 960 - 8);
  expect(position).toBeLessThan(1280 + 960 + 8);
});

it('tells of a mark in its turn, and of the marks that were dropped', () => {
  tell({ sound: ramp(0, 1280) });
  tell({ mark: 1 });
  tell({ sound: ramp(0, 24_000) });
  tell({ mark: 2 });
  run(19);
  expect(told.some((m) => 'reached' in m)).toBe(false);
  run(2);
  expect(told).toContainEqual({ reached: 1 });
  tell({ drop: true });
  expect(told).toContainEqual({ dropped: [2] });
  expect(run(4).slice(8).every((v) => v === 0)).toBe(true);
});

it('hands back what was heard beside what was played, at a third of the rate', () => {
  tell({ sound: new Int16Array(24_000).fill(8192).buffer });
  run(24, 0.5);
  const frames = told.filter((m) => 'heard' in m) as unknown as { heard: Float32Array; played: Float32Array }[];
  expect(frames).toHaveLength(2);
  expect(frames[1].heard[100]).toBeCloseTo(0.5, 3);
  expect(frames[1].played[100]).toBeCloseTo(0.25, 3);
});

it('plays on at volume 0 without a sound, and tells what was played as loud as it left', () => {
  tell({ sound: new Int16Array(24_000).fill(8192).buffer });
  tell({ volume: 0 });
  run(24);
  told = [];
  expect(run(24).every((v) => v === 0)).toBe(true);
  tell({ volume: 0.5 });
  run(48);
  const frames = told.filter((m) => 'played' in m) as unknown as { played: Float32Array }[];
  expect(frames[0].played[100]).toBeCloseTo(0, 5);
  expect(frames.at(-1)!.played[100]).toBeCloseTo(0.125, 3);
  tell({ mark: 7 });
  run(400);
  expect(told).toContainEqual({ reached: 7 });
});
