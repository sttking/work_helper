// Purpose: invariant — 폰 폭에서도 대화로 돌아갈 수 있고, 거기서 한 일은 넓은 화면의 전체 화면을 바꾸지 않는다. 넓은 화면에서
// 전체 화면으로 둔 채 폰 폭으로 줄면 대화는 아래 띠로 서고(입력 상자로 가는 길은 포커스만 옮긴다), 띠를 펴면 패널이 닫혀 대화가
// 보이고, Esc 도 전체 화면을 끝내지 않는다. 다시 넓어져 패널을 열면 전체 화면 그대로다.
// Rule: CW-I16
// web_quvi phone-width-keeps-full-screen.test.mjs 를 옮긴 것 — web_quvi 의 ChatPane.open 은 여기서 Ctrl+Shift+O(useChatKeybindings)이고,
// 띠·inert 는 대화 화면(SessionScreen)이 그린 속성으로 본다.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

vi.mock('../../settings/api', () => ({ getSettings: vi.fn(async () => ({ applied: {} })), saveSettings: vi.fn(async () => ({})) }));
vi.mock('./policy', () => ({ loadSurfacePolicy: vi.fn(async () => {}) }));

import { SessionScreen } from '../SessionScreen';
import { Workspace } from './workspace';

const listeners: (() => void)[] = [];
const narrow = {
  matches: false,
  addEventListener: (_: string, fn: () => void) => listeners.push(fn),
};
window.matchMedia = ((query: string) => (query.includes('767px') ? narrow : { matches: false, addEventListener() {} })) as unknown as typeof window.matchMedia;

/** 폭이 바뀐다 — 브라우저가 media query 의 change 를 알린다. */
function setNarrow(matches: boolean) {
  act(() => {
    narrow.matches = matches;
    listeners.forEach((fn) => fn());
  });
}

const app = () => document.querySelector<HTMLElement>('.cv')!;
const chatPane = () => document.getElementById('chatPane')!;
const input = () => document.getElementById('questionInput') as HTMLTextAreaElement;
const toChat = () => fireEvent.keyDown(document, { key: 'O', ctrlKey: true, shiftKey: true });

/** 넓은 화면에서 패널을 열어 전체 화면으로 둔 뒤 폰 폭으로 준다(가로로 쥔 폰을 세운다). */
function fullOnWideThenPhone() {
  setNarrow(false);
  act(() => {
    Workspace.open();
    Workspace.applyFull(true);
  });
  setNarrow(true);
}

beforeEach(() => {
  narrow.matches = false;
  Workspace.reset();
  vi.stubGlobal('fetch', vi.fn(async (url: string) => (url.endsWith('/stream')
    ? new Response(new ReadableStream({ start() {} }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } })
    : new Response('{}', { status: 200 }))));
  render(<SessionScreen id="c1" />);
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('폰 폭에서 패널이 열려 있으면 대화는 띠로 서서 보이고, 입력 상자로 가는 길은 패널을 닫지 않는다', async () => {
  fullOnWideThenPhone();

  toChat();

  expect(Workspace.isChatDocked()).toBe(true);
  expect(Workspace.isOpen(), '띠를 펴기 전에는 패널이 열린 채다').toBe(true);
  expect(chatPane().hasAttribute('inert'), '띠는 눌린다').toBe(false);
  expect(app().dataset.chatDocked).toBe('true');
  expect(app().dataset.dockFolded, '입력칸이 펴진다').toBe('false');
  await waitFor(() => expect(document.activeElement).toBe(input()));
});

test('폰 폭에서 띠를 펴면 전체 화면이 남아 있어도 패널이 닫혀 대화가 보이고, 전체 화면은 그대로다', () => {
  fullOnWideThenPhone();
  expect(Workspace.isChatHidden()).toBe(true);

  fireEvent.click(screen.getByTestId('chat-dock-expand'));

  expect(Workspace.isOpen(), '패널이 닫힌다').toBe(false);
  expect(Workspace.isChatDocked()).toBe(false);
  expect(app().dataset.chatDocked).toBe('false');
  expect(Workspace.isChatHidden(), '대화가 보인다').toBe(false);
  expect(chatPane().hasAttribute('inert')).toBe(false);
  expect(Workspace.full, '넓은 화면의 전체 화면은 바뀌지 않는다').toBe(true);
});

test('폰 폭에서 닫힌 패널은 넓어져도 대화를 접지 않고, 다시 열면 전체 화면으로 선다', () => {
  fullOnWideThenPhone();
  fireEvent.click(screen.getByTestId('chat-dock-expand'));

  setNarrow(false);
  expect(app().dataset.workspaceFull, '닫힌 패널이 대화 칸을 폭 0 으로 접지 않는다').toBe('false');
  expect(Workspace.isChatHidden()).toBe(false);

  act(() => Workspace.open());
  expect(app().dataset.workspaceFull).toBe('true');
  expect(Workspace.isChatHidden()).toBe(true);
  expect(chatPane().hasAttribute('inert'), '넓은 화면의 전체 화면에는 띠가 없다 — 보이지 않는 대화는 끊는다').toBe(true);
});

test('폰 폭의 Esc 는 넓은 화면의 전체 화면을 끝내지 않는다', () => {
  fullOnWideThenPhone();

  fireEvent.keyDown(document, { key: 'Escape' });

  expect(Workspace.exitFull()).toBe(false);
  expect(Workspace.full).toBe(true);
});

test('넓은 화면에서 대화로 가면 전체 화면만 끝나고 패널은 열린 채다', () => {
  act(() => {
    Workspace.open();
    Workspace.applyFull(true);
  });

  toChat();

  expect(Workspace.isChatDocked(), '넓은 화면에는 띠가 없다').toBe(false);
  expect(app().dataset.chatDocked).toBe('false');
  expect(Workspace.full).toBe(false);
  expect(Workspace.isOpen()).toBe(true);
  expect(Workspace.isChatHidden()).toBe(false);
});
