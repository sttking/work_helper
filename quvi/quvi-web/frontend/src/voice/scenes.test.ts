// Purpose: boundary — a page that turns is a new scene once, and what moves all the time in a call is none.
import { expect, it } from 'vitest';
import { HIGH, Scenes, WIDE, type Look } from './scenes';

const page = (seed: number, busy = 0): Look => Uint8ClampedArray.from({ length: WIDE * HIGH }, (_, at) => (
  at < WIDE * HIGH * busy ? Math.random() * 255 : (Math.imul(at + 1, seed * 2_654_435_761) >>> 24)));
/** Shows it for as long as it takes to stand still, and keeps what is new. */
function show(scenes: Scenes, look: () => Look, name: string) {
  const came = [look(), look(), look()].map((l) => {
    const next = scenes.next(l);
    if (next === 'new') scenes.keep(l, name);
    return next;
  });
  return came.filter((c) => c !== null);
}

it('keeps each page once, however many cameras move beside it', () => {
  const scenes = new Scenes();
  expect(show(scenes, () => page(1, 0.3), 'one')).toEqual(['new']);
  expect(show(scenes, () => page(1, 0.3), 'one')).toEqual([]);
  expect(show(scenes, () => page(2, 0.3), 'two')).toEqual(['new']);
});

it('knows a page that is shown again', () => {
  const scenes = new Scenes();
  show(scenes, () => page(1), 'one');
  show(scenes, () => page(2), 'two');
  expect(show(scenes, () => page(1), 'three')).toEqual([{ again: 'one' }]);
});

it('takes neither a line that is typed, nor faces alone, for another page', () => {
  const scenes = new Scenes();
  show(scenes, () => page(1), 'one');
  const typed = page(1).map((v, at) => (at >= WIDE * 22 && at < WIDE * 27 ? 255 - v : v)) as Look;
  expect(show(scenes, () => typed, 'two')).toEqual([]);
  expect(show(scenes, () => page(1, 0.9), 'three')).toEqual([]);
});

/** Paper with lines of text on it: `seed` says how long each is and which places are ink. */
const text = (seed: number, lines = 14): Look => {
  const chance = (n: number) => (Math.imul(n + 1, seed * 2_654_435_761) >>> 16) / 65_536;
  return Uint8ClampedArray.from({ length: WIDE * HIGH }, (_, at) => {
    const [x, y] = [at % WIDE, Math.floor(at / WIDE)];
    const line = Math.floor((y - 6) / 6);
    const isText = y >= 6 && (y - 6) % 6 < 2 && line < lines && x >= 20 && x < 60 + chance(line) * 80;
    return isText ? 150 + chance(at) * 90 : 250;
  });
};

it('tells pages of text apart, which are mostly the same paper', () => {
  const scenes = new Scenes();
  const pages = Array.from({ length: 12 }, (_, n) => text(n + 1));
  pages.forEach((look, n) => expect(show(scenes, () => look, `page ${n}`)).toEqual(['new']));
  pages.forEach((look, n) => expect(show(scenes, () => look, 'again').at(-1)).toEqual({ again: `page ${n}` }));
});

it('takes a line added to a page of text for the same page', () => {
  const scenes = new Scenes();
  show(scenes, () => text(3, 12), 'one');
  expect(show(scenes, () => text(3, 13), 'two')).toEqual([]);
});
