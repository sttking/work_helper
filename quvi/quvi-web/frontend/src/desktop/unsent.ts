import { useEffect, useRef } from 'react';
import { desktopShell } from './api';

/**
 * What an installed app, the desktop one or the phone one, asks before it goes into a new version while nobody looks: does this page hold text not sent or
 * saved? Text typed into a field on the screen counts by itself; what a screen keeps elsewhere — a draft of another
 * conversation, a file waiting to go with the next message, an edited SQL tab — registers here.
 */
const holders = new Set<() => boolean>();
/** Those whose text or files are gone once the person goes to another screen of this page, each with the sentence that names them, if it has one. */
const passing = new Map<() => boolean, () => string | undefined>();
/** Those that go over with a reload of the page (screen/overReload.ts). */
const goingOver = new Set<() => boolean>();

/**
 * `held` answers from current state, at the moment it is asked, and so does `loss`: the sentence the person is asked with, for what the
 * general one does not describe. Returns the way to take it back.
 */
export function holdsUnsent(held: () => boolean, lostOnLeave = false, overReload = false, loss: () => string | undefined = () => undefined): () => void {
  holders.add(held);
  if (overReload) goingOver.add(held);
  if (lostOnLeave) passing.set(held, loss);
  return () => {
    holders.delete(held);
    passing.delete(held);
    goingOver.delete(held);
  };
}

/** {@link holdsUnsent} for what a component keeps in its state. */
export function useHoldsUnsent(held: boolean, lostOnLeave = false, overReload = false, loss?: string): void {
  const now = useRef({ held, loss });
  now.current = { held, loss };
  useEffect(() => holdsUnsent(() => now.current.held, lostOnLeave, overReload, () => now.current.loss), [lostOnLeave, overReload]);
}

type Field = HTMLInputElement | HTMLTextAreaElement | HTMLElement;
const typedIn = new Set<Field>();

const NOT_TEXT = new Set(['search', 'checkbox', 'radio', 'range', 'color', 'file', 'button', 'submit', 'reset', 'image', 'hidden']);

function textField(el: EventTarget | null): Field | null {
  // A filter holds nothing the person made.
  if (el instanceof Element && el.closest('[data-looks-in]')) return null;
  if (el instanceof HTMLTextAreaElement) return el;
  if (el instanceof HTMLInputElement) return NOT_TEXT.has(el.type) ? null : el;
  return el instanceof HTMLElement && el.isContentEditable ? el : null;
}

function holdsText(el: Field): boolean {
  const text = el instanceof HTMLInputElement || el instanceof HTMLTextAreaElement ? el.value : el.textContent;
  return el.isConnected && (text ?? '').trim() !== '';
}

function fieldsWithText(): Field[] {
  // A field gone from the screen or emptied (its message sent) holds nothing any more.
  for (const el of typedIn) if (!holdsText(el)) typedIn.delete(el);
  return [...typedIn];
}

const textLost = () => fieldsWithText().some((el) => !el.closest('[data-draft-kept]'));

/** Would going to another screen of this page lose something the person made? A field whose text comes back there is marked `data-draft-kept`. */
export function lostOnLeaving(): boolean {
  return textLost() || heldOnLeaving();
}

/**
 * What screens say of themselves is lost by leaving, without the text typed into fields: a field keeps its text after it is saved,
 * and the person's own move would then be asked about with nothing to lose.
 */
export function heldOnLeaving(): boolean {
  return [...passing.keys()].some((held) => held());
}

const losses = () => [...passing].filter(([held]) => held()).map(([, loss]) => loss());

/** The sentences of what is held and names itself. */
export const namedLosses = (): string[] => losses().filter((loss) => loss !== undefined);

/** What the person is told is lost by leaving; `rest` stands for all that does not name itself. */
export function lossOnLeaving(rest: string): string {
  const named = namedLosses();
  return (named.length === 0 || named.length < losses().length || textLost() ? [...named, rest] : named).join('\n');
}

/** The person signed out, having agreed to lose what is held: the browser does not ask once more when the page goes. */
export function giveUpHeld(): void {
  passing.clear();
}

/** Once, as the page starts. */
export function askBeforeUnload(): void {
  window.addEventListener('beforeunload', (e) => {
    if (!heldOnLeaving()) return;
    e.preventDefault();
    e.returnValue = '';
  });
}

/** Would loading the page anew lose something the person made? */
export function lostOnReload(): boolean {
  return textLost() || [...holders].some((held) => !goingOver.has(held) && held());
}

export function unsent(): boolean {
  if (fieldsWithText().length > 0) return true;
  for (const held of holders) if (held()) return true;
  return false;
}

/** Once, as the page starts. */
export function watchTyping(): void {
  document.addEventListener('input', (e) => {
    const el = textField(e.target);
    if (el) typedIn.add(el);
  }, true);
}

/** Once, as the page starts — in a browser there is no app to answer. */
export function answerInstalledApp(): void {
  // The phone app's page script (quvi-mobile core/pageScript.ts); an app from before it asks nothing.
  const phone = (window as { __quringShell?: { unsent?(ask: () => boolean): void } }).__quringShell;
  const app = desktopShell()?.update ?? phone;
  app?.unsent?.(unsent);
}
