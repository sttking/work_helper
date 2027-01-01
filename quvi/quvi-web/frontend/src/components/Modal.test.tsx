import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeAll, expect, test, vi } from 'vitest';
import { Modal } from './Modal';

afterEach(cleanup);

function Harness() {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>Open</button>
      <Modal open={open} onClose={() => setOpen(false)} title="Edit" scroll footer={<button type="button">Save</button>}>
        <input aria-label="Name" />
      </Modal>
    </>
  );
}

// Locks: an open modal takes focus to its first field, Esc closes it, and focus returns to the control that opened it.
test('focus moves into the modal, Esc closes it and focus returns to the opener', () => {
  render(<Harness />);
  const open = screen.getByRole('button', { name: 'Open' });
  open.focus();
  fireEvent.click(open);

  const dialog = screen.getByRole('dialog', { name: 'Edit' });
  expect(document.activeElement).toBe(screen.getByLabelText('Name'));

  fireEvent.keyDown(dialog, { key: 'Escape' });
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(document.activeElement).toBe(open);
});

test('Tab from the last control wraps to the first instead of leaving the modal', () => {
  render(<Harness />);
  fireEvent.click(screen.getByRole('button', { name: 'Open' }));
  const save = screen.getByRole('button', { name: 'Save' });
  save.focus();
  fireEvent.keyDown(save, { key: 'Tab' });
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Close' }));
});

// Ported from web_quvi chat-js/chat/modal-drag.js (it had no test of its own).
// refactor-safety — dragging the header moves the window and lifts it off its scrim; a press shorter than the threshold or on
// a header button is not a drag; a window dragged out keeps enough header on screen to grab again; reopening centres it.
function Draggable() {
  const [open, setOpen] = useState(true);
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>Open</button>
      <Modal open={open} onClose={() => setOpen(false)} title="Edit"><input aria-label="Name" /></Modal>
    </>
  );
}

// jsdom has no PointerEvent — without it the coordinates of a fired pointer event are lost.
beforeAll(() => {
  if (typeof PointerEvent === 'undefined') vi.stubGlobal('PointerEvent', class extends MouseEvent {});
});

function press(target: Element, x: number, y: number) {
  fireEvent.pointerDown(target, { button: 0, clientX: x, clientY: y });
}
const move = (x: number, y: number) => fireEvent.pointerMove(document, { clientX: x, clientY: y });
const release = () => fireEvent.pointerUp(document);

test('dragging the header moves the window off its scrim, kept on screen; × closes it and it reopens centred', () => {
  render(<Draggable />);
  const title = screen.getByText('Edit');
  const box = screen.getByRole('dialog');
  const overlay = box.parentElement as HTMLElement;
  // jsdom lays nothing out — the box stands 600px wide at (200, 80).
  box.getBoundingClientRect = () => ({ left: 200, top: 80, width: 600, height: 300 }) as DOMRect;

  press(title, 100, 100);
  move(102, 101);
  expect(overlay.classList.contains('modal--floating')).toBe(false);
  move(150, 140);
  expect(overlay.classList.contains('modal--floating')).toBe(true);
  expect(document.body.classList.contains('modal-dragging')).toBe(true);
  expect(box.style.width).toBe('600px');
  expect(box.style.left).toBe('250px');
  expect(box.style.top).toBe('120px');

  move(-5000, -5000);
  expect(box.style.top).toBe('0px');
  expect(box.style.left).toBe(`${96 - 600}px`);
  release();
  expect(document.body.classList.contains('modal-dragging')).toBe(false);

  fireEvent.click(screen.getByRole('button', { name: 'Close' }));
  fireEvent.click(screen.getByRole('button', { name: 'Open' }));
  const again = screen.getByRole('dialog');
  expect(again.style.left).toBe('');
  expect(again.parentElement?.classList.contains('modal--floating')).toBe(false);
});

test('a press on the header × is the ×, not a drag', () => {
  render(<Draggable />);
  const overlay = screen.getByRole('dialog').parentElement as HTMLElement;
  press(screen.getByRole('button', { name: 'Close' }), 100, 100);
  move(200, 200);
  release();
  expect(overlay.classList.contains('modal--floating')).toBe(false);
});

// incident — 2026-12 a window opened by a double click closed again at once: the window the first press opened covers the button, so
// the second press lands on its scrim.
test('the second press of a double click leaves the modal open; one press on the scrim closes it, a drag out of it does not', () => {
  render(<Harness />);
  fireEvent.click(screen.getByRole('button', { name: 'Open' }));
  const scrim = screen.getByRole('dialog', { name: 'Edit' }).parentElement!;

  fireEvent.mouseDown(scrim, { detail: 2 });
  fireEvent.click(scrim, { detail: 2 });
  expect(screen.queryByRole('dialog')).not.toBeNull();

  fireEvent.mouseDown(screen.getByLabelText('Name'), { detail: 1 });
  fireEvent.click(scrim, { detail: 1 });
  expect(screen.queryByRole('dialog')).not.toBeNull();

  fireEvent.mouseDown(scrim, { detail: 1 });
  fireEvent.click(scrim, { detail: 1 });
  expect(screen.queryByRole('dialog')).toBeNull();
});
