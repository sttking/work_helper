// Purpose: invariant — a card whose new values the person may change opens them on the card itself and approves with only what
// they changed; pressing change never answers the card, and a card with nothing to change there says that its button rejects.
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { ApiError } from './api';
import { ConfirmationCard } from './ConfirmationCard';
import { describeFailure } from './failure';
import type { ConfirmationEntry } from './types';

const card: ConfirmationEntry = {
  type: 'confirmation', id: 'conf-1', tool: 'EditSettings', summary: ['Change'], expiresAt: 1790000600000, state: 'waiting', origin: 'declared',
  changes: [
    { target: 'name', from: 'Old', to: 'New', edit: { type: 'string', maxLength: 2000, default: 'New' } },
    { target: 'level', from: 'info', to: 'warning', edit: { type: 'string', enum: ['info', 'warning'], default: 'warning' } },
    { target: 'days', from: '7', to: '30', edit: { type: 'number', default: 30 } },
    { target: 'on', from: 'false', to: 'true', edit: { type: 'boolean', default: true } },
    { target: 'members', from: 'a', to: 'a, b' },
  ],
};
const onDecide = vi.fn();
const onAmend = vi.fn();
const show = (c: ConfirmationEntry = card) => render(<ConfirmationCard sessionId="s-1" confirmation={c} onDecide={onDecide} onAmend={onAmend} />);
const run = () => screen.getByTestId('confirm-run') as HTMLButtonElement;
const field = (name: string) => screen.getByTestId(`confirm-field-${name}`) as HTMLInputElement;

beforeEach(() => {
  onDecide.mockReset().mockResolvedValue([]);
  onAmend.mockReset();
});
afterEach(cleanup);

test('changing opens the values on the card and the approval carries only what was changed', async () => {
  show();
  fireEvent.click(screen.getByTestId('confirm-edit'));

  expect(onDecide).not.toHaveBeenCalled();
  expect(field('name').value).toBe('New');
  expect(document.activeElement).toBe(field('name'));
  expect(screen.getByTestId('confirm-changes-conf-1').textContent).toContain('members');
  expect(screen.getByTestId('confirm-changes-conf-1').textContent).not.toContain('days');

  fireEvent.change(field('name'), { target: { value: 'Mine' } });
  fireEvent.change(field('days'), { target: { value: '14' } });
  fireEvent.click(screen.getByText('info'));
  fireEvent.click(field('on'));
  fireEvent.click(run());
  await waitFor(() => expect(onDecide).toHaveBeenCalledWith('conf-1', 'approve', {}, { name: 'Mine', level: 'info', days: 14, on: false }));
});

test('an emptied text is a value, an emptied number stops the approval, and undoing takes the proposed values', async () => {
  show();
  fireEvent.click(screen.getByTestId('confirm-edit'));
  fireEvent.change(field('days'), { target: { value: '' } });
  expect(run().disabled).toBe(true);
  fireEvent.change(field('days'), { target: { value: '30' } });
  fireEvent.change(field('name'), { target: { value: '' } });
  expect(run().disabled).toBe(false);

  fireEvent.click(screen.getByTestId('confirm-edit'));
  expect(screen.queryByTestId('confirm-field-name')).toBeNull();
  fireEvent.click(run());
  await waitFor(() => expect(onDecide).toHaveBeenCalledWith('conf-1', 'approve', {}, undefined));
});

test('a refused value stays on the card to be changed again, with the reason in words', async () => {
  onDecide.mockResolvedValueOnce(false);
  show();
  fireEvent.click(screen.getByTestId('confirm-edit'));
  fireEvent.change(field('name'), { target: { value: 'Bad' } });
  fireEvent.click(run());
  await waitFor(() => expect(run().disabled).toBe(false));
  expect(field('name').value).toBe('Bad');
  expect(describeFailure(new ApiError(409, 'too long', 'confirmation.valueRefused'))).toContain('too long');
  expect(describeFailure(new ApiError(409, 'Everyone is signed out.', 'confirmation.readAgain'))).toContain('Everyone is signed out.');
});

test('a card with nothing to change on it names what its button does, and one waiting for a secret has no such button', async () => {
  show({ ...card, changes: [{ target: 'members', from: 'a', to: 'a, b' }] });
  expect(screen.queryByTestId('confirm-edit')).toBeNull();
  expect(screen.getByTestId('confirm-amend').textContent).toContain('Reject');
  fireEvent.click(screen.getByTestId('confirm-amend'));
  await waitFor(() => expect(onAmend).toHaveBeenCalled());
  expect(onDecide.mock.calls[0][1]).toBe('reject');
  cleanup();

  show({ ...card, changes: [], secretFields: ['token'] });
  expect(screen.queryByTestId('confirm-amend')).toBeNull();
});

test('a value put in words is changed under its words and sent as it is stored', async () => {
  show({ ...card, changes: [{ target: 'level', from: 'info', to: 'warning', shown: { name: 'Kind', from: 'Notice', to: 'Warning', rawFrom: 'info', rawTo: 'warning' },
    edit: { type: 'string', title: 'Kind', enum: ['info', 'warning'], enumNames: ['Notice', 'Warning'], default: 'warning' } }] });
  fireEvent.click(screen.getByTestId('confirm-edit'));
  expect(screen.getByTestId('confirm-form-conf-1').textContent).toContain('Kind');
  expect(screen.getByTestId('confirm-form-conf-1').textContent).toContain('Notice');
  fireEvent.click(screen.getByText('Notice'));
  fireEvent.click(run());
  await waitFor(() => expect(onDecide).toHaveBeenCalledWith('conf-1', 'approve', {}, { level: 'info' }));
});
