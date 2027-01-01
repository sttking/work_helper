import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { prefsUnread, setPersonalPrefs } from '../personal/prefs';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

vi.mock('../screen/looks', async (original) => ({ ...(await original<object>()), followScreenLooks: vi.fn() }));

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let detail: { title?: string; defaultChat?: boolean };
let releaseDetail: (() => void) | null = null;

function openStream(): Response {
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

beforeEach(() => {
  detail = {};
  releaseDetail = null;
  resetSessionNews();
  prefsUnread();
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) return openStream();
    if (url.match(/\/api\/sessions\/[^/]+$/) && releaseDetail) {
      await new Promise<void>((resolve) => {
        const done = releaseDetail!;
        releaseDetail = () => { done(); resolve(); };
      });
    }
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
});

afterEach(() => {
  cleanup();
  resetSessionNews();
  prefsUnread();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('reloading the default chat never flashes its title while home is pending', async () => {
  detail = { title: '에이전트', defaultChat: true };
  releaseDetail = () => {};

  const { container } = render(<SessionScreen id="home-reload-1" />);
  await waitFor(() => expect(push).toBeTypeOf('function'));

  // 1) SSE arrives with title before getSession and before home resolves
  await act(async () => {
    push({ seq: 1, type: 'session.updated', state: 'idle', title: '에이전트' });
  });
  expect(screen.queryByText('에이전트')).toBeNull();
  expect(container.querySelector('.chat-pane-header--titled')).toBeNull();

  // 2) getSession resolves with defaultChat: true while home is still pending
  await act(async () => { releaseDetail?.(); });
  await waitFor(() => expect(screen.queryByText('에이전트')).toBeNull());
  expect(container.querySelector('.chat-pane-header--titled')).toBeNull();

  // 3) home resolves to this default chat
  act(() => {
    setPersonalPrefs({ applied: { defaultChat: 'on' } } as Parameters<typeof setPersonalPrefs>[0]);
    setSessionNews({ defaultChatId: 'home-reload-1', defaultChatUnread: false, workUnread: false });
  });
  expect(screen.queryByText('에이전트')).toBeNull();
  expect(container.querySelector('.chat-pane-header--titled')).toBeNull();
});

test('reloading a work-pane conversation directly waits for home when getSession resolves first, then shows back button and title together', async () => {
  detail = { title: '매출 분석' };

  const { container } = render(<SessionScreen id="work-reload-1" />);
  await waitFor(() => expect(push).toBeTypeOf('function'));
  // 1) getSession finishes while home is still pending: neither title nor '<' renders alone
  await act(async () => { await Promise.resolve(); });
  expect(screen.queryByText('매출 분석')).toBeNull();
  expect(screen.queryByTestId('back-to-default-chat')).toBeNull();
  expect(container.querySelector('.chat-pane-header--titled')).toBeNull();

  // 2) home resolves: '<' and title appear together
  act(() => {
    setPersonalPrefs({ applied: { defaultChat: 'on' } } as Parameters<typeof setPersonalPrefs>[0]);
    setSessionNews({ defaultChatId: 'home-other', defaultChatUnread: false, workUnread: false });
  });
  expect(screen.getByText('매출 분석')).toBeTruthy();
  expect(screen.getByTestId('back-to-default-chat')).toBeTruthy();
  expect(container.querySelector('.chat-pane-header--titled')).not.toBeNull();
});

test('reloading a work-pane conversation directly shows the back button together with the title when home resolves first', async () => {
  detail = { title: '분기 보고서' };
  releaseDetail = () => {};

  render(<SessionScreen id="work-reload-2" />);
  await waitFor(() => expect(push).toBeTypeOf('function'));

  // 1) home resolves before getSession finishes: neither '<' nor title should appear alone
  act(() => {
    setPersonalPrefs({ applied: { defaultChat: 'on' } } as Parameters<typeof setPersonalPrefs>[0]);
    setSessionNews({ defaultChatId: 'home-other', defaultChatUnread: false, workUnread: false });
  });
  expect(screen.queryByTestId('back-to-default-chat')).toBeNull();
  expect(screen.queryByText('분기 보고서')).toBeNull();

  // 2) getSession resolves: '<' and title appear together
  await act(async () => { releaseDetail?.(); });
  expect(await screen.findByText('분기 보고서')).toBeTruthy();
  expect(screen.getByTestId('back-to-default-chat')).toBeTruthy();
});
