// invariant — one answer the agent parted stands as several bubbles, while it comes in, after it ended and when the conversation is
// opened again; it is still one answer: one row, one time and one copy of the whole. A quote takes the words of the bubble it was
// asked of, and the mark is never seen.
// Rule: CNM-I31
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { TheirWords } from '../messages/RoomWords';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let push: ((event: StreamEvent) => void) | undefined;
const copied = vi.fn(async (_: string) => undefined);

beforeEach(() => {
  push = undefined;
  copied.mockClear();
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: copied } });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      },
    });
    return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function open(events: StreamEvent[]) {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(push).toBeDefined());
  await emit(events);
}
const emit = (events: StreamEvent[]) => act(async () => events.forEach((e) => push!(e)));
const bubbles = () => [...document.querySelectorAll('.message-agent-content')].map((b) => b.textContent?.trim());

const AT = Date.UTC(2026, 11, 28, 9, 0);
const asked: StreamEvent[] = [
  { seq: 1, type: 'message.completed', message: { type: 'userMessage', id: 'u1', text: 'two things', at: AT } },
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
];
const answered = (text: string): StreamEvent[] => [
  { seq: 90, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text, at: AT } },
  { seq: 91, type: 'workflow.completed', workflowId: 't1' },
];

test('a parted answer is two bubbles of one row with one time and one copy of the whole, and each is quoted by itself', async () => {
  await open([...asked, ...answered('Taken off the list.\n\n[[new_bubble]]\n\nYour first words were these.')]);

  await waitFor(() => expect(bubbles()).toEqual(['Taken off the list.', 'Your first words were these.']));
  expect(document.querySelectorAll('.message-agent')).toHaveLength(1);
  expect(document.querySelectorAll('.message-agent .said-at')).toHaveLength(1);
  expect(document.querySelectorAll('.message-agent .said-line')[1].querySelector('.said-at')).not.toBeNull();

  const copies = document.querySelectorAll<HTMLElement>('.message-agent .action-btn-copy');
  expect(copies).toHaveLength(1);
  await act(async () => { fireEvent.click(copies[0]); });
  expect(copied).toHaveBeenCalledWith('Taken off the list.\n\nYour first words were these.');

  fireEvent.contextMenu(document.querySelectorAll('.message-agent-content')[0]);
  fireEvent.click(await screen.findByRole('menuitem', { name: 'Reply' }));
  await waitFor(() => expect(screen.getByTestId('composer-quote').textContent).toContain('Taken off the list.'));
  expect(screen.getByTestId('composer-quote').textContent).not.toContain('first words');
});

test('while the answer comes in the second bubble begins at the mark and no part of the mark is seen', async () => {
  await open([...asked, { seq: 3, type: 'message.started', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'One.\n\n[[new_b' } }]);
  await waitFor(() => expect(bubbles()).toEqual(['One.']));
  const first = document.querySelector('.message-agent-content');

  await emit([{ seq: 4, type: 'message.delta', workflowId: 't1', messageId: 'a1', text: 'ubble]]\n\nTwo' } as StreamEvent]);
  await waitFor(() => expect(bubbles()).toEqual(['One.', 'Two']));
  // The bubble that stood is the same one: nothing already read is drawn anew.
  expect(document.querySelector('.message-agent-content')).toBe(first);

  await emit(answered('One.\n\n[[new_bubble]]\n\nTwo.'));
  await waitFor(() => expect(bubbles()).toEqual(['One.', 'Two.']));
  expect(document.querySelector('.message-agent-content')).toBe(first);
});

test('headings and blank lines part nothing', async () => {
  await open([...asked, ...answered('## One\n\nwords\n\n## Two\n\nwords')]);
  await waitFor(() => expect(bubbles()).toHaveLength(1));
});

test('an answer in a room is parted the same way, under one name and with one time', () => {
  render(<TheirWords message={{ id: 'm1', type: 'agent', text: 'One.\n[[new_bubble]]\nTwo.', at: AT, authorName: 'Agent' }} head named
    roomId="r1" openFile={null} onOpenFile={() => undefined} />);
  expect(bubbles()).toEqual(['One.', 'Two.']);
  expect(screen.getAllByTestId('author')).toHaveLength(1);
  expect(document.querySelectorAll('.said-at')).toHaveLength(1);
});
