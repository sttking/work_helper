// invariant - a button only the person may press is made ready for their Enter and pressed by nothing else: no program's click, no Enter that
// was held, came too soon or ended a word, and none once what stood there has changed. The focus goes to no button that was not named.
// The mark shows the button also when the keyboard may not go there, and then no Enter presses it.
// Rule: QAP-C31, QRG-I4
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { ConfirmationCard } from '../session/ConfirmationCard';
import type { ConfirmationEntry } from '../session/types';
import { AskQuestion } from '../components/AskQuestion';
import { offerCards } from './cards';
import { hand, makeReady, watchKeys, withdraw } from './ready';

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
  cleanup();
  document.body.replaceChildren();
  vi.restoreAllMocks();
});

const card = (id: string, asks: string): ConfirmationEntry => ({ type: 'confirmation', id, tool: 'EditSettings', state: 'waiting', summary: [asks] });
const onDecide = vi.fn(async () => []);
const cards = (...all: ConfirmationEntry[]) => (
  <main><textarea aria-label="message" />{all.map((c) => <ConfirmationCard key={c.id} sessionId="c1" confirmation={c} onDecide={onDecide} />)}</main>
);
const ready = (name: string, about = '', ref = '') => makeReady({ name, about, ref });
const run = () => screen.getAllByTestId('confirm-run')[0];
const marked = () => document.querySelectorAll('[data-ready]').length;
/** Whether the browser would press the button that has the focus. */
const key = (init: KeyboardEventInit) => (document.activeElement ?? document.body).dispatchEvent(new KeyboardEvent('keydown', { bubbles: true, cancelable: true, ...init }))
  && document.activeElement instanceof HTMLButtonElement;
const enter = (init: KeyboardEventInit = {}) => key({ key: 'Enter', ...init });

it('brings the button of the one card forward by what people call it, and their Enter alone presses it, once', async () => {
  render(cards(card('k1', 'Raise the limit')));
  expect(await ready('approve')).toMatchObject({ outcome: 'ok', button: { about: 'Raise the limit', answers: 'approve' } });
  expect(document.activeElement).toBe(run());
  expect(marked()).toBe(1);
  now += TOO_SOON;
  expect(enter()).toBe(true);
  expect(enter({ repeat: true })).toBe(false);
  document.activeElement!.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', bubbles: true }));
  expect(document.activeElement).toBe(document.body);
  expect(marked()).toBe(0);
});

// incident - asked for "the approve button", the voice was told that no button is called so, although the card had one.
it('knows the button when the word "button" is in what it is called, and prefers one that has it in its name', async () => {
  render(cards(card('k1', 'Raise the limit')));
  expect(await ready('approve button')).toMatchObject({ outcome: 'ok', button: { answers: 'approve' } });
  expect(await ready('Reject button')).toMatchObject({ outcome: 'ok', button: { answers: 'reject' } });
  expect(await ready('button')).toMatchObject({ outcome: 'none' });
  cleanup();
  render(<main><button type="button">Delete</button><button type="button">Delete button</button></main>);
  expect(await ready('Delete button')).toMatchObject({ outcome: 'ok', button: { name: 'Delete button' } });
  expect(await ready('Remove button')).toMatchObject({ outcome: 'none' });
});

// incident - "the approve button" with the card told of in other words than its own was answered with "no button is called so".
it('says that the button is there when only what it is about does not fit, and moves nothing until that is settled', async () => {
  render(cards(card('k1', 'Raise the limit')));
  const told = await ready('approve', 'more for everyone');
  expect(told).toMatchObject({ outcome: 'other-words', buttons: [{ about: 'Raise the limit', answers: 'approve' }] });
  expect(marked()).toBe(0);
  expect(await ready('', '', (told as { buttons: { ref: string }[] }).buttons[0].ref)).toMatchObject({ outcome: 'ok', button: { about: 'Raise the limit' } });
  expect(await ready('publish', 'more for everyone')).toMatchObject({ outcome: 'none' });
});

it('lets no program press it', async () => {
  onDecide.mockClear();
  render(cards(card('k1', 'Raise the limit')));
  await ready('approve');
  now += TOO_SOON;
  vi.mocked(hand.made).mockReturnValue(false);
  run().click();
  expect(enter()).toBe(false);
  expect(onDecide).not.toHaveBeenCalled();
});

it('takes away an Enter that was held, came too soon, ended a word or was pressed with another key', async () => {
  render(cards(card('k1', 'Raise the limit')));
  await ready('approve');
  expect(enter()).toBe(false);
  now += TOO_SOON;
  expect(enter({ repeat: true })).toBe(false);
  expect(enter({ ctrlKey: true })).toBe(false);
  expect(enter({ isComposing: true })).toBe(false);
  expect(marked()).toBe(0);
});

it('does not take the keyboard from somebody who writes, and gives it back to one who goes on', async () => {
  onDecide.mockClear();
  render(cards(card('k1', 'Raise the limit')));
  const field = screen.getByLabelText('message');
  field.focus();
  key({ key: 'a' });
  expect(await ready('approve')).toMatchObject({ outcome: 'marked', why: 'typing' });
  expect(marked()).toBe(1);
  // What they type goes on into their field, and takes the mark away no more than an Enter there presses it.
  now += TOO_SOON;
  key({ key: 'b' });
  expect(enter()).toBe(false);
  expect(marked()).toBe(1);
  expect(document.activeElement).toBe(field);
  now += 5_000;
  field.dispatchEvent(new Event('compositionstart', { bubbles: true }));
  expect(await ready('approve')).toMatchObject({ outcome: 'marked', why: 'typing' });
  field.dispatchEvent(new Event('compositionend', { bubbles: true }));
  expect(document.activeElement).toBe(field);

  now += 5_000;
  expect(await ready('approve')).toMatchObject({ outcome: 'ok' });
  now += TOO_SOON;
  key({ key: 'Process', keyCode: 229 } as KeyboardEventInit);
  expect(document.activeElement).toBe(field);
  expect(marked()).toBe(1);
  expect(onDecide).not.toHaveBeenCalled();
});

it('does not take the keyboard from an app, whose keys this page never sees', async () => {
  render(<main><iframe title="app" tabIndex={0} /><ConfirmationCard sessionId="c1" confirmation={card('k1', 'Raise the limit')} onDecide={onDecide} /></main>);
  const app = screen.getByTitle('app');
  app.focus();
  expect(await ready('approve')).toMatchObject({ outcome: 'marked', why: 'typing' });
  expect(document.activeElement).toBe(app);
  expect(marked()).toBe(1);
  app.blur();
  expect(await ready('approve')).toMatchObject({ outcome: 'ok' });
});

it('withdraws once the card is another or gone, and goes to no other button', async () => {
  const { rerender } = render(cards(card('k1', 'Raise the limit'), card('k2', 'Delete the trigger')));
  expect(await ready('approve')).toMatchObject({ outcome: 'several', buttons: [{ about: 'Raise the limit' }, { about: 'Delete the trigger' }] });
  expect(marked()).toBe(0);
  expect(await ready('approve', 'limit')).toMatchObject({ outcome: 'ok', button: { about: 'Raise the limit' } });
  await act(async () => rerender(cards(card('k1', 'Raise the limit to 900'), card('k2', 'Delete the trigger'))));
  expect(marked()).toBe(0);
  expect(document.activeElement).toBe(document.body);

  await ready('approve', 'limit');
  await act(async () => rerender(cards(card('k2', 'Delete the trigger'))));
  expect(marked()).toBe(0);
  expect(document.activeElement).toBe(document.body);
});

it('changed at the very moment of the Enter, it is not pressed', async () => {
  render(<main><form><input aria-label="Amount" defaultValue="1" /><button type="button">Send</button></form></main>);
  expect(await ready('send')).toMatchObject({ outcome: 'ok' });
  now += TOO_SOON;
  (screen.getByLabelText('Amount') as HTMLInputElement).value = '900';
  expect(enter()).toBe(false);
  expect(document.activeElement).toBe(document.body);
  expect(marked()).toBe(1);
});

// incident - with several cards that wait nothing was marked at all, although the person saw one card and asked for its button.
it('marks the button of the drawn card while others wait, without the keyboard, and draws the one they name', async () => {
  const drawnFirst = { at: 0 };
  const names = ['Raise the limit', 'Delete the trigger'];
  const view = () => (
    <main><section data-cards="2">{names.map((name, i) => (
      <article key={name} className="waiting__card" hidden={i !== drawnFirst.at}><ConfirmationCard sessionId="c1" confirmation={card(name, name)} onDecide={onDecide} /></article>
    ))}</section></main>
  );
  const { rerender } = render(view());
  const gone = offerCards(() => names.map((about, i) => ({ kind: 'confirmation', about, no: String(i + 1), drawn: i === drawnFirst.at, says: {},
    show: () => { drawnFirst.at = i; rerender(view()); } })));
  try {
    expect(await ready('approve')).toMatchObject({ outcome: 'marked', why: 'others', button: { about: 'Raise the limit' }, cards: ['2 Delete the trigger'] });
    expect(document.activeElement).toBe(document.body);
    expect(marked()).toBe(1);
    expect(await ready('approve', 'raise the limit')).toMatchObject({ outcome: 'ok' });
    expect(await ready('approve', 'card 2')).toMatchObject({ outcome: 'ok', button: { about: 'Delete the trigger' } });
    expect(await ready('reject', 'raise the')).toMatchObject({ outcome: 'ok', button: { about: 'Raise the limit' } });
  } finally {
    gone();
  }
});

// incident - 2026-12-30: on a busy machine the card asked for was not drawn yet when its button was looked for, and the one of the card
// before it was taken.
it('takes no button of the card before while the one that is meant is still being drawn', async () => {
  const names = ['Raise the limit', 'Delete the trigger'];
  let [drawn, isSlow] = [0, true];
  const view = () => <main><section className="waiting__card">{cards(card(`k${drawn}`, names[drawn]))}</section></main>;
  const { rerender } = render(view());
  const draw = (i: number) => { drawn = i; rerender(view()); };
  const gone = offerCards(() => names.map((about, i) => ({ kind: 'confirmation', about, no: String(i + 1), drawn: i === drawn, says: {},
    show: () => { if (isSlow) setTimeout(() => draw(i), 300); } })));
  try {
    expect(await ready('approve', 'card 2')).toMatchObject({ outcome: 'ok', button: { about: 'Delete the trigger' } });
    // One that never comes up is not made up for by the one that stands.
    isSlow = false;
    expect(await ready('approve', 'card 1')).toMatchObject({ outcome: 'other-words' });
    expect(marked()).toBe(0);
  } finally {
    gone();
  }
});

// A month in what a card is about once read as the number of another card, whose approve button then took the keyboard.
it('takes only a number that stands alone, or beside a word for a card, for the number of a card', async () => {
  document.documentElement.lang = 'ko';
  const names = ['Delete the customer', '3월 매출 보고'];
  let drawn = 1;
  const view = () => (
    <main><section data-cards="2">{names.map((name, i) => (
      <article key={name} className="waiting__card" hidden={i !== drawn}><ConfirmationCard sessionId="c1" confirmation={card(name, name)} onDecide={onDecide} /></article>
    ))}</section></main>
  );
  const { rerender } = render(view());
  const draw = (i: number) => { drawn = i; rerender(view()); };
  const gone = offerCards(() => names.map((about, i) => ({ kind: 'confirmation', about, no: ['3', '5'][i], drawn: i === drawn, says: {}, show: () => draw(i) })));
  try {
    for (const about of ['3월', '3월 매출']) {
      expect(await ready('approve', about)).toMatchObject({ outcome: 'ok', button: { about: '3월 매출 보고' } });
    }
    // Behind another card it is found by its words as well.
    draw(0);
    expect(await ready('approve', '3월')).toMatchObject({ outcome: 'ok', button: { about: '3월 매출 보고' } });
    for (const about of ['3', '#3', '3번', '카드 3', '3번 카드', 'card no. 3']) {
      draw(1);
      expect(await ready('approve', about)).toMatchObject({ outcome: 'ok', button: { about: 'Delete the customer' } });
    }
  } finally {
    gone();
    document.documentElement.lang = '';
  }
});

// incident - asked for a choice of a question card, the voice was told that no button is called so, and told the person to press by hand.
it('marks a choice of a question card, which their Enter alone picks', async () => {
  const onAnswer = vi.fn();
  render(<main><AskQuestion questions={[{ header: 'Where', question: 'Where does it go?', options: [{ label: 'The notice room (Recommended)', description: 'Everybody reads it' }, { label: 'An issue' }] }]} onAnswer={onAnswer} /></main>);
  expect(await ready('notice room')).toMatchObject({ outcome: 'ok', button: { name: 'The notice room (Recommended)', about: 'Where does it go?', answers: 'choice' } });
  expect(marked()).toBe(1);
  expect(await ready('the choice An issue')).toMatchObject({ outcome: 'ok', button: { name: 'An issue' } });
  now += TOO_SOON;
  vi.mocked(hand.made).mockReturnValue(false);
  await act(async () => { enter(); (document.activeElement as HTMLElement).click(); });
  expect(onAnswer).not.toHaveBeenCalled();
  vi.mocked(hand.made).mockReturnValue(true);
  await act(async () => { enter(); });
  expect(onAnswer).toHaveBeenCalledExactlyOnceWith('An issue', [{ labels: ['An issue'], other: '' }]);
  expect(marked()).toBe(0);
});

it('leaves what the voice may press to the voice, and tells of a button that is off, unknown or behind another window', async () => {
  render(<main><button data-looks="">Next</button><button disabled>Save</button><button>Delete</button></main>);
  expect(await ready('next')).toMatchObject({ outcome: 'pressable' });
  expect(await ready('save')).toMatchObject({ outcome: 'disabled' });
  expect(marked()).toBe(1);
  const none = await ready('publish');
  expect(none).toMatchObject({ outcome: 'none', buttons: [{ name: 'Save', disabled: true }, { name: 'Delete' }] });
  vi.mocked(document.hasFocus).mockReturnValue(false);
  expect(await ready('delete')).toMatchObject({ outcome: 'marked', why: 'behind' });
  expect(marked()).toBe(1);
  expect(document.activeElement).toBe(document.body);
});
