// incident - asked to press approve in the dialog that asks about an app's tool call, the voice knew only the title of the dialog, neither
// what the call would do nor that it has buttons. And once the focus is taken off a button, no Enter may answer the dialog.
// Rule: QAP-C33, QAP-C31, QRG-I4
import { act } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { t } from '../i18n';
import { offerCards } from '../screen/cards';
import { hand, watchKeys, withdraw } from '../screen/ready';
import { formatDateTime } from '../time';
import { Surface } from '../voice/surface';
import { askToCall } from './askToCall';

vi.mock('../screen/places', () => ({ goTo: vi.fn(), listedOn: vi.fn(), addressNow: () => '/', PLACES: ['home'] }));

const TOO_SOON = 600;
let now = 1_000_000;
beforeAll(watchKeys);
beforeEach(() => {
  now += 1_000_000;
  vi.spyOn(performance, 'now').mockImplementation(() => now);
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  vi.spyOn(hand, 'made').mockReturnValue(true);
});
afterEach(() => {
  withdraw();
  while (document.querySelector('[aria-modal="true"]')) key('Escape');
  document.body.replaceChildren();
  vi.restoreAllMocks();
});

const key = (name: string, init: KeyboardEventInit = {}) => act(() => {
  (document.activeElement ?? document.body).dispatchEvent(new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true, ...init }));
  document.body.dispatchEvent(new KeyboardEvent('keyup', { key: name, bubbles: true }));
});
const ask = (lines = ['Add a day off', 'day: 2027-01-04'], asker: 'quring' | 'server' = 'quring') => {
  const answer = vi.fn();
  act(() => { void askToCall({ title: 'Leave calendar wants to do this', confirmLabel: 'Approve', cancelLabel: 'Reject' })(lines, asker).then(answer); });
  return answer;
};
const surface = () => {
  const made = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() });
  made.spokenTo();
  return made;
};
const cards = async () => (await surface().run('read_cards', {})).result as { cards: { about: string; drawn: boolean }[]; next: string };
const ready = async (name: string) => (await surface().run('ready_button', { name })).result;
const settled = () => act(async () => { await Promise.resolve(); });

it('tells the voice what the call would do and which button approves, ahead of the cards behind it, until it is answered', async () => {
  const gone = offerCards(() => [{ kind: 'question', about: 'Which month?', drawn: true, says: {} }]);
  ask();
  const told = await cards();
  expect(told.cards).toMatchObject([
    { about: 'Leave calendar wants to do this', drawn: true, says: { text: ['Add a day off', 'day: 2027-01-04'],
      buttons: [{ name: 'Approve', answers: 'approve' }, { name: 'Reject', answers: 'reject' }] } },
    { about: 'Which month?', drawn: false },
  ]);
  expect(told.next).toContain('ready_button');
  key('Escape');
  expect((await cards()).cards).toEqual([{ kind: 'question', about: 'Which month?', drawn: true, says: {} }]);
  gone();
});

it.each([['allow', 'approve', true], ['decline', 'reject', false]])('asked to %s, makes the button ready, and the Enter of the person answers', async (said, answers, result) => {
  const answer = ask();
  expect(await ready(said)).toMatchObject({ ready: true, button: { answers } });
  key('Enter');
  await settled();
  expect(answer, 'an Enter on its way when the focus came').not.toHaveBeenCalled();
  now += TOO_SOON;
  key('Enter');
  await settled();
  expect(answer).toHaveBeenCalledExactlyOnceWith(result);
});

it('approves nothing by an Enter once the focus was taken off the button that rejects, nor by one that is held', async () => {
  const answer = ask();
  key('Enter', { repeat: true });
  await ready('reject');
  now += TOO_SOON;
  key('a');
  expect(document.activeElement).toBe(document.body);
  key('Enter');
  await settled();
  expect(answer).not.toHaveBeenCalled();
  expect(await ready('reject')).toMatchObject({ ready: true });
});

it('shows until when an answer is taken, and once that passed says so, takes no approval and stays until it is closed', async () => {
  vi.useFakeTimers();
  try {
    const answer = vi.fn();
    act(() => { void askToCall({ confirmLabel: 'Approve', cancelLabel: 'Reject' })(['Add a day off'], 'quring', 600).then(answer); });
    const dialog = () => document.querySelector('.confirm-dialog:not(.confirm-dialog--closing)');
    expect(dialog()!.textContent).toContain(t('confirm.until', { time: formatDateTime(Date.now() + 600_000) }));
    await act(async () => { await vi.advanceTimersByTimeAsync(599_000); });
    expect(answer).not.toHaveBeenCalled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1_000); });
    expect(answer).toHaveBeenCalledExactlyOnceWith(null);
    expect(dialog()!.textContent).toContain(t('confirm.state.expired'));
    expect(dialog()!.querySelector('[data-answers]')).toBeNull();
    expect(dialog()!.querySelector('.confirm-dialog__confirm')).toBeNull();
    key('Escape');
    expect(dialog()).toBeNull();
  } finally {
    vi.useRealTimers();
  }
});

it('takes no approval pressed after the time while the timer had stood still, as in a computer that slept', async () => {
  const answer = vi.fn();
  act(() => { void askToCall({ confirmLabel: 'Approve' })(['Add a day off'], 'quring', 600).then(answer); });
  const later = Date.now() + 700_000;
  vi.spyOn(Date, 'now').mockReturnValue(later);
  act(() => { document.querySelector<HTMLButtonElement>('.confirm-dialog__confirm')!.click(); });
  await settled();
  expect(answer).toHaveBeenCalledExactlyOnceWith(null);
  expect(document.querySelector('.confirm-dialog')!.textContent).toContain(t('confirm.state.expired'));
});
