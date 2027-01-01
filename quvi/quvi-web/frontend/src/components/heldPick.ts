/** On a choice while it is picked for the person and not by their hand: the card shows the pick, or takes it off, and sends nothing. */
const HELD = 'data-held-pick';

export const isHeld = (input: Element) => input.hasAttribute(HELD);
/** A radio button that is pressed again stays on, so taking it off is told apart. */
export const isHeldOff = (input: Element) => input.getAttribute(HELD) === 'off';

export function hold(input: HTMLInputElement, off: boolean): void {
  input.setAttribute(HELD, off ? 'off' : 'on');
  try {
    input.click();
  } finally {
    input.removeAttribute(HELD);
  }
}
