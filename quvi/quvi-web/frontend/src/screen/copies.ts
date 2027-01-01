import { useEffect, useRef } from 'react';
import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import { copyText } from '../session/chat/copy';

// Copying on the person's words: only what they could copy here by hand. A bubble gives the text its own menu copies; a table and code of an
// answer are taken as they are drawn, so what is masked stays masked. What is shown once (`data-find="off"`) is left to their own press.

/** `message`: whoever said it. `address`: of the screen that stands. */
export const COPIED = ['answer', 'question', 'message', 'table', 'code', 'selection', 'address'] as const;
export type Copied = (typeof COPIED)[number];

const texts = new WeakMap<Element, string>();
/** `words`: what is answered when it is picked, where that is not the text the menu copies: an answer may stand in several bubbles. */
export interface Answers { run: () => void; words?: string }
const answers = new WeakMap<Element, () => Answers | undefined>();

/** What the bubble's own menu does: it copies `text`, unless that is empty, and `answer` picks it to be answered. */
export function useCopies(text: string, answer?: Answers): (el: HTMLElement | null) => void {
  const bubble = useRef<HTMLElement | null>(null);
  const now = useRef(text);
  now.current = text;
  const run = useRef(answer);
  run.current = answer;
  const answered = answer !== undefined;
  useEffect(() => { if (bubble.current) texts.set(bubble.current, text); }, [text]);
  useEffect(() => { if (bubble.current) mayAnswer(bubble.current, answered, run); }, [answered]);
  return useRef((el: HTMLElement | null) => {
    bubble.current = el;
    if (!el) return;
    texts.set(el, now.current);
    mayAnswer(el, run.current !== undefined, run);
  }).current;
}

function mayAnswer(el: Element, may: boolean, run: { current: Answers | undefined }): void {
  if (may) answers.set(el, () => run.current);
  else answers.delete(el);
}

const BUBBLE = '.bubble-touch';
const MINE = '.message-user-bubble, .message-user';
/** Off for finding too, but no secret: the line that a folded talk with the voice stands under. */
const SHOWN_ONCE = '[data-find="off"]:not(.voice-talk__fold-text)';

const plain = (text: string) => text.normalize('NFC').toLowerCase().replace(/\s+/g, '');

/** What stood before the words that ask for it, when they were written in the conversation on the screen. */
function beforeAsked(all: Element[], asked: boolean): Element[] {
  if (!asked) return all;
  const row = [...document.querySelectorAll('.chat-message-area [data-row]')].filter((one) => one.querySelector('.message-user')).at(-1);
  return row ? all.filter((el) => (row.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_PRECEDING) !== 0) : all;
}

/** For a sheet: a cell each, a line a row. */
const tableText = (table: HTMLTableElement) => [...table.rows].map((row) => [...row.cells].map((cell) => (cell.textContent ?? '').replace(/\s+/g, ' ').trim()).join('\t')).join('\n');

const inSight = (el: Element) => {
  const { top, bottom, height } = el.getBoundingClientRect();
  return height > 0 && bottom > 0 && top < window.innerHeight;
};

function standing(what: Copied, asked: boolean): { el: Element; text: string }[] {
  const at = (selector: string, textOf: (el: Element) => string, keep: (el: Element) => boolean = () => true) =>
    beforeAsked([...document.querySelectorAll(selector)], asked).filter((el) => keep(el) && !el.closest(SHOWN_ONCE)).map((el) => ({ el, text: textOf(el) })).filter(({ text }) => text !== '');
  const said = (el: Element) => texts.get(el) ?? '';
  const mine = (el: Element) => el.closest(MINE) !== null;
  switch (what) {
    case 'answer': return at(BUBBLE, said, (el) => !mine(el));
    case 'question': return at(BUBBLE, said, mine);
    case 'message': return at(BUBBLE, said);
    case 'table': return at(`${BUBBLE} .message-markdown table`, (el) => tableText(el as HTMLTableElement));
    case 'code': return at(`${BUBBLE} .message-codeblock pre`, (el) => (el.textContent ?? '').replace(/\n$/, ''));
    default: return [];
  }
}

/** The words the person has selected; empty when they reach into what is shown once. */
export function selected(): string {
  const selection = window.getSelection();
  if (!selection?.rangeCount) return '';
  const range = selection.getRangeAt(0);
  if ([...document.querySelectorAll(SHOWN_ONCE)].some((el) => range.intersectsNode(el))) return '';
  return selection.toString();
}

/** `length` in letters, `line` its beginning. */
export interface CopyTold { what: Copied; length: number; line: string }
export type CopyDid =
  | { kind: 'ok'; copied: CopyTold }
  /** The browser lets it on their press alone: `CopyPress` stands on the screen for that. */
  | { kind: 'press'; copied: CopyTold }
  | { kind: 'none' };

/** A browser that asks the person first answers late, or never. */
const WRITES_MS = 1_000;
const LINE = 80;

let waiting: { text: string; copied: CopyTold } | null = null;
const listeners = new Set<() => void>();
export const waitingCopy = () => waiting;
export function onWaitingCopy(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}
export function leaveCopy(): void {
  if (!waiting) return;
  waiting = null;
  listeners.forEach((l) => l());
}

/** Their own press. */
export async function pressCopy(): Promise<void> {
  if (!waiting) return;
  try {
    await copyText(waiting.text);
    leaveCopy();
    showAlert(t('chat.copied'));
  } catch {
    showAlert(t('chat.copyFailed'), 'error');
  }
}

export const ANSWERED = ['answer', 'question', 'message'] as const;
export type Answered = (typeof ANSWERED)[number];

/** Picks what is answered, as the bubble's own menu does. Nothing is sent. Parameters as for `copy`. Null: there is none. */
export function answerTo(what: Answered, words = '', asked = false): { what: Answered; line: string } | null {
  const mine = (el: Element) => el.closest(MINE) !== null;
  const said = (el: Element) => answers.get(el)?.()?.words ?? texts.get(el) ?? '';
  const all = beforeAsked([...document.querySelectorAll(BUBBLE)], asked)
    .filter((el) => answers.has(el) && !el.closest(SHOWN_ONCE) && (what === 'message' || mine(el) === (what === 'question')));
  const meant = words ? all.filter((el) => plain(said(el)).includes(plain(words))) : all;
  const el = meant.filter(inSight).at(-1) ?? meant.at(-1);
  if (!el) return null;
  const line = said(el).trim().split('\n')[0].slice(0, LINE);
  answers.get(el)?.()?.run();
  return { what, line };
}

/** @param words some that stand in it, when several are there; else the last one in sight, or the last of all
 *  @param asked by words written in the conversation on the screen */
export async function copy(what: Copied, words = '', asked = false): Promise<CopyDid> {
  leaveCopy();
  let text = '';
  if (what === 'selection') text = selected();
  else if (what === 'address') text = window.location.pathname === '/quvi-bot/secret-card' ? '' : window.location.href;
  else {
    const all = standing(what, asked);
    const meant = words ? all.filter((one) => plain(one.text).includes(plain(words))) : all;
    text = (meant.filter(({ el }) => inSight(el)).at(-1) ?? meant.at(-1))?.text ?? '';
  }
  if (text.trim() === '') return { kind: 'none' };
  const copied = { what, length: [...text].length, line: text.trim().split('\n')[0].slice(0, LINE) };
  const written = copyText(text).then(() => true, () => false);
  if (await Promise.race([written, new Promise<false>((resolve) => { setTimeout(() => resolve(false), WRITES_MS); })])) {
    showAlert(t('chat.copied'));
    return { kind: 'ok', copied };
  }
  const own = { text, copied };
  waiting = own;
  listeners.forEach((l) => l());
  // They may have allowed it after all.
  void written.then((ok) => { if (ok && waiting === own) leaveCopy(); });
  return { kind: 'press', copied };
}
