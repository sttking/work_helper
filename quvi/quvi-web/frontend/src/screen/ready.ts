import { t } from '../i18n';
import { buttonsIn, markButton, unmarkButton } from '../host/pageButtons';
import { bringForward, cardsBehind, drawnWithPage, numberIn } from './cards';
import { canvasShown } from './canvas';
import { resultPages, type ResultPage } from './results';
import { nameOf, outside, pressable, refOf, roots, usable, elementOf } from './hands';
import { buttonsOf, isWindowRef, markIn, unmarkWindow, windowsNow, type WindowButton } from './windows';

// A button only the person may press, made ready for them: brought into view and marked, and where that is safe given the keyboard's focus,
// so that their Enter presses it. Nothing here presses it on its own. The mark only shows, so it stands whatever the person does meanwhile.
// Focus on such a button is dangerous, since any Enter presses it, so it lasts only while the button is the one that was meant and the
// person does nothing else, and an Enter that was not meant for it is taken away.

export interface ReadyButton { ref: string; name: string; about?: string; answers?: 'approve' | 'reject' | 'choice'; disabled?: true; inDesktopWindow?: true; inCardPage?: true; inResult?: true; inCanvas?: true; behind?: true }
export type Ready =
  | { outcome: 'ok'; button: ReadyButton }
  /** It is marked and the keyboard is elsewhere: it stands in a `window` of the desktop app or on a `page` that a server drew, inside the card, as a result or in the Canvas, `typing`, the page is `behind` another window, it did not take the focus (`stayed`), or
   *  `cards` wait too and nobody said which is meant. */
  | { outcome: 'marked'; button: ReadyButton; why: 'window' | 'page' | 'typing' | 'behind' | 'stayed' | 'others'; cards?: string[] }
  /** `ref`: what may be pressed without the person. */
  | { outcome: 'pressable'; ref: string }
  /** `other-words`: one is called so, but what it stands in has not the words of `about`. */
  | { outcome: 'several' | 'none' | 'other-words'; buttons: ReadyButton[]; cards?: string[]; desktopWindows?: string[]; desktopWindowsUnknown?: true }
  /** `window-behind`: its window waits behind another one of the desktop app. */
  | { outcome: 'disabled' | 'window-behind' | 'window-gone'; button: ReadyButton };

/** A choice of a card. Marked here for the person's own press; `pick.ts` picks it for them. */
const CHOICE = '.ask-question__input, .choice-list__input';
/** The words that stand on a choice as its name, without the line that explains it. */
const TITLE = '.ask-question__label, .choice-list__title';
/** A yes or no of a card: what it lets happen, nobody here can tell, so ticking it is the person's press. */
const TICK = '.cv-confirm-form input[type="checkbox"]';
const BUTTONS = `button, [role="button"], a.button, input[type="submit"], input[type="button"], ${CHOICE}, ${TICK}`;
const SCOPES = '.waiting__card, .cv-confirm, [role="dialog"], [role="alertdialog"], form, tr, li, article';
const MAX_BUTTONS = 30;
const MAX_ABOUT = 160;
/** A key pressed in a field this short a time ago: the next one may be an Enter. */
const TYPING_MS = 1_500;
/** An Enter this soon was on its way before the focus came. */
const TOO_SOON_MS = 500;
const LASTS_MS = 60_000;

const plain = (text: string) => text.normalize('NFC').toLowerCase().replace(/\s+/g, '');
/** As it is heard: "fix and push" is called so on no button that says "Fix & Push". */
const heard = (text: string) => plain(text.replace(/&/g, ' and ')).replace(/[^\p{L}\p{N}]+/gu, '');
const oneLine = (text: string | null | undefined) => {
  const line = (text ?? '').replace(/\s+/g, ' ').trim();
  return line.length > MAX_ABOUT ? `${line.slice(0, MAX_ABOUT)}…` : line;
};

const isChoice = (el: Element) => el.matches(CHOICE);
const scopeOf = (el: Element) => el.closest(isChoice(el) ? '.ask-question__item, [role="radiogroup"], [role="group"]' : SCOPES);
export const callName = (el: HTMLElement) => oneLine((isChoice(el) ? el.closest('label') : el)?.querySelector(TITLE)?.textContent) || (isChoice(el) ? '' : nameOf(el));

/** What the button belongs to: what a card asks, else the heading of its dialog or the first words of its row. */
function aboutOf(el: Element): string {
  const scope = scopeOf(el);
  if (!scope) return '';
  if (isChoice(el)) return oneLine(scope.querySelector('.ask-question__text')?.textContent) || oneLine(scope.getAttribute('aria-label'));
  const asked = ['.cv-confirm-lead', '.cv-confirm-to', '.call-lines li', '.change-table__stored code'].map((part) => scope.querySelector(part)).find(Boolean);
  const named = asked ?? scope.querySelector('h1, h2, h3, h4, legend, [role="heading"], .waiting__about, td, a');
  return oneLine(scope.getAttribute('aria-label')) || oneLine(named === el ? '' : named?.textContent);
}

function toldOf(el: HTMLElement): ReadyButton {
  const about = aboutOf(el);
  const answers = isChoice(el) ? 'choice' : el.dataset.answers === 'approve' || el.dataset.answers === 'reject' ? el.dataset.answers : undefined;
  return { ref: refOf(el), name: callName(el), ...(about ? { about } : {}), ...(answers ? { answers } : {}), ...((el as HTMLButtonElement).disabled ? { disabled: true } : {}) };
}

function buttons(): HTMLElement[] {
  return roots().flatMap((root) => [...root.querySelectorAll<HTMLElement>(BUTTONS)]).filter((el) => usable(el, true) && callName(el) !== '');
}

/** A button is asked for as "the approve button", whatever the model was told to leave out. */
function withoutKind(name: string): string {
  const kind = t('voice.ready.button').split(',').map(plain).find((word) => name.endsWith(word) && name !== word);
  return kind ? name.slice(0, -kind.length) : name;
}

const isCalled = (words: string, key: 'voice.ready.approve' | 'voice.ready.reject') => words === key.slice(key.lastIndexOf('.') + 1) || t(key).split(',').map(plain).includes(words);

export interface Callable { name: string; around: string; answers?: string; isChoice?: boolean }

/** The name of the work stands on the card around the buttons' own box. */
export const onPage = (el: HTMLElement): Callable => ({ name: callName(el), around: (el.closest('.waiting__card') ?? scopeOf(el))?.textContent ?? '', answers: el.dataset.answers, isChoice: isChoice(el) });
const inWindow = (button: WindowButton): Callable => ({ name: button.name, around: button.words, answers: button.answers });

/** Those that are called `name`, of those that stand with the words of `about`. */
export function called<T>(all: T[], as: (one: T) => Callable, name: string, about: string): T[] {
  const asWritten = calledBy(plain, all, as, name, about);
  return asWritten.length > 0 || heard(name) === '' ? asWritten : calledBy(heard, all, as, name, about);
}

function calledBy<T>(read: (text: string) => string, all: T[], as: (one: T) => Callable, name: string, about: string): T[] {
  const [whole, of] = [read(name), plain(about)];
  const known = all.map((one) => ({ one, ...as(one) })).map((one) => ({ ...one, name: read(one.name) }));
  // A button may have the word in its own name.
  const wanted = known.some((one) => one.name === whole) ? whole : withoutKind(whole);
  const there = of ? known.filter((one) => plain(one.around).includes(of)) : known;
  const answers = isCalled(wanted, 'voice.ready.approve') ? 'approve' : isCalled(wanted, 'voice.ready.reject') ? 'reject' : null;
  const same = there.filter((one) => one.name === wanted || (answers !== null && one.answers === answers));
  if (same.length > 0 || wanted === '') return same.map(({ one }) => one);
  const part = there.filter((one) => one.name.includes(wanted));
  // Of a tile people say more than stands on it as readily as less.
  return (part.length > 0 ? part : there.filter((one) => one.isChoice && one.name !== '' && wanted.includes(one.name))).map(({ one }) => one);
}

const toldOfWindow = ({ words: _, ...button }: WindowButton): ReadyButton => button;

async function markWindow(button: WindowButton): Promise<Ready> {
  const did = await markIn(button.ref);
  const told = toldOfWindow(button);
  if (did === 'marked') return { outcome: 'marked', button: told, why: 'window' };
  if (did === 'disabled') return { outcome: 'disabled', button: told };
  return { outcome: did === 'behind' ? 'window-behind' : 'window-gone', button: told };
}

const PAGE_REF = /^page:\d+(\.\d+)?$/;
const GIVEN_REF = /^(i\d+|page:\d+(\.\d+)?)$/;
/** A page inside a card that was just brought to the front takes so long to come up. */
const PAGE_UP_MS = 2_000;
const PAGE_AGAIN_MS = 150;
let markedPage: HTMLIFrameElement | null = null;

export function unmarkPage(): void {
  if (markedPage) unmarkButton(markedPage);
  markedPage = null;
}

type PageButton = ReadyButton & { no: number; frame: HTMLIFrameElement; words: string };

/** On the page inside the card that is drawn, on those that show a result, and on the one in the Canvas. */
async function pageButtons(): Promise<PageButton[]> {
  const canvas = canvasShown();
  const [onCard, onResults, onCanvas] = await Promise.all([cardPageButtons(), Promise.all(resultPages().seen.map((page) => buttonsOn(page, { inResult: true }))),
    canvas && 'frame' in canvas ? buttonsOn(canvas, { inCanvas: true }) : []]);
  return [...onCard, ...onResults.flat(), ...onCanvas];
}

const frameNos = new WeakMap<HTMLIFrameElement, number>();
let frameCount = 0;

async function buttonsOn({ name: about, frame }: ResultPage, where: Pick<ReadyButton, 'inResult' | 'inCanvas'>): Promise<PageButton[]> {
  const page = frameNos.get(frame) ?? ++frameCount;
  frameNos.set(frame, page);
  return (await buttonsIn(frame) ?? []).map(({ no, name, disabled }) => ({ ref: `page:${page}.${no}`, name, about, ...where, ...(disabled ? { disabled: true } : {}), no, frame, words: about }));
}

async function cardPageButtons(): Promise<PageButton[]> {
  const card = drawnWithPage();
  if (!card) return [];
  for (const until = performance.now() + PAGE_UP_MS; ;) {
    const frame = card.page();
    const found = await buttonsIn(frame);
    if (frame && found) {
      return found.map(({ no, name, disabled }) => ({ ref: `page:${no}`, name, about: card.about, inCardPage: true, ...(disabled ? { disabled: true } : {}), no, frame, words: `${card.no ?? ''} ${card.about} ${JSON.stringify(card.says)}` }));
    }
    if (performance.now() > until) return [];
    await new Promise((resolve) => { setTimeout(resolve, PAGE_AGAIN_MS); });
  }
}
const inPage = (button: PageButton): Callable => ({ name: button.name, around: button.words });
const toldOfPage = ({ no: _no, frame: _frame, words: _words, ...button }: PageButton): ReadyButton => button;

async function markPage(button: PageButton): Promise<Ready> {
  const did = await markButton(button.frame, button.no);
  const told = toldOfPage(button);
  if (!did) return { outcome: 'none', buttons: [] };
  markedPage = button.frame;
  return did.disabled ? { outcome: 'disabled', button: told } : { outcome: 'marked', button: told, why: 'page' };
}

/** @param ref one that an earlier answer gave; it stands over the words */
export async function makeReady(asked: { name: string; about: string; ref: string }): Promise<Ready> {
  const { about } = asked;
  // A model puts `approve` there too: what no tool gives as a ref is a name.
  const ref = GIVEN_REF.test(asked.ref) || isWindowRef(asked.ref) ? asked.ref : '';
  const name = asked.name || (ref ? '' : asked.ref);
  withdraw();
  unmarkWindow();
  unmarkPage();
  if (PAGE_REF.test(ref)) {
    const all = await pageButtons();
    const one = all.find((button) => button.ref === ref);
    return one ? markPage(one) : { outcome: 'none', buttons: all.map(toldOfPage) };
  }
  const { windows, unread, where } = await windowsNow();
  const appButtons = buttonsOf(windows);
  if (isWindowRef(ref)) {
    const one = appButtons.find((button) => button.ref === ref);
    return one ? markWindow(one) : { outcome: 'none', buttons: appButtons.map(toldOfWindow), ...(where === 'silent' ? { desktopWindowsUnknown: true as const } : {}) };
  }
  const meant = ref ? elementOf(ref) : undefined;
  let found = ref ? buttons().filter((el) => el === meant) : called(buttons(), onPage, name, about);
  // A number is a card's; in a window it would be found in a port or a server's name.
  const inApp = ref || numberIn(about) !== null ? [] : called(appButtons, inWindow, name, about);
  const seen = inApp.filter((button) => !button.behind);
  if (found.length === 0 && (seen.length === 1 || inApp.length === 1)) return markWindow(seen[0] ?? inApp[0]);
  if (seen.length > 0 || (found.length === 0 && inApp.length > 1)) {
    return { outcome: 'several', buttons: [...(seen.length > 0 ? seen : inApp).map(toldOfWindow), ...found.map(toldOf)].slice(0, MAX_BUTTONS) };
  }
  // The card they mean may wait behind the one that is drawn, or be folded away. A number says which card, not what stands on it.
  if (!ref && (found.length === 0 || numberIn(about) !== null)) {
    const card = await bringForward(about);
    const inIt = card ? called(buttons(), onPage, name, '').filter((el) => el.closest('.waiting__card')) : [];
    if (inIt.length > 0) found = inIt;
  }
  const onIt = ref ? [] : await pageButtons();
  const there = called(onIt, inPage, name, about);
  const isWhole = (called: string) => heard(called) === withoutKind(heard(name));
  // The one of the card is meant before one of the page inside it, unless only the page's has the whole name.
  if (there.length > 0 && !found.some((el) => isWhole(callName(el)) || el.dataset.answers !== undefined)) {
    if (found.length === 0 && there.length === 1) return markPage(there[0]);
    return { outcome: 'several', buttons: [...there.map(toldOfPage), ...found.map(toldOf)].slice(0, MAX_BUTTONS) };
  }
  const all = buttons();
  const byName = !ref && about && found.length === 0 ? called(all, onPage, name, '') : [];
  if (byName.length === 1 && !pressable(byName[0])) return { outcome: 'other-words', buttons: byName.map(toldOf) };
  const byNameThere = about && found.length === 0 && byName.length === 0 ? called(onIt, inPage, name, '') : [];
  if (byNameThere.length === 1) return { outcome: 'other-words', buttons: byNameThere.map(toldOfPage) };
  if (found.length !== 1) {
    const onCard = (el: HTMLElement) => Number(el.closest('.waiting__card, [role="dialog"], [role="alertdialog"]') !== null);
    // A long conversation has more buttons than are told: those that ask the person something come first.
    const some = (found.length ? found : all).filter((el) => !pressable(el)).sort((a, b) => onCard(b) - onCard(a)).slice(0, MAX_BUTTONS).map(toldOf);
    return { outcome: found.length === 0 ? 'none' : 'several', buttons: found.length ? some : [...appButtons.map(toldOfWindow), ...onIt.map(toldOfPage), ...some].slice(0, MAX_BUTTONS),
      ...(unread.length ? { desktopWindows: unread } : {}), ...(where === 'silent' ? { desktopWindowsUnknown: true as const } : {}) };
  }
  const [el] = found;
  if (pressable(el)) return { outcome: 'pressable', ref: refOf(el) };
  const button = toldOf(el);
  (el.closest('label') ?? el).scrollIntoView?.({ block: 'center', behavior: 'instant' });
  if (button.disabled) {
    arm(el, null, false);
    return { outcome: 'disabled', button };
  }
  // Of several cards that wait one is drawn, and it need not be the one they mean.
  const others = !ref && !about && el.closest('[data-cards]') ? cardsBehind() : [];
  // Focus given to a page behind another window is there when they come back, without them having seen it move.
  const why = !document.hasFocus() ? 'behind' : typingNow() ? 'typing' : others.length > 0 ? 'others' : null;
  if (why) {
    arm(el, null, false);
    return { outcome: 'marked', button, why, ...(others.length > 0 ? { cards: others } : {}) };
  }
  const back = document.activeElement;
  el.focus({ preventScroll: true });
  const took = document.activeElement === el && outside(el.closest('label') ?? el) === 0;
  if (!took) el.blur();
  arm(el, took && isText(back) ? back : null, took);
  return took ? { outcome: 'ok', button } : { outcome: 'marked', button, why: 'stayed' };
}

/** `focused`: their Enter presses it. */
interface Armed { el: HTMLElement; focused: boolean; back: HTMLElement | null; at: number; was: string; on: string; end: () => void }
let armed: Armed | null = null;
let composing = false;
let typedAt = -Infinity;
/** The Enter that pressed is still down: held, it must press nothing that takes the place of the button either. */
let enterHeld = false;

const isText = (el: EventTarget | null): el is HTMLElement => el instanceof HTMLElement
  && (el instanceof HTMLTextAreaElement || el.isContentEditable || (el instanceof HTMLInputElement && !['button', 'submit', 'checkbox', 'radio', 'range', 'reset', 'image'].includes(el.type)));

/** What is typed in a frame, such as an app or a page of the Canvas, never reaches this page: with the keyboard there, they may be writing. */
const typingNow = () => composing || document.activeElement instanceof HTMLIFrameElement
  || (isText(document.activeElement) && performance.now() - typedAt < TYPING_MS);

/** What the mark is on: while these are the same it shows the button that was meant. */
const markedOn = (el: HTMLElement) => JSON.stringify([el.isConnected && usable(el, true), callName(el), aboutOf(el)]);

/** Everything the press would be about: the button, and the words and values of the card it stands in. */
function standing(el: HTMLElement): string {
  const scope = scopeOf(el) ?? el;
  const values = [...scope.querySelectorAll<HTMLInputElement>('input, textarea, select')].map((field) => (field.type === 'checkbox' || field.type === 'radio' ? String(field.checked) : field.value));
  return JSON.stringify([el.isConnected && usable(el), callName(el), scope.textContent, values]);
}

function arm(el: HTMLElement, back: HTMLElement | null, focused: boolean): void {
  el.setAttribute('data-ready', '');
  const check = () => {
    if (armed?.el !== el) return;
    if (markedOn(el) !== armed.on) withdraw();
    else if (armed.focused && standing(el) !== armed.was) loosen();
  };
  const watch = new MutationObserver(check);
  watch.observe(document.body, { subtree: true, childList: true, characterData: true, attributes: true, attributeFilter: ['disabled', 'hidden', 'inert', 'aria-hidden', 'aria-label', 'aria-modal'] });
  const left = () => { if (armed?.el === el) loosen(); };
  el.addEventListener('blur', left);
  window.addEventListener('blur', left);
  const timer = setTimeout(() => { if (armed?.el === el) withdraw(); }, LASTS_MS);
  armed = { el, focused, back, at: performance.now(), was: standing(el), on: markedOn(el), end: () => {
    watch.disconnect();
    clearTimeout(timer);
    el.removeEventListener('blur', left);
    window.removeEventListener('blur', left);
  } };
}

/** The mark alone, without the keyboard: on the button that sends what was just picked for them. */
export function markOnly(el: HTMLElement): void {
  withdraw();
  unmarkPage();
  arm(el, null, false);
  // After the mark, whose ring needs room of its own.
  el.scrollIntoView?.({ block: 'nearest', behavior: 'instant' });
}

/** What `within` names around the button that is marked now. */
export const markedIn = (within: string) => armed?.el.closest<HTMLElement>(within) ?? null;

/** They turned to something else: no Enter presses it any more, and the mark goes on showing where it is. */
function loosen(): HTMLElement | null {
  if (!armed?.focused) return null;
  const { el, back } = armed;
  armed.focused = false;
  if (document.activeElement === el) el.blur();
  return back;
}

/** Takes the mark and the focus away; they go to no other button. */
export function withdraw(): HTMLElement | null {
  const was = armed;
  if (!was) return null;
  armed = null;
  was.end();
  was.el.removeAttribute('data-ready');
  if (document.activeElement === was.el) was.el.blur();
  return was.back;
}

const PASSES = new Set(['Tab', 'Shift', 'Control', 'Alt', 'Meta', 'CapsLock', 'HangulMode', 'HanjaMode', 'ArrowUp', 'ArrowDown', 'PageUp', 'PageDown', 'Home', 'End']);

/** Whether the person's own hand made it; a test has no such hand. */
export const hand = { made: (e: Event) => e.isTrusted };

const take = (e: Event) => {
  e.preventDefault();
  e.stopImmediatePropagation();
};

function onKey(e: KeyboardEvent): void {
  if (e.key === 'Enter' && enterHeld) {
    if (e.repeat) take(e);
    else enterHeld = false;
  }
  if (!armed?.focused || e.defaultPrevented) {
    if (isText(e.target)) typedAt = performance.now();
    return;
  }
  const composes = e.isComposing || e.keyCode === 229;
  if (e.key === 'Enter' && !composes) {
    const isMeant = hand.made(e) && !e.repeat && !e.ctrlKey && !e.altKey && !e.metaKey && !e.shiftKey
      && e.target === armed.el && performance.now() - armed.at >= TOO_SOON_MS;
    if (!isMeant) take(e);
    else if (standing(armed.el) !== armed.was) {
      take(e);
      loosen();
    } else {
      enterHeld = true;
      if (armed.el instanceof HTMLInputElement) {
        // A radio button or a tick takes no Enter of its own.
        const { el } = armed;
        take(e);
        withdraw();
        el.click();
      }
    }
    return;
  }
  if (PASSES.has(e.key) || /^F\d+$/.test(e.key) || ((e.ctrlKey || e.metaKey || e.altKey) && !composes)) return;
  if (e.key === 'Enter') {
    take(e);
    withdraw();
    return;
  }
  // They go on writing: the field they were in takes the key.
  if (e.key === 'Escape') {
    withdraw();
    return;
  }
  const back = loosen();
  if (back?.isConnected) {
    typedAt = performance.now();
    back.focus();
  } else if (e.key === ' ') take(e);
}

function onKeyUp(e: KeyboardEvent): void {
  if (e.key !== 'Enter' || !enterHeld) return;
  enterHeld = false;
  withdraw();
}

/** No press made by a program counts as the person's. */
function onClick(e: MouseEvent): void {
  if (armed && !hand.made(e) && e.target instanceof Node && armed.el.contains(e.target)) take(e);
}

/** Once, as the page starts: ahead of what a dialog that opens later listens to. */
export function watchKeys(): void {
  window.addEventListener('keydown', onKey, true);
  window.addEventListener('keyup', onKeyUp, true);
  window.addEventListener('click', onClick, true);
  window.addEventListener('blur', () => { enterHeld = false; });
  window.addEventListener('compositionstart', () => { composing = true; }, true);
  window.addEventListener('compositionend', () => { composing = false; typedAt = performance.now(); }, true);
}
