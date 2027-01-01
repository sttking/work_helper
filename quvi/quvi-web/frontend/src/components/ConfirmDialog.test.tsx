import { act, fireEvent } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { confirmDialog } from './ConfirmDialog';

afterEach(() => {
  document.body.innerHTML = '';
});

function opener(): HTMLButtonElement {
  const button = document.createElement('button');
  button.textContent = 'Delete';
  document.body.appendChild(button);
  button.focus();
  return button;
}

// Locks: the confirm promise answers true only for the confirm button, false for cancel/Esc, and focus goes back to the opener.
test('confirm resolves true, and focus returns to the button that asked', async () => {
  const from = opener();
  let answer!: Promise<boolean>;
  act(() => { answer = confirmDialog('Delete Sales by month?'); });
  const confirm = document.querySelector<HTMLButtonElement>('.confirm-dialog__confirm')!;
  expect(document.activeElement).toBe(confirm);

  act(() => { fireEvent.click(confirm); });
  await expect(answer).resolves.toBe(true);
  expect(document.activeElement).toBe(from);
});

test('Esc and cancel resolve false; a danger dialog starts on cancel so a stray Enter declines', async () => {
  opener();
  let answer!: Promise<boolean>;
  act(() => { answer = confirmDialog('Delete?'); });
  act(() => { fireEvent.keyDown(document.activeElement!, { key: 'Escape' }); });
  await expect(answer).resolves.toBe(false);

  const from = opener();
  act(() => { answer = confirmDialog('Delete?', { danger: true }); });
  const dialogs = document.querySelectorAll('.confirm-dialog:not(.confirm-dialog--closing)');
  expect(document.activeElement).toBe(dialogs[dialogs.length - 1].querySelector('.confirm-dialog__cancel'));
  act(() => { fireEvent.keyDown(document.activeElement!, { key: 'Enter' }); });
  await expect(answer).resolves.toBe(false);
  expect(document.activeElement).toBe(from);
});

// incident — 2026-12 a question asked by a double click answered itself: the second press landed on the scrim of the dialog the first
// one opened, and that read as cancel.
test('the second press of a double click does not answer; one press on the scrim declines', async () => {
  opener();
  let answer!: Promise<boolean>;
  act(() => { answer = confirmDialog('Delete?'); });
  const scrim = document.querySelector('.confirm-dialog')!;

  act(() => { fireEvent.mouseDown(scrim, { detail: 2 }); fireEvent.click(scrim, { detail: 2 }); });
  expect(scrim.classList.contains('confirm-dialog--closing')).toBe(false);

  act(() => { fireEvent.mouseDown(scrim, { detail: 1 }); fireEvent.click(scrim, { detail: 1 }); });
  await expect(answer).resolves.toBe(false);
});
