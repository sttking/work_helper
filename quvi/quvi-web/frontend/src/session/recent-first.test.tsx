// property: a long conversation opens drawn from its latest turns only, whatever its length. invariant: what is not drawn yet is
// still there — it stands when the person scrolls up, when the browser is about to search or print the page, and a turn is
// never cut; the work log of a drawn turn and a turn that arrives later stand as in a short conversation.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { PAGE, pageStart, type Line } from './chat/recent';
import { replayed } from './replayed';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { StreamEvent } from './types';

let push: ((event: StreamEvent) => void) | undefined;
let reachTop: (() => void) | undefined;

beforeEach(() => {
  PAGE.bubbles = 6;
  push = undefined;
  reachTop = undefined;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    return new Response(testStream((controller) => { push = (e) => controller.enqueue(new TextEncoder().encode(`data: ${JSON.stringify(e)}\n\n`)); }), { status: 200 });
  }));
  vi.stubGlobal('IntersectionObserver', class {
    constructor(seen: (entries: { isIntersecting: boolean }[]) => void) { reachTop = () => seen([{ isIntersecting: true }]); }
    observe() {}
    disconnect() { reachTop = undefined; }
  });
});
afterEach(() => {
  cleanup();
  PAGE.bubbles = WHOLE_PAGE;
  vi.unstubAllGlobals();
});

// 한 쪽이 3 턴이라 세 쪽이다 — 길이가 아니라 쪽의 경계를 본다.
const TURNS = 8;
const WHOLE_PAGE = PAGE.bubbles;
const turn = (i: number): StreamEvent[] => [
  { seq: 4 * i + 1, type: 'message.completed', workflowId: `t${i}`, message: { type: 'userMessage', id: `u${i}`, text: `question ${i}` } },
  { seq: 4 * i + 2, type: 'node.completed', workflowId: `t${i}`, node: { type: 'toolCall', id: `c${i}`, name: `Tool${i}`, state: 'ok' } },
  { seq: 4 * i + 3, type: 'message.completed', workflowId: `t${i}`, message: { type: 'agentMessage', id: `a${i}`, text: `answer ${i}` } },
] as StreamEvent[];
const emit = (events: StreamEvent[]) => act(async () => { events.forEach((e) => push!(e)); await taken(); });

async function open(turns = TURNS) {
  render(<SessionScreen id="long" />);
  await waitFor(() => expect(push).toBeDefined());
  await emit(replayed(Array.from({ length: turns }, (_, i) => turn(i)).flat()));
}
const questions = () => [...document.querySelectorAll('.message-user-bubble')].map((el) => Number(/\d+/.exec(el.textContent ?? '')![0]));
const from = (first: number, end = TURNS) => Array.from({ length: end - first }, (_, i) => first + i);

test('it opens with the latest turns, and scrolling up brings the ones before until the first', async () => {
  await open();
  expect(questions()).toEqual(from(5));

  const latest = screen.getByText('question 7');
  await act(async () => reachTop!());
  expect(questions()).toEqual(from(2));
  // The lines that stood are the same elements — nothing in them starts over.
  expect(screen.getByText('question 7')).toBe(latest);

  await act(async () => reachTop!());
  expect(questions()).toEqual(from(0));
  expect(reachTop).toBeUndefined();
});

test.each([
  ['Ctrl+F', () => fireEvent.keyDown(window, { key: 'f', code: 'KeyF', ctrlKey: true })],
  ['Cmd+F on a Korean keyboard', () => fireEvent.keyDown(window, { key: 'ㄹ', code: 'KeyF', metaKey: true })],
  ['F3', () => fireEvent.keyDown(window, { key: 'F3' })],
  ['printing', () => fireEvent(window, new Event('beforeprint'))],
  ['the find of the desktop app', () => fireEvent(window, new Event('quring:find'))],
])('%s finds the whole conversation drawn', async (_name, ask) => {
  await open();
  ask();
  expect(questions()).toEqual(from(0));
});

test('typing an f draws nothing more', async () => {
  await open();
  fireEvent.keyDown(screen.getByLabelText('Message'), { key: 'f', code: 'KeyF' });
  expect(questions()).toEqual(from(5));
});

test('a turn that arrives later adds to what is drawn and takes nothing away', async () => {
  await open();
  await emit(turn(TURNS));
  expect(questions()).toEqual(from(5, TURNS + 1));
});

test('the work log opens for a turn drawn at first and for one brought by scrolling up', async () => {
  await open();
  await act(async () => reachTop!());
  const logs = screen.getAllByTestId('open-work-log');
  fireEvent.click(logs[0]);
  expect(screen.getByTestId('tool-c2')).toBeTruthy();
  fireEvent.click(logs[logs.length - 1]);
  expect(screen.getByTestId('tool-c7')).toBeTruthy();
});

test('a short conversation is drawn whole', async () => {
  await open(3);
  expect(questions()).toEqual(from(0, 3));
  expect(reachTop).toBeUndefined();
});

describe('where a page starts', () => {
  beforeEach(() => { PAGE.bubbles = WHOLE_PAGE; });
  const line = (workflowId: string, i: number, light = false): Line => ({ key: `${i}`, workflowId, light });
  test('at the start of a turn, however long the turn is', () => {
    const lines = [line('a', 0), line('a', 1), ...Array.from({ length: 9 }, (_, i) => line('b', i + 2))];
    expect(pageStart(lines, lines.length, 3)).toBe(2);
  });
  test('sixty bubbles before the end, when nothing else is said', () => {
    const lines = Array.from({ length: 200 }, (_, i) => line(`t${i >> 1}`, i));
    expect(pageStart(lines, lines.length)).toBe(140);
  });
  test('tool calls, folded into one line, do not fill it', () => {
    const lines = [line('a', 0), line('b', 1), line('c', 2), line('c', 3, true), line('c', 4, true), line('c', 5)];
    expect(pageStart(lines, lines.length, 3)).toBe(1);
  });
  test('words outside any turn are no turn', () => {
    expect(pageStart([line('', 0), line('', 1), line('', 2)], 3, 2)).toBe(1);
  });
});
