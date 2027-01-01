import { bringForward, numberIn } from './cards';
import { hold } from '../components/heldPick';
import type { ScrollTo } from './canvas';
import { drawn, largestScroller, roots, scrollBox, usable } from './hands';
import { called, callName, markedIn, markOnly, onPage, withdraw } from './ready';

// The choices of a card, picked and taken off for the person on their words. A pick here never answers the card: what sends it, and a card
// whose every choice is itself the answer, stay the person's press (`ready.ts`). So a card that sends on a pick holds one made here.

const CARD = '.ask-question, .cv-confirm, .iq-answer';
const PICKED = '.ask-question__input, .choice-list__input';
const SENDS = '.ask-question__submit, [data-answers="approve"], button[type="submit"]';
/** The card they were last at is what "scroll down" is said of. */
const AT_IT_MS = 60_000;

export interface CardQuestion {
  no: number;
  question: string;
  choices: string[];
  picked: string[];
  /** Something is written in its field beside or instead of a choice; never what. */
  written?: true;
  /** It has to be answered before the card can be sent, and is not yet. */
  open?: true;
  /** It may be left without an answer. */
  optional?: true;
}
/** `empty`: fields to be written in before it can be sent. */
export interface CardStands { questions: CardQuestion[]; open: number; empty?: string[]; send?: { name: string; ready: boolean } }

export type Picked =
  | { outcome: 'ok' | 'there'; stands: CardStands; sendMarked: boolean }
  /** `answers`: it is a button, and so the answer itself, or a yes-or-no that may let more happen. */
  | { outcome: 'no-card' | 'no-choice' | 'no-question' | 'answers' | 'stayed'; stands?: CardStands }
  | { outcome: 'several'; found: { question: number; choice: string }[]; stands: CardStands };

interface Asked { el: HTMLElement; title: string; inputs: HTMLInputElement[]; select?: HTMLSelectElement; field?: HTMLInputElement | HTMLTextAreaElement; required: boolean }

let at: { card: HTMLElement; question: HTMLElement | null; when: number } | null = null;

const line = (text: string | null | undefined) => (text ?? '').replace(/\s+/g, ' ').trim();
const plain = (text: string) => text.normalize('NFC').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');

const cards = () => roots().flatMap((root) => [...root.querySelectorAll<HTMLElement>(CARD)]).filter((el) => usable(el, true) && el.dataset.state !== 'locked');

/** The card in front; the one they were at when several stand open on the screen. */
function cardNow(): HTMLElement | null {
  const all = cards();
  return all.find((el) => el === at?.card) ?? all.find((el) => el.closest('.waiting__card')) ?? (all.length === 1 ? all[0] : null);
}

function askedOn(card: HTMLElement): Asked[] {
  const groups = card.matches('.ask-question') ? [...card.querySelectorAll<HTMLElement>('.ask-question__item')]
    : card.matches('.iq-answer') ? [...card.querySelectorAll<HTMLElement>('.choice-list')]
      : [...card.querySelectorAll<HTMLElement>('.cv-confirm-form > .form__group')];
  return groups.map((el): Asked => {
    const field = el.querySelector<HTMLInputElement | HTMLTextAreaElement>('[data-voice-writes]') ?? card.querySelector<HTMLTextAreaElement>('.iq-answer__text textarea') ?? undefined;
    const select = el.querySelector('select') ?? undefined;
    const label = el.querySelector('.form__label');
    return {
      el, field, select, inputs: [...el.querySelectorAll<HTMLInputElement>(PICKED)],
      title: line(el.querySelector('.ask-question__text')?.textContent) || line(label?.firstChild?.textContent) || line(el.getAttribute('aria-label')),
      required: !label || label.querySelector('.form__required') !== null,
    };
  // A tick or a plain field is no question with choices.
  }).filter((one) => one.inputs.length > 0 || one.select || one.el.matches('.ask-question__item'));
}

const optionsOf = (select: HTMLSelectElement) => [...select.options].filter((o) => o.value !== '');

function standsOf(card: HTMLElement): CardStands {
  const questions = askedOn(card).map(({ title, inputs, select, field, required }, i): CardQuestion => {
    const picked = select ? optionsOf(select).filter((o) => o.selected).map((o) => line(o.textContent)) : inputs.filter((input) => input.checked).map(callName);
    const written = !!field && field.value.trim() !== '';
    const isEmpty = picked.length === 0 && !written;
    return {
      no: i + 1, question: title, choices: select ? optionsOf(select).map((o) => line(o.textContent)) : inputs.map(callName), picked,
      ...(written ? { written } : {}), ...(isEmpty && required ? { open: true } : {}), ...(required ? {} : { optional: true }),
    };
  });
  const send = sendOf(card);
  const empty = [...card.querySelectorAll<HTMLElement>('.cv-confirm-form .form__group:has(.form__required), .cv-confirm-inputs .form__group')]
    .filter((el) => [...el.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>('input:not([type="checkbox"], [type="radio"]), textarea')].some((field) => field.value.trim() === ''))
    .map((el) => line(el.querySelector('.form__label')?.firstChild?.textContent));
  return { questions, open: questions.filter((one) => one.open).length, ...(empty.length ? { empty } : {}), ...(send ? { send: { name: callName(send), ready: !send.disabled } } : {}) };
}

const sendOf = (card: HTMLElement) => [...card.querySelectorAll<HTMLButtonElement>(SENDS)].find((el) => usable(el, true));

/** What is picked on the card in front, for one with something to pick. */
export function cardStands(): CardStands | null {
  const card = cardNow();
  const stands = card && standsOf(card);
  return stands && stands.questions.length > 0 ? stands : null;
}

/** By its number, or by words of it. */
function questionCalled(all: Asked[], which: string): Asked[] {
  const number = /^\d+$/.exec(which.trim())?.[0] ?? numberIn(which);
  if (number !== null) return all.slice(Number(number) - 1, Number(number));
  const wanted = plain(which);
  const same = all.filter((one) => plain(one.title) === wanted);
  return same.length > 0 ? same : all.filter((one) => plain(one.el.querySelector('.ask-question__head')?.textContent ?? one.title).includes(wanted));
}

async function cardCalled(which: string): Promise<HTMLElement | null> {
  if (which && !await bringForward(which)) return null;
  return cardNow();
}

/** One choice of one question. A pick of a question that takes only one replaces the one before it. */
export async function pick({ choice, question, card: which, off }: { choice: string; question: string; card: string; off: boolean }): Promise<Picked> {
  const card = await cardCalled(which);
  if (!card) return { outcome: 'no-card' };
  const all = askedOn(card);
  const among = question ? questionCalled(all, question) : all;
  const isAnswer = () => called([...card.querySelectorAll<HTMLElement>('button, .cv-confirm-form input[type="checkbox"]')], onPage, choice, '').length > 0;
  if (among.length === 0) return { outcome: isAnswer() ? 'answers' : 'no-question', stands: standsOf(card) };
  const found = among.flatMap((asked) => {
    const inputs: (HTMLInputElement | HTMLOptionElement)[] = asked.select ? optionsOf(asked.select) : asked.inputs;
    const nameOf = (one: HTMLInputElement | HTMLOptionElement) => (one instanceof HTMLInputElement ? callName(one) : line(one.textContent));
    // What is said beyond a choice's name may turn it round, as in "not that one", so more than the name is no match.
    return called(inputs, (one) => ({ name: nameOf(one), around: '' }), choice, '').map((one) => ({ asked, one, name: nameOf(one) }));
  });
  if (found.length === 0) return { outcome: isAnswer() ? 'answers' : 'no-choice', stands: standsOf(card) };
  if (found.length > 1) return { outcome: 'several', stands: standsOf(card), found: found.map(({ asked, name }) => ({ question: all.indexOf(asked) + 1, choice: name })) };
  const [{ asked, one }] = found;
  withdraw();
  at = { card, question: asked.el, when: performance.now() };
  const isOn = () => (one instanceof HTMLInputElement ? one.checked : one.selected);
  const was = isOn();
  if (was === off) {
    if (one instanceof HTMLInputElement) hold(one, off);
    else choose(asked.select!, off ? '' : one.value);
    await drawn();
  }
  if (!card.isConnected || isOn() === off) return { outcome: 'stayed', ...(card.isConnected ? { stands: standsOf(card) } : {}) };
  const stands = standsOf(card);
  const send = sendOf(card);
  const isLast = stands.open === 0 && !stands.empty && !off && !!send && !send.disabled;
  (one instanceof HTMLInputElement ? one.closest('label') ?? one : asked.select!).scrollIntoView?.({ block: 'nearest', behavior: 'instant' });
  if (isLast) markOnly(send);
  return { outcome: was === off ? 'ok' : 'there', stands, sendMarked: isLast };
}

function choose(select: HTMLSelectElement, value: string): void {
  Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value')?.set?.call(select, value);
  select.dispatchEvent(new Event('change', { bubbles: true }));
}

/** Brings a question of the card into view. `which`: next, previous, or as in {@link pick}. */
export async function showQuestion(which: string, card: string): Promise<{ outcome: 'ok' | 'no-card' | 'no-question' | 'at-end'; question?: CardQuestion; stands?: CardStands }> {
  const on = await cardCalled(card);
  if (!on) return { outcome: 'no-card' };
  const all = askedOn(on);
  if (all.length === 0) return { outcome: 'no-question' };
  const step = which === 'next' ? 1 : which === 'previous' ? -1 : 0;
  const stood = at?.card === on ? all.findIndex((one) => one.el === at!.question) : -1;
  // Nothing was shown or picked yet, so the first is the one they are at.
  const to = step === 0 ? questionCalled(all, which)[0] : all[Math.max(stood, 0) + step];
  if (!to) return { outcome: step === 0 ? 'no-question' : 'at-end', stands: standsOf(on) };
  at = { card: on, question: to.el, when: performance.now() };
  to.el.scrollIntoView?.({ block: 'start', behavior: 'instant' });
  const stands = standsOf(on);
  return { outcome: 'ok', question: stands.questions[all.indexOf(to)], stands };
}

/** Null when no card stands there that scrolls. `lately`: only one that they picked on or had a button marked on just now. */
export function scrollCard(to: ScrollTo, lately = false): 'ok' | 'at-end' | null {
  const last = at && at.card.isConnected && performance.now() - at.when < AT_IT_MS ? at.card : markedIn(CARD);
  const card = lately ? last : last ?? cardNow();
  if (!card) return null;
  const box = card.closest<HTMLElement>('.waiting__body') ?? largestScroller([card]);
  if (!box || box.scrollHeight <= box.clientHeight + 1) return null;
  return scrollBox(box, to) ? 'ok' : 'at-end';
}

