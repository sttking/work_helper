// Purpose: invariant — one short word is speech, a noise is not, a short breath does not end it, and what the speaker plays is not taken for
// a person's own voice.
import { expect, it } from 'vitest';
import { EchoGuard, HOP } from './echoGuard';
import { Turns } from './ear';

const said = (turns: Turns, likelihoods: number[]) => likelihoods.map((p) => turns.next(p)).filter((s) => s !== null);
const frames = (n: number, p: number) => Array.from({ length: n }, () => p);

it('tells a voice from a noise, and waits for a real silence', () => {
  // What the detector makes of one word such as "wait" said over the voice, and of a cough.
  expect(said(new Turns(), [...frames(7, 0.9), ...frames(2, 0.1), ...frames(5, 0.9), ...frames(16, 0.1)])).toEqual(['began', 'goesOn', 'over']);
  expect(said(new Turns(), [...frames(4, 0.9), ...frames(16, 0.1)])).toEqual(['began', 'over']);
  expect(said(new Turns(), [...frames(1, 0.9), ...frames(20, 0.1)])).toEqual([]);
  const turns = new Turns();
  expect(said(turns, [...frames(12, 0.9), ...frames(15, 0.1), ...frames(10, 0.9)])).toEqual(['began', 'goesOn']);
  expect(said(turns, frames(16, 0.1))).toEqual(['over']);
  // Speech cut off by a closed microphone is over, and the next is its own.
  expect(said(turns, frames(4, 0.9))).toEqual(['began']);
  expect(turns.anew()).toBe('over');
  expect(said(turns, frames(2, 0.9))).toEqual(['began']);
});

it('takes longer to be sure while it does not know yet how the speaker sounds in the room', () => {
  const turns = new Turns();
  const next = (n: number) => frames(n, 0.9).map((p) => turns.next(p, false)).filter((s) => s !== null);
  expect(next(16)).toEqual(['began']);
  expect(next(10)).toEqual(['goesOn']);
});

it('expects what was played to come back, and hears what is said over it', () => {
  let seed = 7;
  const noise = () => ((seed = (seed * 16_807) % 2_147_483_647) / 2_147_483_647) * 2 - 1;
  const guard = new EchoGuard();
  expect(guard.knowsRoom).toBe(false);
  const step = (own: (i: number) => number) => {
    const played = Float32Array.from({ length: HOP }, () => 0.3 * noise());
    return guard.step(played.map((v, i) => v * 0.05 + own(i)), played).own;
  };
  for (let i = 0; i < 200; i++) step(() => 0);
  expect(guard.knowsRoom).toBe(true);
  expect(step(() => 0)).toBeLessThan(0.2);
  expect(step(() => 0.1 * noise())).toBeGreaterThan(0.8);
});

it('takes the steady noise of a room for nobody, also in the pauses of what is played', () => {
  let seed = 7;
  const noise = () => ((seed = (seed * 16_807) % 2_147_483_647) / 2_147_483_647) * 2 - 1;
  const guard = new EchoGuard();
  let at = 0;
  const step = (own = 0) => {
    const speaks = at++ % 60 < 20;
    return guard.step(Float32Array.from({ length: HOP }, () => (0.005 + own) * noise()), Float32Array.from({ length: HOP }, () => (speaks ? 0.3 * noise() : 0))).own;
  };
  for (let i = 0; i < 300; i++) step();
  const quiet = Array.from({ length: 180 }, () => step());
  expect(quiet.reduce((a, b) => a + b) / quiet.length).toBeLessThan(0.05);
  expect(step(0.05)).toBeGreaterThan(0.8);
});

it('expects the echo again at once after the volume changes, and soon after the speaker does', () => {
  let seed = 11;
  const noise = () => ((seed = (seed * 16_807) % 2_147_483_647) / 2_147_483_647) * 2 - 1;
  const guard = new EchoGuard();
  /** The largest share of bands taken for a person's own over some steps, of an echo alone. */
  const worst = (steps: number, loud: number, back: number) => Math.max(...Array.from({ length: steps }, () => {
    const played = Float32Array.from({ length: HOP }, () => loud * noise());
    return guard.step(played.map((v) => v * back), played).own;
  }));
  worst(200, 0.05, 0.05);
  expect(worst(60, 0.5, 0.05)).toBeLessThan(0.2);
  guard.forget();
  worst(12, 0.5, 0.6);
  expect(worst(100, 0.5, 0.6)).toBeLessThan(0.2);
});
