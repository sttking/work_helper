// Ported from web_quvi confirm-dialog-esc-stays-on-top.test.mjs.
// invariant — the Esc and Enter a confirm receives end at that confirm: they do not reach the editing window (or the chat input)
// beneath and close it, and the Enter that opened a confirm does not also approve it. (The original's prompt dialog has no
// counterpart here.)
import { act, fireEvent } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { confirmDialog } from './ConfirmDialog';

afterEach(() => {
  document.body.innerHTML = '';
});

const top = () => {
  const open = document.querySelectorAll('.confirm-dialog:not(.confirm-dialog--closing)');
  return open[open.length - 1];
};

test('Esc on a confirm closes only the confirm and does not reach the window beneath', async () => {
  const seen: string[] = [];
  const below = (e: KeyboardEvent) => seen.push(e.key);
  document.addEventListener('keydown', below);
  let answer!: Promise<boolean>;
  act(() => { answer = confirmDialog('Discard your changes?'); });

  act(() => { fireEvent.keyDown(top().querySelector('.confirm-dialog__cancel')!, { key: 'Escape' }); });

  await expect(answer).resolves.toBe(false);
  document.removeEventListener('keydown', below);
  expect(seen).toEqual([]);
});

test('the Enter that opened a confirm does not approve it; the next Enter does', async () => {
  let settled = false;
  let value: boolean | undefined;
  const opener = (e: KeyboardEvent) => {
    if (e.key !== 'Enter') return;
    void confirmDialog('Save over the newer version?').then((v) => { settled = true; value = v; });
  };
  document.body.addEventListener('keydown', opener);
  act(() => { fireEvent.keyDown(document.body, { key: 'Enter' }); });
  document.body.removeEventListener('keydown', opener);
  await act(async () => { await Promise.resolve(); });
  expect(settled, 'the Enter that opened the confirm must not answer it').toBe(false);

  act(() => { fireEvent.keyDown(top().querySelector('.confirm-dialog__confirm')!, { key: 'Enter' }); });
  await act(async () => { await Promise.resolve(); });
  expect(settled).toBe(true);
  expect(value).toBe(true);
});
