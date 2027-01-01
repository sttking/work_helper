import { lostOnLeaving } from '../desktop/unsent';
import { SCROLL_TO, type ScrollTo } from './canvas';
import { arrange, type FrameDid } from './frame';
import { isClosedToAgents } from './closed';
import { hold, leaveFor, type Went } from './places';
import { choicesOf } from './choices';
import { ANSWERED, answerTo, COPIED, copy, type Answered, type Copied, type CopyTold } from './copies';
import { download, DOWNLOADED, type Downloaded } from './downloads';
import { endFind, find, KINDS, step, type Found, type PlaceKind } from './find';
import { openWindow } from './newWindow';
import type { Pressed } from './press';
import { reload, RELOADS, type Reloads } from './reload';
import { isScreenPath } from '../shell/router';
import { fill } from '../voice/fields';
import { isSoundPart, soundByWords, type SoundDid, type SoundTold } from '../voice/soundByWords';
import { makeReady } from './ready';

// What somebody else than the person's own hand may do on the screen that stands: whatever only changes what is looked at. A link to
// another screen, a tab, a search and everything a screen marks so itself: `data-looks` on a control, `data-looks-in` on a row of
// filters. A list to pick from that is no `select` says it with `data-choices`. `data-looks="keeps"` says that nothing on the screen is replaced by it, so nothing can be lost. Every other button may write
// something, so it is neither told of nor pressed.

const ROOTS = 'main, .work-pane';
const HANDLES = ['a[href]', '[role="tab"]', '[data-looks]', '[data-choices]', 'summary', 'input[type="search"]',
  ...['select', 'input', 'button[aria-pressed]', 'a[aria-current]'].map((s) => `[data-looks-in] ${s}`)].join(',');
const MAX_ITEMS = 60;
const MAX_NAME = 100;
const MAX_OPTIONS = 40;
/** A screen that has not changed for this long is drawn. */
const STILL_MS = 300;
const MOST_MS = 4_000;
/** Lists wait for the end of typing before they ask the server. */
const TYPED_MS = 700;
const POINT_MS = 4_000;
/** Where the mouse was is what the person means by "this" for so long. */
const MEANT_MS = 20_000;

type Handle = HTMLElement;
type Kind = 'link' | 'tab' | 'press' | 'choose' | 'type';

export interface Item {
  ref: string;
  kind: Kind;
  name: string;
  about?: string;
  /** It is the one chosen among its like. */
  on?: true;
  /** What it unfolds stands open, or is folded away. */
  open?: boolean;
  /** The head of the column a table is sorted by, and which way. Pressed again, it goes the other way. */
  sorted?: 'ascending' | 'descending';
  /** `choose`: what it stands on, and what else there is. */
  value?: string;
  options?: string[];
}

export interface Shown {
  /** What the person sees now, from top to bottom. */
  items: Item[];
  /** So many more stand further up or down, outside what is seen. */
  above?: number;
  below?: number;
  /** What the mouse was on last. */
  pointed?: string;
}

const refs = new WeakMap<Element, string>();
const byRef = new Map<string, WeakRef<Handle>>();
/** Where a link led when it was told of. */
const ledTo = new Map<string, string>();
let count = 0;

export const elementOf = (ref: string): Handle | undefined => byRef.get(ref)?.deref();

export function refOf(el: Handle): string {
  const had = refs.get(el);
  if (had) return had;
  const ref = `i${++count}`;
  refs.set(el, ref);
  byRef.set(ref, new WeakRef(el));
  return ref;
}

const words = (text: string | null | undefined, max = MAX_NAME) => {
  const plain = (text ?? '').replace(/\s+/g, ' ').trim();
  return plain.length > max ? `${plain.slice(0, max)}…` : plain;
};

/** The dialog that holds the screen, else the screen. */
export function roots(): Element[] {
  const dialogs = document.querySelectorAll('[aria-modal="true"]');
  return dialogs.length ? [dialogs[dialogs.length - 1]] : [...document.querySelectorAll(ROOTS)].filter((el, _, all) => !all.some((o) => o !== el && o.contains(el)));
}

function screenOf(el: Handle): string | null {
  if (!(el instanceof HTMLAnchorElement) || el.matches('[data-looks]') || el.closest('[data-looks-in]')) return null;
  const url = new URL(el.href, window.location.href);
  return url.origin === window.location.origin && !el.target && !el.hasAttribute('download') && isScreenPath(url.pathname) && !url.pathname.startsWith('/quvi-bot/')
    ? `${url.pathname}${url.search}` : null;
}

function kindOf(el: Handle): Kind | null {
  if (el instanceof HTMLSelectElement || choicesOf(el)) return 'choose';
  if (el instanceof HTMLInputElement) {
    if (el.type === 'checkbox' || el.type === 'radio') return 'press';
    return ['search', 'text', 'date', 'number'].includes(el.type) ? 'type' : null;
  }
  if (el.getAttribute('role') === 'tab') return 'tab';
  if (el.matches('[data-looks], summary') || el.closest('[data-looks-in]')) return 'press';
  return screenOf(el) === null ? null : 'link';
}

export function usable(el: Handle, evenDisabled = false): boolean {
  if ((!evenDisabled && (el as HTMLButtonElement).disabled) || el.closest('[hidden], [inert], [aria-hidden="true"], .voice') || isClosedToAgents(el)) return false;
  return typeof el.checkVisibility !== 'function' || el.checkVisibility({ visibilityProperty: true });
}

/** How far the element stands outside what is seen: under 0 above it, over 0 below it, 0 in it. */
export function outside(el: Element): number {
  const at = el.getBoundingClientRect();
  const middle = at.top + at.height / 2;
  if (middle < 0) return -1;
  if (middle > window.innerHeight) return 1;
  for (let box = el.parentElement; box; box = box.parentElement) {
    if (box.scrollHeight <= box.clientHeight || !/auto|scroll/.test(getComputedStyle(box).overflowY)) continue;
    const seen = box.getBoundingClientRect();
    if (middle < seen.top) return -1;
    if (middle > seen.bottom) return 1;
  }
  return 0;
}

function handles(): Handle[] {
  return roots().flatMap((root) => [...root.querySelectorAll<Handle>(HANDLES)]).filter((el) => usable(el) && kindOf(el) !== null);
}

/** It only changes what is looked at, so it needs no press of the person. */
export const pressable = (el: Handle) => el.matches(HANDLES) && kindOf(el) !== null && !choicesOf(el);

export function nameOf(el: Handle): string {
  const labels = (el as HTMLInputElement).labels;
  return words(el.getAttribute('aria-label')) || words(labels?.[0]?.textContent) || (el instanceof HTMLSelectElement ? '' : words(el.textContent))
    || words((el as HTMLInputElement).placeholder) || words(el.title);
}

/** Undefined for what folds nothing. */
function openOf(el: Handle): boolean | undefined {
  if (el.matches('summary')) return (el.parentElement as HTMLDetailsElement).open;
  // A list or a menu that drops down closes by itself.
  return el.hasAttribute('aria-haspopup') || !el.matches('[data-looks]') || !el.hasAttribute('aria-expanded') ? undefined : el.getAttribute('aria-expanded') === 'true';
}

function itemOf(el: Handle): Item {
  const kind = kindOf(el)!;
  const about = (el.getAttribute('aria-describedby') ?? '').split(' ').filter(Boolean).map((id) => words(document.getElementById(id)?.textContent)).join(' ').trim();
  const on = el.getAttribute('aria-selected') === 'true' || el.getAttribute('aria-pressed') === 'true' || (el.getAttribute('aria-current') ?? 'false') !== 'false'
    || (el as HTMLInputElement).checked === true;
  const ref = refOf(el);
  const to = screenOf(el);
  if (to !== null) ledTo.set(ref, to);
  const choices = choicesOf(el);
  const sorted = el.closest('th')?.getAttribute('aria-sort');
  return {
    ref, kind, name: nameOf(el), ...(about ? { about } : {}), ...(on ? { on } : {}), ...(openOf(el) === undefined ? {} : { open: openOf(el) }),
    ...(sorted === 'ascending' || sorted === 'descending' ? { sorted } : {}),
    ...(el instanceof HTMLSelectElement ? {
      value: words(el.selectedOptions[0]?.textContent), options: [...el.options].slice(0, MAX_OPTIONS).map((o) => words(o.textContent)),
    } : {}),
    ...(choices ? { value: words(choices.filter(({ on: is }) => is).map(({ name }) => name).join(', ')), options: choices.slice(0, MAX_OPTIONS).map(({ name }) => words(name)) } : {}),
  };
}

let under: { el: Element; at: number } | null = null;

/** Once, as the page starts. */
export function watchPointer(): void {
  document.addEventListener('pointerover', (e) => {
    const el = e.target as Element | null;
    // The way to the voice's own logo points at nothing.
    if (e.pointerType === 'mouse' && el?.closest(ROOTS) && !el.closest('.voice')) under = { el, at: performance.now() };
  }, { capture: true, passive: true });
}

/** What the mouse is on may be a word in a row: the row's own handle is meant. */
function pointedAt(shown: Handle[]): Handle | undefined {
  if (!under || !under.el.isConnected || performance.now() - under.at > MEANT_MS) return undefined;
  for (let el: Element | null = under.el; el && !el.matches(ROOTS); el = el.parentElement) {
    const here = shown.filter((one) => el!.contains(one));
    if (here.length > 0) return here.length < 4 ? here[0] : undefined;
  }
  return undefined;
}

/** Names and states of what can be opened, picked or searched on this screen; never what somebody typed. */
export function shownNow(): Shown {
  const all = handles().map((el) => ({ el, out: outside(el) }));
  const seen = all.filter(({ out }) => out === 0).slice(0, MAX_ITEMS).map(({ el }) => el);
  const above = all.filter(({ out }) => out < 0).length;
  const below = all.length - seen.length - above;
  const pointed = pointedAt(seen);
  return { items: seen.map(itemOf), ...(above ? { above } : {}), ...(below ? { below } : {}), ...(pointed ? { pointed: refOf(pointed) } : {}) };
}

export const ACTIONS = ['press', 'choose', 'type', 'scroll', 'point', 'sound', 'arrange', 'reload', 'find', 'copy', 'reply', 'download', 'new_window'] as const;
export interface Act { action: string; ref?: string; value?: string }
/**
 * `reason` is for a program, `error` for a model. `asks`: the screen asks the person whether to lose something. `goes`: the page is loaded anew
 * once this is called, by whoever has told of it first.
 */
export type Did = { ok: true; downloaded?: Came; sound?: SoundTold; scrolled?: Scrolled; goes?: () => void; found?: Found; copied?: CopyTold; replying?: Replying } | { ok: false; reason: 'not-found'; error: string; found: Found } | { ok: false; reason: 'several-files' | 'no-file'; error: string; files: string[] } | { ok: false; reason: 'their-press'; wants: Pressed; enter: boolean } | { ok: false; reason: 'press'; copied: CopyTold; enter: boolean } | Exclude<SoundDid, { ok: true }> | { ok: false; reason: 'gone' | 'not-here' | 'held' | 'there' | 'stayed' | 'wrong-action' | 'no-such-option' | 'at-end' | 'might-lose' | 'bad-value' | 'no-server' | 'opened-tab' | 'on-its-way' | 'failed'; error: string } | { ok: false; reason: 'asks' };
/** The file the browser saves. `coming`: it is still on its way. */
export interface Came { name: string; coming?: true }
/** What was picked to be answered, `line` its beginning. */
export type Replying = NonNullable<ReturnType<typeof answerTo>>;
/** Which part of the screen was scrolled. */
export type Scrolled = 'conversation' | 'canvas' | 'screen';
type Refusal = Exclude<Extract<Did, { ok: false }>['reason'], 'asks' | 'not-found' | 'several-files' | 'no-file' | 'their-press' | 'press' | 'no-device' | 'several-devices' | 'no-choice'>;

const no = (reason: Refusal, error: string): Did => ({ ok: false, reason, error });

const ARRANGED: Record<Exclude<FrameDid, 'ok' | 'press'>, string> = {
  there: 'It stands so already and nothing changed. Say that.',
  stayed: 'It was tried, and the screen did not change. Say that it did not work.',
  held: 'A dialog is open on the screen. The person must answer or close it first.',
  'not-here': 'The screen they are on has no such part now: work_pane stands beside a conversation, canvas_size is of an open Canvas and not on a phone, app_view of an app, and an app that fills the window hides the sidebar.',
  'wrong-action': 'ref must be a part of the frame, and value one of the ways it can stand or other; for size bigger, smaller, normal or a percentage.',
  'at-end': 'It is as big or as small as it goes, and nothing changed. Say that; the browser\'s own zoom can go further.',
  failed: 'It could not be kept, so the screen stands as before. Say that it did not work.',
};

/** The thing that was told of. A list that is drawn anew has another element for a link, which is the same while it leads to the same screen. */
function standing(ref: string): Handle | undefined {
  const all = handles();
  const el = elementOf(ref);
  // Read again: it may have become another thing since it was told of.
  if (el?.isConnected) return all.find((one) => one === el);
  const to = ledTo.get(ref);
  return to === undefined ? undefined : all.find((one) => screenOf(one) === to);
}

let picking: Promise<unknown> = Promise.resolve();

/** @param asked by words written in the conversation on the screen */
export async function act(step: Act, asked = false): Promise<Did> {
  if (step.action !== 'choose') return work(step, asked);
  // One after the other: what is kept together is written whole, so the second of two at once would put the first back.
  const did = picking.then(() => work(step, asked));
  picking = did.catch(() => undefined);
  return did;
}

async function work({ action, ref = '', value = '' }: Act, asked: boolean): Promise<Did> {
  if (action === 'scroll') return scroll(value);
  if (action === 'sound') return isSoundPart(ref) ? soundByWords(ref, value) : no('wrong-action', 'ref must be volume, speaker or microphone.');
  if (action === 'arrange') {
    const did = await arrange(ref, value);
    if (did === 'press') return theirPress('full_screen');
    return did === 'ok' ? { ok: true } : no(did, ARRANGED[did]);
  }
  if (action === 'find') return finds(ref, value.trim(), asked);
  if (action === 'copy') return copies(ref || 'answer', value.trim(), asked);
  if (action === 'reply') return replies(ref || 'answer', value.trim(), asked);
  if (action === 'download') return downloads(ref || 'file', value.trim());
  if (action === 'new_window') return newWindow(ref);
  if (action === 'reload') return reloads(value || 'page');
  if (!(ACTIONS as readonly string[]).includes(action)) return no('wrong-action', 'There is no such action.');
  if (action === 'press' && ref === ALL) return foldAll(value);
  const el = standing(ref);
  if (!el) return no('gone', 'This does not stand on the screen any more, or is no item. See what does. The work pane, the sidebar and other parts of the frame are not pressed: use arrange with their name.');
  if (outside(el) !== 0) el.scrollIntoView?.({ block: 'center' });
  if (action === 'point') {
    point(el);
    return { ok: true };
  }
  const kind = kindOf(el);
  if (action === 'type') return kind === 'type' ? type(el as HTMLInputElement, value) : no('wrong-action', 'Nothing can be typed there.');
  if (action === 'choose') return kind === 'choose' ? choose(el, value) : no('wrong-action', 'This has no options to choose from. Press it.');
  if (kind === 'type' || kind === 'choose') return no('wrong-action', `This is not pressed: use ${kind}.`);
  const path = screenOf(el);
  const was = openOf(el);
  if (was !== undefined && (value === 'open' || value === 'closed') && was === (value === 'open')) return no('there', `It is ${value} already. Nothing changed.`);
  if (path === null && el.closest('[data-looks="keeps"], [data-looks-in], summary')) {
    el.click();
    await drawn();
    return was !== undefined && el.isConnected && openOf(el) === was ? no('stayed', 'It was pressed, and it stands as before.') : { ok: true };
  }
  // Inside a dialog its own tabs and filters may be used, and nothing leads out of it.
  if (path === null && el.closest('[aria-modal="true"]')) {
    if (lostOnLeaving()) return no('might-lose', 'Something typed in this dialog could be lost. Leave it to the person.');
    el.click();
    await drawn();
    return { ok: true };
  }
  const went: Went | null = path === null ? hold(() => el.click()) : leaveFor(path);
  if (went?.kind === 'asks') return { ok: false, reason: 'asks' };
  if (went?.kind === 'held') return no('held', 'A dialog is open on the screen. The person must answer or close it first.');
  if (went?.kind === 'there') return no('there', 'This leads to the screen they are on already. Nothing changed.');
  if (went?.kind === 'stayed') return no('stayed', 'It was pressed, and the same screen still stands.');
  await drawn();
  return { ok: true };
}

async function copies(what: string, words: string, asked: boolean): Promise<Did> {
  if (!(COPIED as readonly string[]).includes(what)) return no('wrong-action', `ref must be one of ${COPIED.join(', ')}.`);
  const did = await copy(what as Copied, words, asked);
  if (did.kind === 'ok') return { ok: true, copied: did.copied };
  if (did.kind === 'none') return no('not-here', words ? 'Nothing of that kind here has these words, so nothing was copied.' : 'There is nothing of that kind to copy on this screen. What an app or a Canvas page holds, and a key that is shown once, they copy themselves.');
  await drawn();
  const button = document.querySelector<HTMLElement>('[data-testid="copy-press"] button');
  const ready = button && await makeReady({ name: '', about: '', ref: refOf(button) });
  return { ok: false, reason: 'press', copied: did.copied, enter: ready?.outcome === 'ok' };
}

async function replies(what: string, words: string, asked: boolean): Promise<Did> {
  // The model of the voice puts the words of the message there at times.
  const named = (ANSWERED as readonly string[]).includes(what);
  if (document.querySelector('[aria-modal="true"]')) return no('held', 'A dialog is open on the screen. The person must answer or close it first.');
  const replying = named ? answerTo(what as Answered, words, asked) : answerTo('answer', words || what, asked) ?? answerTo('message', words || what, asked);
  if (!replying) return no('not-here', words || !named ? 'No message with these words can be answered here, so none was picked.' : 'There is no message here that can be answered, so none was picked.');
  await drawn();
  return { ok: true, replying };
}

async function downloads(what: string, words: string): Promise<Did> {
  if (!(DOWNLOADED as readonly string[]).includes(what)) return no('wrong-action', `ref must be one of ${DOWNLOADED.join(', ')}.`);
  if (document.querySelector('[aria-modal="true"]')) return no('held', 'A dialog is open on the screen. The person must answer or close it first.');
  const did = await download(what as Downloaded, words);
  switch (did.kind) {
    case 'ok': return { ok: true, downloaded: { name: did.name, ...(did.coming ? { coming: true } : {}) } };
    case 'asks': return no('held', 'The screen asks them something before it gives the file. Say that the file comes once they have answered there.');
    case 'opened': return no('opened-tab', 'This page does not save it here: its address was opened in a new tab, where it is downloaded. Whether that tab came is not known, for the browser may have held it back. Say so; if none opened, they press the download button of the data view.');
    case 'busy': return no('on-its-way', 'A file of the data view is still on its way and is saved by itself once it is there, so another was not asked for. Say that, not that it failed.');
    case 'several': return { ok: false, reason: 'several-files', error: 'More than one fits, so nothing was downloaded. Ask which, or give more of the name.', files: did.names };
    case 'none': return { ok: false, reason: 'no-file', error: what === 'data' ? 'No rows stand in the data view in such a format. A table of an answer is opened there first.'
      : 'No file of this name stands on this screen. What an app or a page of the Canvas makes itself is saved by its own button.', files: did.names };
    default: return no('failed', did.why ? `It could not be downloaded: ${did.why}` : 'It could not be downloaded, and the screen says why. The download button on the screen is theirs to press.');
  }
}

/** The bar with the button for it stands: their Enter presses it, where they write nothing. */
async function theirPress(wants: Pressed): Promise<Did> {
  await drawn();
  const button = document.querySelector<HTMLElement>('[data-testid="press-bar"] button');
  const ready = button && await makeReady({ name: '', about: '', ref: refOf(button) });
  return { ok: false, reason: 'their-press', wants, enter: ready?.outcome === 'ok' };
}

async function newWindow(ref: string): Promise<Did> {
  if (document.querySelector('[aria-modal="true"]')) return no('held', 'A dialog is open on the screen. The person must answer or close it first.');
  const el = ref ? standing(ref) : undefined;
  if (ref && !el) return no('gone', 'This does not stand on the screen any more, or is no item. See what does.');
  const to = el ? screenOf(el) : window.location.href;
  if (to === null) return no('wrong-action', 'This leads to no screen of its own. Leave ref out for the screen they are on, or take an item of kind link.');
  const did = openWindow(to);
  if (did === null) return no('not-here', 'This screen is not opened a second time.');
  return did === 'ok' ? { ok: true } : theirPress('window');
}

/** In place of a ref: whatever folds among what they see. */
const ALL = 'all';

async function foldAll(way: string): Promise<Did> {
  if (way !== 'open' && way !== 'closed') return no('wrong-action', 'With all, value must be open or closed.');
  const open = way === 'open';
  // What waits for their answer is not folded away.
  const folds = handles().filter((el) => openOf(el) !== undefined && el.matches('[data-looks="keeps"], summary') && !el.closest('.waiting') && outside(el) === 0);
  if (folds.length === 0) return no('not-here', 'Nothing that they see now can be unfolded or folded.');
  const other = folds.filter((el) => openOf(el) !== open);
  if (other.length === 0) return no('there', `All that they see is ${way} already. Nothing changed.`);
  other.forEach((el) => { if (el.isConnected && openOf(el) !== open) el.click(); });
  await drawn();
  const stayed = other.filter((el) => el.isConnected && openOf(el) !== undefined && openOf(el) !== open).length;
  return stayed === other.length ? no('stayed', 'They were pressed, and stand as before.') : { ok: true };
}

export const FIND_STEPS = ['next', 'previous', 'end'] as const;

async function finds(ref: string, words: string, asked: boolean): Promise<Did> {
  if (ref === 'end') return await endFind() ? { ok: true } : no('not-here', 'Nothing is being looked for now.');
  const kind = (KINDS as readonly string[]).includes(ref) ? ref as PlaceKind : undefined;
  if (!words && !kind && ref !== 'next' && ref !== 'previous') return no('wrong-action', 'value is the words to find.');
  if (document.querySelector('[aria-modal="true"]')) return no('held', 'A dialog is open on the screen. The person must answer or close it first.');
  const did = words || kind ? await find(words, asked, kind) : await step(ref === 'previous' ? -1 : 1);
  switch (did.kind) {
    case 'ok': return { ok: true, found: did.found };
    case 'none': return { ok: false, reason: 'not-found', error: kind ? `There is no such ${kind} on this screen${words ? ' with these words' : ''}.` : 'These words stand nowhere on this screen.', found: did.found };
    default: return no('not-here', 'Nothing is being looked for now. Give the words to find as value.');
  }
}

/** What a finding leaves out, for whoever tells of it. */
export function leftOut({ drawn, unread, more }: Found): string[] {
  return [
    ...(drawn ? ['Words inside a chart or a drawing cannot be found.'] : []),
    ...(unread ? ['A part of the screen could not be searched yet, as it still loads.'] : []),
    ...(more ? ['There are more than are counted.'] : []),
  ];
}

async function reloads(what: string): Promise<Did> {
  if (!(RELOADS as readonly string[]).includes(what)) return no('wrong-action', `value must be one of ${RELOADS.join(', ')}.`);
  const did = await reload(what as Reloads);
  switch (did.kind) {
    case 'ready': return { ok: true, goes: did.go };
    case 'ok': return { ok: true };
    case 'asks': return { ok: false, reason: 'asks' };
    case 'held': return no('held', 'A dialog is open on the screen. The person must answer or close it first.');
    case 'not-here': return no('not-here', what === 'app' ? 'No app is on the screen now.' : 'Nothing stands in the Canvas now.');
    case 'no-server': return no('no-server', 'The server did not give the page, so nothing was loaded anew and the screen stands as it was. Say so.');
    default: return no('stayed', 'It was asked for anew and has not come up. Say that it did not work.');
  }
}

async function type(el: HTMLInputElement, value: string): Promise<Did> {
  // A date or number the field cannot read would empty it, and so take away the filter that stands.
  const trial = document.createElement('input');
  trial.type = el.type;
  trial.value = value;
  if (trial.value !== value) return no('bad-value', el.type === 'date' ? 'A date is written YYYY-MM-DD.' : 'The field takes only a number.');
  if (!fill(el, value, value.length)) return no('failed', 'The field did not take it.');
  // Some filters are asked once the caret leaves them.
  el.dispatchEvent(new FocusEvent('focusout', { bubbles: true }));
  await drawn(TYPED_MS);
  return { ok: true };
}

async function choose(el: Handle, value: string): Promise<Did> {
  if (!(el instanceof HTMLSelectElement)) return pickOf(el, value);
  const plain = (text: string | null) => (text ?? '').replace(/\s+/g, '').toLowerCase();
  const found = [...el.options].filter((o) => !o.disabled && plain(o.textContent) === plain(value));
  if (found.length !== 1) return no('no-such-option', `No one option is called so. There are: ${[...el.options].slice(0, MAX_OPTIONS).map((o) => words(o.textContent)).join(', ')}`);
  Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value')?.set?.call(el, found[0].value);
  el.dispatchEvent(new Event('change', { bubbles: true }));
  await drawn();
  return { ok: true };
}

/** What is picked may be kept by the server, which can refuse it. */
async function pickOf(el: Handle, value: string): Promise<Did> {
  const plain = (text: string) => text.replace(/\s+/g, '').toLowerCase();
  const now = () => choicesOf(el) ?? [];
  const found = now().filter(({ name }) => [name, words(name)].some((one) => plain(one) === plain(value)));
  if (found.length > 1) return no('no-such-option', 'Several are called so, and nothing was picked. The person picks it in the list there.');
  if (found.length === 0) return no('no-such-option', `No one option is called so. There are: ${now().slice(0, MAX_OPTIONS).map(({ name }) => words(name)).join(', ')}`);
  if (found[0].on) return no('there', 'It stands so already and nothing changed. Say that.');
  const at = window.location.pathname;
  found[0].pick();
  // A list with nothing left to pick goes away: back on the default, a conversation of Claude Code or Codex offers no model.
  const stands = () => {
    const same = now().filter(({ list }) => list === found[0].list);
    return window.location.pathname === at && (same.length === 0 || same.some(({ title, on }) => on && title === found[0].title));
  };
  const until = performance.now() + MOST_MS;
  while (!stands() && performance.now() < until) await new Promise((resolve) => { setTimeout(resolve, 50); });
  if (stands()) return { ok: true };
  if (window.location.pathname !== at || (el as HTMLButtonElement).disabled) return no('on-its-way', 'It was picked, and the server has not answered yet, so whether it is changed is not known. Say that, neither that it is done nor that it failed.');
  return no('stayed', 'It was picked, and the screen still shows what stood before. Say that it is not changed there; when the server refused it, the screen says why.');
}

async function scroll(to: string): Promise<Did> {
  if (!(SCROLL_TO as readonly string[]).includes(to)) return no('wrong-action', 'value must be up, down, top or bottom.');
  const box = largestScroller(roots()) ?? document.scrollingElement;
  if (!box) return no('at-end', 'Nothing here scrolls.');
  if (!scrollBox(box, to as ScrollTo)) return no('at-end', to === 'up' || to === 'top' ? 'It is at the top already.' : 'It is at the bottom already.');
  await drawn();
  return { ok: true, scrolled: box.closest('.workspace-view') ? 'canvas' : box.closest('.chat-message-area') ? 'conversation' : 'screen' };
}

/** A page in a frame of its own is not looked into. */
export function largestScroller(within: Element[]): Element | undefined {
  const size = (el: Element) => el.clientHeight * el.clientWidth;
  return within.flatMap((root) => [root, ...root.querySelectorAll('*')])
    .filter((el) => el.scrollHeight > el.clientHeight + 1 && el.clientHeight > 0 && /auto|scroll/.test(getComputedStyle(el).overflowY) && !el.matches('textarea'))
    .sort((a, b) => size(b) - size(a))[0];
}

/** False when it stands at that end already. */
export function scrollBox(box: Element, to: ScrollTo): boolean {
  const was = box.scrollTop;
  box.scrollTop = to === 'top' ? 0 : to === 'bottom' ? box.scrollHeight : was + (to === 'down' ? 0.85 : -0.85) * box.clientHeight;
  return box.scrollTop !== was;
}

function point(el: Handle): void {
  document.querySelectorAll('[data-pointed]').forEach((one) => one.removeAttribute('data-pointed'));
  el.setAttribute('data-pointed', '');
  setTimeout(() => el.removeAttribute('data-pointed'), POINT_MS);
}

/** Until the screen has stood still for a moment, but not for long. */
export async function drawn(atLeast = 0): Promise<void> {
  const began = performance.now();
  let changed = began;
  const watch = new MutationObserver(() => { changed = performance.now(); });
  watch.observe(document.body, { subtree: true, childList: true, characterData: true });
  try {
    while (performance.now() - began < MOST_MS && (performance.now() - changed < STILL_MS || performance.now() - began < atLeast)) {
      await new Promise((resolve) => { setTimeout(resolve, 50); });
    }
  } finally {
    watch.disconnect();
  }
}
