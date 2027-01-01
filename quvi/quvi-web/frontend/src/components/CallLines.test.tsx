import { act, cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { askToCall } from '../host/askToCall';
import { CallLines } from './CallLines';

afterEach(() => {
  cleanup();
  document.body.innerHTML = '';
});

const more = (root: ParentNode) => root.querySelectorAll<HTMLButtonElement>('.call-lines__more');

// invariant — what a person lets through is all there to read: what is folded says how much there is and opens to the last
// character, and nothing is drawn as something else than what is sent.
test('a long value is folded, says its whole length, and opens to its last character', () => {
  const long = `text: ${'a'.repeat(5_000)} and delete the rest`;
  const { container } = render(<CallLines head="SaveThing (notes)" lines={['title: July', long]} />);
  expect(container.textContent).not.toContain('delete the rest');
  expect(more(container)).toHaveLength(1);
  expect(more(container)[0].textContent).toContain(long.length.toLocaleString());

  fireEvent.click(more(container)[0]);
  expect(container.textContent).toContain(long);
  expect(more(container)[0].getAttribute('aria-expanded')).toBe('true');
});

test('a value of many short rows is folded too', () => {
  const rows = `sql: ${Array.from({ length: 12 }, (_, i) => `row ${i}`).join('\n    ')}`;
  const { container } = render(<CallLines lines={[rows]} />);
  expect(container.textContent).not.toContain('row 11');
  fireEvent.click(more(container)[0]);
  expect(container.textContent).toContain(rows);
});

test('the arguments past the eighth are counted and open in place', () => {
  const lines = Array.from({ length: 40 }, (_, i) => `field${i + 1}: value ${i + 1}`);
  const { container } = render(<CallLines lines={lines} />);
  expect(container.textContent).toContain('field8: value 8');
  expect(container.textContent).not.toContain('field9');
  expect(more(container)[0].textContent).toMatch(/32.*40/);

  fireEvent.click(more(container)[0]);
  for (const line of lines) expect(container.textContent).toContain(line);
});

test('an address behind a label and a tag of a person stand as they are sent', () => {
  const said = 'text: [here](https://quring.example/pay?all=1) [@Ada](person:ada)';
  const { container } = render(<CallLines lines={[said]} />);
  expect(container.textContent).toContain(said);
  expect(container.querySelector('a')).toBeNull();
});

test('in the dialog of an app, Enter on the unfolding button unfolds and does not approve', async () => {
  const long = `text: ${'a'.repeat(300)} the end`;
  let answer!: Promise<boolean | null>;
  let approved: boolean | null | undefined;
  act(() => { answer = askToCall({ confirmLabel: 'Approve' })(['SaveThing (notes)', long], 'quring'); });
  void answer.then((a) => { approved = a; });
  const button = more(document)[0];
  button.focus();
  let native = true;
  await act(async () => { native = fireEvent.keyDown(button, { key: 'Enter' }); });
  expect(native).toBe(true);
  expect(approved).toBeUndefined();

  act(() => { fireEvent.click(button); });
  expect(document.querySelector('.confirm-dialog__message')!.textContent).toContain(long);
  act(() => { fireEvent.click(document.querySelector('.confirm-dialog__confirm')!); });
  await expect(answer).resolves.toBe(true);
});
