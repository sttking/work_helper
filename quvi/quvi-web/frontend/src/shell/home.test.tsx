// Purpose: invariant — with the default chat on, `/` is that chat and the work pane stands closed until the person opens it; with it off,
// `/` is a new conversation, the first row says so and the work pane stands open. The person's own choice of the pane is kept in this
// browser. The default chat's row carries its unread mark without a number, and the pane's button the mark of a conversation whose result
// does not come to the default chat. A conversation that leads back to the default chat has no such button; without a default chat every
// conversation has it. On a phone the pane covers the screen and closes once a conversation is picked.
// Rule: CVL-I11, CVL-I14, SHL-C2, SHL-I6
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { App } from '../App';
import { prefsUnavailable, setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import type { SessionSummary } from '../session/types';
import { homeOf, resetSessionNews } from './home';
import { resetWorkPane } from './workPane';

let on: boolean;
let phone: boolean;
let sessions: SessionSummary[];

const chat = (extra: Partial<SessionSummary> = {}): SessionSummary => ({ id: 'chat', title: 'Agent', state: 'idle', updatedAt: 1, defaultChat: true, ...extra });
const applied = (defaultChat: 'on' | 'off') => ({ settings: {}, applied: { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h', defaultChat } });

beforeEach(() => {
  on = true;
  phone = false;
  sessions = [chat(), { id: 'a', title: 'a', state: 'idle', updatedAt: 2 }];
  window.localStorage.clear();
  window.history.replaceState(null, '', '/');
  window.matchMedia = ((query: string) => ({ matches: phone && query.includes('767px'), addEventListener() {}, removeEventListener() {} })) as unknown as typeof window.matchMedia;
  resetSessionNews();
  resetWorkPane();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) return new Response(new ReadableStream(), { status: 200 });
    const body = url === '/api/settings' ? applied(on ? 'on' : 'off')
      : url.startsWith('/api/sessions?') ? { items: sessions } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  act(() => setPersonalPrefs(applied('off') as unknown as SettingsResponse));
  delete (window as { matchMedia?: unknown }).matchMedia;
  vi.unstubAllGlobals();
});

describe('what the root opens', () => {
  test('nothing is decided before the settings and the list are read; no default chat in the list is a new conversation', () => {
    expect(homeOf(false, false, undefined).kind).toBe('pending');
    expect(homeOf(true, true, undefined).kind).toBe('pending');
    expect(homeOf(true, true, 'chat')).toEqual({ kind: 'chat', id: 'chat' });
    expect(homeOf(true, true, null).kind).toBe('new');
    expect(homeOf(true, false, 'chat').kind).toBe('new');
  });

  test('on: the default chat, with the work pane closed until it is opened, and the choice is kept', async () => {
    render(<App />);
    await waitFor(() => expect(window.location.pathname).toBe('/session/chat'));
    expect(screen.getByTestId('rail-home').textContent).toBe('Agent');
    expect(screen.getByTestId('rail-home').getAttribute('aria-current')).toBe('page');
    expect(screen.queryByTestId('work-pane')).toBeNull();
    expect(screen.queryByTestId('back-to-default-chat')).toBeNull();

    fireEvent.click(screen.getByTestId('open-work-pane'));
    // 기본 채팅은 작업창의 줄이 아니다 — 사이드바가 연다.
    expect(await screen.findByTestId('work-a')).toBeTruthy();
    expect(screen.queryByTestId('work-chat')).toBeNull();
    expect(screen.queryByTestId('open-work-pane')).toBeNull();
    expect(window.localStorage.getItem('quvi.workPane')).toBe('1');

    fireEvent.click(screen.getByTestId('work-a'));
    expect(window.location.pathname).toBe('/session/a');
    expect(screen.getByTestId('work-pane')).toBeTruthy();
    // 닫아도 이 대화의 머리에는 여는 단추가 없다 — 기본 채팅으로 돌아가면 있다.
    fireEvent.click(screen.getByTestId('work-pane-close'));
    expect(screen.queryByTestId('work-pane')).toBeNull();
    const back = await screen.findByTestId('back-to-default-chat');
    expect(screen.queryByTestId('open-work-pane')).toBeNull();
    fireEvent.click(back);
    expect(window.location.pathname).toBe('/session/chat');
    fireEvent.click(await screen.findByTestId('open-work-pane'));
    expect(await screen.findByTestId('work-a')).toBeTruthy();
  });

  test('off: a new conversation with the work pane open, and no way back to a default chat', async () => {
    on = false;
    sessions = sessions.slice(1);
    render(<App />);
    expect(await screen.findByTestId('work-a')).toBeTruthy();
    expect(window.location.pathname).toBe('/');
    expect(screen.getByTestId('rail-home').textContent).toBe('New conversation');
    fireEvent.click(screen.getByTestId('work-a'));
    await waitFor(() => expect(document.getElementById('questionInput')).toBeTruthy());
    expect(screen.queryByTestId('back-to-default-chat')).toBeNull();
    fireEvent.click(screen.getByTestId('work-pane-close'));
    expect(await screen.findByTestId('open-work-pane')).toBeTruthy();
  });

  test('settings that could not be read stand as off', async () => {
    prefsUnavailable();
    vi.mocked(fetch).mockImplementation(async (url) => (String(url) === '/api/settings' ? new Response('{}', { status: 500 })
      : new Response(JSON.stringify(String(url).startsWith('/api/sessions?') ? { items: [] } : {}), { status: 200 })));
    render(<App />);
    expect(await screen.findByTestId('work-pane')).toBeTruthy();
    expect(screen.getByTestId('rail-home').textContent).toBe('New conversation');
  });
});

describe('unread marks', () => {
  test('the default chat\'s row marks its new answer while another conversation is on screen, and never while it is itself', async () => {
    window.history.replaceState(null, '', '/session/a');
    sessions = [chat({ unread: true, answeredAt: 5 }), { id: 'a', title: 'a', state: 'idle', updatedAt: 2 }];
    render(<App />);
    expect((await screen.findByTestId('rail-chat-dot')).textContent).toBe('');

    fireEvent.click(screen.getByTestId('rail-home'));
    await waitFor(() => expect(window.location.pathname).toBe('/session/chat'));
    await waitFor(() => expect(screen.queryByTestId('rail-chat-dot')).toBeNull());
  });

  test('on: no unread conversation marks the pane\'s button, whoever opened it — its row in the open pane does', async () => {
    sessions = [chat({ unread: true, answeredAt: 5 }), { id: 'sub', title: 'sub', state: 'idle', updatedAt: 2, unread: true, parentSessionId: 'chat' },
      { id: 'mine', title: 'mine', state: 'idle', updatedAt: 3, unread: true }];
    window.history.replaceState(null, '', '/session/a');
    render(<App />);
    // 안 읽음이 목록에서 읽힌 뒤에 본다 — 그 전에는 점이 없는 것이 당연하다.
    expect(await screen.findByTestId('rail-chat-dot')).toBeTruthy();
    fireEvent.click(await screen.findByTestId('back-to-default-chat'));
    expect((await screen.findByTestId('open-work-pane')).getAttribute('aria-label')).toBeNull();
    expect(screen.queryByTestId('work-pane-dot')).toBeNull();

    fireEvent.click(screen.getByTestId('open-work-pane'));
    expect((await screen.findByTestId('work-mine')).closest('.work-row--unread')).toBeTruthy();
  });

  test('off: an unread conversation marks the closed pane\'s button', async () => {
    on = false;
    window.localStorage.setItem('quvi.workPane', '0');
    resetWorkPane();
    sessions = [{ id: 'mine', title: 'mine', state: 'idle', updatedAt: 3, unread: true }];
    render(<App />);
    expect(await screen.findByTestId('work-pane-dot')).toBeTruthy();
  });
});

describe('making a new app', () => {
  test('on: the default chat\'s input holds the words, keeping what stood there, and nothing is sent', async () => {
    render(<App />);
    await waitFor(() => expect(window.location.pathname).toBe('/session/chat'));
    const input = await screen.findByLabelText<HTMLTextAreaElement>('Message');
    fireEvent.change(input, { target: { value: 'half a thought' } });
    fireEvent.click(screen.getByTestId('rail-new-app'));
    fireEvent.click(screen.getByTestId('rail-new-app'));
    expect(input.value).toBe('half a thought\nMake me a new app. What it should do: ');
    expect(vi.mocked(fetch).mock.calls.some(([url, init]) => String(url).endsWith('/messages') && init?.method === 'POST')).toBe(false);
  });

  test('off: it opens a new conversation with the words', async () => {
    on = false;
    window.history.replaceState(null, '', '/session/a');
    render(<App />);
    fireEvent.click(await screen.findByTestId('rail-new-app'));
    await waitFor(() => expect(window.location.pathname).toBe('/new'));
    expect((await screen.findByLabelText<HTMLTextAreaElement>('Message')).value).toBe('Make me a new app. What it should do: ');
  });
});

test('on a phone a conversation that leads back has no button, and the default chat opens the pane', async () => {
  phone = true;
  resetWorkPane();
  window.history.replaceState(null, '', '/session/a');
  render(<App />);
  const back = await screen.findByTestId('back-to-default-chat');
  expect(screen.queryByTestId('open-work-pane')).toBeNull();
  fireEvent.click(back);
  fireEvent.click(await screen.findByTestId('open-work-pane'));
  expect(await screen.findByTestId('work-a')).toBeTruthy();
});

test('on a phone the pane covers the screen, closes once a conversation is picked, and leaves the wide screen\'s choice alone', async () => {
  phone = true;
  resetWorkPane();
  on = false;
  render(<App />);
  await screen.findByLabelText('Message');
  expect(screen.queryByTestId('work-pane')).toBeNull();

  fireEvent.click(screen.getByTestId('open-work-pane'));
  fireEvent.click(await screen.findByTestId('work-a'));
  expect(window.location.pathname).toBe('/session/a');
  expect(screen.queryByTestId('work-pane')).toBeNull();
  expect(window.localStorage.getItem('quvi.workPane')).toBeNull();
});
