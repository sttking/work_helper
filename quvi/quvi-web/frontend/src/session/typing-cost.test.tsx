// property: typing into a conversation's input does not redraw the conversation — the cost of a key does not grow with its
// length. Counted through the clock every message bubble draws beside itself.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import * as time from '../time';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

vi.mock('../time', async (original) => {
  const real = await original<typeof import('../time')>();
  return { ...real, formatClock: vi.fn(real.formatClock) };
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('a key typed into the input draws no message again', async () => {
  let push: (event: StreamEvent) => void = () => undefined;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
    return new Response(new ReadableStream<Uint8Array>({
      start(controller) {
        push = (e) => controller.enqueue(new TextEncoder().encode(`data: ${JSON.stringify(e)}\n\n`));
      },
    }), { status: 200 });
  }));
  render(<SessionScreen id="typing" />);
  await waitFor(() => expect(vi.mocked(fetch).mock.calls.some(([url]) => String(url).endsWith('/stream'))).toBe(true));
  await act(async () => push({ seq: 1, type: 'message.completed', workflowId: 't1',
    message: { type: 'userMessage', id: 'u1', text: 'an earlier question', at: Date.now() } }));
  await screen.findByText('an earlier question');
  // Whatever the screen reads on arrival has drawn by now.
  await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  vi.mocked(time.formatClock).mockClear();

  const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
  for (const text of ['n', 'ne', 'new']) fireEvent.change(input, { target: { value: text } });

  expect(input.value).toBe('new');
  expect(time.formatClock).not.toHaveBeenCalled();
});
