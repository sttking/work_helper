import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { useRef } from 'react';
import { afterEach, expect, test } from 'vitest';
import { useKeptRows } from './useKeptRows';

// invariant — while the person is using the rail, a message that comes or goes does not change the room the messages take; it is
// caught up with when they leave. The first read is never held back.
afterEach(cleanup);

function Rail({ rows, busy = false }: { rows: number | undefined; busy?: boolean }) {
  const rail = useRef<HTMLElement>(null);
  const kept = useKeptRows(rail, rows, busy);
  return <><aside ref={rail}><button type="button">row</button></aside><output>{kept}</output></>;
}
const kept = () => screen.getByRole('status').textContent;
const rail = () => document.querySelector('aside')!;

test('the room follows the messages, and stays while the pointer is on the rail', () => {
  const { rerender } = render(<Rail rows={undefined} />);
  expect(kept()).toBe('0');
  fireEvent.pointerEnter(rail());
  rerender(<Rail rows={2} />);
  expect(kept()).toBe('2');
  rerender(<Rail rows={5} />);
  expect(kept()).toBe('2');
  rerender(<Rail rows={0} />);
  expect(kept()).toBe('2');
  fireEvent.pointerLeave(rail());
  expect(kept()).toBe('0');
  rerender(<Rail rows={3} />);
  expect(kept()).toBe('3');
});

test('the room stays while the keyboard is in the rail', async () => {
  const { rerender } = render(<Rail rows={1} />);
  await act(async () => { screen.getByRole('button').focus(); });
  rerender(<Rail rows={4} />);
  expect(kept()).toBe('1');
  await act(async () => { screen.getByRole('button').blur(); });
  expect(kept()).toBe('4');
});

test('the room stays while the panel of a phone lies open', () => {
  const { rerender } = render(<Rail rows={1} busy />);
  rerender(<Rail rows={4} busy />);
  expect(kept()).toBe('1');
  rerender(<Rail rows={4} />);
  expect(kept()).toBe('4');
});
