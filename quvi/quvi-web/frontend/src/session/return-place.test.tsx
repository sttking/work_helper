// incident (2026-12-28): going into a work by the title above its news and coming back opened the default chat at the bottom.
// invariant — the default chat comes back to the message that was pressed, by the arrow at the head and by the browser's back, not to
// its latest words; however old the message is and whatever came meanwhile. Opened any other way it stands at the bottom.
// Rule: SBS-C5
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { navigate, swapOnLinkClick, usePath } from '../shell/router';
import { PAGE } from './chat/recent';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

const LINE = 100;
const VIEW = 300;
const WHOLE_PAGE = PAGE.bubbles;
const RECENT = 5;
// The past comes in three parts, and the place to come back to has enough above it before the last one. Each line more is drawn again in every test.
const TURNS = 16;

let turns: number;
let gone: string[];
let handed: number[];
let untaken: string[];
let pageAnswers: boolean;
let scrolls: number[];

// jsdom lays nothing out: every line of the conversation is LINE high and stands under the one before.
const lines = () => [...document.querySelectorAll<HTMLElement>('#messageList > *')];
const area = () => document.getElementById('messageArea') as HTMLElement;
const tops = new WeakMap<Element, number>();

const turn = (i: number): StreamEvent[] => [
  { seq: 10 * i + 1, type: 'workflow.started', workflowId: `t${i}` },
  { seq: 10 * i + 2, type: 'message.completed', workflowId: `t${i}`, message: { type: 'userMessage', id: `u${i}`, text: '', origin: 'report',
    reports: [{ sessionId: `w${i}`, title: `work ${i}`, status: 'completed' }] } },
  ...(handed.includes(i) ? [{ seq: 10 * i + 2.5, type: 'node.completed', workflowId: `t${i}`, node: { type: 'toolCall', id: `c${i}`, name: 'EditSessions', state: 'ok',
    input: JSON.stringify({ operation: 'open', task: `card-${i}` }) } }] : []),
  { seq: 10 * i + 3, type: 'message.completed', workflowId: `t${i}`, message: { type: 'agentMessage', id: `a${i}`, text: `answer ${i}` } },
  { seq: 10 * i + 4, type: 'workflow.completed', workflowId: `t${i}`, status: 'completed' },
] as StreamEvent[];
const between = (from: number, end: number) => Array.from({ length: end - from }, (_, i) => turn(from + i)).flat()
  .filter((e) => !gone.includes((e as { message?: { id: string } }).message?.id ?? ''));

function App() {
  const id = usePath().replace('/session/', '');
  return <SessionScreen key={id} id={id} />;
}

beforeEach(() => {
  turns = TURNS;
  gone = [];
  handed = [];
  untaken = [];
  pageAnswers = true;
  scrolls = [];
  PAGE.bubbles = 6;
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'on' } } as unknown as SettingsResponse);
  setSessionNews({ defaultChatId: 'chat', defaultChatUnread: false, workUnread: false });
  window.history.replaceState(null, '', '/session/chat');
  document.addEventListener('click', swapOnLinkClick);
  vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockImplementation(function (this: HTMLElement) { return this.id === 'messageArea' ? VIEW : 0; });
  vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(LINE);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(function (this: HTMLElement) { return this.id === 'messageArea' ? lines().length * LINE : 0; });
  vi.spyOn(Element.prototype, 'scrollTop', 'get').mockImplementation(function (this: Element) { return tops.get(this) ?? 0; });
  vi.spyOn(Element.prototype, 'scrollTop', 'set').mockImplementation(function (this: Element, to: number) {
    tops.set(this, Math.max(0, Math.min(to, this.scrollHeight - this.clientHeight)));
    if (this.id === 'messageArea') scrolls.push(tops.get(this)!);
  });
  Element.prototype.scrollTo = function (this: Element, to?: unknown) { this.scrollTop = (to as { top: number }).top; } as typeof Element.prototype.scrollTo;
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (this: Element) {
    const at = lines().findIndex((line) => line.contains(this));
    return { top: at < 0 ? 0 : at * LINE - area().scrollTop } as DOMRect;
  });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    const page = /upTo=(\d+)/.exec(url);
    if (page) {
      if (!pageAnswers) return new Promise<Response>(() => undefined);
      const end = Number(page[1]) / 10;
      const from = Math.max(0, end - 5);
      return new Response(JSON.stringify({ events: between(from, end), ...(from > 0 ? { earlier: 10 * from } : {}) }));
    }
    if (url.endsWith('/sub-sessions')) return new Response(JSON.stringify({ items: handed.map((i) => ({ id: `w${i}`, title: `card ${i}`, task: `card-${i}`,
      state: 'idle', updatedAt: 1, parentSessionId: 'chat', openedByWorkflowId: `t${i}` })) }));
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    const from = url.includes('/chat/') ? turns - RECENT : 0;
    const events = url.includes('/chat/') ? [{ seq: 10 * from, type: 'history.earlier' }, ...between(from, turns)] : turn(0);
    return new Response(new ReadableStream<Uint8Array>({
      start(controller) {
        [...events, { seq: 10 * turns, type: 'session.updated', state: 'idle' },
          ...(untaken.length > 0 && url.includes('/chat/') ? [
            { seq: 10 * turns + 1, type: 'workflow.started', workflowId: 'running' },
            { seq: 10 * turns + 2, type: 'words.waiting', texts: untaken },
          ] : [])]
          .forEach((e) => controller.enqueue(new TextEncoder().encode(`data: ${JSON.stringify(e)}\n\n`)));
      },
    }), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  document.removeEventListener('click', swapOnLinkClick);
  delete (Element.prototype as { scrollTo?: unknown }).scrollTo;
  resetSessionNews();
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as unknown as SettingsResponse);
  PAGE.bubbles = WHOLE_PAGE;
  window.history.replaceState(null, '', '/');
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const topOf = (name: string) => screen.getByText(name).getBoundingClientRect().top;
const atBottom = () => area().scrollTop === area().scrollHeight - VIEW;
const scrollTo = (top: number) => { fireEvent.wheel(area()); area().scrollTop = top; fireEvent.scroll(area()); };
const arrow = async () => fireEvent.click(await screen.findByTestId('back-to-default-chat'));

/** Opens the chat whole, stands `name` 200px below the top and presses it. */
async function goInto(name: string) {
  render(<App />);
  await screen.findByText(`answer ${turns - 1}`);
  await waitFor(() => {
    fireEvent.keyDown(window, { key: 'f3' });
    expect(screen.getByText('work 0')).toBeTruthy();
  });
  await screen.findByText(name);
  scrollTo(area().scrollTop + topOf(name) - 200);
  expect(topOf(name)).toBe(200);
  fireEvent.click(screen.getByText(name));
  await screen.findByText('answer 0');
  expect(window.location.pathname).toBe(`/session/${name.replace(/^\w+ /, 'w')}`);
  scrolls = [];
}

test.each([
  ['the arrow at the head', arrow],
  ['the browser\'s back', async () => { await act(async () => window.history.back()); }],
])('%s comes back to the message that was pressed, and never by way of the bottom', async (_name, back) => {
  await goInto('work 13');
  await back();
  await screen.findByText('work 13');
  expect(topOf('work 13')).toBe(200);
  expect(scrolls.filter((top) => top === area().scrollHeight - VIEW)).toEqual([]);
});

test('pressed by its card, the card stands again where it was pressed, with the answer below it', async () => {
  handed = [13];
  await goInto('card 13');
  turns += 3;
  await arrow();
  await screen.findByText('card 13');
  expect(topOf('card 13')).toBe(200);
  expect(topOf('answer 13')).toBe(200 + LINE);
});

test('a message older than what opens first is waited for, and stands in its place when it comes', async () => {
  await goInto('work 3');
  await arrow();
  await screen.findByText('work 3');
  expect(topOf('work 3')).toBe(200);
  await waitFor(() => expect(screen.getByText('work 15')).toBeTruthy());
});

test('what came meanwhile stands below and does not pull the conversation down; the arrow to the bottom shows', async () => {
  await goInto('work 13');
  turns += 3;
  await arrow();
  await screen.findByText('answer 18');
  expect(topOf('work 13')).toBe(200);
  expect(document.getElementById('scrollToBottomBtn')!.classList.contains('is-shown')).toBe(true);
});

test('a message that is gone leaves the conversation at its latest words', async () => {
  await goInto('work 13');
  gone = ['u13', 'a13'];
  await arrow();
  await screen.findByText('answer 15');
  await waitFor(() => expect(atBottom()).toBe(true));
});

test('a past that does not come is not waited for without end', async () => {
  await goInto('work 3');
  pageAnswers = false;
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await arrow();
  await act(async () => { await vi.advanceTimersByTimeAsync(1000); });
  expect(screen.queryByText('answer 15')).toBeNull();
  await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
  expect(screen.getByText('answer 15')).toBeTruthy();
  expect(atBottom()).toBe(true);
});

test('a word still waiting is not shown alone while the message is looked for, and stands at the end once it is there', async () => {
  await goInto('work 3');
  untaken = ['still waiting'];
  pageAnswers = false;
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await arrow();
  await act(async () => { await vi.advanceTimersByTimeAsync(1000); });
  expect(screen.queryByTestId('waiting-message')).toBeNull();
  await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
  expect(topOf('still waiting')).toBeGreaterThan(topOf('answer 15'));
  expect(atBottom()).toBe(true);
});

test('a waiting word below does not move the message come back to', async () => {
  await goInto('work 13');
  untaken = ['still waiting'];
  await arrow();
  await screen.findByTestId('waiting-message');
  expect(topOf('work 13')).toBe(200);
});

test('opened another way it stands at the bottom, also from a work that was entered from a message before', async () => {
  await goInto('work 13');
  await act(async () => navigate('/session/chat'));
  await screen.findByText('answer 15');
  expect(atBottom()).toBe(true);
  // The same work again, this time not from the message.
  await act(async () => navigate('/session/w13'));
  await screen.findByText('answer 0');
  await arrow();
  await screen.findByText('answer 15');
  expect(atBottom()).toBe(true);
});
