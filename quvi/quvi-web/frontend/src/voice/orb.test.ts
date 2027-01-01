// Purpose: invariant — the shape moves with the sound and with nothing else, and each state is told apart without colour or movement.
import { expect, it } from 'vitest';
import { drawOrb, follow, loudness, type OrbState } from './orb';

it('stands still in silence and is at its fullest for loud speech', () => {
  expect(loudness(0)).toBe(0);
  expect(loudness(0.001)).toBe(0);
  expect(loudness(0.03)).toBeGreaterThan(0.4);
  expect(loudness(0.5)).toBe(1);
});

it('rises faster than it sinks', () => {
  expect(follow(0, 1, 80)).toBeCloseTo(0.63, 2);
  expect(1 - follow(1, 0, 80)).toBeLessThan(0.4);
});

const drawn = (state: OrbState, level: number, seconds: number) => {
  const calls: unknown[] = [];
  const g = new Proxy({}, {
    get: (_, name) => (...args: unknown[]) => { calls.push([name, ...args]); return { addColorStop: () => {} }; },
    set: (_, name, value) => { calls.push([name, value]); return true; },
  });
  drawOrb(g as CanvasRenderingContext2D, 56, state, level, seconds, 'red', 'white');
  return JSON.stringify(calls);
};

it('draws every state differently, also standing still', () => {
  const states: OrbState[] = ['opening', 'listening', 'hearing', 'thinking', 'speaking', 'muted', 'blocked'];
  expect(new Set(states.map((state) => drawn(state, 0.6, 0))).size).toBe(states.length);
});

it('comes to rest in silence, and moves on its own only for work that takes time', () => {
  let level = 1;
  for (let i = 0; i < 90; i++) level = follow(level, 0, 16);
  expect(level).toBe(0);
  const moves = (state: OrbState) => drawn(state, 0, 1) !== drawn(state, 0, 1.4);
  expect((['listening', 'hearing', 'speaking', 'muted', 'blocked'] as const).filter(moves)).toEqual([]);
  expect((['opening', 'thinking', 'next'] as const).filter(moves)).toEqual(['opening', 'thinking', 'next']);
});
