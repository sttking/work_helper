// Purpose: invariant — 결과 패널이 열려 있을 때 대화 칸의 폭은 그 사람이 끈 대로 서고, 같은 사람이 다시 열면 그 폭이 선다. 손잡이는
// 패널이 열려 있고 전체 화면이 아닐 때만 서고 폰에는 없다. 폭은 대화의 패널 쪽 테두리에서 재며(「채팅 위치」가 오른쪽이면 오른쪽 끝에서),
// 하한·상한(18rem · 60vw 와 패널 최소 22rem 을 남긴 폭)을 넘어 끌면 막힌 폭이 남는다.
// web_quvi chat-pane.js initGrip · chat-pane.css `.chat-pane-grip` 을 옮긴 것 — web_quvi 에는 이것을 지키는 시험이 없어 새로 썼다.
// jsdom 은 배치를 하지 않으므로 막힌 폭은 브라우저가 계산한 값(getComputedStyle)으로 주고, 막는 규칙은 시트에서 읽는다.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';

vi.mock('../../settings/api', () => ({
  getSettings: vi.fn(async () => ({ applied: {} })),
  saveSettings: vi.fn(async (changes: Record<string, unknown>) => ({ settings: changes, applied: { ...changes } })),
}));
vi.mock('../workspace/policy', () => ({ loadSurfacePolicy: vi.fn(async () => {}) }));

import { saveSettings, type SettingsResponse } from '../../settings/api';
import { getPersonalPrefs, setPersonalPrefs } from '../../personal/prefs';
import { SessionScreen } from '../SessionScreen';
import { Workspace } from '../workspace/workspace';

const sheet = readFileSync(join(__dirname, '../workspace/workspace.css'), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
/** 선택자 하나의 규칙 본문 — media 안의 것은 그 media 의 본문에서 찾는다. */
const rule = (css: string, selector: string) => {
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`(?:^|\\n)\\s*${escaped} \\{([^}]*)\\}`).exec(css)?.[1];
};
const media = (query: string) => {
  const start = sheet.indexOf(`@media (${query}) {`);
  let depth = 0;
  for (let i = sheet.indexOf('{', start); i < sheet.length; i++) {
    if (sheet[i] === '{') depth++;
    if (sheet[i] === '}' && --depth === 0) return sheet.slice(start, i + 1);
  }
  return '';
};

const app = () => document.querySelector<HTMLElement>('.cv')!;
const pane = () => document.getElementById('chatPane')!;
const grip = () => screen.getByTestId('chat-pane-grip');
const paneRect = { left: 240, right: 1280, top: 0, bottom: 800, width: 1040, height: 800, x: 240, y: 0, toJSON: () => ({}) };

/** 브라우저가 CSS 의 하한·상한으로 막아 선 대화 폭. */
let settledWidth = '';

function prefs(applied: Record<string, unknown>) {
  act(() => setPersonalPrefs({ settings: {}, applied } as unknown as SettingsResponse));
}

beforeEach(() => {
  Workspace.reset();
  prefs({});
  vi.mocked(saveSettings).mockClear();
  // jsdom has no PointerEvent — without it the coordinates of a fired pointer event are lost.
  if (typeof PointerEvent === 'undefined') vi.stubGlobal('PointerEvent', class extends MouseEvent {});
  vi.stubGlobal('fetch', vi.fn(async (url: string) => (url.endsWith('/stream')
    ? new Response(new ReadableStream({ start() {} }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } })
    : new Response('{}', { status: 200 }))));
  const real = window.getComputedStyle.bind(window);
  vi.spyOn(window, 'getComputedStyle').mockImplementation((el, pseudo) => {
    const style = real(el, pseudo);
    return el.id === 'chatPane' ? Object.assign(Object.create(style), { width: settledWidth }) : style;
  });
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

function drag(toX: number) {
  vi.spyOn(pane(), 'getBoundingClientRect').mockReturnValue(paneRect as DOMRect);
  fireEvent.pointerDown(grip(), { pointerId: 1, clientX: paneRect.right });
  fireEvent.pointerMove(grip(), { pointerId: 1, clientX: toX });
}

describe('where the grip stands', () => {
  test('only while the panel is open and not full screen, on the pane\'s panel-side edge, never on a phone', () => {
    expect(rule(sheet, '.chat-pane-grip')).toMatch(/display: none;/);
    expect(rule(sheet, '.cv[data-workspace-open="true"]:not([data-workspace-full="true"]) .chat-pane-grip')).toMatch(/display: block;/);
    expect(rule(sheet, '.chat-pane-grip')).toMatch(/right: -3px;/);
    expect(rule(sheet, '.cv[data-chat-side="right"] .chat-pane-grip')).toMatch(/left: -3px;/);
    expect(rule(media('max-width: 767px'), '.chat-pane-grip')).toMatch(/display: none !important;/);

    render(<SessionScreen id="c1" />);
    expect(grip().parentElement).toBe(pane());
    expect(grip().getAttribute('role')).toBe('separator');
  });

  test('the width it sets is held between the pane\'s minimum and maximum while the panel is open', () => {
    const open = rule(media('min-width: 768px'), '.cv[data-workspace-open="true"] > .chat-pane');
    expect(open).toMatch(/width: var\(--chat-pane-width\);/);
    expect(open).toMatch(/min-width: var\(--chat-pane-min\);/);
    expect(open).toMatch(/max-width: min\(var\(--chat-pane-max\), calc\(100% - var\(--workspace-min\)\)\);/);
    const vars = rule(sheet, '.cv:has(> .workspace)');
    expect(vars).toMatch(/--chat-pane-width: 50%;/);
    expect(vars).toMatch(/--chat-pane-min: 18rem;/);
    expect(vars).toMatch(/--chat-pane-max: 60vw;/);
    expect(vars).toMatch(/--workspace-min: 22rem;/);
  });
});

describe('dragging', () => {
  test('sets the width from the pane\'s left edge, and on letting go keeps and saves the width the pane settled at', async () => {
    render(<SessionScreen id="c1" />);
    act(() => Workspace.open());

    drag(700);
    expect(app().style.getPropertyValue('--chat-pane-width')).toBe('460px');
    expect(grip().classList.contains('is-dragging')).toBe(true);
    expect(document.body.classList.contains('is-pane-resizing')).toBe(true);

    // 상한 밖으로 끌었다 — 브라우저가 막아 선 폭이 남는다.
    fireEvent.pointerMove(grip(), { pointerId: 1, clientX: 1250 });
    settledWidth = '767.6px';
    await act(async () => { fireEvent.pointerUp(grip(), { pointerId: 1 }); });

    expect(grip().classList.contains('is-dragging')).toBe(false);
    expect(document.body.classList.contains('is-pane-resizing')).toBe(false);
    expect(app().style.getPropertyValue('--chat-pane-width')).toBe('768px');
    expect(vi.mocked(saveSettings).mock.calls).toEqual([[{ chatPaneWidth: '768px' }]]);
    expect(getPersonalPrefs().chatPaneWidth).toBe('768px');
  });

  test('measures from the pane\'s right edge when the chat stands on the right', () => {
    prefs({ chatSide: 'right' });
    render(<SessionScreen id="c1" />);
    act(() => Workspace.open());

    drag(900);

    expect(app().dataset.chatSide).toBe('right');
    expect(app().style.getPropertyValue('--chat-pane-width')).toBe('380px');
  });

  test('a pointer that only passes over the grip changes nothing', () => {
    render(<SessionScreen id="c1" />);
    act(() => Workspace.open());

    fireEvent.pointerMove(grip(), { pointerId: 1, clientX: 600 });
    fireEvent.pointerUp(grip(), { pointerId: 1 });

    expect(app().style.getPropertyValue('--chat-pane-width')).toBe('');
    expect(vi.mocked(saveSettings).mock.calls).toEqual([]);
  });
});

test('the width the person dragged to stands when the conversation opens again', () => {
  prefs({ chatPaneWidth: '512px' });

  render(<SessionScreen id="c2" />);

  expect(app().style.getPropertyValue('--chat-pane-width')).toBe('512px');
});
