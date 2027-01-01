import { expect, test, vi } from 'vitest';
import { LOOK_LIMITS, performLook, type LookEnv } from './look';
import type { CanvasLookEntry } from '../types';

// Purpose: invariant — a look the screen cannot do still answers, with a fixed reason name and never a page's text: no page in
// the Canvas is nothing-open, a closed Canvas is not-shown for a control, and a page that cannot be read is could-not-look.

const control: CanvasLookEntry = { type: 'canvasLook', id: 'k1', mode: 'control', actions: [{ action: 'click', qid: 'q1' }], state: 'open' };
const env = (open: string | null, frame: HTMLIFrameElement | null): LookEnv => ({
  tabs: () => (open === null ? [] : [{ name: open, shown: true }]), isOpen: () => frame !== null, arrived: async () => undefined, change: async () => null,
  openPage: () => open, visibleFrame: () => frame, readPage: async () => '<p>x</p>', readBoard: async () => '{}', sessionId: 'c1',
});

test('control on a Canvas that holds nothing answers nothing-open, on a closed pane not-shown', async () => {
  expect(await performLook(control, env(null, null))).toEqual({ ok: false, reason: 'nothing-open' });
  expect(await performLook(control, env('outputs/a.html', null))).toEqual({ ok: false, reason: 'not-shown' });
  // an iframe that takes no room on the screen is not shown either
  expect(await performLook(control, env('outputs/a.html', document.createElement('iframe')))).toEqual({ ok: false, reason: 'not-shown' });
});

test('control that names a page does nothing while another tab is in front', async () => {
  const named = { ...control, name: 'outputs/b.html' };
  expect(await performLook(named, env('outputs/a.html', document.createElement('iframe')))).toEqual({ ok: false, reason: 'other-tab' });
  expect(await performLook(named, env(null, null))).toEqual({ ok: false, reason: 'nothing-open' });
});

test('a look with no page named and nothing in the Canvas answers nothing-open; a page that cannot be read could-not-look', async () => {
  const look: CanvasLookEntry = { type: 'canvasLook', id: 'k2', mode: 'look', actions: [], state: 'open' };
  expect(await performLook(look, env(null, null))).toEqual({ ok: false, reason: 'nothing-open' });
  const failing = { ...env('outputs/a.html', null), readPage: async () => { throw new Error('HTTP 404'); } };
  expect(await performLook(look, failing)).toEqual({ ok: false, reason: 'could-not-look' });
});

// Purpose: invariant — a whiteboard is drawn from its own file, whatever page the Canvas holds; one that cannot be read or is no
// whiteboard is could-not-look.
test('a look at a whiteboard answers the picture of that file and never reads a page', async () => {
  vi.doMock('../document/boardPicture', () => ({ boardPicture: async (text: string) => `png of ${text}` }));
  const look: CanvasLookEntry = { type: 'canvasLook', id: 'k3', mode: 'look', name: 'outputs/plan.excalidraw', actions: [], state: 'open' };
  const read: string[] = [];
  const screen = {
    ...env('outputs/a.html', null),
    readPage: async () => { throw new Error('a page was read'); },
    readBoard: async (name: string) => { read.push(name); return 'board'; },
  };
  expect(await performLook(look, screen)).toEqual({ ok: true, shape: { picture: 'png of board' } });
  expect(read).toEqual(['outputs/plan.excalidraw']);
  const failing = { ...screen, readBoard: async () => { throw new Error('HTTP 404'); } };
  expect(await performLook(look, failing)).toEqual({ ok: false, reason: 'could-not-look' });
});

// Purpose: property — the look's numbers are quvi-data's: the copy is watched 1.5 s, the wait for the page and the margin kept for
// measuring fit in the 20 s the agent waits, text is cut at 80, a result holds 150 elements, and no image is captured.
test('the look limits are quvi defaults and fit in the agent wait, with no images', () => {
  expect(LOOK_LIMITS).toMatchObject({ watchMs: 1500, textMaxChars: 80, maxElements: 150, maxImages: 0, maxChars: 900000 });
  expect(LOOK_LIMITS.settleMs + LOOK_LIMITS.watchMs + LOOK_LIMITS.answerMarginMs).toBe(20000);
});
