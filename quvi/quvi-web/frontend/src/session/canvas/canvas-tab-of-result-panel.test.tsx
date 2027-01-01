// Purpose: incident — 2026-12-16 (#10755), Canvas 상자를 누르면 상자는 켜진 모양이 되는데 Canvas 가 보이지 않았다. 결과 패널과 Canvas 가
// 각자 `#workspace` 패널로 서서, 늘 서 있는 결과 패널이 대화 옆 자리를 쥐고 Canvas 는 폭을 받지 못했다. Canvas 는 결과 패널 하나의 탭
// 이고, 상자는 그 한 패널을 열어 탭만 고른다.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';
import { Workspace } from '../workspace/workspace';

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let calls: string[];

beforeEach(() => {
  calls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    calls.push(url);
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) {
          push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
        },
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok1' });
    if (url.includes('/canvas?')) return new Response('<html><body><h1>Game</h1></body></html>', { status: 200 });
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function openWithCanvas() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls).toContain('/api/sessions/c1/stream'));
  await act(async () => push({ seq: 1, type: 'node.completed', workflowId: 't1',
    node: { type: 'canvas', id: 'cv1', name: 'outputs/game.html' } as StreamEvent['node'] }));
  return screen.findByTestId('canvas-cv1');
}

const panels = () => document.querySelectorAll('#workspace');
const panel = () => panels()[0] as HTMLElement;
const conversation = () => document.querySelector('.cv') as HTMLElement;

test('the Canvas box opens the one result panel on its Canvas tab, with its actions in the panel\'s head', async () => {
  const box = await openWithCanvas();
  fireEvent.click(box);

  expect(panels()).toHaveLength(1);
  expect(conversation().getAttribute('data-workspace-open')).toBe('true');
  expect(panel().getAttribute('data-workspace-surface')).toBe('canvas');
  expect(screen.getByTestId('canvas-tab').getAttribute('aria-selected')).toBe('true');
  expect(panel().contains(await screen.findByTestId('canvas-frame'))).toBe(true);
  expect(panel().contains(screen.getByTestId('canvas-download'))).toBe(true);
  expect(panel().querySelector('#reportEmpty')).toBeNull();
  expect(box.getAttribute('aria-pressed')).toBe('true');
});

test('moving between the SQL tab and the Canvas tab keeps one panel, and the Canvas page is not read again', async () => {
  const box = await openWithCanvas();
  fireEvent.click(box);
  const frame = await screen.findByTestId('canvas-frame');
  await waitFor(() => expect(frame.getAttribute('src')).toMatch(/^\/api\/canvas-frames\/tok1#/));
  const reads = calls.filter((u) => u.includes('/canvas?')).length;

  // a data box (or a tab) stands the SQL tab over the Canvas tab
  act(() => {
    Workspace.selectSql();
  });
  expect(panel().getAttribute('data-workspace-surface')).toBe('sql');
  expect(screen.getByTestId('canvas-tab').getAttribute('aria-selected')).toBe('false');
  expect(box.getAttribute('aria-pressed')).toBe('false');

  fireEvent.click(box);
  expect(panels()).toHaveLength(1);
  expect(conversation().getAttribute('data-workspace-open')).toBe('true');
  expect(panel().getAttribute('data-workspace-surface')).toBe('canvas');
  expect(screen.getByTestId('canvas-tab').getAttribute('aria-selected')).toBe('true');
  expect(box.getAttribute('aria-pressed')).toBe('true');
  expect(screen.getByTestId('canvas-frame')).toBe(frame);
  expect(calls.filter((u) => u.includes('/canvas?')).length).toBe(reads);
});

test('a file the answer opened that is no page is shown as a file, not as a page to save as an app', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls).toContain('/api/sessions/c1/stream'));
  await act(async () => push({ seq: 1, type: 'node.completed', workflowId: 't1',
    node: { type: 'canvas', id: 'cv2', name: 'outputs/earlier versions/plan (1).txt' } as StreamEvent['node'] }));
  fireEvent.click(await screen.findByTestId('canvas-cv2'));

  expect(screen.getByTestId('canvas-tab').textContent).toContain('plan (1).txt');
  expect(await screen.findByTestId('canvas-view')).toBeTruthy();
  expect(screen.queryByTestId('canvas-frame')).toBeNull();
  expect(screen.queryByTestId('canvas-save')).toBeNull();
  expect(calls.some((u) => u.includes('/canvas?'))).toBe(false);
});

test('without a Canvas page the strip has no Canvas tab', async () => {
  await openWithCanvas();
  expect(panels()).toHaveLength(1);
  expect(screen.queryByTestId('canvas-view')).toBeNull();
  expect(screen.queryByTestId('canvas-tab')).toBeNull();
});
