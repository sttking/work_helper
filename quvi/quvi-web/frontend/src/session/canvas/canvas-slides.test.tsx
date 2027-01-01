// invariant — the result panel slides in and out at its full size: while it leaves it stays laid out, out of reach and with what it showed;
// pressed again it turns back; what takes its place at once (another side panel) or a person who asked for less motion sees no motion; a
// panel left open by the conversation before is taken away without one.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { resetWorkPane } from '../../shell/workPane';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';
import { Workspace } from '../workspace/workspace';

interface Motion { frames: Keyframe[]; reverse: ReturnType<typeof vi.fn>; cancel: ReturnType<typeof vi.fn>; onfinish: (() => void) | null }
let motions: Motion[];
let less = false;
let phone = false;
let push: (event: StreamEvent) => void;
let streaming = false;
const encoder = new TextEncoder();

beforeEach(() => {
  motions = [];
  less = false;
  phone = false;
  streaming = false;
  Workspace.reset();
  resetWorkPane();
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: query.includes('reduced-motion') ? less : query.includes('767px') && phone, addEventListener: vi.fn(), removeEventListener: vi.fn(),
  }));
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(false);
  Element.prototype.animate = vi.fn(function animate(this: Element, frames: Keyframe[]) {
    const motion: Motion = { frames, reverse: vi.fn(), cancel: vi.fn(), onfinish: null };
    if (this.id === 'workspace') motions.push(motion);
    return motion as unknown as Animation;
  }) as unknown as typeof Element.prototype.animate;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) {
      streaming = true;
      return new Response(new ReadableStream<Uint8Array>({
        start(c) { push = (e) => c.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); },
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok1' });
    if (url.includes('/canvas?')) return new Response('<html><head></head><body><h1>Sales</h1></body></html>');
    return new Response('{}');
  }));
});
afterEach(() => {
  cleanup();
  Workspace.reset();
  delete (Element.prototype as { animate?: unknown }).animate;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

const cv = () => document.querySelector('.cv')!;
const panel = () => screen.getByTestId('workspace');
const close = () => fireEvent.click(document.getElementById('workspaceCloseBtn')!);
const press = () => fireEvent.click(screen.getByTestId('canvas-cv1'));
const finish = (m: Motion) => act(() => m.onfinish?.());

async function open() {
  const view = render(<SessionScreen id="c1" />);
  await waitFor(() => expect(streaming).toBe(true));
  await act(async () => {
    push({ seq: 1, type: 'workflow.started', workflowId: 't1' });
    push({ seq: 2, type: 'node.completed', workflowId: 't1', node: { type: 'canvas', id: 'cv1', name: 'outputs/r/index.html' } as StreamEvent['node'] });
  });
  await screen.findByTestId('canvas-cv1');
  return view;
}

test('it slides in, and while it slides out it keeps its place, its page and its frame', async () => {
  await open();
  press();
  expect(motions).toHaveLength(1);
  expect(motions[0].frames[1]).toMatchObject({ marginRight: '0px' });
  const frame = await screen.findByTestId('canvas-frame');
  await waitFor(() => expect(frame.getAttribute('src')).toMatch(/tok1/));
  const src = frame.getAttribute('src');
  finish(motions[0]);

  close();
  expect(motions).toHaveLength(2);
  expect(cv().getAttribute('data-workspace-open')).toBe('true');
  expect(panel().hasAttribute('inert')).toBe(true);
  expect(screen.getByTestId('canvas-frame')).toBe(frame);
  finish(motions[1]);
  expect(cv().getAttribute('data-workspace-open')).toBe('false');
  expect(screen.getByTestId('canvas-frame')).toBe(frame);
  press();
  await act(async () => { await new Promise((r) => { setTimeout(r, 50); }); });
  expect(frame.getAttribute('src')).toBe(src);
  expect(frame.style.display).toBe('');
  expect(vi.mocked(fetch).mock.calls.filter(([url]) => String(url).includes('/canvas?'))).toHaveLength(1);
});

test('pressed again while it leaves, it turns back', async () => {
  await open();
  press();
  finish(motions[0]);
  close();
  press();
  expect(motions).toHaveLength(2);
  expect(motions[1].reverse).toHaveBeenCalledOnce();
  finish(motions[1]);
  expect(cv().getAttribute('data-workspace-open')).toBe('true');
  expect(panel().hasAttribute('inert')).toBe(false);
});

test('closed from full screen it leaves at that width', async () => {
  await open();
  press();
  finish(motions[0]);
  fireEvent.click(document.getElementById('workspaceFullBtn')!);
  close();
  expect(cv().getAttribute('data-workspace-full')).toBe('true');
  finish(motions[1]);
  expect(cv().getAttribute('data-workspace-full')).toBe('false');
});

test('closing the last tab slides the panel out with the page still on it', async () => {
  await open();
  press();
  finish(motions[0]);
  await screen.findByTestId('canvas-frame');
  fireEvent.click(document.querySelector('.db-sql-tab--canvas .db-sql-tab-close')!);
  expect(motions).toHaveLength(2);
  expect(screen.queryByTestId('canvas-frame')).not.toBeNull();
  finish(motions[1]);
  expect(cv().getAttribute('data-workspace-open')).toBe('false');
  expect(screen.queryByTestId('canvas-frame')).toBeNull();
});

test('with less motion asked for it opens and closes at once', async () => {
  less = true;
  await open();
  press();
  expect(cv().getAttribute('data-workspace-open')).toBe('true');
  close();
  expect(cv().getAttribute('data-workspace-open')).toBe('false');
  expect(motions).toHaveLength(0);
});

test('on a phone the conversation is no strip until the panel has covered it', async () => {
  phone = true;
  await open();
  press();
  expect(motions[0].frames[0]).toMatchObject({ transform: 'translateX(100%)' });
  expect(cv().getAttribute('data-chat-docked')).toBe('false');
  finish(motions[0]);
  expect(cv().getAttribute('data-chat-docked')).toBe('true');
  close();
  expect(cv().getAttribute('data-chat-docked')).toBe('false');
});

test('a panel the conversation before left open goes without a motion', async () => {
  Workspace.open();
  await open();
  expect(cv().getAttribute('data-workspace-open')).toBe('false');
  expect(motions).toHaveLength(0);
  press();
  expect(motions).toHaveLength(1);
});
