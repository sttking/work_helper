import { useEffect, useState } from 'react';
import { desktopShell } from '../../desktop/api';
import { holdsUnsent } from '../../desktop/unsent';
import { givesOver, handedOver } from '../../screen/overReload';
import { dropPrefill, prefillQuestion } from './prefill';
import { quoteHead } from './quote';

/** The new conversation (`/new`) — it has no id until its first question or first file opens it. */
export const NEW_CONVERSATION = '';

// Unsent text, per conversation — web_quvi QuestionInput.drafts. It stays with the conversation it was written in: leaving
// and coming back shows it again, and it never follows into another conversation. Memory only, like web_quvi —
// but for a reload of the page and the desktop app's own restart into a new version, which carry it over.
const shell = desktopShell()?.update?.drafts;
const drafts = new Map<string, string>(Object.entries({ ...shell?.take(), ...handedOver<Record<string, string>>('drafts') }));
shell?.give(() => Object.fromEntries(drafts));
givesOver('drafts', () => (drafts.size > 0 ? Object.fromEntries(drafts) : undefined));
holdsUnsent(() => drafts.size > 0, false, true);

/**
 * The input's text for one conversation, kept across leaving and coming back. A `?q=` on the address fills it instead.
 * The third is the quote the text begins with (`quoteHead`), read only when the text is put in from outside the input: a `>`
 * typed by hand stays in the input while it is typed.
 */
export function useDraft(key: string): [string, (text: string) => void, string] {
  const [text, setTextState] = useState(() => prefillQuestion() ?? drafts.get(key) ?? '');
  const [quoted, setQuoted] = useState(() => quoteHead(text));
  const setText = (next: string) => {
    setTextState(next);
    keepDraft(key, next);
  };
  useEffect(() => {
    // The address loses the question once it stands in the input; read in the initializer, dropped here — StrictMode runs
    // the initializer twice and the second read must still see it.
    if (prefillQuestion() === null) return;
    keepDraft(key, text);
    dropPrefill();
    // Once, on arrival.
  }, []);
  useEffect(() => {
    const filled = (e: Event) => {
      if ((e as CustomEvent<string>).detail !== key) return;
      const next = drafts.get(key) ?? '';
      setTextState(next);
      setQuoted(quoteHead(next));
    };
    window.addEventListener(DRAFT_FILLED, filled);
    return () => window.removeEventListener(DRAFT_FILLED, filled);
  }, [key]);
  return [text, setText, quoted];
}

const DRAFT_FILLED = 'quvi:draft-filled';

/** Puts words in a conversation's input for the person to send. What they already wrote stays, on the lines above. */
export function fillDraft(key: string, words: string): void {
  const written = drafts.get(key) ?? '';
  if (!written.includes(words)) keepDraft(key, written.trim() === '' ? words : `${written.trimEnd()}\n${words}`);
  // The screen of that conversation may already stand; its input reads the draft again.
  window.dispatchEvent(new CustomEvent(DRAFT_FILLED, { detail: key }));
}

/** Words that did not reach the conversation go back into its input, ahead of anything written since. */
export function putBack(key: string, words: string): void {
  if (words === '') return;
  const written = drafts.get(key) ?? '';
  keepDraft(key, written.trim() === '' ? words : `${words}\n${written}`);
  window.dispatchEvent(new CustomEvent(DRAFT_FILLED, { detail: key }));
}

/** The text waiting in a conversation's input. */
export function draftOf(key: string): string {
  return drafts.get(key) ?? '';
}

/** Replaces what a conversation's input holds, from outside the input. */
export function writeDraft(key: string, text: string): void {
  keepDraft(key, text);
  window.dispatchEvent(new CustomEvent(DRAFT_FILLED, { detail: key }));
}

export function keepDraft(key: string, text: string): void {
  if (text === '') drafts.delete(key);
  else drafts.set(key, text);
}

/**
 * What the new conversation hands to the conversation it just opened: the files to upload there (a file needs a conversation's
 * workspace, so the first file opens one) and the first question, shown until the conversation's own record of it arrives.
 */
export interface Handoff {
  files: File[];
  /** Not sent yet — the conversation screen posts it after the Inquiry Purpose gate. */
  firstMessage?: string;
}

const handoffs = new Map<string, Handoff>();

export function handOver(id: string, handoff: Handoff): void {
  handoffs.set(id, handoff);
}

/** Taken once — a second call for the same id finds nothing. */
export function takeHandoff(id: string): Handoff | undefined {
  const handoff = handoffs.get(id);
  handoffs.delete(id);
  return handoff;
}
