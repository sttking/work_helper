// Purpose: invariant — the browser's small window tells what the voice and the person's agents do, answers no card, is offered only where a
// browser has one, and opens by itself only while the voice is on and the person left that on.
// Rule: QAP-C35
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { t } from '../i18n';
import { prefsUnread, setPersonalPrefs } from '../personal/prefs';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { sessionPath } from '../session/SessionList';
import type { SessionCard, SessionSummary } from '../session/types';
import { closeSmallWindow, setOpensByItself } from './pip';
import { waitsOf, workOf } from './myWork';
import { Voice } from './Voice';

const mocks = vi.hoisted(() => {
  const handlers = new Map<string, ((d: object) => void) | null>();
  Object.defineProperty(navigator, 'mediaSession', { configurable: true, value: { setActionHandler: (name: string, on: ((d: object) => void) | null) => { handlers.set(name, on); } } });
  return { handlers, open: vi.fn(), sessions: vi.fn(), cards: vi.fn(), toCheck: vi.fn(), save: vi.fn(), settings: vi.fn() };
});
vi.mock('../session/api', async (real) => ({
  ...await real<object>(), composerOffers: async () => ({ voice: true }), listSessions: mocks.sessions, listWaitingCards: mocks.cards, listToCheck: mocks.toCheck,
}));
vi.mock('./agent', () => ({ openAgent: () => ({ ask: vi.fn(), close: vi.fn() }) }));
vi.mock('./sound', () => ({ canSpeak: () => true, openSound: vi.fn() }));
vi.mock('../settings/api', () => ({ saveSettings: mocks.save, getSettings: mocks.settings }));
vi.mock('./talk', () => ({ Talk: { open: mocks.open }, NO_CAPTIONS: { person: '', model: '' }, NO_HEARING: { unsure: '', held: false, before: '' } }));

const NOW = Date.now();
const running: SessionSummary = { id: 'w1', title: 'Quarterly figures', state: 'running', doing: 'Reading the sheets', startedAt: NOW - 60_000, updatedAt: NOW };
const ended: SessionSummary = { id: 'w2', title: 'Meeting notes', state: 'idle', status: 'completed', endedAt: NOW - 60_000, updatedAt: NOW };
const approval = (id: string, more: Partial<SessionCard> = {}): SessionCard => ({
  sessionId: id, workflowId: 'w', at: NOW, about: 'Release', card: { type: 'confirmation', id: `c-${id}`, tool: 'deploy', summary: ['Deploy to the test server'], state: 'waiting' }, ...more,
} as SessionCard);
const question = (id: string): SessionCard => ({ sessionId: id, workflowId: 'w', at: NOW, card: { type: 'question', id: `q-${id}`, prompt: 'Which month?', state: 'open' } } as SessionCard);

let frame: HTMLIFrameElement;
let room: ReturnType<typeof vi.spyOn>;
let requestWindow: ReturnType<typeof vi.fn>;
let hearOnlyHeld: ReturnType<typeof vi.fn>;
const inside = () => within(frame.contentDocument!.body);
const leave = () => act(async () => { frame.contentWindow!.dispatchEvent(new Event('pagehide')); });
const press = (el: HTMLElement) => act(async () => { fireEvent.click(el); });

beforeEach(() => {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  vi.spyOn(window, 'focus').mockImplementation(() => undefined);
  localStorage.clear();
  setOpensByItself(true);
  mocks.sessions.mockResolvedValue([running, ended]);
  mocks.cards.mockResolvedValue([approval('w3'), question('w4')]);
  mocks.settings.mockResolvedValue({ settings: {}, applied: {} });
  hearOnlyHeld = vi.fn();
  mocks.open.mockImplementation(async (o) => {
    o.onState('listening');
    return { tell: vi.fn(), hearOnlyHeld, rest: vi.fn(), level: () => 0, hears: () => 0, close: () => o.onEnd('') };
  });
  frame = document.body.appendChild(document.createElement('iframe'));
  room = vi.spyOn((frame.contentWindow as unknown as typeof globalThis).HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(1_000);
  // The window of a frame stands in for the one the browser would open.
  Object.defineProperty(frame.contentWindow!, 'close', { configurable: true, value: () => frame.contentWindow!.dispatchEvent(new Event('pagehide')) });
  requestWindow = vi.fn(async () => frame.contentWindow!);
  Object.defineProperty(window, 'documentPictureInPicture', { configurable: true, value: { requestWindow } });
  setPersonalPrefs({ settings: {}, applied: { voiceKey: 'Ctrl+Shift+Space' } } as never);
  setSessionNews({ defaultChatId: 'home', defaultChatUnread: false, workUnread: false });
});
afterEach(() => {
  act(() => closeSmallWindow());
  cleanup();
  frame.remove();
  delete (window as { documentPictureInPicture?: unknown }).documentPictureInPicture;
  delete (window as { quringNative?: unknown }).quringNative;
  prefsUnread();
  resetSessionNews();
  vi.restoreAllMocks();
  window.history.replaceState(null, '', '/');
});

const turnOn = async () => {
  await act(async () => { render(<Voice />); });
  await press(screen.getByTestId('voice'));
};
const openIt = async () => {
  await turnOn();
  await press(screen.getByTestId('voice-window'));
};

const shows = (testId: string) => { const el = inside().getByTestId(`small-window-${testId}`); return el.closest('[hidden]') ? null : el.textContent; };

it('shows the voice, what waits with how many, what runs with what it does now and for how long, and what ended last', async () => {
  await openIt();
  expect(shows('state')).toBe(t('voice.listening'));
  expect(shows('waits')).toBe(`Deploy to the test server${t('voice.window.both', { count: 2 })}`);
  expect(shows('work-0')).toMatch(/^Quarterly figuresReading the sheets1:0\d$/);
  expect(shows('work-1')).toBeNull();
  expect(shows('more')).toBeNull();
  expect(shows('ended')).toContain('Meeting notes');
});

it('counts the running work that has no line of its own, and shows no line where there is nothing', async () => {
  mocks.sessions.mockResolvedValue(Array.from({ length: 5 }, (_, i) => ({ ...running, id: `r${i}`, title: `Work ${i}`, startedAt: NOW - i })));
  mocks.cards.mockResolvedValue([]);
  await openIt();
  expect([0, 1, 2].map((i) => shows(`work-${i}`)?.slice(0, 6))).toEqual(['Work 0', 'Work 1', 'Work 2']);
  expect(shows('more')).toBe(t('voice.window.more', { count: 2 }));
  expect([shows('waits'), shows('ended')]).toEqual([null, null]);
});

it('opens as high as its lines need', async () => {
  await turnOn();
  await press(screen.getByTestId('voice-window'));
  expect(requestWindow).toHaveBeenLastCalledWith({ width: 380, height: 102 + 13 + 48 + 44 + 30 });
});

it('leaves out whole the lines that find no room, says in the head how much there is, and a press there asks for the room', async () => {
  const resizeBy = vi.fn();
  Object.defineProperty(frame.contentWindow!, 'resizeBy', { configurable: true, value: resizeBy });
  room.mockReturnValue(102 + 13 + 48 + 20);
  await openIt();
  expect([shows('waits') === null, shows('work-0'), shows('ended')]).toEqual([false, null, null]);
  expect([shows('waits-few'), shows('running-few')]).toEqual([t('voice.window.both.few', { count: 2 }), t('voice.window.running.few', { count: 1 })]);
  await press(inside().getByTestId('small-window-running-few'));
  expect(resizeBy).toHaveBeenCalledWith(0, 54);
});

it('writes what the person says as it is known, below what the voice said last', async () => {
  await openIt();
  const { onCaptions, onHearing } = mocks.open.mock.lastCall![0];
  act(() => { onCaptions({ person: 'And June?', model: 'June is read.' }); });
  const person = inside().getByTestId('small-window-person');
  expect([person.textContent, person.hasAttribute('data-unsure'), person.hasAttribute('data-last')]).toEqual(['And June?', false, false]);
  act(() => { onHearing({ unsure: 'Then July', held: false, before: '' }); });
  expect([person.textContent, person.hasAttribute('data-unsure'), person.hasAttribute('data-last')]).toEqual(['Then July', true, true]);
});

it('answers no card: a press on what waits goes to the tab, to the conversation in which the card stands', async () => {
  await openIt();
  const names = inside().getAllByRole('button').map((b) => b.getAttribute('aria-label') ?? b.textContent ?? '');
  for (const answer of ['confirm.run', 'confirm.reject'] as const) expect(names).not.toContain(t(answer));
  await press(inside().getByTestId('small-window-waits'));
  expect(window.focus).toHaveBeenCalledOnce();
  expect(window.location.pathname).toBe('/session/w3');
  await press(inside().getByTestId('small-window-work-0'));
  expect(window.location.pathname).toBe('/session/w1');
});

it('closes and opens the microphone, and Esc there ends the voice while the window stays to call it again', async () => {
  await openIt();
  await press(inside().getByTestId('small-window-mic'));
  expect(hearOnlyHeld).toHaveBeenLastCalledWith(true);
  expect(inside().getByTestId('small-window-state').textContent).toBe(t('voice.closed'));
  await act(async () => { fireEvent.keyDown(frame.contentDocument!.body, { key: 'Escape' }); });
  expect(screen.getByTestId('voice').getAttribute('aria-pressed')).toBe('false');
  expect(inside().getByTestId('small-window-state').textContent).toBe(t('voice.window.off'));
  await press(inside().getByTestId('small-window-mic'));
  expect(inside().getByTestId('small-window-state').textContent).toBe(t('voice.listening'));
});

it('tells that the voice was cut off, though that is no failure', async () => {
  let of!: { onEnd: (reason: string) => void };
  const opened = mocks.open.getMockImplementation()!;
  mocks.open.mockImplementation(async (o) => { of = o; return opened(o); });
  await openIt();
  await act(async () => { of.onEnd('voice.closed'); });
  expect(inside().getByRole('alert').textContent).toBe(`${t('voice.ended')}. ${t('voice.why.closed')}`);
});

it('hears the key that calls the voice while it has the keyboard', async () => {
  await openIt();
  const key = { key: ' ', code: 'Space', ctrlKey: true, shiftKey: true };
  await act(async () => {
    fireEvent.keyDown(frame.contentDocument!.body, key);
    fireEvent.keyUp(frame.contentDocument!.body, key);
  });
  expect(inside().getByTestId('small-window-state').textContent).toBe(t('voice.closed'));
});

// incident - 2026-12-30: the microphone was drawn closed while the person held the key and was heard.
// Rule: QAP-C21
it.each(['browser', 'app'] as const)('draws the microphone open while the person holds to speak, and closed again afterwards (%s)', async (where) => {
  let of!: { onState: (s: string) => void };
  mocks.open.mockImplementation(async (o) => {
    of = o;
    o.onState('listening');
    return { tell: vi.fn(), hearOnlyHeld, rest: vi.fn(), level: () => 0, hears: () => 0, press: () => of.onState('hearing'), letGo: () => of.onState('listening'), close: () => o.onEnd('') };
  });
  const native = { key: vi.fn(), on: vi.fn(), show: vi.fn(), level: vi.fn() };
  const tell = (what: string) => act(async () => { native.on.mock.calls.forEach(([hears]) => hears({ what })); });
  const isClosed = () => (where === 'app' ? native.show.mock.lastCall![0].view.mic.isClosed : inside().getByTestId('small-window-mic').hasAttribute('data-closed'));
  if (where === 'app') {
    (window as { quringNative?: unknown }).quringNative = { voice: native };
    await act(async () => { render(<Voice />); });
    await press(screen.getByTestId('voice'));
    await tell('mic');
  } else {
    await openIt();
    await press(inside().getByTestId('small-window-mic'));
  }
  expect(isClosed()).toBe(true);
  if (where === 'app') await tell('held');
  else {
    fireEvent(inside().getByTestId('small-window-logo'), new MouseEvent('pointerdown', { button: 0 }));
    await act(async () => { await new Promise((r) => setTimeout(r, 400)); });
  }
  expect(isClosed()).toBe(false);
  if (where === 'app') await tell('up');
  else await act(async () => { fireEvent(inside().getByTestId('small-window-logo'), new MouseEvent('pointerup')); });
  expect(isClosed()).toBe(true);
});

it('tells the desktop app all that its own window draws, and goes where a press there leads', async () => {
  const native = { key: vi.fn(), on: vi.fn(), show: vi.fn(), level: vi.fn() };
  (window as { quringNative?: unknown }).quringNative = { voice: native };
  const tell = (e: object) => act(async () => { native.on.mock.calls.forEach(([hears]) => hears(e)); });
  await act(async () => { render(<Voice />); });
  expect(native.show).toHaveBeenLastCalledWith(null);
  await press(screen.getByTestId('voice'));
  const shown = () => native.show.mock.lastCall![0];
  expect(shown()).toMatchObject({ state: 'listening', words: t('voice.listening'), view: {
    words: t('voice.listening'), open: t('voice.window.console'), end: t('voice.stop'), mic: { isClosed: false },
    waits: { note: t('voice.window.both', { count: 2 }) }, running: [{ id: 'w1', title: 'Quarterly figures' }], ended: { id: 'w2' },
  } });
  await tell({ what: 'mic' });
  expect(shown()).toMatchObject({ state: 'closed', view: { words: t('voice.closed'), mic: { isClosed: true } } });
  await tell({ what: 'work', work: 'w1' });
  expect(window.location.pathname).toBe(sessionPath('w1'));
  await tell({ what: 'waits' });
  expect(window.location.pathname).toBe(sessionPath('w3'));
  await tell({ what: 'end' });
  expect(shown()).toBeNull();
});

it('is not offered by a browser without such a window, nor in the desktop app, which has its own', async () => {
  (window as { quringNative?: unknown }).quringNative = {};
  await turnOn();
  expect(screen.queryByTestId('voice-window')).toBeNull();
  cleanup();
  delete (window as { quringNative?: unknown }).quringNative;
  delete (window as { documentPictureInPicture?: unknown }).documentPictureInPicture;
  await turnOn();
  expect(screen.queryByTestId('voice-window')).toBeNull();
});

it('opens by itself only while the voice is on and the person left that on, and goes when they come back', async () => {
  const asks = () => mocks.handlers.get('enterpictureinpicture');
  await act(async () => { render(<Voice />); });
  expect(asks() ?? null).toBeNull();
  await press(screen.getByTestId('voice'));
  await act(async () => { asks()!({ enterPictureInPictureReason: 'contentoccluded' }); });
  expect(inside().getByTestId('small-window')).toBeTruthy();
  await act(async () => { document.dispatchEvent(new Event('visibilitychange')); });
  expect(inside().queryByTestId('small-window')).toBeNull();
  await press(screen.getByTestId('voice-settings'));
  await press(screen.getByTestId('voice-window-off').closest('button') ?? screen.getByTestId('voice-window-off'));
  expect(asks()).toBeNull();
});

it('leaves room for what the browser asks over a window that opened by itself, until a press in one shows that it asks no more', async () => {
  mocks.sessions.mockResolvedValue([]);
  mocks.cards.mockResolvedValue([]);
  await turnOn();
  const byItself = () => act(async () => { mocks.handlers.get('enterpictureinpicture')!({ enterPictureInPictureReason: 'contentoccluded' }); });
  await byItself();
  expect(requestWindow).toHaveBeenLastCalledWith({ width: 380, height: 300 });
  fireEvent.pointerDown(inside().getByTestId('small-window'));
  await leave();
  await byItself();
  expect(requestWindow).toHaveBeenLastCalledWith({ width: 380, height: 102 });
});

it('stays when the person who opened it comes back, and can be opened again after it was closed', async () => {
  await openIt();
  await act(async () => { document.dispatchEvent(new Event('visibilitychange')); });
  expect(inside().getByTestId('small-window')).toBeTruthy();
  await leave();
  await press(screen.getByTestId('voice-window'));
  expect(requestWindow).toHaveBeenCalledTimes(2);
});

it('goes with the console, and stands empty for nobody who signed out', async () => {
  await openIt();
  const close = vi.spyOn(frame.contentWindow!, 'close');
  cleanup();
  expect(close).toHaveBeenCalled();
});

it('counts the talk with the default chat as no work that ended, and lets old work go', () => {
  const rows = [running, ended, { ...ended, id: 'home', defaultChat: true }, { ...ended, id: 'old', endedAt: NOW - 3_600_000 }];
  expect(workOf(rows, NOW).ended.map((r) => r.id)).toEqual(['w2']);
});

it('names what waits by its kind, and leads to the default chat for a card another person\'s agent asks', () => {
  expect(waitsOf([], 'home')).toBeNull();
  expect(waitsOf([approval('a'), approval('b')], 'home')).toMatchObject({ kind: 'approvals', count: 2 });
  expect(waitsOf([question('a')], 'home')).toEqual({ kind: 'questions', count: 1, first: { text: 'Which month?', sessionId: 'a' } });
  expect(waitsOf([approval('a', { asked: { by: 'user2', reason: '', before: [] } as never })], 'home')?.first.sessionId).toBe('home');
});
