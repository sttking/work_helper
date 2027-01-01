import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { FRAME_FOCUSED } from './frameTouched';
import { performLook, type LookEnv } from './look';
import type { CanvasLookEntry } from '../types';
import type { LookHook } from './canvas-iframe';

// Purpose: invariant — a look never takes the keyboard from the person: whatever takes the focus inside the hidden copy, it is back
// where the person was typing, in the screen or in a page of the Canvas, while the look still runs and after the copy is gone.
// Rule: CW-I23

let copy: HTMLIFrameElement;
let answer: () => void;

vi.mock('./canvas-iframe', async (original) => {
  let hook: LookHook;
  return {
    ...(await original<typeof import('./canvas-iframe')>()),
    renderCanvasIframe: async (iframe: HTMLIFrameElement, _session: string, _html: string, opts: { look: LookHook }) => {
      copy = iframe;
      hook = opts.look;
    },
    postToCanvasIframe: (_iframe: HTMLIFrameElement, msg: { requestId: string }) => {
      answer = () => hook.onResponse?.({ requestId: msg.requestId, error: 'timeout' });
    },
  };
});

const look: CanvasLookEntry = { type: 'canvasLook', id: 'k1', mode: 'look', name: 'outputs/a.html', actions: [{ click: { x: 1, y: 1 } }], state: 'open' };
const env: LookEnv = {
  tabs: () => [], isOpen: () => false, arrived: async () => undefined, change: async () => null, openPage: () => null,
  visibleFrame: () => null, readPage: async () => '<input autofocus>', readBoard: async () => '{}', sessionId: 'c1',
};

let composer: HTMLTextAreaElement;
let other: HTMLInputElement;
let page: HTMLIFrameElement;

beforeEach(() => {
  vi.spyOn(window, 'focus').mockImplementation(() => undefined);
  composer = document.body.appendChild(document.createElement('textarea'));
  other = document.body.appendChild(document.createElement('input'));
  page = document.body.appendChild(document.createElement('iframe'));
});

afterEach(() => {
  document.body.replaceChildren();
  vi.restoreAllMocks();
});

async function begin(): Promise<{ done: Promise<unknown> }> {
  const asked = vi.fn();
  answer = asked;
  const done = performLook(look, env);
  await vi.waitFor(() => expect(answer).not.toBe(asked));
  return { done };
}

const copySays = (type: string) => window.dispatchEvent(new MessageEvent('message', { data: { type }, source: copy.contentWindow }));

// A frame that takes the focus from within: the window of the screen hears only that it lost it.
function copyTakesFocus() {
  copy.focus();
  window.dispatchEvent(new Event('blur'));
}

test('the focus the copy takes goes back to where the person is typing, also after they moved during the look', async () => {
  composer.focus();
  const { done } = await begin();
  copyTakesFocus();
  expect(document.activeElement).toBe(composer);
  other.focus();
  copyTakesFocus();
  expect(document.activeElement).toBe(other);
  answer();
  await done;
  expect(document.activeElement).toBe(other);
});

test('a person writing in a page of the Canvas, whose window tells the screen nothing, gets the focus back there', async () => {
  page.focus();
  const { done } = await begin();
  copy.focus();
  copySays(FRAME_FOCUSED);
  expect(document.activeElement).toBe(page);
  answer();
  await done;
});

test('a copy that says it holds the focus while the screen believes the composer has it is taken it back from', async () => {
  composer.focus();
  const { done } = await begin();
  const came = vi.fn();
  composer.addEventListener('focus', came);
  copySays('something else');
  expect(came).not.toHaveBeenCalled();
  copySays(FRAME_FOCUSED);
  expect(came).toHaveBeenCalledTimes(1);
  expect(document.activeElement).toBe(composer);
  answer();
  await done;
});

test('a focus the copy still holds when the look ends is given back, and to nobody when nobody had it', async () => {
  composer.focus();
  const typing = await begin();
  copy.focus();
  answer();
  await typing.done;
  expect(document.activeElement).toBe(composer);
  composer.blur();
  const idle = await begin();
  copyTakesFocus();
  expect(document.activeElement).toBe(document.body);
  answer();
  await idle.done;
});
