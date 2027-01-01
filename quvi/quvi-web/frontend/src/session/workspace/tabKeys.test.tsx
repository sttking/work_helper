// Purpose: invariant — in the desktop app Chrome's tab keys work the tabs of the Canvas: those of files and of SQL are one strip. They do
// nothing with the Canvas closed, with one tab or under a dialog, take no key of the voice, and are the browser's in a browser. A page in the
// Canvas moves no tab by itself.
// Rule: SHL-C35
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { lockedDocument, prepareCanvasDocument } from '../canvas/canvas-iframe';
import { SessionScreen } from '../SessionScreen';
import { taken, testStream } from '../testStream';
import type { StreamEvent } from '../types';
import { CLOSE_TAB } from './closeTabKey';
import { ClosedTabs } from './closedTabs';
import { DbSqlPane } from './db-sql-pane';
import { SqlTabs } from './db-sql-tabs';
import { FRAME_TAB_KEY, tabActionOf } from './tabKeys';
import { Workspace } from './workspace';

let push: (event: StreamEvent) => void;
let streaming: boolean;
let seq: number;
beforeEach(() => {
  streaming = false;
  seq = 0;
  window.localStorage.clear();
  Workspace.reset();
  SqlTabs.reset();
  ClosedTabs.clear();
  vi.stubGlobal('quringNative', { platform: 'desktop', version: '1' });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) {
      streaming = true;
      return new Response(testStream((controller) => {
        push = (e) => controller.enqueue(new TextEncoder().encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.endsWith('/files')) return new Response('{"items":[]}');
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok1' });
    if (url.includes('/canvas?')) return new Response('<html><body>Page</body></html>');
    return new Response('{}');
  }));
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const send = (event: object) => act(async () => { push({ seq: ++seq, ...event } as StreamEvent); await taken(); });
async function start(...files: string[]) {
  render(<SessionScreen id="c1" me="p1" />);
  await waitFor(() => expect(streaming).toBe(true));
  await send({ type: 'session.updated', state: 'idle' });
  await send({ type: 'workflow.started', workflowId: 't1' });
  for (const name of files) await send({ type: 'node.completed', workflowId: 't1', node: { type: 'canvas', id: `cv-${name}`, name: `outputs/${name}` } });
}
const cells = () => [...document.querySelectorAll<HTMLElement>('#dbSqlTabsList [role=tab]')];
const label = (el?: Element) => el?.querySelector('.db-sql-tab-label')?.textContent;
const labels = () => cells().map(label);
/** The one tab drawn as in front. */
const front = () => {
  const drawn = cells().filter((el) => el.getAttribute('aria-selected') === 'true');
  expect(drawn).toHaveLength(1);
  return label(drawn[0]);
};
const PLACE: Record<string, string> = { t: 'KeyT', T: 'KeyT' };
/** True: the key was taken. */
const press = (key: string, more: KeyboardEventInit = {}, on: Element = document.body) =>
  !fireEvent.keyDown(on, { key, code: PLACE[key] ?? (/^\d$/.test(key) ? `Digit${key}` : key), ctrlKey: true, cancelable: true, ...more });
const ctrlW = async () => {
  await act(async () => { window.dispatchEvent(new Event(CLOSE_TAB, { cancelable: true })); });
};

test('the next and the one before go round, over the files and the SQL tabs alike, also from the message box', async () => {
  await start('a.html', 'b.html');
  act(() => { SqlTabs.openBlank(); });
  const [, , sql] = labels();
  expect(front()).toBe(sql);
  const composer = document.querySelector('textarea')!;
  composer.focus();
  expect(press('PageDown', {}, composer)).toBe(true);
  expect(front()).toBe('a.html');
  press('Tab', {}, composer);
  expect(front()).toBe('b.html');
  press('PageUp');
  press('Tab', { shiftKey: true });
  expect(front()).toBe(sql);
  expect(document.activeElement).toBe(composer);
});

test('a digit goes to that tab, 9 to the last, and one with no tab nowhere', async () => {
  await start('a.html', 'b.html', 'c.html');
  press('9');
  expect(front()).toBe('c.html');
  press('2');
  expect(front()).toBe('b.html');
  expect(press('7')).toBe(false);
  expect(front()).toBe('b.html');
});

test('closed tabs come back one by one where they stood, also the one the Canvas closed with', async () => {
  await start('a.html', 'b.html', 'c.html');
  press('2');
  await ctrlW();
  await ctrlW();
  await ctrlW();
  expect([labels(), Workspace.isOpen()]).toEqual([[], false]);
  for (const now of [['c.html'], ['a.html', 'c.html'], ['a.html', 'b.html', 'c.html']]) {
    expect(press('T', { shiftKey: true })).toBe(true);
    expect(labels()).toEqual(now);
  }
  expect(front()).toBe('b.html');
  expect(press('T', { shiftKey: true })).toBe(false);
});

test('an SQL tab comes back with its statement', async () => {
  await start('a.html');
  act(() => { SqlTabs.openBlank(); });
  const tab = SqlTabs.active()!;
  vi.spyOn(DbSqlPane, 'readSql').mockReturnValue('SELECT 1');
  vi.spyOn(SqlTabs, 'touched').mockReturnValue(false);
  const [, sql] = labels();
  await act(async () => { await SqlTabs.close(tab.id); });
  expect(labels()).toEqual(['a.html']);
  press('T', { shiftKey: true });
  expect(front()).toBe(sql);
  expect(SqlTabs.active()!.sql).toBe('SELECT 1');
});

test('a tab opened again from the conversation is not opened twice', async () => {
  await start('a.html', 'b.html');
  await ctrlW();
  fireEvent.click(screen.getByTestId('canvas-cv-a.html'));
  expect(labels()).toEqual(['b.html', 'a.html']);
  expect(press('T', { shiftKey: true })).toBe(false);
  expect(labels()).toEqual(['b.html', 'a.html']);
});

test('a tab moves by a place among its kind and stops at the end', async () => {
  await start('a.html', 'b.html');
  act(() => { SqlTabs.openBlank(); SqlTabs.openBlank(); });
  const [, , one, two] = labels();
  press('PageUp', { shiftKey: true });
  expect(labels()).toEqual(['a.html', 'b.html', two, one]);
  press('PageUp', { shiftKey: true });
  expect(labels()).toEqual(['a.html', 'b.html', two, one]);
  press('1');
  press('PageDown', { shiftKey: true });
  press('PageDown', { shiftKey: true });
  expect(labels()).toEqual(['b.html', 'a.html', two, one]);
  expect(front()).toBe('a.html');
});

test('with one tab, with the Canvas closed by the person and under a dialog the keys are left alone', async () => {
  await start('a.html');
  expect(press('PageDown')).toBe(false);
  await send({ type: 'node.completed', workflowId: 't1', node: { type: 'canvas', id: 'cv-b', name: 'outputs/b.html' } });
  const dialog = document.body.appendChild(document.createElement('div'));
  dialog.className = 'modal';
  expect(press('PageDown')).toBe(false);
  dialog.remove();
  await ctrlW();
  act(() => Workspace.close());
  expect(press('T', { shiftKey: true })).toBe(false);
  expect(press('1')).toBe(false);
  expect(Workspace.isOpen()).toBe(false);
});

test('a key pressed in the page of the Canvas counts only from the page that has the keyboard', async () => {
  await start('a.html', 'b.html');
  const frame = await waitFor(() => screen.getAllByTestId('canvas-frame')[0] as HTMLIFrameElement);
  const data = { type: FRAME_TAB_KEY, key: 'PageDown', code: 'PageDown', ctrlKey: true, altKey: false, shiftKey: false, metaKey: false, repeat: false };
  const say = () => fireEvent(window, new MessageEvent('message', { data, source: frame.contentWindow }));
  document.querySelector('textarea')!.focus();
  say();
  expect(front()).toBe('a.html');
  vi.spyOn(document, 'activeElement', 'get').mockReturnValue(frame);
  say();
  vi.restoreAllMocks();
  await waitFor(() => expect(front()).toBe('b.html'));
});

test('in a browser the keys are the browser\'s, in the screen and in a page', async () => {
  const has = () => [prepareCanvasDocument('<p>x</p>', 'n'), lockedDocument('<p>x</p>')].map((page) => page.includes(FRAME_TAB_KEY));
  expect(has()).toEqual([true, true]);
  vi.stubGlobal('quringNative', undefined);
  expect(has()).toEqual([false, false]);
  await start('a.html', 'b.html');
  expect(press('PageDown')).toBe(false);
  expect(press('2')).toBe(false);
  expect(front()).toBe('a.html');
});

test('the keys are Chrome\'s of each system', () => {
  const of = (code: string, mods: string, mac: boolean, key = code) => tabActionOf({ key, code, repeat: false,
    ctrlKey: mods.includes('c'), altKey: mods.includes('a'), shiftKey: mods.includes('s'), metaKey: mods.includes('m') }, mac);
  const next = { do: 'step', by: 1 };
  expect([of('ArrowRight', 'ma', true), of('BracketRight', 'ms', true), of('Tab', 'c', true), of('PageDown', 'c', true)]).toEqual([next, next, next, next]);
  expect([of('Digit3', 'm', true), of('KeyT', 'ms', true, 'ㅅ')]).toEqual([{ do: 'nth', at: 2 }, { do: 'reopen' }]);
  // ⌃1 is macOS' own, ⌘→ and ⌥→ move the caret, and AltGr types a character.
  expect([of('Digit3', 'c', true), of('ArrowRight', 'm', true), of('ArrowRight', 'a', true), of('ArrowRight', 'ma', false), of('Digit3', 'ca', false), of('Digit3', 'm', false)])
    .toEqual([null, null, null, null, null, null]);
  expect([of('Numpad3', 'c', false, 'PageDown'), of('Numpad3', 'c', false, '3')]).toEqual([next, { do: 'nth', at: 2 }]);
});
