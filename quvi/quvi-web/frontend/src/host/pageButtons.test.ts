import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { markButton, pageMarker } from './pageButtons';

// Purpose: boundary - the script that marks a button on a page another server drew answers the console alone, tells names and nothing
// typed, and presses nothing. The console brings the marked one to the middle of what scrolls, in a frame drawn bigger too.
// Rule: QAP-C31

const HOST = 'https://console.test';
let hear: (e: unknown) => void;
const ask = (data: object, from: object = window.parent, origin = HOST) => {
  const port = { postMessage: vi.fn() };
  const stopImmediatePropagation = vi.fn();
  hear({ data: { type: 'quring-page-buttons', ...data }, source: from, origin, ports: [port], stopImmediatePropagation });
  return { answer: port.postMessage.mock.calls[0]?.[0], stopped: stopImmediatePropagation.mock.calls.length > 0 };
};

beforeEach(() => {
  vi.spyOn(window, 'addEventListener').mockImplementation(((type: string, listener: typeof hear) => { if (type === 'message') hear = listener; }) as never);
  vi.spyOn(Element.prototype, 'getClientRects').mockImplementation(function (this: Element) { return (this.hasAttribute('hidden') ? [] : [{}]) as never; });
  Element.prototype.scrollIntoView = vi.fn();
  document.body.innerHTML = '<button id="a">Details</button><button hidden>Hidden</button><button disabled>Later</button><input value="typed words"><input type="submit" value="Look"><span id="s"></span>';
  document.getElementById('s')!.attachShadow({ mode: 'open' }).innerHTML = '<button>Part</button>';
  pageMarker(HOST);
});
afterEach(() => { vi.restoreAllMocks(); document.body.innerHTML = ''; });

it('names the buttons a person sees', () => {
  expect(ask({})).toEqual({ answer: { buttons: [[0, 'Details', 0], [1, 'Later', 1], [2, 'Look', 0], [3, 'Part', 0]] }, stopped: true });
});

it('answers nobody but the console', () => {
  expect(ask({}, {}).answer).toBeUndefined();
  expect(ask({}, window.parent, 'https://other.test').answer).toBeUndefined();
});

it('marks one without pressing it, and leaves the page as it was', () => {
  const button = document.getElementById('a') as HTMLElement;
  const press = vi.fn();
  button.addEventListener('click', press);
  button.style.setProperty('outline', '1px solid red');
  const before = button.style.cssText;
  ask({});
  expect(ask({ mark: 0 }).answer).toMatchObject({ marked: { disabled: false } });
  expect(button.style.outline).toContain('4px');
  expect(ask({ mark: 2 }).answer.marked).not.toBeNull();
  expect(button.style.cssText).toBe(before);
  ask({ mark: null });
  expect(document.querySelector('[style*="4px"]')).toBeNull();
  expect(press).not.toHaveBeenCalled();
  button.remove();
  expect(ask({ mark: 0 }).answer).toEqual({ marked: null });
});

it.each([[1, 620], [1.5, 1080]])('brings the marked button to the middle where the frame is drawn %s times as big', async (zoom, scrolled) => {
  const box = document.createElement('div');
  box.style.overflowY = 'auto';
  Object.defineProperties(box, { scrollHeight: { value: 3000 }, clientHeight: { value: 600 } });
  box.getBoundingClientRect = () => ({ top: 0, height: 600 }) as DOMRect;
  const page = { postMessage: (_: unknown, __: string, [port]: MessagePort[]) => port.postMessage({ marked: { top: 900, bottom: 940, disabled: false } }) };
  const frame = document.createElement('iframe');
  Object.defineProperties(frame, { contentWindow: { value: page }, offsetWidth: { value: 900 / zoom } });
  frame.getBoundingClientRect = () => ({ top: 0, width: 900 }) as DOMRect;
  box.append(frame);
  expect(await markButton(frame, 0)).toEqual({ disabled: false });
  expect(box.scrollTop).toBe(scrolled);
});
