// Purpose: incident — 2026-12-28 (#12800), the Canvas held one file, so what an answer opened took away what the person was reading.
// invariant — what arrives stands as a new tab and moves neither the tab in front nor the caret; a closed Canvas opens with it only
// where it does not cover the conversation; only the person, or the agent the person asks, changes the tab in front or closes one,
// and what the person made in a page is not lost without their word.
// The desktop app's Ctrl+W closes the tab in front as its close button does, and never more than that.
// Rule: CW-I29, QAP-C27, QAP-C29, SHL-C34
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { lostOnLeaving } from '../../desktop/unsent';
import { t } from '../../i18n';
import { workCanvas } from '../../screen/canvas';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';
import { CLOSE_TAB } from '../workspace/closeTabKey';
import { SqlTabs } from '../workspace/db-sql-tabs';
import { NARROW } from '../workspace/narrow';
import { Workspace } from '../workspace/workspace';
import { SessionClock } from '../../personal/sessionClock';
import { FRAME_FOCUSED, FRAME_PRESSED, FRAME_TOUCHED } from './frameTouched';
import { tabLabels } from './tabs';
import { taken, testStream } from '../testStream';

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let calls: string[];
let answers: { questionId: string; answer: string }[];
let features: Record<string, unknown>;
let filesStatus: number;
let page: () => Response;
let seq: number;

beforeEach(() => {
  calls = [];
  answers = [];
  features = {};
  filesStatus = 200;
  page = () => new Response('<html><body><h1>Page</h1></body></html>', { status: 200 });
  seq = 0;
  window.localStorage.clear();
  Workspace.reset();
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push(url);
    if (url.endsWith('/stream')) {
      return new Response(testStream((controller) => {
        push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.endsWith('/answers')) answers.push(JSON.parse(String(init?.body)));
    if (url.includes('/api/capabilities')) return Response.json({ features });
    if (url.endsWith('/files')) return new Response('{"items":[]}', { status: filesStatus });
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok1' });
    if (url.includes('/canvas?')) return page();
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const send = (event: Omit<StreamEvent, 'seq'>) => act(async () => { push({ seq: ++seq, ...event } as StreamEvent); await taken(); });
async function start(me = 'p1') {
  calls.length = 0;
  render(<SessionScreen id="c1" me={me} />);
  await waitFor(() => expect(calls).toContain('/api/sessions/c1/stream'));
  await send({ type: 'session.updated', state: 'idle' } as StreamEvent);
  await send({ type: 'workflow.started', workflowId: 't1' } as StreamEvent);
}
let made = 0;
const opened = (name: string) => send({ type: 'node.completed', workflowId: 't1',
  node: { type: 'canvas', id: `cv${++made}`, name: `outputs/${name}` } } as StreamEvent);
const labels = () => screen.queryAllByTestId('canvas-tab').map((tab) => tab.querySelector('.db-sql-tab-label')?.textContent);
const tab = (name: string) => screen.getAllByTestId('canvas-tab').find((el) => el.getAttribute('data-canvas-tab') === `c1/outputs/${name}`)!;
const front = () => screen.getAllByTestId('canvas-tab').filter((el) => el.getAttribute('aria-selected') === 'true')
  .map((el) => el.querySelector('.db-sql-tab-label')?.textContent);
const reads = (name: string) => calls.filter((u) => u.includes('/canvas?') && decodeURIComponent(u).includes(`outputs/${name}`)).length;
const tick = () => act(() => new Promise((done) => setTimeout(done, 5)));
let looks = 0;
async function ask(actions: Record<string, unknown>[], name?: string) {
  const id = `look${++looks}`;
  await send({ type: 'node.started', workflowId: 't1', node: { type: 'canvasLook', id, mode: 'tabs', name, actions, state: 'open' } } as unknown as StreamEvent);
  await waitFor(() => expect(answers.some((a) => a.questionId === id)).toBe(true), { timeout: 3000 });
  return JSON.parse(answers.find((a) => a.questionId === id)!.answer);
}

test('a second file stands as a new tab; the tab in front, the page in it and the caret stay', async () => {
  await start();
  await opened('a.html');
  expect(Workspace.isOpen()).toBe(true);
  await waitFor(() => expect(reads('a.html')).toBe(1));
  const composer = document.querySelector('textarea')!;
  composer.focus();

  await opened('b.html');

  expect(labels()).toEqual(['a.html', 'b.html']);
  expect(front()).toEqual(['a.html']);
  expect(tab('b.html').className).toContain('is-fresh');
  expect(document.activeElement).toBe(composer);
  expect(reads('b.html')).toBe(0);

  fireEvent.click(tab('b.html'));
  expect(front()).toEqual(['b.html']);
  expect(tab('b.html').className).not.toContain('is-fresh');
  await waitFor(() => expect(reads('b.html')).toBe(1));
  fireEvent.click(tab('a.html'));
  await act(() => new Promise((done) => setTimeout(done, 50)));
  expect(reads('a.html')).toBe(1);
});

test('a file opened again is read again in the tab it has', async () => {
  await start();
  await opened('a.html');
  await opened('b.html');
  await waitFor(() => expect(reads('a.html')).toBe(1));

  await opened('a.html');

  expect(labels()).toEqual(['a.html', 'b.html']);
  await waitFor(() => expect(reads('a.html')).toBe(2));
});

test('on a phone the tab waits behind the card', async () => {
  vi.spyOn(NARROW, 'matches', 'get').mockReturnValue(true);
  await start();
  await opened('a.html');
  expect(Workspace.isOpen()).toBe(false);
  expect(labels()).toEqual(['a.html']);
  expect(tab('a.html').className).toContain('is-fresh');
});

test('closing a tab gives its neighbour the front, and the last one closes the Canvas; the same tabs stand when the conversation is opened again', async () => {
  await start();
  await opened('a.html');
  await opened('b.html');
  await opened('c.html');
  fireEvent.click(tab('b.html'));
  fireEvent.click(tab('b.html').querySelector('[data-testid="canvas-tab-close"]')!);
  await waitFor(() => expect(labels()).toEqual(['a.html', 'c.html']));
  expect(front()).toEqual(['a.html']);

  cleanup();
  Workspace.reset();
  await start();
  await waitFor(() => expect(labels()).toEqual(['a.html', 'c.html']));
  expect(Workspace.isOpen()).toBe(false);

  for (const name of ['a.html', 'c.html']) {
    fireEvent.click(tab(name));
    fireEvent.click(tab(name).querySelector('[data-testid="canvas-tab-close"]')!);
    await waitFor(() => expect(labels()).not.toContain(name));
  }
  expect(Workspace.isOpen()).toBe(false);
});

// A read is sent again for a minute before it fails.
const aMinuteOn = () => {
  const later = Date.now() + 61_000;
  vi.spyOn(Date, 'now').mockReturnValue(later);
};
test.each<[string, () => Response]>([
  ['the connection stays down', () => { aMinuteOn(); throw new TypeError('Failed to fetch'); }],
  ['the server is still restarting', () => { aMinuteOn(); return new Response('', { status: 503 }); }],
  ['the server fails', () => new Response('{}', { status: 500 })],
  ['the file is gone', () => new Response('{}', { status: 404 })],
])('a tab an answer opened stays and says why when its page cannot be read (%s), and is read again', async (_, fails) => {
  const readable = page;
  page = fails;
  await start();
  await opened('a.html');
  expect(await screen.findByTestId('document-refused')).toBeTruthy();
  expect(labels()).toEqual(['a.html']);
  expect(front()).toEqual(['a.html']);
  expect(window.localStorage.getItem('quring.canvasTabs')).toContain('a.html');

  page = readable;
  fireEvent.click(screen.getByRole('button', { name: t('canvas.reload') }));
  await waitFor(() => expect(screen.getByTestId('canvas-frame').getAttribute('src')).toContain('tok1'));
  expect(screen.queryByTestId('document-refused')).toBeNull();
});

test('past the limit of the deployment the tab left behind longest gives way, never the one in front', async () => {
  features = { canvasMaxTabs: 2 };
  await start();
  await waitFor(() => expect(calls.some((u) => u.includes('/api/capabilities'))).toBe(true));
  await opened('a.html');
  await opened('b.html');
  await opened('c.html');
  expect(labels()).toEqual(['a.html', 'c.html']);
  await tick();
  fireEvent.click(tab('c.html'));
  await tick();
  fireEvent.click(tab('a.html'));
  await tick();
  fireEvent.click(tab('c.html'));
  await opened('d.html');
  expect(labels()).toEqual(['c.html', 'd.html']);
});

test('what was opened first stays when the person came back to it later than to another', async () => {
  features = { canvasMaxTabs: 3 };
  await start();
  await waitFor(() => expect(calls.some((u) => u.includes('/api/capabilities'))).toBe(true));
  for (const name of ['a.html', 'b.html', 'c.html']) {
    await opened(name);
    await tick();
  }
  for (const name of ['b.html', 'a.html', 'c.html']) {
    fireEvent.click(tab(name));
    await tick();
  }
  await opened('d.html');
  expect(labels()).toEqual(['a.html', 'c.html', 'd.html']);
});

test('a person who may not read the workspace gets no tab, neither for what was opened nor by pressing its card', async () => {
  filesStatus = 403;
  calls.length = 0;
  render(<SessionScreen id="c1" me="p2" />);
  await waitFor(() => expect(calls).toContain('/api/sessions/c1/stream'));
  await send({ type: 'workflow.started', workflowId: 't1' } as StreamEvent);
  await opened('a.html');
  await send({ type: 'session.updated', state: 'idle' } as StreamEvent);
  await opened('b.html');
  await tick();
  expect(labels()).toEqual([]);

  fireEvent.click(screen.getByTestId(`canvas-cv${made}`));
  await tick();
  expect(labels()).toEqual([]);
  expect(Workspace.isOpen()).toBe(false);
  expect(window.localStorage.getItem('quring.canvasTabs') ?? '').not.toContain('b.html');
});

test('the tabs a person left are not shown to another account in the same browser, and are erased', async () => {
  await start('p1');
  await opened('salary.html');
  await waitFor(() => expect(window.localStorage.getItem('quring.canvasTabs')).toContain('salary.html'));

  cleanup();
  Workspace.reset();
  await start('p2');
  await tick();
  expect(labels()).toEqual([]);
  expect(window.localStorage.getItem('quring.canvasTabs') ?? '').not.toContain('salary.html');
});

test('signing out erases the tabs of the browser', async () => {
  await start();
  await opened('salary.html');
  await waitFor(() => expect(window.localStorage.getItem('quring.canvasTabs')).toContain('salary.html'));
  cleanup();
  new SessionClock().markSignedOut();
  expect(window.localStorage.getItem('quring.canvasTabs')).toBeNull();
});

test('after a reload the agent is told the tab the person viewed last, though the Canvas is closed', async () => {
  await start();
  await opened('a.html');
  await opened('b.html');
  fireEvent.click(tab('b.html'));
  cleanup();
  Workspace.reset();
  await start();
  await waitFor(() => expect(labels()).toEqual(['a.html', 'b.html']));
  expect(await ask([])).toEqual({ ok: true, shape: { open: false,
    tabs: [{ name: 'outputs/a.html', shown: false }, { name: 'outputs/b.html', shown: true }] } });
});

test('files of one name are told apart by their folder', () => {
  const names = (...all: string[]) => tabLabels(all.map((name) => ({ name })));
  expect(names('outputs/a/표.csv', 'outputs/b/표.csv', 'outputs/c.md')).toEqual(['a/표.csv', 'b/표.csv', 'c.md']);
  expect(names('outputs/표.csv', 'outputs/b/표.csv')).toEqual(['표.csv', 'b/표.csv']);
  expect(names('outputs/x/site/index.html', 'outputs/y/site/index.html', 'outputs/index.html')).toEqual(['x/site', 'y/site', 'index.html']);
});

const said = (workflowId: string, id: string, text: string, more = {}) => send({ type: 'message.completed', workflowId,
  message: { type: 'agentMessage', id, text, phase: 'final', ...more } } as StreamEvent);
const asks = (workflowId: string, id: string, text: string) => send({ type: 'message.completed', workflowId,
  message: { type: 'userMessage', id, text } } as StreamEvent);
const answerNode = (workflowId: string, name: string) => send({ type: 'node.completed', workflowId,
  node: { type: 'canvas', id: `cv${++made}`, name, answer: true } } as StreamEvent);

test('an answer opened as a tab is the one the conversation has, and stays when the conversation goes on', async () => {
  await start();
  await asks('t1', 'u1', 'How much did we sell?');
  await said('t1', 'a0', 'Let me look.', { phase: 'commentary' });
  await answerNode('t1', 'Sales');
  expect(labels()).toEqual(['Sales']);
  const pane = screen.getByTestId('canvas-answer');
  expect(pane.textContent).toContain('How much did we sell?');
  expect(pane.textContent).not.toContain('Let me look.');
  // nothing is drawn in the conversation for the opening itself
  expect(screen.queryByTestId(`canvas-cv${made}`)).toBeNull();

  await said('t1', 'a1', 'We sold **405**.');
  await waitFor(() => expect(screen.getByTestId('canvas-answer').textContent).toMatch(/We sold .*405/));
  await send({ type: 'workflow.completed', workflowId: 't1', status: 'completed' } as StreamEvent);
  await send({ type: 'workflow.started', workflowId: 't2' } as StreamEvent);
  await said('t2', 'a2', 'Other news.');
  expect(pane.textContent).toMatch(/We sold .*405/);
  expect(pane.textContent).not.toContain('Other news.');
  expect(calls.some((u) => u.includes('/canvas?') || u.includes('/files/content'))).toBe(false);
});

test('answers stand behind what the person reads, one tab for each turn, and the agent names and closes them by their title', async () => {
  await start();
  await opened('a.html');
  await answerNode('t1', 'Sales');
  await said('t1', 'a1', 'First answer.');
  expect(labels()).toEqual(['a.html', 'Sales']);
  expect(front()).toEqual(['a.html']);
  await send({ type: 'workflow.completed', workflowId: 't1', status: 'completed' } as StreamEvent);
  await send({ type: 'workflow.started', workflowId: 't2' } as StreamEvent);
  await answerNode('t2', 'Sales');
  const id = `look${++looks}`;
  await send({ type: 'node.started', workflowId: 't2', node: { type: 'canvasLook', id, mode: 'tabs', name: 'answer: Sales',
    actions: [{ action: 'close_tab' }], state: 'open' } } as unknown as StreamEvent);
  await waitFor(() => expect(answers.some((a) => a.questionId === id)).toBe(true), { timeout: 3000 });
  expect(JSON.parse(answers.find((a) => a.questionId === id)!.answer).shape.tabs).toEqual([
    { name: 'outputs/a.html', shown: true }, { name: 'answer: Sales', shown: false }]);
  fireEvent.click(screen.getAllByTestId('canvas-tab')[1]);
  expect(screen.getByTestId('canvas-answer').textContent).not.toContain('First answer.');
});

test('the agent opens an earlier answer again by its turn, and one this conversation does not have opens nothing', async () => {
  await start();
  await said('t1', 'a1', 'We sold 405.');
  await send({ type: 'workflow.completed', workflowId: 't1', status: 'completed' } as StreamEvent);
  await send({ type: 'workflow.started', workflowId: 't2' } as StreamEvent);
  const again = (name: string, of: string) => send({ type: 'node.completed', workflowId: 't2',
    node: { type: 'canvas', id: `cv${++made}`, name, answer: true, of } } as StreamEvent);
  await again('Sales', 't1');
  await again('Costs', 't9');
  expect(labels()).toEqual(['Sales']);
  await waitFor(() => expect(screen.getByTestId('canvas-answer').textContent).toContain('We sold 405.'));
});

test('a closed tab stays closed when the conversation is opened again with the turn of an answer opened again not yet read in', async () => {
  const later = async () => {
    await send({ type: 'workflow.started', workflowId: 't2' } as StreamEvent);
    for (const node of [{ id: 'cv-a', name: 'outputs/a.html' }, { id: 'cv-b', name: 'outputs/b.html' }, { id: 'cv-s', name: 'Sales', answer: true, of: 't1' }]) {
      await send({ type: 'node.completed', workflowId: 't2', node: { type: 'canvas', ...node } } as StreamEvent);
    }
    await send({ type: 'workflow.completed', workflowId: 't2', status: 'completed' } as StreamEvent);
  };
  await start();
  await said('t1', 'a1', 'We sold 405.');
  await send({ type: 'workflow.completed', workflowId: 't1', status: 'completed' } as StreamEvent);
  await later();
  expect(labels()).toEqual(['a.html', 'b.html', 'Sales']);
  fireEvent.click(tab('b.html').querySelector('[data-testid="canvas-tab-close"]')!);
  await waitFor(() => expect(labels()).toEqual(['a.html', 'Sales']));

  cleanup();
  Workspace.reset();
  calls.length = 0;
  render(<SessionScreen id="c1" me="p1" />);
  await waitFor(() => expect(calls).toContain('/api/sessions/c1/stream'));
  await send({ type: 'history.earlier' } as StreamEvent);
  await later();
  await send({ type: 'session.updated', state: 'idle' } as StreamEvent);
  await waitFor(() => expect(labels()).toContain('Sales'));
  await tick();
  expect(labels()).toEqual(['a.html', 'Sales']);
});

test('an answer tab whose answer the person took back says so', async () => {
  await start();
  await asks('t1', 'u1', 'How much?');
  await answerNode('t1', 'Sales');
  await said('t1', 'a1', 'We sold 405.');
  await send({ type: 'workflow.completed', workflowId: 't1', status: 'completed' } as StreamEvent);
  await waitFor(() => expect(screen.getByTestId('canvas-answer').textContent).toContain('We sold 405.'));
  await send({ type: 'messages.retracted', entryId: 'u1', workflowIds: ['t1'] } as unknown as StreamEvent);
  await waitFor(() => expect(screen.getByTestId('canvas-answer').textContent).not.toContain('We sold 405.'));
});

test('the agent closes and opens the Canvas, brings a tab to the front and closes one, and is told the screen after it', async () => {
  await start();
  await opened('a.html');
  await opened('b.html');
  const both = (shown: string) => ['a.html', 'b.html'].map((n) => ({ name: `outputs/${n}`, shown: n === shown }));
  expect(await ask([], 'outputs/b.html')).toEqual({ ok: true, shape: { open: true, tabs: both('a.html') } });
  expect(await ask([{ action: 'close' }])).toEqual({ ok: true, shape: { open: false, tabs: both('a.html') } });
  expect(await ask([{ action: 'open' }])).toEqual({ ok: true, shape: { open: true, tabs: both('a.html') } });
  expect(await ask([{ action: 'show_tab' }], 'outputs/b.html')).toEqual({ ok: true, shape: { open: true, tabs: both('b.html') } });
  expect(await ask([{ action: 'close_tab' }], 'outputs/gone.html')).toEqual({ ok: false, reason: 'no-such-tab' });
  expect(await ask([{ action: 'close_tab' }], 'outputs/a.html'))
    .toEqual({ ok: true, shape: { open: true, tabs: [{ name: 'outputs/b.html', shown: true }] } });
  expect(labels()).toEqual(['b.html']);
});

test('a page that says it holds the focus while the composer has it is taken it back from, unless the person pressed in it', async () => {
  await start();
  await opened('a.html');
  await waitFor(() => expect(screen.getByTestId('canvas-frame').getAttribute('src')).toContain('tok1'));
  const frame = screen.getByTestId('canvas-frame') as HTMLIFrameElement;
  const says = (type: string) => fireEvent(window, new MessageEvent('message', { data: { type }, source: frame.contentWindow }));
  const composer = document.querySelector('textarea')!;
  composer.focus();
  const came = vi.fn();
  composer.addEventListener('focus', came);

  says(FRAME_FOCUSED);
  expect(came).toHaveBeenCalledTimes(1);
  expect(document.activeElement).toBe(composer);

  says(FRAME_PRESSED);
  says(FRAME_FOCUSED);
  expect(came).toHaveBeenCalledTimes(1);
});

test('while the desktop app finds in the page, a page that holds what was found keeps the focus', async () => {
  await start();
  await opened('a.html');
  const frame = screen.getByTestId('canvas-frame') as HTMLIFrameElement;
  await waitFor(() => expect(frame.getAttribute('src')).toContain('tok1'));
  const composer = document.querySelector('textarea')!;
  const moves = () => {
    composer.focus();
    // A frame that takes the focus from within is not told to the document above it, as jsdom's `focus()` would.
    window.addEventListener('focusin', (e) => e.stopImmediatePropagation(), { capture: true, once: true });
    frame.focus();
    fireEvent(window, new Event('blur'));
    return document.activeElement;
  };

  expect(moves()).toBe(composer);
  fireEvent(window, new Event('quring:find'));
  expect(moves()).toBe(frame);
  fireEvent(window, new Event('quring:find-end'));
  expect(moves()).toBe(composer);
});

test('a page the person wrote in is closed by the agent only with discard, and by the person after a question', async () => {
  await start();
  await opened('a.html');
  await waitFor(() => expect(screen.getByTestId('canvas-frame').getAttribute('src')).toContain('tok1'));
  const frame = screen.getByTestId('canvas-frame') as HTMLIFrameElement;
  expect(lostOnLeaving()).toBe(false);
  fireEvent(window, new MessageEvent('message', { data: { type: FRAME_TOUCHED }, source: frame.contentWindow }));

  expect(lostOnLeaving()).toBe(true);
  expect(await ask([{ action: 'close_tab' }], 'outputs/a.html')).toEqual({ ok: false, reason: 'unsaved' });
  fireEvent.click(screen.getByTestId('canvas-tab-close'));
  fireEvent.click(await waitFor(() => document.querySelector('.confirm-dialog__cancel')!));
  expect(labels()).toEqual(['a.html']);

  expect(await ask([{ action: 'close_tab', discard: true }], 'outputs/a.html')).toEqual({ ok: true, shape: { open: false, tabs: [] } });
  expect(lostOnLeaving()).toBe(false);
});

/** What the person tells the voice to do. Not inside `act`, which would hold back the drawing that it waits for. */
const voice = workCanvas;

test('the voice closes and opens the Canvas and works its tabs by what they are called, and tells only what the screen shows', async () => {
  await start();
  expect(await voice('open')).toMatchObject({ outcome: 'nothing-open', open: false });
  await opened('sales report.html');
  await opened('sales plan.html');
  expect(await voice('close')).toMatchObject({ outcome: 'ok', open: false });
  expect(Workspace.isOpen()).toBe(false);
  expect(await voice('close')).toMatchObject({ outcome: 'there', open: false });
  expect(await voice('open')).toMatchObject({ outcome: 'ok', open: true, front: 'sales report.html' });
  expect(await voice('show_tab', 'sales')).toMatchObject({ outcome: 'several' });
  expect(await voice('show_tab', 'gone')).toMatchObject({ outcome: 'none', tabs: ['sales report.html', 'sales plan.html'] });
  expect(await voice('show_tab', 'Sales Plan')).toMatchObject({ outcome: 'ok', front: 'sales plan.html' });
  expect(front()).toEqual(['sales plan.html']);
  expect(await voice('close_tab', 'outputs/sales report.html')).toMatchObject({ outcome: 'ok', tabs: ['sales plan.html'] });

  vi.spyOn(Workspace, 'close').mockImplementationOnce(() => undefined);
  expect(await voice('close')).toMatchObject({ outcome: 'stayed', open: true });

  expect(await voice('close_tab')).toMatchObject({ outcome: 'ok', open: false, tabs: [] });
  cleanup();
  expect(await voice('open')).toBeNull();
});

test('the voice opens a file that stands in the conversation by its name, whether it had a tab or not', async () => {
  await start();
  await opened('sales report.html');
  await opened('plan.html');
  expect(await voice('close_tab', 'sales')).toMatchObject({ outcome: 'ok' });
  expect(await voice('close_tab', 'plan')).toMatchObject({ outcome: 'ok', open: false, tabs: [] });
  expect(await voice('open')).toMatchObject({ outcome: 'nothing-open', files: ['plan.html', 'sales report.html'] });
  expect(await voice('open', 'budget')).toMatchObject({ outcome: 'none', open: false, files: ['plan.html', 'sales report.html'] });
  expect(await voice('open', 'Sales')).toMatchObject({ outcome: 'ok', open: true, front: 'sales report.html' });
  expect(await voice('open', 'Sales')).toMatchObject({ outcome: 'there', open: true });
  expect(await voice('open', 'plan')).toMatchObject({ outcome: 'ok', front: 'plan.html' });
  expect(await voice('open', 'Sales')).toMatchObject({ outcome: 'ok', front: 'sales report.html' });
});

test('a file called by its whole name is opened though a tab holds that name in a longer one or with another ending', async () => {
  await start();
  await opened('report.html');
  await opened('report v2.html');
  expect(await voice('close_tab', 'report.html')).toMatchObject({ outcome: 'ok', tabs: ['report v2.html'] });
  expect(await voice('open', 'report.html')).toMatchObject({ outcome: 'ok', front: 'report.html' });
  expect(await voice('close_tab', 'report.html')).toMatchObject({ outcome: 'ok', tabs: ['report v2.html'] });
  expect(await voice('show_tab', 'Report')).toMatchObject({ outcome: 'ok', front: 'report.html' });

  await opened('report.htm');
  expect(await voice('close_tab', 'report.html')).toMatchObject({ outcome: 'ok' });
  expect(await voice('open', 'report.html')).toMatchObject({ outcome: 'ok', front: 'report.html' });
});

test('tabs of one file name in two folders are asked about, not decided by the file in the conversation', async () => {
  await start();
  await opened('a/report.html');
  await opened('b/report.html');
  expect(await voice('open', 'report.html')).toMatchObject({ outcome: 'several' });
});

test('a page the person wrote in is closed at their word only once they say so on the screen', async () => {
  await start();
  await opened('a.html');
  await waitFor(() => expect(screen.getByTestId('canvas-frame').getAttribute('src')).toContain('tok1'));
  fireEvent(window, new MessageEvent('message', { data: { type: FRAME_TOUCHED }, source: (screen.getByTestId('canvas-frame') as HTMLIFrameElement).contentWindow }));

  expect(await voice('close_tab', 'a')).toMatchObject({ outcome: 'asks', tabs: ['a.html'] });
  expect(await voice('close_tab', 'a')).toBe('held');
  expect(labels()).toEqual(['a.html']);
  fireEvent.click(await waitFor(() => document.querySelector('.confirm-dialog__ok, .confirm-dialog__confirm')!));
  await waitFor(() => expect(labels()).toEqual([]));
});

/** The app's Ctrl+W. True: the console took it, so the app closes no window. */
const ctrlW = () => !fireEvent(window, new Event(CLOSE_TAB, { cancelable: true }));

test('Ctrl+W of the desktop app closes the tab in front, then the Canvas with its last, and then nothing', async () => {
  await start();
  await opened('a.html');
  await opened('b.html');
  fireEvent.click(tab('b.html'));

  expect(ctrlW()).toBe(true);
  await waitFor(() => expect(labels()).toEqual(['a.html']));
  expect(front()).toEqual(['a.html']);
  expect(ctrlW()).toBe(true);
  await waitFor(() => expect(labels()).toEqual([]));
  expect(Workspace.isOpen()).toBe(false);
  expect(ctrlW()).toBe(true);
  cleanup();
  expect(ctrlW()).toBe(false);
});

test('Ctrl+W closes no tab of a Canvas that is closed', async () => {
  await start();
  await opened('a.html');
  act(() => Workspace.close());
  expect(ctrlW()).toBe(true);
  await tick();
  expect(labels()).toEqual(['a.html']);
});

test('Ctrl+W asks before a page the person wrote in goes, and pressed again under the question does nothing', async () => {
  await start();
  await opened('a.html');
  await opened('b.html');
  await waitFor(() => expect(screen.getByTestId('canvas-frame').getAttribute('src')).toContain('tok1'));
  fireEvent(window, new MessageEvent('message', { data: { type: FRAME_TOUCHED }, source: (screen.getByTestId('canvas-frame') as HTMLIFrameElement).contentWindow }));

  ctrlW();
  const cancel = await waitFor(() => document.querySelector('.confirm-dialog__cancel')!);
  expect(ctrlW()).toBe(true);
  await tick();
  expect(document.querySelectorAll('.confirm-dialog')).toHaveLength(1);
  fireEvent.click(cancel);
  await tick();
  expect(labels()).toEqual(['a.html', 'b.html']);
});

test('Ctrl+W closes the SQL tab when that is the one in front, and leaves the files', async () => {
  await start();
  await opened('a.html');
  act(() => { SqlTabs.openBlank(); });
  const open = SqlTabs.tabs.length;
  expect(Workspace.isSqlActive()).toBe(true);

  expect(ctrlW()).toBe(true);
  await waitFor(() => expect(SqlTabs.tabs).toHaveLength(open - 1));
  expect(labels()).toEqual(['a.html']);
});
