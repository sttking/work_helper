// Purpose: invariant — asked for bigger or smaller, every letter follows by one step within the bounds, it is kept on this device, and the end is told as such; what cannot be read changes nothing.
// Rule: QAP-C29
import { beforeEach, expect, it, vi } from 'vitest';

const root = document.documentElement.style;
const page = async () => { vi.resetModules(); return import('./size'); };
beforeEach(() => { window.localStorage.clear(); root.cssText = ''; });

it('goes step by step to either end and says when it goes no further', async () => {
  const { sizeByWords, sizeNow, SIZES } = await page();
  const seen: number[] = [];
  while (sizeByWords('bigger') === 'ok') seen.push(sizeNow());
  expect(seen).toEqual(SIZES.filter((s) => s > 100));
  expect(root.fontSize).toBe('150%');
  expect([sizeByWords('normal'), root.fontSize, sizeByWords('normal')]).toEqual(['ok', '', 'there']);
  while (sizeByWords('smaller') === 'ok');
  expect([sizeNow(), sizeByWords('smaller')]).toEqual([80, 'at-end']);
});

it('takes a percentage within the bounds, and leaves the screen for anything else', async () => {
  const { sizeByWords, sizeNow } = await page();
  expect([sizeByWords('115%'), sizeNow(), sizeByWords('115'), sizeByWords('300%'), sizeNow(), sizeByWords('300%')]).toEqual(['ok', 115, 'there', 'ok', 150, 'at-end']);
  for (const bad of ['', 'other', 'big', '-5', '1.5']) expect(sizeByWords(bad)).toBe('wrong-action');
  expect(sizeNow()).toBe(150);
});

it('stands so on the next page, unless what was kept is no size, and the key for the usual size takes it back', async () => {
  (await page()).sizeByWords('125%');
  root.cssText = '';
  const next = await page();
  expect([next.sizeNow(), root.fontSize]).toEqual([125, '125%']);
  window.dispatchEvent(new KeyboardEvent('keydown', { code: 'Digit0', ctrlKey: true }));
  expect([next.sizeNow(), window.localStorage.length]).toEqual([100, 0]);
  window.localStorage.setItem('quvi.screenSize', 'huge');
  expect((await page()).sizeNow()).toBe(100);
});
