// Purpose: incident — 2026-12-28 (#12800), the agent opened a file and the closed Canvas stayed closed: only a file card stood in the
// answer, while the agent said it had opened. invariant — what comes while the person is in the conversation opens the Canvas; what came
// before (a reload, an earlier conversation, history read later) does not.
// Rule: CW-I28
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';
import { NARROW } from '../workspace/narrow';
import { Workspace } from '../workspace/workspace';
import { taken, testStream } from '../testStream';

const encoder = new TextEncoder();
let write: (text: string) => void;
let calls: string[];
let seq: number;
let detail: Record<string, unknown>;
let earlier: Record<string, unknown>;

beforeEach(() => {
  calls = [];
  seq = 100;
  detail = {};
  earlier = {};
  window.localStorage.clear();
  Workspace.reset();
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    calls.push(url);
    if (url.includes('/stream')) {
      return new Response(testStream((controller) => { write = (text) => controller.enqueue(encoder.encode(text)); }),
        { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url === '/api/sessions/c1') return Response.json(detail);
    if (url.includes('/events')) return Response.json(earlier);
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok1' });
    if (url.includes('/canvas?')) return new Response('<html><body><h1>Page</h1></body></html>', { status: 200 });
    if (url.includes('/files/content?')) return new Response('line 1');
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const send = (...events: object[]) => act(async () => {
  write(events.map((e) => { seq++; return `id: ${seq}\ndata: ${JSON.stringify({ seq, ...e } as StreamEvent)}\n\n`; }).join(''));
  await taken();
});
const canvas = (name: string, workflowId = 't1') => ({ type: 'node.completed', workflowId, node: { type: 'canvas', id: `cv-${name}`, name: `outputs/${name}` } });
const asked = (id: string, workflowId: string, by?: string) => ({ type: 'message.completed', workflowId,
  message: { type: 'userMessage', id, text: 'open it', ...(by ? { author: { id: by, kind: 'person', name: by } } : {}) } });

/** The conversation as it stands when the screen has caught up: `before` is what had already come. */
async function start(...before: object[]) {
  render(<SessionScreen id="c1" me="ada" />);
  await waitFor(() => expect(calls.some((u) => u.includes('/stream'))).toBe(true));
  await send(asked('u0', 't0'), ...before, { type: 'session.updated', state: 'idle' });
}
const label = () => screen.queryAllByTestId('canvas-tab').find((tab) => tab.getAttribute('aria-selected') === 'true')?.querySelector('.db-sql-tab-label')?.textContent;

test('a page that comes while the Canvas is closed opens it, and the caret stays in the composer', async () => {
  await start();
  const composer = document.querySelector('textarea')!;
  composer.focus();
  await send(canvas('a.html'));
  expect(Workspace.isOpen()).toBe(true);
  expect(await screen.findByTestId('canvas-frame')).toBeTruthy();
  expect(label()).toBe('a.html');
  expect(document.activeElement).toBe(composer);
});

test('so does a file that is no page, and one that comes together with the end of its turn', async () => {
  await start();
  await send(canvas('run.log'), { type: 'workflow.completed', workflowId: 't1', status: 'completed' });
  expect(Workspace.isOpen()).toBe(true);
  expect((await screen.findByTestId('document-plain')).textContent).toContain('line 1');
});

test('what had come before the screen was opened leaves the Canvas closed, and so does history read afterwards', async () => {
  earlier = { events: [{ seq: 1, ...canvas('oldest.html', 't-1') }] };
  await start(canvas('old.html', 't0'), { type: 'history.earlier', seq: 50 });
  await send({ type: 'workflow.started', workflowId: 't2' });
  expect(await screen.findByTestId('canvas-cv-old.html')).toBeTruthy();
  expect(Workspace.isOpen()).toBe(false);
});

test('a closed Canvas stays closed after the person closed it, until something new comes', async () => {
  await start();
  await send(canvas('a.html'));
  act(() => Workspace.close());
  await send({ type: 'workflow.completed', workflowId: 't1', status: 'completed' });
  expect(Workspace.isOpen()).toBe(false);
  await send(canvas('b.html'));
  expect(Workspace.isOpen()).toBe(true);
  expect(label()).toBe('b.html');
});

test('on a phone the conversation is not covered', async () => {
  vi.spyOn(NARROW, 'matches', 'get').mockReturnValue(true);
  await start();
  await send(canvas('a.html'));
  expect(Workspace.isOpen()).toBe(false);
  expect(await screen.findByTestId('canvas-cv-a.html')).toBeTruthy();
});

test('among several people it opens for the one who asked only', async () => {
  detail = { id: 'c1', members: ['ada', 'bob'].map((id) => ({ id, kind: 'person', name: id })) };
  await start();
  await send(asked('u1', 't1', 'bob'), canvas('a.html', 't1'));
  expect(Workspace.isOpen()).toBe(false);
  await send(asked('u2', 't2', 'ada'), canvas('b.html', 't2'));
  expect(Workspace.isOpen()).toBe(true);
});
