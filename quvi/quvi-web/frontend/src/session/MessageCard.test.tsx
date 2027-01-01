// Purpose: invariant — a message an agent wrote leaves only by the person's press: the card shows who gets it, the files and the
// words; Send carries the words only when the person rewrote them, an empty body cannot be sent, Don't send sends a
// decline, and the card then says whether it went.
// Rule: MSG-I23
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { ConfirmationCard } from './ConfirmationCard';
import type { ConfirmationEntry } from './types';

afterEach(cleanup);

const card = (over: Partial<ConfirmationEntry> = {}, result?: 'sent' | 'failed'): ConfirmationEntry => ({
  type: 'confirmation',
  id: 'conf-msg-1',
  tool: 'SendRoomMessage',
  state: 'waiting',
  message: { to: 'user2', kind: 'direct', personId: 'u2', text: 'Stock is low', files: [{ name: 'outputs/stock.html', size: 10 }], result },
  ...over,
});

const show = (c: ConfirmationEntry, onDecide = vi.fn(async () => [])) => {
  render(<ConfirmationCard sessionId="c1" confirmation={c} onDecide={onDecide} fileCard={(name) => <span>{name}</span>} />);
  return onDecide;
};

test('sends the words as shown, with nothing but the decision', () => {
  const onDecide = show(card());
  expect(screen.getByTestId('confirm-message-text').textContent).toBe('Stock is low');
  expect(screen.getByText('outputs/stock.html')).toBeTruthy();
  fireEvent.click(screen.getByTestId('confirm-run'));
  expect(onDecide).toHaveBeenCalledWith('conf-msg-1', 'approve', undefined, undefined, undefined);
});

test('sends the rewritten words, never an empty body, and undoing brings the first words back', () => {
  const onDecide = show(card());
  fireEvent.click(screen.getByTestId('confirm-amend'));
  const input = screen.getByTestId('confirm-message-input');
  fireEvent.change(input, { target: { value: '  ' } });
  expect((screen.getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(screen.getByTestId('confirm-amend'));
  expect(screen.getByTestId('confirm-message-text').textContent).toBe('Stock is low');
  fireEvent.click(screen.getByTestId('confirm-amend'));
  fireEvent.change(screen.getByTestId('confirm-message-input'), { target: { value: 'Order today' } });
  fireEvent.click(screen.getByTestId('confirm-run'));
  expect(onDecide).toHaveBeenCalledWith('conf-msg-1', 'approve', undefined, undefined, 'Order today');
});

test('declining sends a decline', () => {
  const onDecide = show(card());
  fireEvent.click(screen.getByRole('button', { name: /보내지 않기|Don't send/ }));
  expect(onDecide).toHaveBeenCalledWith('conf-msg-1', 'reject', undefined, undefined, undefined);
});

test.each([
  ['done', 'sent', /^(보냄|Sent)/],
  ['done', 'failed', /^(보내지 못했어요|Could not send)$/],
  ['rejected', undefined, /^(보내지 않음|Not sent)$/],
] as const)('says how it ended: %s %s', (state, result, said) => {
  show(card({ state }, result));
  expect(screen.getByTestId('confirm-done').textContent).toMatch(said);
  expect(screen.queryByTestId('confirm-run')).toBeNull();
});

test('a reply shows which message it answers', () => {
  const c = card();
  show({ ...c, message: { ...c.message!, replyTo: { author: 'Bob', text: 'How is the stock?' } } });
  expect(screen.getByTestId('reply-quote').textContent).toBe('BobHow is the stock?');
});
