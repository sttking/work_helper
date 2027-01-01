import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from './SessionScreen';
import { draftOf } from './chat/drafts';
import type { StreamEvent } from './types';
import { prefsUnavailable, prefsUnread, setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { SETTLING } from './settling';

const performLook = vi.hoisted(() => vi.fn());
vi.mock('./canvas/look', async (original) => ({ ...(await original<typeof import('./canvas/look')>()), performLook }));

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let calls: { url: string; init?: RequestInit }[];
let canvasStatus = 200;
let gone: string[] = [];
let answerSend: (() => Promise<Response>) | null = null;

function openStream(): Response {
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

beforeEach(() => {
  calls = [];
  canvasStatus = 200;
  answerSend = null;
  prefsUnavailable();
  performLook.mockReset();
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (gone.some((id) => url === `/api/sessions/${id}`)) return new Response('{}', { status: 404 });
    if (url.endsWith('/stream')) return openStream();
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok1' });
    if (url.includes('/canvas?')) return new Response('<html><head></head><body><h1>Sales</h1></body></html>', { status: canvasStatus });
    if (url.endsWith('/messages') && answerSend) return answerSend();
    if (url.endsWith('/messages')) return new Response(JSON.stringify({ workflowId: 't2', mode: 'started' }), { status: 200 });
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  prefsUnread();
  vi.unstubAllGlobals();
});

async function open() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
}

async function emit(events: StreamEvent[]) {
  await act(async () => events.forEach(push));
}

const node = (seq: number, n: Record<string, unknown>, workflowId = 't1'): StreamEvent =>
  ({ seq, type: 'node.completed', workflowId, node: n as StreamEvent['node'] });

test('a plan shows the todos of its latest version only, with a mark for each status', async () => {
  await open();
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    node(2, { type: 'plan', id: 'p1', todos: [{ content: 'Read sales', status: 'in_progress' }, { content: 'Write page', status: 'pending' }] }),
    node(3, { type: 'plan', id: 'p1', todos: [{ content: 'Read sales', status: 'completed' }, { content: 'Write page', status: 'in_progress' }] }),
  ]);

  const plan = await screen.findByTestId('plan-p1');
  expect(screen.getAllByTestId('plan-p1')).toHaveLength(1);
  const items = [...plan.querySelectorAll('li')].map((li) => [li.textContent, li.getAttribute('data-status')]);
  expect(items).toEqual([['Read sales', 'completed'], ['Write page', 'in_progress']]);
  expect(plan.textContent).toContain('1/2 done');
  expect(screen.queryByText(/does not know yet/)).toBeNull();
});

const answered: StreamEvent[] = [
  { seq: 1, type: 'workflow.started', workflowId: 't1' },
  { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'Sales by month.' } },
  node(3, { type: 'followUps', id: 'f1', questions: ['Show July to December', 'Which month grew most?', 'Per region?', 'A fourth one'] }),
];

test('follow-up chips stand under the latest answer once the turn ends, at most three, and a click sends the sentence', async () => {
  await open();
  await emit(answered);
  // the turn still runs: no chips yet
  expect(screen.queryByTestId('follow-ups')).toBeNull();

  await emit([{ seq: 4, type: 'workflow.completed', workflowId: 't1' }]);
  const chips = await screen.findByTestId('follow-ups');
  expect([...chips.querySelectorAll('.follow-up__text')].map((e) => e.textContent))
    .toEqual(['Show July to December', 'Which month grew most?', 'Per region?']);

  fireEvent.click(screen.getByText('Which month grew most?'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/messages')).toBe(true));
  const sent = calls.find((c) => c.url === '/api/sessions/c1/messages')!;
  expect(JSON.parse(sent.init!.body as string).text).toBe('Which month grew most?');
  expect(screen.getByTestId('follow-ups').hasAttribute('inert')).toBe(true);

  // a new turn runs: chips stay away
  await emit([{ seq: 5, type: 'workflow.started', workflowId: 't2' }]);
  await waitFor(() => expect(screen.queryByTestId('follow-ups')).toBeNull());
});

test('the pencil puts the sentence in the input without sending, and only a screen reader is told what the chips are', async () => {
  await open();
  await emit([...answered, { seq: 4, type: 'workflow.completed', workflowId: 't1' }]);

  fireEvent.click((await screen.findAllByLabelText('Edit first'))[0]);
  expect((screen.getByLabelText('Message') as HTMLTextAreaElement).value).toBe('Show July to December');
  expect(calls.some((c) => c.url.endsWith('/messages'))).toBe(false);

  expect(screen.getByRole('region', { name: 'Ask next' })).toBe(screen.getByTestId('follow-ups'));
  expect(screen.queryByText('Ask next')).toBeNull();
  expect(screen.queryByText('Hide')).toBeNull();
});

test('the chips leave as the typed message comes to stand, before the server answers, and stand again when the send fails', async () => {
  let refuse: () => void = () => undefined;
  answerSend = () => new Promise((resolve) => { refuse = () => resolve(new Response('{"code":"x","message":"no"}', { status: 503 })); });
  await open();
  await emit([...answered, { seq: 4, type: 'workflow.completed', workflowId: 't1' }]);
  await screen.findByTestId('follow-ups');
  const leaving = () => screen.getByTestId('follow-ups').hasAttribute('inert') && screen.getByTestId('follow-ups').hasAttribute('data-leaving');

  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'By quarter' } });
  expect(leaving()).toBe(false);
  await act(async () => { fireEvent.click(screen.getByTestId('send')); });
  expect(screen.getByText('By quarter', { selector: '.message-user-bubble *' })).toBeTruthy();
  expect(leaving()).toBe(true);

  await waitFor(() => expect(calls.some((c) => c.url.endsWith('/messages'))).toBe(true));
  await act(async () => refuse());
  await waitFor(() => expect(leaving()).toBe(false));
});

const [started, answer, chipsNode] = answered;
const ended: StreamEvent = { seq: 3, type: 'workflow.completed', workflowId: 't1' };
const late: StreamEvent = { ...chipsNode, seq: 4 };

test('chips that come after the next message was sent are never drawn, and stand once that send has failed', async () => {
  let refuse: () => void = () => undefined;
  answerSend = () => new Promise((resolve) => { refuse = () => resolve(new Response('{"code":"x","message":"no"}', { status: 503 })); });
  await open();
  await emit([started, answer, ended]);
  await screen.findByText('Sales by month.');
  let drawn = 0;
  const watch = new MutationObserver((records) => {
    for (const r of records) for (const n of r.addedNodes) if (n instanceof Element && (n.matches('.follow-ups') || n.querySelector('.follow-ups'))) drawn++;
  });
  watch.observe(document.body, { childList: true, subtree: true });

  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'By quarter' } });
  await act(async () => { fireEvent.click(screen.getByTestId('send')); });
  await emit([late]);
  await act(async () => { await new Promise((done) => setTimeout(done, 50)); });
  expect(drawn).toBe(0);

  await act(async () => refuse());
  await screen.findByTestId('follow-ups');
  watch.disconnect();
});

test('chips that come late stand inside the conversation and do not scroll it, leave the draft alone, and take no press at first', async () => {
  const was = SETTLING.ms;
  SETTLING.ms = 200;
  const to = vi.spyOn(Element.prototype, 'scrollTop', 'set');
  try {
    await open();
    await emit([started, answer, ended]);
    await screen.findByText('Sales by month.');
    const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
    input.focus();
    fireEvent.change(input, { target: { value: 'By qua' } });
    input.setSelectionRange(3, 3);
    await act(async () => { await new Promise((done) => setTimeout(done, 50)); });
    to.mockClear();

    await emit([late]);
    const chips = await screen.findByTestId('follow-ups');
    expect(chips.closest('#messageList')).toBeTruthy();
    expect(to).not.toHaveBeenCalled();
    expect([input.value, input.selectionStart, document.activeElement]).toEqual(['By qua', 3, input]);

    fireEvent.click(screen.getByText('Per region?'));
    fireEvent.click(screen.getAllByLabelText('Edit first')[0]);
    expect(calls.some((c) => c.url.endsWith('/messages'))).toBe(false);
    expect(input.value).toBe('By qua');

    await act(async () => { await new Promise((done) => setTimeout(done, 250)); });
    fireEvent.click(screen.getByText('Per region?'));
    await waitFor(() => expect(calls.some((c) => c.url.endsWith('/messages'))).toBe(true));
  } finally {
    SETTLING.ms = was;
    to.mockRestore();
  }
});

test('turned off, chips that already came go at once, and they stand again when turned on', async () => {
  const turned = (followUps: 'on' | 'off') => act(async () => setPersonalPrefs({ settings: {}, applied: { followUps } } as SettingsResponse));
  await open();
  await emit([...answered, { seq: 4, type: 'workflow.completed', workflowId: 't1' }]);
  await screen.findByTestId('follow-ups');
  await turned('off');
  expect(screen.queryByTestId('follow-ups')).toBeNull();
  await turned('on');
  expect(screen.getByTestId('follow-ups')).toBeTruthy();
});

test('a canvas node that had already come fills the Canvas without showing it; its way back opens the result panel on the Canvas with a scripts-only sandbox', async () => {
  await open();
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    node(2, { type: 'canvas', id: 'cv1', name: 'outputs/report/index.html' }),
  ]);

  expect(await screen.findByTestId('canvas-cv1')).toBeTruthy();
  expect(screen.queryByTestId('canvas-view')).toBeNull();
  expect(calls.some((c) => c.url.includes('/canvas?'))).toBe(false);

  fireEvent.click(screen.getByTestId('canvas-cv1'));
  const frame = await screen.findByTestId('canvas-frame');
  expect(frame.getAttribute('sandbox')).toBe('allow-scripts');
  expect(calls.some((c) => c.url === '/api/sessions/c1/canvas?name=outputs%2Freport%2Findex.html')).toBe(true);
  expect(screen.getByTestId('canvas-tab').textContent).toContain('report');

  // the page is not drawn by srcdoc (it would take the console policy and stop its scripts): it is handed over, prepared with
  // its own policy, and the frame is given the address that came back
  await waitFor(() => expect(frame.getAttribute('src')).toMatch(/^\/api\/canvas-frames\/tok1#nonce=/));
  expect(frame.hasAttribute('srcdoc')).toBe(false);
  const handed = calls.find((c) => c.url === '/api/sessions/c1/canvas-frames')!;
  expect(handed.init!.method).toBe('POST');
  expect(handed.init!.body as string).toContain('<h1>Sales</h1>');
  expect(handed.init!.body as string).toContain("connect-src 'none'");

  // closing the panel keeps the drawn page: opening again neither reads nor redraws it
  fireEvent.click(document.getElementById('workspaceCloseBtn')!);
  expect(document.querySelector('.cv')!.getAttribute('data-workspace-open')).toBe('false');
  expect(screen.getByTestId('canvas-cv1').getAttribute('aria-pressed')).toBe('false');
  const reads = calls.filter((c) => c.url.includes('/canvas?')).length;
  const hands = calls.filter((c) => c.url.endsWith('/canvas-frames')).length;
  fireEvent.click(screen.getByTestId('canvas-cv1'));
  expect(document.querySelector('.cv')!.getAttribute('data-workspace-open')).toBe('true');
  expect(screen.getByTestId('canvas-frame')).toBe(frame);
  expect(calls.filter((c) => c.url.includes('/canvas?')).length).toBe(reads);
  expect(calls.filter((c) => c.url.endsWith('/canvas-frames')).length).toBe(hands);
});

test('a page this person cannot read does not open the panel', async () => {
  canvasStatus = 403;
  await open();
  await emit([node(1, { type: 'canvas', id: 'cv1', name: 'outputs/secret.html' })]);

  fireEvent.click(await screen.findByTestId('canvas-cv1'));
  await waitFor(() => expect(calls.some((c) => c.url.includes('/canvas?'))).toBe(true));
  await waitFor(() => expect(screen.queryByTestId('canvas-view')).toBeNull());
  expect(document.querySelector('.cv')!.getAttribute('data-workspace-open')).toBe('false');
});

test('an open canvas look in the running turn is performed and answered once, by its id', async () => {
  performLook.mockResolvedValue({ ok: true, shape: { viewport: {}, actions: [], elements: [], problems: [] } });
  await open();
  const look = { type: 'canvasLook', id: 'look1', mode: 'look', name: 'outputs/report/index.html', actions: [{ scroll: { dy: 600 } }], state: 'open' };
  await emit([{ seq: 1, type: 'workflow.started', workflowId: 't1' }, node(2, look), node(3, look)]);

  await waitFor(() => expect(calls.filter((c) => c.url === '/api/sessions/c1/answers')).toHaveLength(1));
  const body = JSON.parse(calls.find((c) => c.url === '/api/sessions/c1/answers')!.init!.body as string);
  expect(body.questionId).toBe('look1');
  expect(JSON.parse(body.answer)).toEqual({ ok: true, shape: { viewport: {}, actions: [], elements: [], problems: [] } });
  expect(performLook).toHaveBeenCalledTimes(1);

  await emit([node(4, { ...look, state: 'answered' }), node(5, { ...look, id: 'look2', state: 'answered' })]);
  expect(performLook).toHaveBeenCalledTimes(1);
});

test('a look that is not open, or not in the running turn, is left alone', async () => {
  await open();
  await emit([
    node(1, { type: 'canvasLook', id: 'old', mode: 'control', actions: [], state: 'open' }, 't0'),
    { seq: 2, type: 'workflow.started', workflowId: 't1' },
    node(3, { type: 'canvasLook', id: 'done', mode: 'look', actions: [], state: 'stale' }),
  ]);
  await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  expect(performLook).not.toHaveBeenCalled();
  expect(calls.some((c) => c.url.endsWith('/answers'))).toBe(false);
});

test('words an agent called the person with stand as its words, under the work they come from', async () => {
  await open();
  const said = (seq: number, more: object) => ({ seq, type: 'message.completed', workflowId: `n${seq}`,
    message: { type: 'notice', id: `said-${seq}`, level: 'info', code: 'agent.said', at: 5, ...more } }) as unknown as StreamEvent;
  await emit([
    said(1, { text: 'The reply came.', detail: 'The reply came.', source: 'Mail to Bob', sessionId: 'w1' }),
    said(2, { text: 'Lunch is at noon.', detail: 'Lunch is at noon.' }),
  ]);

  const [from, own] = await screen.findAllByTestId('agent-said');
  expect(from.querySelector('a.said-by')?.getAttribute('href')).toBe('/session/w1');
  expect(from.querySelector('a.said-by')?.textContent).toContain('Mail to Bob');
  expect(from.querySelector('.message-agent-content')?.textContent).toBe('The reply came.');
  expect(own.querySelector('a.said-by')).toBeNull();
  expect(own.textContent).toContain('Lunch is at noon.');

  gone = ['w1'];
  fireEvent.click(from.querySelector('a.said-by')!);
  expect(await screen.findByText('That conversation has been deleted')).toBeTruthy();
  expect(window.location.pathname).not.toBe('/session/w1');
  gone = [];
  fireEvent.click(from.querySelector('a.said-by')!);
  await waitFor(() => expect(window.location.pathname).toBe('/session/w1'));
});

test('a message is quoted into the input ahead of what was being written, and the sent one shows the quote apart', async () => {
  await open();
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: '> older\n\nWhich branch?' } },
    { seq: 3, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: '**Branch A** sold the most.' } },
    { seq: 4, type: 'workflow.completed', workflowId: 't1' },
  ]);
  await waitFor(() => expect(document.querySelector('.message-agent-content')).toBeTruthy());
  const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
  fireEvent.change(input, { target: { value: 'By how much?' } });

  fireEvent.contextMenu(document.querySelector('.message-agent-content')!);
  fireEvent.click(await screen.findByRole('menuitem', { name: 'Reply' }));
  expect(input.value, 'the box holds only what the person wrote').toBe('By how much?');
  expect(screen.getByTestId('composer-quote').textContent).toContain('Branch A sold the most.');

  expect(document.querySelector('.message-user-bubble blockquote')!.textContent).toBe('older');
  fireEvent.contextMenu(document.querySelector('.message-user-bubble')!);
  fireEvent.click(await screen.findByRole('menuitem', { name: 'Reply' }));
  expect(draftOf('c1'), 'a quote of a quote is not made').toBe('> Which branch?\n\nBy how much?');

  const answer = document.querySelector('.message-agent-content')!;
  const words = document.createTreeWalker(answer, NodeFilter.SHOW_TEXT);
  while (!words.nextNode()!.textContent!.includes('Branch A'));
  const start = words.currentNode.textContent!.indexOf('Branch A');
  window.getSelection()!.setBaseAndExtent(words.currentNode, start, words.currentNode, start + 'Branch A'.length);
  fireEvent.contextMenu(answer);
  fireEvent.click(await screen.findByRole('menuitem', { name: 'Reply' }));
  expect(draftOf('c1'), 'only the words selected').toBe('> Branch A\n\nBy how much?');
  window.getSelection()!.removeAllRanges();
  expect(calls.some((c) => c.url.endsWith('/messages'))).toBe(false);
});
