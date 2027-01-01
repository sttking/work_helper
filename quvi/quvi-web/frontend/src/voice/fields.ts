// The fields of this product's screens that the voice may write into. Each says so itself with `data-voice-writes`, so a password, a key or
// any other field that does not is neither written to nor told of.

import { isClosedToAgents } from '../screen/closed';

const FIELD = 'textarea[data-voice-writes], input[data-voice-writes]';

type Box = HTMLTextAreaElement | HTMLInputElement;

export interface SpokenField {
  name: string;
  /** `message`: the box a message is written in. `card`: a field of a card that waits for the person. */
  kind: 'message' | 'card';
  box: Box;
}

/** What stands on the screen for the person, and nothing behind an open dialog. */
function writable(box: Box): boolean {
  if (box.disabled || box.readOnly || box.type === 'password' || box.closest('[hidden], [inert], [aria-hidden="true"]') || isClosedToAgents(box)) return false;
  if (typeof box.checkVisibility === 'function' && !box.checkVisibility({ visibilityProperty: true })) return false;
  const dialogs = document.querySelectorAll('[aria-modal="true"], dialog[open]');
  return dialogs.length === 0 || dialogs[dialogs.length - 1].contains(box);
}

function nameOf(box: Box): string {
  const words = (el: Element | null | undefined) => (el?.textContent ?? '').replace(/\s+/g, ' ').trim();
  // A question's own field is called only "write your own"; the question tells which it is.
  const asked = box.closest('fieldset')?.getAttribute('aria-labelledby');
  return (asked && words(document.getElementById(asked))) || words(box.labels?.[0]) || box.getAttribute('aria-label') || box.placeholder;
}

/** In the order in which words go there when no field is named: where the caret is, a card, the message box. */
export function fieldsNow(): SpokenField[] {
  const rank = ({ box, kind }: SpokenField) => (box === document.activeElement ? 0 : kind === 'card' ? 1 : 2);
  return [...document.querySelectorAll<Box>(FIELD)].filter(writable)
    .map((box): SpokenField => ({ box, name: nameOf(box), kind: box.dataset.voiceWrites === 'message' ? 'message' : 'card' }))
    .sort((a, b) => rank(a) - rank(b));
}

/** For the model: names and how much stands there, never the text. */
export const fieldsTold = () => fieldsNow().map(({ name, kind, box }) => ({
  name, kind, characters: box.value.length, ...(box === document.activeElement ? { caret: true } : {}),
}));

/** Puts `value` into the field as if the person had typed it. False when the field did not take it. */
export function fill(box: Box, value: string, caret: number): boolean {
  const was = box.value;
  const own = box instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  // React sees a change only when the value is set past its own property.
  Object.getOwnPropertyDescriptor(own, 'value')?.set?.call(box, value);
  // A date or a number has no caret to place, and throws.
  if (box.selectionStart !== null) box.setSelectionRange(caret, caret);
  box.dispatchEvent(new Event('input', { bubbles: true }));
  box.scrollIntoView?.({ block: 'nearest' });
  return was === value || box.value !== was;
}
