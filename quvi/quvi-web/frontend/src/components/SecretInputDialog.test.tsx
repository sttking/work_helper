import { act, fireEvent } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { secretInputDialog } from './SecretInputDialog';

// invariant — the one masked box every typed secret goes through: masked until revealed, a count and never the value on the
// page, Esc cancels, Enter confirms only a filled box, and the box is emptied before the dialog reports back.
// (web_quvi's secret-input-dialog.js, with the same keys and the same sentences.)

const TYPED = 'pa55-typed-by-the-person';

// A dialog left open keeps its window key listener and would take the next test's Esc — close what a test left open.
afterEach(() => {
  act(() => { document.querySelectorAll<HTMLButtonElement>('.confirm-dialog:not(.confirm-dialog--closing) .confirm-dialog__cancel').forEach((b) => b.click()); });
  document.body.innerHTML = '';
});

const box = () => document.querySelector<HTMLInputElement>('.confirm-dialog__secret-input')!;
const confirmButton = () => document.querySelector<HTMLButtonElement>('.confirm-dialog__confirm')!;
const type = (value: string) => act(() => { fireEvent.change(box(), { target: { value } }); });

function open(opts = { field: 'dbUserPw', target: 'Sales DB' }) {
  const opener = document.createElement('button');
  document.body.appendChild(opener);
  opener.focus();
  let answer!: Promise<string | null>;
  act(() => { answer = secretInputDialog(opts); });
  return { answer, opener };
}

test('the box is masked and names its field and target; only a character count shows while typing', () => {
  open();
  expect(box().type).toBe('password');
  expect(box().getAttribute('aria-label')).toBe('dbUserPw');
  expect(box().autocomplete).toBe('off');
  expect(document.querySelector('.confirm-dialog__message')!.textContent)
    .toBe('dbUserPw of Sales DB — this value never goes to the agent; it goes only to the save when you press Apply.');
  expect(confirmButton().disabled).toBe(true);
  expect(document.querySelector('.confirm-dialog__secret-count')!.textContent).toBe('0 characters');

  type(TYPED);
  expect(document.querySelector('.confirm-dialog__secret-count')!.textContent).toBe(`${TYPED.length} characters`);
  expect(confirmButton().disabled).toBe(false);
  // The value is in the box's own value only: no attribute and no text of the page carries it.
  expect(document.body.innerHTML).not.toContain(TYPED);
});

test('reveal toggles the box between masked and plain and keeps focus in it', () => {
  open();
  const reveal = document.querySelector<HTMLButtonElement>('.confirm-dialog__secret .button')!;
  expect(reveal.textContent).toBe('Show');
  act(() => { fireEvent.click(reveal); });
  expect(box().type).toBe('text');
  expect(reveal.textContent).toBe('Hide');
  expect(document.activeElement).toBe(box());
  act(() => { fireEvent.click(reveal); });
  expect(box().type).toBe('password');
});

test('Enter in a filled box confirms with the value, and the box is empty by the time the dialog closes', async () => {
  const { answer, opener } = open();
  const input = box();
  type(TYPED);
  act(() => { fireEvent.keyDown(input, { key: 'Enter' }); });

  await expect(answer).resolves.toBe(TYPED);
  // The box stays on screen for the closing animation — it must not still hold the value.
  expect(input.value).toBe('');
  expect(document.activeElement).toBe(opener);
});

test('Enter in an empty box does nothing, and Esc cancels with null and empties what was typed', async () => {
  const { answer } = open();
  const input = box();
  act(() => { fireEvent.keyDown(input, { key: 'Enter' }); });
  expect(document.querySelector('.confirm-dialog--closing')).toBeNull();

  type(TYPED);
  act(() => { fireEvent.keyDown(input, { key: 'Escape' }); });
  await expect(answer).resolves.toBeNull();
  expect(input.value).toBe('');
});

test('Cancel resolves null and empties the box; [Enter] resolves the typed value', async () => {
  const first = open();
  const input = box();
  type(TYPED);
  act(() => { fireEvent.click(document.querySelector<HTMLButtonElement>('.confirm-dialog__cancel')!); });
  await expect(first.answer).resolves.toBeNull();
  expect(input.value).toBe('');

  document.body.innerHTML = '';
  const second = open();
  type(TYPED);
  act(() => { fireEvent.click(confirmButton()); });
  await expect(second.answer).resolves.toBe(TYPED);
});

test('a key a layer above already used is not taken, so what was typed with it is not thrown away', () => {
  open();
  type(TYPED);
  const ev = new KeyboardEvent('keydown', { key: 'Escape', cancelable: true });
  ev.preventDefault();
  act(() => { window.dispatchEvent(ev); });
  expect(box().value).toBe(TYPED);
});
