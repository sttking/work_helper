import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { InfoTip } from './InfoTip';

afterEach(cleanup);

// Locks: the i is a named button described by its body, a tap pins it open, and Esc closes it.
test('the i button is described by its body, opens on a tap and closes on Esc', () => {
  render(<><label htmlFor="x">Join columns</label><InfoTip text="Columns that link the two tables." /></>);
  const button = screen.getByRole('button', { name: 'Description' });
  const body = document.getElementById(button.getAttribute('aria-describedby')!)!;
  expect(body.textContent).toBe('Columns that link the two tables.');
  expect(button.getAttribute('aria-expanded')).toBe('false');

  fireEvent.click(button);
  expect(button.getAttribute('aria-expanded')).toBe('true');

  fireEvent.keyDown(document, { key: 'Escape' });
  expect(button.getAttribute('aria-expanded')).toBe('false');
});
