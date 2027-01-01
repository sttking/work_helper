// Purpose: invariant — the character is glad only after a turn that completed an answer the conversation shows. A turn that failed, was
// stopped or ended without words leaves it at rest.
// Rule: UX-I27
import { act, cleanup, render, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { replayed } from './replayed';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { StreamEvent } from './types';

const encoder = new TextEncoder();
let push: ((event: StreamEvent) => void) | undefined;
const prefs = (defaultChat: 'on' | 'off') => setPersonalPrefs({ settings: {}, applied: { defaultChat } } as unknown as SettingsResponse);

beforeEach(() => {
  push = undefined;
  prefs('on');
  setSessionNews({ defaultChatId: 'chat', defaultChatUnread: false, workUnread: false });
  window.matchMedia = (() => ({ matches: false, addEventListener() {}, removeEventListener() {} })) as unknown as typeof window.matchMedia;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) {
      return new Response(testStream((controller) => {
        push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  prefs('off');
  resetSessionNews();
  delete (window as { matchMedia?: unknown }).matchMedia;
  vi.unstubAllGlobals();
});

const send = (...events: object[]) => act(async () => { events.forEach((e) => push!(e as StreamEvent)); await taken(); });
const mood = () => document.querySelector('.cv-mascot [data-mood]')?.getAttribute('data-mood');
const said = (seq: number, workflowId: string, text: string) =>
  ({ seq, type: 'message.completed', workflowId, message: { type: 'agentMessage', id: `a${seq}`, text } });
const end = (seq: number, workflowId: string, more: object) => ({ seq, type: 'workflow.completed', workflowId, ...more });

/** A conversation with one answered turn behind it, and a second turn that runs. */
async function running() {
  render(<SessionScreen id="chat" />);
  await waitFor(() => expect(push).toBeDefined());
  await act(async () => {
    replayed([{ seq: 1, type: 'workflow.started', workflowId: 't1' }, said(2, 't1', 'Earlier answer.'),
      end(3, 't1', { status: 'completed' })] as StreamEvent[]).forEach((e) => push!(e));
    await taken();
  });
  expect(mood()).toBe('idle');
  await send({ seq: 10, type: 'workflow.started', workflowId: 't2' });
  expect(mood()).toBe('thinking');
}

test('a completed answer makes it glad', async () => {
  await running();
  await send(said(11, 't2', 'Done.'), end(12, 't2', { status: 'completed' }));
  expect(mood()).toBe('done');
});

test.each([
  ['failed', { status: 'failed' }],
  ['was stopped', { status: 'interrupted' }],
])('a turn that %s does not, also when half an answer stands', async (_, how) => {
  await running();
  await send(said(11, 't2', 'Half an'), end(12, 't2', how));
  expect(mood()).toBe('idle');
});

test('a turn that ended without words does not', async () => {
  await running();
  await send(end(11, 't2', { status: 'completed', quiet: true }));
  expect(mood()).toBe('idle');
  await send({ seq: 12, type: 'workflow.started', workflowId: 't3' }, said(13, 't3', ''));
  expect(mood()).toBe('thinking');
  await send(end(14, 't3', { status: 'completed' }));
  expect(mood()).toBe('idle');
});
