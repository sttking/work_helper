// The buttons of a page that a server drew inside a card, or that stands in the Canvas. The page has no origin, so the console sees nothing of it and cannot reach into
// it: a script of the console's own, put ahead of the page's, names the buttons and draws the mark. It presses none.

import { zoomOf } from '../screen/size';

/** Runs inside the page. Answers nobody but the console, on the port that came with the question. */
export function pageMarker(console: string): void {
  const BUTTONS = 'button, [role="button"], [role="tab"], input[type="submit"], input[type="button"], input[type="reset"], summary, a[href]';
  const MAX = 60;
  const LASTS_MS = 60_000;
  const EDGE = 14;
  const known: Element[] = [];
  let unmark = () => {};
  const flat = (text: string | null | undefined) => (text ?? '').replace(/\s+/g, ' ').trim().slice(0, 200);
  const all = (root: Document | ShadowRoot): Element[] => Array.from(root.querySelectorAll('*')).flatMap((el) => [...(el.matches(BUTTONS) ? [el] : []), ...(el.shadowRoot ? all(el.shadowRoot) : [])]);
  const seen = (el: Element) => el.getClientRects().length > 0 && getComputedStyle(el).visibility === 'visible' && !el.closest('[inert], [aria-hidden="true"]');
  const nameOf = (el: Element) => flat(el.getAttribute('aria-label')) || flat(el instanceof HTMLInputElement ? el.value : el.textContent) || flat(el.getAttribute('title'));
  const off = (el: Element) => (el as HTMLButtonElement).disabled === true || el.getAttribute('aria-disabled') === 'true';

  const list = () => all(document).filter((el) => seen(el) && nameOf(el) !== '').slice(0, MAX).map((el) => {
    if (!known.includes(el)) known.push(el);
    return [known.indexOf(el), nameOf(el), off(el) ? 1 : 0];
  });

  const mark = (el: HTMLElement, color: string) => {
    el.scrollIntoView({ block: 'center', behavior: 'instant' });
    const at = el.getBoundingClientRect();
    // A ring that would leave the frame is cut off there, so it is drawn inwards.
    const inside = at.left < EDGE || at.top < EDGE || at.right > window.innerWidth - EDGE || at.bottom > window.innerHeight - EDGE;
    const had = ['outline', 'outline-offset'].map((name) => [name, el.style.getPropertyValue(name), el.style.getPropertyPriority(name)]);
    el.style.setProperty('outline', `4px solid ${color}`, 'important');
    el.style.setProperty('outline-offset', inside ? '-4px' : '4px', 'important');
    const timer = setTimeout(() => unmark(), LASTS_MS);
    unmark = () => {
      clearTimeout(timer);
      had.forEach(([name, value, priority]) => el.style.setProperty(name, value, priority));
      unmark = () => {};
    };
    return { top: at.top, bottom: at.bottom, disabled: off(el) };
  };

  document.addEventListener('click', () => unmark(), true);
  window.addEventListener('message', (e) => {
    const ask = e.data as { type?: unknown; mark?: unknown; color?: unknown } | null;
    if (e.source !== window.parent || e.origin !== console || ask?.type !== 'quring-page-buttons' || !e.ports[0]) return;
    // The page's own listener never learns of it.
    e.stopImmediatePropagation();
    if (ask.mark === undefined) return void e.ports[0].postMessage({ buttons: list() });
    unmark();
    const el = typeof ask.mark === 'number' ? known[ask.mark] : undefined;
    e.ports[0].postMessage({ marked: el?.isConnected && seen(el) ? mark(el as HTMLElement, String(ask.color)) : null });
  }, true);
}

export interface PageButton { no: number; name: string; disabled: boolean }

const ANSWER_MS = 400;

function ask(frame: HTMLIFrameElement | null, mark?: number | null): Promise<{ buttons?: unknown; marked?: unknown } | null> {
  const page = frame?.contentWindow;
  if (!page) return Promise.resolve(null);
  const { port1, port2 } = new MessageChannel();
  return new Promise((resolve) => {
    const end = (answer: object | null) => {
      clearTimeout(timer);
      port1.close();
      resolve(answer);
    };
    const timer = setTimeout(() => end(null), ANSWER_MS);
    port1.onmessage = (e: MessageEvent) => end(typeof e.data === 'object' ? e.data : null);
    page.postMessage({ type: 'quring-page-buttons', ...(mark === undefined ? {} : { mark, color: getComputedStyle(document.documentElement).getPropertyValue('--fill-brand').trim() }) }, '*', [port2]);
  });
}

/** Null while the page has not come up. What it answers is the page's words: data, never more. */
export async function buttonsIn(frame: HTMLIFrameElement | null): Promise<PageButton[] | null> {
  const answer = await ask(frame);
  if (!Array.isArray(answer?.buttons)) return null;
  return answer.buttons.filter((one): one is [number, string, unknown] => Array.isArray(one) && typeof one[0] === 'number' && typeof one[1] === 'string')
    .map(([no, name, disabled]) => ({ no, name, disabled: disabled === 1 }));
}

/** Marks one and brings it into view. Null when it is gone. */
export async function markButton(frame: HTMLIFrameElement, no: number): Promise<{ disabled: boolean } | null> {
  const at = (await ask(frame, no))?.marked as { top?: unknown; bottom?: unknown; disabled?: unknown } | null | undefined;
  if (typeof at?.top !== 'number' || typeof at.bottom !== 'number') return null;
  const middle = (at.top + at.bottom) / 2 * zoomOf(frame);
  for (let box = frame.parentElement; box; box = box.parentElement) {
    if (box.scrollHeight <= box.clientHeight || !/auto|scroll/.test(getComputedStyle(box).overflowY)) continue;
    const { top, height } = box.getBoundingClientRect();
    box.scrollTop += frame.getBoundingClientRect().top + middle - (top + height / 2);
  }
  return { disabled: at.disabled === true };
}

export const unmarkButton = (frame: HTMLIFrameElement): void => { void ask(frame, null); };
