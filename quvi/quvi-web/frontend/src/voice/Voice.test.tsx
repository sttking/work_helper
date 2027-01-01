// Purpose: flow — the logo is there only where a voice is, starts the talk, opens and closes its microphone, and says why it could not.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import type { Spoken } from './agent';
import { afterEach, beforeEach, expect, it, onTestFinished, vi } from 'vitest';
import { listenFor, type DictateEvent } from '../desktop/dictateElsewhere';
import { unsent } from '../desktop/unsent';
import { nativeViewStands, neededStrip } from '../desktop/nativeView';
import { t } from '../i18n';
import { prefsUnread, setPersonalPrefs } from '../personal/prefs';
import { openPressed, pressedForVoice, voiceStands } from './asked';
import { handOver } from './minutes';
import type { Page } from './page';
import { dockStands } from '../session/dock';
import { showPage } from './stage';
import { setSessionNews, resetSessionNews } from '../shell/home';
import { Voice } from './Voice';
import { VoiceError } from './why';

const mocks = vi.hoisted(() => ({ offers: vi.fn(), canSpeak: vi.fn(), open: vi.fn(), alert: vi.fn(), save: vi.fn(), settings: vi.fn(), agent: vi.fn(), model: vi.fn(), keep: vi.fn(), create: vi.fn(), read: vi.fn(), upload: vi.fn(), send: vi.fn(), transcribe: vi.fn(), mic: undefined as unknown as (s: Int16Array) => void }));
vi.mock('../session/api', () => ({ composerOffers: mocks.offers, keepVoiceTalk: mocks.keep, createSession: mocks.create, readVoiceTalk: mocks.read, uploadFile: mocks.upload, sendMessage: mocks.send, announceSessionsChanged: vi.fn(), ApiError: class extends Error {} }));
vi.mock('../desktop/dictationMic', () => ({ MicDenied: class extends Error {}, openMic: async (onSound: typeof mocks.mic) => { mocks.mic = onSound; return { stop: async () => {}, drop: () => {} }; } }));
vi.mock('../desktop/transcribe', async (real) => ({ ...await real<object>(), transcribe: mocks.transcribe }));
vi.mock('./agent', () => ({ openAgent: mocks.agent }));
vi.mock('./sound', () => ({ canSpeak: mocks.canSpeak, openSound: vi.fn() }));
vi.mock('../settings/api', () => ({ saveSettings: mocks.save, getSettings: mocks.settings }));
vi.mock('./model', () => ({ openModel: mocks.model }));
vi.mock('./talk', () => ({ Talk: { open: async (o: unknown) => ({ hears: () => 0, ...(await mocks.open(o)) }) }, NO_CAPTIONS: { person: '', model: '' }, NO_HEARING: { unsure: '', held: false, before: '' } }));
vi.mock('../components/Toast', () => ({ showAlert: mocks.alert, onAlert: () => () => undefined }));
vi.mock('./myWork', () => ({ useMyWork: () => null }));

const over = vi.hoisted(() => ({ handed: undefined as unknown, give: undefined as undefined | ((asked: boolean) => unknown) }));
vi.mock('../screen/overReload', () => ({ handedOver: () => over.handed, writeOver: () => true, givesOver: (_: string, give: (asked: boolean) => unknown) => { over.give = give; return () => undefined; } }));

const page: Page = { id: 'sales', name: 'Sales', tools: () => null, state: () => null };
/** One tap of the logo. */
const press = async () => { await act(async () => { fireEvent.click(screen.getByTestId('voice')); }); };
const end = async () => { await act(async () => { fireEvent.click(screen.getByTestId('voice-end')); }); };
let leave: () => void = () => undefined;
const stand = async (on: Page | null) => { leave(); leave = on ? showPage(on) : () => undefined; let r!: ReturnType<typeof render>; await act(async () => { r = render(<Voice />); }); return r; };
const openSettings = () => fireEvent.click(screen.getByTestId('voice-settings'));
const shown = () => stand(page);

beforeEach(() => {
  // The test's DOM draws nothing.
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  localStorage.clear();
  vi.clearAllMocks();
  mocks.offers.mockResolvedValue({ voice: true });
  mocks.canSpeak.mockReturnValue(true);
  mocks.settings.mockResolvedValue({ settings: {}, applied: {} });
  mocks.agent.mockReturnValue({ ask: vi.fn(), close: vi.fn() });
  mocks.create.mockResolvedValue({ id: 'own' });
  mocks.keep.mockResolvedValue(undefined);
});
afterEach(() => { cleanup(); act(() => leave()); leave = () => undefined; prefsUnread(); });

it('is not there without a voice model or a browser that can', async () => {
  mocks.offers.mockResolvedValue({ voice: false });
  (await shown()).unmount();
  mocks.offers.mockResolvedValue({ voice: true });
  mocks.canSpeak.mockReturnValue(false);
  await shown();
  expect(screen.queryByTestId('voice')).toBeNull();
});

it('starts, says what it is doing, and ends', async () => {
  let of!: { onState: (s: string) => void; onEnd: (reason: string) => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  expect(screen.getByRole('status').textContent).toBe(t('voice.listening'));
  act(() => of.onState('speaking'));
  expect(screen.getByRole('status').textContent).toBe(t('voice.speaking'));
  await end();
  expect(screen.queryByRole('status')).toBeNull();
  expect(mocks.alert).not.toHaveBeenCalled();
});

it('takes other words of waiting while it is on, also for work under way', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  const tell = vi.fn();
  mocks.agent.mockReturnValue({ ask: () => ({ outcome: new Promise(() => undefined), stop: vi.fn() }), close: vi.fn() });
  let of!: { runTool: (name: string, args: object) => Promise<unknown>; onEnd: (reason: string) => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell, idle: true, hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  await act(async () => { await of.runTool('ask_agent', { requests: ['Why did March fall?'] }); });
  const still = () => tell.mock.calls.filter(([text]) => text.includes('takes a little longer')).length;
  act(() => setPersonalPrefs({ settings: {}, applied: { voiceStillAfter: '60', voiceStillEvery: '30' } } as never));
  await act(() => vi.advanceTimersByTimeAsync(50_000));
  expect(still()).toBe(0);
  await act(() => vi.advanceTimersByTimeAsync(45_000));
  expect(still()).toBe(2);
  act(() => setPersonalPrefs({ settings: {}, applied: { voiceStillAfter: 'off' } } as never));
  await act(() => vi.advanceTimersByTimeAsync(120_000));
  expect(still()).toBe(2);
  vi.useRealTimers();
});

it('says that words got no answer, until somebody speaks again', async () => {
  let of!: { onState: (s: string) => void; onUnanswered: () => void; onEnd: (reason: string) => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  act(() => of.onUnanswered());
  expect(screen.getByRole('status').textContent).toBe(t('voice.unanswered'));
  act(() => of.onState('hearing'));
  act(() => of.onState('listening'));
  expect(screen.getByRole('status').textContent).toBe(t('voice.listening'));
});

// Rule: QAP-C21
it('says that words said with the button held got no answer though the microphone is closed again, until somebody speaks', async () => {
  let of!: { onState: (s: string) => void; onUnanswered: () => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  await press();
  const words = () => screen.getByRole('status').textContent;
  expect(words()).toBe(t('voice.closed'));
  act(() => { of.onState('hearing'); of.onState('listening'); of.onUnanswered(); });
  expect(words()).toBe(t('voice.unanswered'));
  expect(screen.getByTestId('voice').dataset.mic).toBe('closed');
  act(() => of.onState('hearing'));
  act(() => of.onState('listening'));
  expect(words()).toBe(t('voice.closed'));
});

// incident — 2026-12-31: a voice that ended by itself showed "1000 GoAway deadline exceeded", the model's own words, to the person.
it('says why it ended or did not open in words for a person, and never as the server or the browser put it', async () => {
  let of!: { onEnd: (reason: string) => void };
  mocks.open.mockImplementationOnce(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: vi.fn() }; });
  await shown();
  await press();
  act(() => of.onEnd('voice.closed'));
  expect(mocks.alert).toHaveBeenLastCalledWith(t('voice.ended'), 'info', null, expect.objectContaining({ detail: t('voice.why.closed') }));
  for (const [thrown, why] of [
    [new VoiceError('voice.closed'), 'voice.why.unreachable'], [new VoiceError('voice.refused'), 'voice.why.refused'], [new VoiceError('a.later.code'), 'voice.why.other'],
    [new DOMException('Could not start audio source', 'NotReadableError'), 'voice.why.device'], [new Error('the ear did not start'), 'voice.why.other'],
  ] as const) {
    mocks.open.mockRejectedValueOnce(thrown);
    await press();
    expect(mocks.alert).toHaveBeenLastCalledWith(t('voice.failed', { reason: t(why) }), 'error');
  }
});

it('offers to turn it on again only where that helps, and says a cut-off at once either way', async () => {
  let of!: { onEnd: (reason: string) => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: vi.fn() }; });
  await shown();
  for (const [code, type] of [
    ['voice.closed', 'info'], ['connection.lost', 'info'], ['voice.failed', 'info'],
    ['voice.refused', 'error'], ['voice.unavailable', 'error'], ['auth.required', 'error'], ['request.invalid', 'error'], ['a.later.code', 'error'],
  ] as const) {
    await press();
    act(() => of.onEnd(code));
    const [words, told, , opts] = mocks.alert.mock.lastCall!;
    expect([code, words, told, opts.urgent, opts.action?.label]).toEqual([code, t('voice.ended'), type, true, type === 'info' ? t('voice.again') : undefined]);
  }
});

it('is turned on again by the notice that it ended, once, and never by one that is out of date', async () => {
  let of!: { onEnd: (reason: string) => void };
  const [hearOnlyHeld, away] = [vi.fn(), vi.fn()];
  mocks.alert.mockReturnValue(away);
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld, close: vi.fn() }; });
  await shown();
  await press();
  act(() => of.onEnd('voice.closed'));
  const again = mocks.alert.mock.lastCall![3].action.onPress as () => void;
  expect(away).not.toHaveBeenCalled();
  await act(async () => { again(); again(); });
  expect(mocks.open).toHaveBeenCalledTimes(2);
  expect(screen.getByTestId('voice').getAttribute('aria-pressed')).toBe('true');
  // The notice goes with the talk that began, also when it was the logo that began it.
  expect(away).toHaveBeenCalledTimes(1);
  await act(async () => { again(); });
  expect(mocks.open).toHaveBeenCalledTimes(2);
  expect(hearOnlyHeld).not.toHaveBeenCalled();
  mocks.alert.mockReset();
});

it('says that the microphone was refused, and can be tried again', async () => {
  mocks.open.mockRejectedValue(new DOMException('', 'NotAllowedError'));
  await shown();
  await press();
  expect(mocks.alert).toHaveBeenCalledWith(t('voice.micDenied'), 'error');
  expect(screen.getByTestId('voice').getAttribute('aria-pressed')).toBe('false');
});

it('ends the talk when the person leaves, also while it was opening', async () => {
  const [close, tell] = [vi.fn(), vi.fn()];
  let opened!: (talk: unknown) => void;
  mocks.open.mockReturnValue(new Promise((r) => { opened = r; }));
  const { unmount } = await shown();
  await press();
  unmount();
  await act(async () => opened({ close, tell, hearOnlyHeld: vi.fn() }));
  expect(close).toHaveBeenCalledOnce();
  expect(tell).not.toHaveBeenCalled();
});

it('keeps the desktop app from restarting into a new version while the person talks', async () => {
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  expect(unsent()).toBe(false);
  await press();
  expect(unsent()).toBe(true);
  await end();
  expect(unsent()).toBe(false);
});

it('opens and closes the microphone with a tap, and Esc ends the talk unless something covers the screen', async () => {
  const hearOnlyHeld = vi.fn();
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld, rest: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  await press();
  expect(screen.getByRole('status').textContent).toBe(t('voice.closed'));
  await press();
  expect(hearOnlyHeld.mock.calls).toEqual([[true], [false]]);
  expect(screen.getByRole('status').textContent).toBe(t('voice.listening'));
  openSettings();
  await act(async () => { fireEvent.keyDown(document, { key: 'Escape' }); });
  expect(screen.getByRole('status').textContent).toBe(t('voice.listening'));
  await act(async () => { fireEvent.keyDown(document, { key: 'Escape' }); });
  expect(screen.queryByRole('status')).toBeNull();
});

// incident — 2026-12: a panel that stays in the page while it is closed kept Esc from ending the voice on every screen.
it('leaves Esc to a dialog that is open, not to one that is closed and still in the page', async () => {
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), rest: vi.fn(), close: () => o.onEnd('') }; });
  const panel = document.createElement('div');
  panel.setAttribute('role', 'dialog');
  document.body.append(panel);
  onTestFinished(() => panel.remove());
  await shown();
  await press();
  await act(async () => { fireEvent.keyDown(document, { key: 'Escape' }); });
  expect(screen.getByRole('status').textContent).toBe(t('voice.listening'));
  panel.hidden = true;
  await act(async () => { fireEvent.keyDown(document, { key: 'Escape' }); });
  expect(screen.queryByRole('status')).toBeNull();
});

// Rule: QAP-C21
it('says that it connects while a microphone that was given back is opened, and shows it closed when it is not given', async () => {
  let of!: { onTaking: (taking: boolean) => void; onRefused: () => void };
  const hearOnlyHeld = vi.fn();
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld, rest: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  await press();
  const logo = screen.getByTestId('voice');
  const signs = () => [screen.getByRole('status').textContent, logo.dataset.mic, logo.dataset.state];
  const closed = [t('voice.closed'), 'closed', 'muted'];
  expect(signs()).toEqual(closed);
  await press();
  act(() => of.onTaking(true));
  expect(signs()).toEqual([t('voice.opening'), 'closed', 'opening']);
  // Closed again before it was given.
  await press();
  expect(signs()).toEqual(closed);
  await press();
  act(() => of.onTaking(false));
  expect(signs()).toEqual([t('voice.listening'), 'open', 'listening']);
  await press();
  await press();
  act(() => { of.onTaking(true); of.onRefused(); of.onTaking(false); });
  expect(signs()).toEqual(closed);
  expect(mocks.alert).toHaveBeenCalledExactlyOnceWith(t('voice.mic.refused'), 'error');
  hearOnlyHeld.mockClear();
  await press();
  expect(hearOnlyHeld.mock.calls).toEqual([[false]]);
});

it('greets and listens, and goes through the app only once that is asked for', async () => {
  const call = vi.fn(async () => ({ content: [{ type: 'text' as const, text: 'the first step' }], isError: false }));
  const walk = { label: 'Start the tour', steps: [{ title: 'One', args: { n: 1 } }] };
  const tools = { list: async () => [{ name: 'open', description: '', inputSchema: {}, walk }], call };
  const tell = vi.fn();
  let of!: { onIdle: (after: string) => void; runTool: (name: string, args: object) => Promise<{ result: { text: string } }> };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell, idle: true, hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await stand({ ...page, tools: () => tools });
  expect(screen.getAllByRole('button')).toHaveLength(1);
  await press();
  expect(tell).toHaveBeenCalledOnce();
  expect(tell.mock.calls[0][0]).toContain('"Start the tour"');
  act(() => of.onIdle('said'));
  expect(call).not.toHaveBeenCalled();

  await act(async () => { fireEvent.click(screen.getByRole('button', { name: 'Start the tour' })); });
  expect(call).toHaveBeenCalledWith('open', { n: 1 }, expect.anything());
  expect(tell.mock.calls[1][0]).toContain('the first step');
  expect(screen.queryByTestId('voice-walk')).toBeNull();
  act(() => of.onIdle('said'));
  expect(screen.queryByTestId('voice-walk')).not.toBeNull();
  await act(async () => { expect((await of.runTool('walk_through', { action: 'start' })).result.text).toContain('the first step'); });
  expect(screen.queryByTestId('voice-walk')).toBeNull();
});


it('stays on from one screen to the next, and offers to go through whichever app is there', async () => {
  const close = vi.fn();
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell: vi.fn(), idle: true, hearOnlyHeld: vi.fn(), close }; });
  await stand(null);
  await press();
  expect(screen.queryByTestId('voice-walk')).toBeNull();
  const walk = { label: 'Start the tour', steps: [{ title: 'One', args: {} }] };
  const tools = { list: async () => [{ name: 'open', description: '', inputSchema: {}, walk }], call: vi.fn() };
  await act(async () => { leave = showPage({ ...page, tools: () => tools }); });
  expect(screen.getByTestId('voice-walk').textContent).toBe('Start the tour');
  await act(async () => { leave(); });
  expect(screen.queryByTestId('voice-walk')).toBeNull();
  expect(close).not.toHaveBeenCalled();
});

it('shows what is said, unless the person turned that off, and keeps their choice', async () => {
  let of!: { onCaptions: (c: { person: string; model: string }) => void; onBlocked: (b: boolean) => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('speaking'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  act(() => of.onCaptions({ person: 'Why?', model: 'Because.' }));
  expect(screen.getByTestId('voice-caption').textContent).toBe('Because.');
  openSettings();
  fireEvent.click(screen.getByTestId('voice-captions-off'));
  expect(screen.queryByTestId('voice-caption')).toBeNull();
  await end();
  await press();
  act(() => of.onCaptions({ person: '', model: 'Again.' }));
  expect(screen.queryByTestId('voice-caption')).toBeNull();
  openSettings();
  fireEvent.click(screen.getByTestId('voice-captions-on'));
  expect(screen.getByTestId('voice-caption').textContent).toBe('Again.');
  act(() => of.onBlocked(true));
  expect(screen.getByRole('status').textContent).toBe(t('voice.blocked'));
});

// invariant - words are shown before it is known whom they were for, set apart, and only those meant for the voice are kept.
// Rule: QAP-C21
it('shows what a person says before it is known whom it was for, keeps it only once it is, and shows none of it with the writing off', async () => {
  let of!: { onCaptions: (c: { person: string; model: string }) => void; onHearing: (h: { unsure: string; held: boolean; before: string }) => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as never);
  const { unmount } = await shown();
  await press();
  const heard = () => screen.queryByTestId('voice-heard');
  act(() => of.onHearing({ unsure: 'Sales of May, and', held: false, before: '' }));
  expect([heard()?.textContent, heard()?.hasAttribute('data-unsure')]).toEqual(['Sales of May, and', true]);
  act(() => of.onHearing({ unsure: 'Sales of May, and of June', held: true, before: '' }));
  expect(heard()?.hasAttribute('data-unsure')).toBe(false);
  // It was for somebody else.
  act(() => of.onHearing({ unsure: '', held: false, before: '' }));
  expect(heard()).toBeNull();
  act(() => { of.onCaptions({ person: 'of June?', model: '' }); of.onHearing({ unsure: '', held: false, before: 'Sales of May, and' }); });
  expect([heard()?.textContent, heard()?.hasAttribute('data-unsure')]).toEqual(['Sales of May, and of June?', false]);
  openSettings();
  fireEvent.click(screen.getByTestId('voice-captions-off'));
  expect(heard()).toBeNull();
  await act(async () => { unmount(); });
  expect(mocks.keep.mock.calls.map(([, , lines]) => lines.map((l: { text: string }) => l.text))).toEqual([['of June?']]);
});

// invariant - the microphone is closed while an app is gone through, and a tap then hears one question.
// Rule: QAP-C26
it('closes the microphone while it goes through an app, hears a question on a tap, and opens it again afterwards', async () => {
  const talk = { tell: vi.fn(), idle: true, hearOnlyHeld: vi.fn(), ask: vi.fn() };
  let of!: { onIdle: (after: string) => void };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { ...talk, close: () => o.onEnd('') }; });
  const walk = { label: 'Start the tour', steps: [{ title: 'One', args: {} }] };
  const tools = { list: async () => [{ name: 'open', description: '', inputSchema: {}, walk }], call: async () => ({ content: [], isError: false }) };
  await stand({ ...page, tools: () => tools });
  await press();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-walk')); });
  expect(talk.hearOnlyHeld.mock.calls).toEqual([[true]]);
  await press();
  expect(talk.ask).toHaveBeenCalledOnce();
  act(() => of.onIdle('said'));
  expect(talk.hearOnlyHeld.mock.calls).toEqual([[true], [false]]);
});

it('hears what is said while its key is held, and the key does nothing else', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  setPersonalPrefs({ settings: {}, applied: { voiceKey: 'Ctrl+Shift+Space' } } as never);
  const talk = { tell: vi.fn(), hearOnlyHeld: vi.fn(), press: vi.fn(), letGo: vi.fn() };
  mocks.open.mockImplementation(async (o) => { expect(o.onlyHeld).toBe(true); o.onState('listening'); return { ...talk, close: () => o.onEnd('') }; });
  await stand(null);
  const key = { code: 'Space', ctrlKey: true, shiftKey: true };
  expect(fireEvent.keyDown(document.body, key)).toBe(false);
  await act(async () => { vi.advanceTimersByTime(400); });
  expect([talk.press.mock.calls.length, talk.letGo.mock.calls.length]).toEqual([1, 0]);
  expect(talk.tell).not.toHaveBeenCalled();
  // Let go where the page does not learn of it.
  await act(async () => { fireEvent.blur(window); });
  expect(talk.letGo).toHaveBeenCalledOnce();
  expect(fireEvent.keyDown(document.body, { code: 'Space' })).toBe(true);
  vi.useRealTimers();
});

// incident - 2026-12-30: the badge of a closed microphone stayed on the logo while the person held the key and was heard.
// Rule: QAP-C21
it('says that the microphone is closed with one sign, and not while the person holds to speak', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  onTestFinished(() => { vi.useRealTimers(); });
  let of!: { onState: (s: string) => void };
  const talk = { tell: vi.fn(), hearOnlyHeld: vi.fn(), rest: vi.fn(), press: () => of.onState('hearing'), letGo: () => of.onState('listening') };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { ...talk, close: () => o.onEnd('') }; });
  await stand(null);
  await press();
  const logo = screen.getByTestId('voice');
  const signs = () => ({ mic: logo.dataset.mic, badge: logo.querySelector('.voice-logo__mic') !== null, orb: logo.querySelector('.voice-orb--muted') !== null });
  expect(signs()).toEqual({ mic: 'open', badge: false, orb: false });
  await press();
  const closed = { mic: 'closed', badge: false, orb: true };
  expect(signs()).toEqual(closed);
  // The test's DOM has no pointer events of its own, and theirs would name no button.
  fireEvent(logo, new MouseEvent('pointerdown', { bubbles: true, button: 0 }));
  await act(async () => { vi.advanceTimersByTime(400); });
  expect(signs()).toEqual({ mic: 'open', badge: false, orb: false });
  await act(async () => { fireEvent(logo, new MouseEvent('pointerup', { bubbles: true })); });
  expect(signs()).toEqual(closed);
  // Here the orb shows something else.
  act(() => of.onState('speaking'));
  expect(signs()).toEqual({ mic: 'closed', badge: true, orb: false });
});

// A hold lets the talk go on that stood still for a sample of a voice.
it('does not say that it rests while the person holds to speak with the settings open', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  onTestFinished(() => { vi.useRealTimers(); });
  let of!: { onState: (s: string) => void };
  setPersonalPrefs({ settings: {}, applied: { voiceKey: 'Ctrl+Shift+Space' } } as never);
  mocks.model.mockReturnValue(new Promise(() => undefined));
  mocks.save.mockResolvedValue({ settings: {}, applied: { voiceKey: 'Ctrl+Shift+Space' } });
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), rest: vi.fn(), press: () => of.onState('hearing'), letGo: vi.fn(), close: () => o.onEnd('') }; });
  await stand(null);
  await press();
  openSettings();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-tone-calm')); });
  expect(screen.getByRole('status').textContent).toBe(t('voice.resting'));
  // A press of the logo closes the settings; the key leaves them open.
  fireEvent.keyDown(document.body, { code: 'Space', ctrlKey: true, shiftKey: true });
  await act(async () => { vi.advanceTimersByTime(400); });
  expect(screen.getByRole('status').textContent).toBe(t('voice.hearing'));
  expect(screen.getByTestId('voice').querySelector('.voice-orb--muted')).toBeNull();
});

it('goes on with the talk when it is called again, and knows nothing of it on a page opened anew', async () => {
  const [tell, given] = [vi.fn(), [] as string[]];
  let of!: { onCaptions: (c: { person: string; model: string }) => void };
  mocks.model.mockImplementation(async (setup: { instructions: string }) => { given.push(setup.instructions); return {}; });
  mocks.open.mockImplementation(async (o) => { of = o; await o.openModel({ tools: [] }, {}); o.onState('listening'); return { tell, hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  const first = await stand(null);
  await press();
  act(() => of.onCaptions({ person: 'Sales of May?', model: 'Fifty.' }));
  await end();
  expect(given[0]).not.toContain('Sales of May?');

  await press();
  expect(given[1]).toContain('Sales of May?');
  expect(given[1]).toContain('Fifty.');
  expect(tell.mock.calls[1][0]).toContain('listening again');
  await end();
  expect(JSON.stringify(localStorage) + JSON.stringify(sessionStorage)).not.toContain('Sales');

  first.unmount();
  await stand(null);
  await press();
  expect(given[2]).not.toContain('Sales of May?');
});

it('tells the model it is called again with what the agent was given before the connection was lost', async () => {
  const given: string[] = [];
  let of!: { runTool: (name: string, args: object) => Promise<unknown>; onEnd: (reason: string) => void };
  mocks.agent.mockReturnValue({ ask: () => ({ outcome: new Promise(() => undefined), stop: vi.fn() }), close: vi.fn() });
  mocks.model.mockImplementation(async (setup: { instructions: string }) => { given.push(setup.instructions); return {}; });
  mocks.open.mockImplementation(async (o) => { of = o; await o.openModel({ tools: [] }, {}); o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await stand(null);
  await press();
  await act(async () => { await of.runTool('ask_agent', { requests: ['Why did March fall?'] }); });
  act(() => of.onEnd('connection.lost'));
  await press();
  expect(given[0]).not.toContain('Why did March fall?');
  expect(given[1]).toContain(JSON.stringify({ by: 'you', handedOn: 'Why did March fall?' }));
});

it('neither hears nor speaks while the person dictates into another program, takes no press then, and goes on afterwards', async () => {
  let tellPage!: (e: DictateEvent) => void;
  listenFor({ key() {}, on: (cb) => { tellPage = cb; }, level() {}, text() {} }, async () => 60);
  const dictate = (what: 'start' | 'finish' | 'cancel') => act(async () => { tellPage({ what }); await new Promise((r) => setTimeout(r, 20)); });
  const [rest, hearOnlyHeld] = [vi.fn(), vi.fn()];
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld, rest, close: () => o.onEnd('') }; });
  await shown();
  await dictate('start');
  await press();
  expect(mocks.open).not.toHaveBeenCalled();
  await dictate('cancel');
  await press();
  rest.mockClear();

  for (const over of ['finish', 'cancel'] as const) {
    await dictate('start');
    expect(rest).toHaveBeenLastCalledWith(true);
    expect(screen.getByRole('status').textContent).toBe(t('voice.dictating'));
    await press();
    expect(hearOnlyHeld).not.toHaveBeenCalled();
    // What else lets it speak again does not while this goes on.
    openSettings();
    openSettings();
    expect(rest).toHaveBeenLastCalledWith(true);
    await dictate(over);
    expect(rest).toHaveBeenLastCalledWith(false);
    expect(screen.getByRole('status').textContent).toBe(t('voice.listening'));
  }
});

it('hands on what the app cannot tell, shows that it is worked on and where, and forgets it with the voice', async () => {
  const [ask, close] = [vi.fn(), vi.fn()];
  let onWaiting!: (w: unknown) => void;
  mocks.agent.mockImplementation(({ onOpened }: { onOpened: (id: string) => void }) => ({
    ask: (request: Spoken, waiting: typeof onWaiting) => { ask(request); onWaiting = waiting; onOpened('c1'); return { outcome: new Promise(() => undefined), stop: vi.fn() }; }, close,
  }));
  let of!: { runTool: (name: string, args: object) => Promise<unknown> };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { hearOnlyHeld: vi.fn(), idle: false, tell: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  await act(async () => { await of.runTool('ask_agent', { requests: ['Why did March fall?'] }); });
  expect(ask.mock.calls[0][0]).toEqual({ text: 'Why did March fall?', spoken: expect.stringContaining(t('voice.brief')) });
  expect(screen.getByTestId('voice-errand').textContent).toBe(t('voice.errand'));
  expect(screen.getByTestId('voice-conversation').getAttribute('href')).toBe('/session/c1');
  act(() => onWaiting({ id: 'k', kind: 'confirmation', text: 'Send it' }));
  expect(screen.getByTestId('voice-errand').textContent).toBe(t('voice.errand.waits'));
  await end();
  expect(close).toHaveBeenCalledOnce();
  expect(screen.queryByTestId('voice-errand')).toBeNull();
});

it('takes what the agent has the app do for the voice\'s doing, not the person\'s', async () => {
  let shows = { month: 1 };
  const onState: { current: (() => void) | null } = { current: null };
  const show = (month: number) => { shows = { month }; onState.current?.(); };
  const tools = { list: async () => [], call: async (_: string, args: Record<string, unknown>) => { await Promise.resolve(); show(args.month as number); return { content: [], isError: false }; } };
  let of!: { runTool: (name: string, args: object) => Promise<{ result: { app: { changedLastBy: string } } }> };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await stand({ ...page, tools: () => tools, state: () => ({ structuredContent: shows }), onState });
  await press();
  const onApp = mocks.agent.mock.calls[0][0].onApp;
  await onApp({ type: 'canvasLook', id: 'k', mode: 'app', state: 'open', actions: [{ action: 'call', tool: 'go', args: { month: 3 } }] }, () => false);
  expect(shows).toEqual({ month: 3 });
  expect((await of.runTool('on_screen', {})).result.app.changedLastBy).not.toBe('the person');
  show(5);
  expect((await of.runTool('on_screen', {})).result.app.changedLastBy).toBe('the person');
});

it('lets a voice be heard while the talk stands still, and goes on with it in the same talk once the settings are closed', async () => {
  const applied = (voiceName: string) => ({ settings: { voiceName }, applied: { voiceName } }) as never;
  setPersonalPrefs(applied('Kore'));
  mocks.save.mockImplementation(async (c) => applied(c.voiceName));
  mocks.model.mockRejectedValue(new Error('no sound here'));
  vi.stubGlobal('AudioContext', class { createGain = () => ({ gain: {}, connect: vi.fn() }); resume = vi.fn(async () => undefined); close = vi.fn(async () => undefined); });
  const talks: { rest: ReturnType<typeof vi.fn>; tell: ReturnType<typeof vi.fn>; hearOnlyHeld: ReturnType<typeof vi.fn>; close: ReturnType<typeof vi.fn> }[] = [];
  mocks.open.mockImplementation(async (o) => {
    o.onState('listening');
    const talk = { rest: vi.fn(), tell: vi.fn(), hearOnlyHeld: vi.fn(), close: vi.fn(() => o.onEnd('')) };
    talks.push(talk);
    return talk;
  });
  await shown();
  await press();
  await press();
  openSettings();
  expect(screen.getByTestId('voice-pick-Kore').getAttribute('aria-pressed')).toBe('true');
  await act(async () => { fireEvent.click(screen.getByTestId('voice-pick-Sulafat')); });
  expect(mocks.model.mock.calls[0][0]).toMatchObject({ voice: 'Sulafat', tools: [] });
  expect(mocks.save).toHaveBeenCalledWith({ voiceName: 'Sulafat' });
  expect(talks[0].rest).toHaveBeenLastCalledWith(true);
  expect(screen.getByRole('status').textContent).toBe(t('voice.resting'));
  expect(talks).toHaveLength(1);

  await act(async () => { fireEvent.keyDown(document, { key: 'Escape' }); });
  expect(talks[0].close).toHaveBeenCalledOnce();
  expect(talks).toHaveLength(2);
  expect(talks[1].tell).toHaveBeenCalledOnce();
  // Nobody turned the microphone on again.
  expect(talks[1].hearOnlyHeld).toHaveBeenCalledWith(true);
  expect(screen.getByRole('status').textContent).toBe(t('voice.closed'));

  // The same voice opens nothing.
  openSettings();
  await act(async () => { fireEvent.keyDown(document, { key: 'Escape' }); });
  expect(talks).toHaveLength(2);
  // Changed by telling the agent.
  await act(async () => { setPersonalPrefs(applied('Charon')); });
  expect(talks).toHaveLength(3);
  await end();
  expect(screen.queryByRole('status')).toBeNull();
});

it('ends at one press, also with another tone just picked or before it is connected', async () => {
  setPersonalPrefs({ settings: {}, applied: { voiceName: 'Kore' } } as never);
  mocks.save.mockImplementation(async (c) => ({ settings: c, applied: { voiceName: 'Kore' } }));
  mocks.model.mockRejectedValue(new Error('no sound here'));
  vi.stubGlobal('AudioContext', class { createGain = () => ({ gain: {}, connect: vi.fn() }); resume = vi.fn(async () => undefined); close = vi.fn(async () => undefined); });
  const talk = (o: { onEnd: (reason: string) => void }) => ({ rest: vi.fn(), tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') });
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return talk(o); });
  await shown();
  await press();
  openSettings();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-tone-fast')); });
  await act(async () => { fireEvent.pointerDown(screen.getByTestId('voice-end')); });
  await end();
  expect(mocks.open).toHaveBeenCalledOnce();
  expect(screen.queryByTestId('voice-end')).toBeNull();

  let connected!: () => void;
  mocks.open.mockImplementation((o) => new Promise((resolve) => { connected = () => resolve(talk(o)); }));
  await press();
  await end();
  await act(async () => connected());
  expect(screen.queryByTestId('voice-end')).toBeNull();
});

it('speaks as the app it was called on wants until the person chooses, and keeps to it on another screen', async () => {
  const applied = (settings: object) => ({ settings, applied: { voiceName: 'Zephyr', ...settings } }) as never;
  setPersonalPrefs(applied({}));
  let kept = {};
  mocks.save.mockImplementation(async (c) => applied(kept = { ...kept, ...c }));
  mocks.model.mockRejectedValue(new Error('no sound here'));
  vi.stubGlobal('AudioContext', class { createGain = () => ({ gain: {}, connect: vi.fn() }); resume = vi.fn(async () => undefined); close = vi.fn(async () => undefined); });
  const talks: { openModel: (setup: object, events: object) => Promise<unknown> }[] = [];
  mocks.open.mockImplementation(async (o) => { talks.push(o); o.onState('listening'); return { rest: vi.fn(), tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  const asked = async () => {
    mocks.model.mockClear();
    await talks.at(-1)!.openModel({ tools: [] }, {}).catch(() => undefined);
    return mocks.model.mock.calls[0][0] as { instructions: string; voice?: string };
  };
  await stand({ ...page, voice: { name: 'Charon', tone: 'calm' } });
  await press();
  expect(await asked()).toMatchObject({ voice: 'Charon', instructions: expect.stringMatching(/^How you speak, in every sentence: calmly/) });
  act(() => { leave(); leave = showPage({ ...page, id: 'stock', name: 'Stock', voice: { name: 'Puck', tone: 'bright' } }); });
  expect(talks).toHaveLength(1);

  openSettings();
  expect(screen.getByTestId('voice-pick-Charon').getAttribute('aria-pressed')).toBe('true');
  await act(async () => { fireEvent.click(screen.getByTestId('voice-tone-fast')); });
  expect(mocks.save).toHaveBeenLastCalledWith({ voiceTone: 'fast' });
  expect(mocks.model.mock.lastCall![0].instructions).toMatch(/^How you speak, in every sentence: fast/);
  await act(async () => { fireEvent.keyDown(document, { key: 'Escape' }); });
  expect(talks).toHaveLength(2);
  expect(await asked()).toMatchObject({ voice: 'Charon', instructions: expect.stringMatching(/^How you speak, in every sentence: fast/) });
  await end();
});

it('leaves out a voice or a tone of an app that it does not know, and lets what the person chose win', async () => {
  const seen: { instructions: string; voice?: string }[] = [];
  mocks.model.mockImplementation(async (setup) => { seen.push(setup); return {}; });
  mocks.open.mockImplementation(async (o) => { await o.openModel({ tools: [] }, {}); o.onState('listening'); return { rest: vi.fn(), tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  setPersonalPrefs({ settings: {}, applied: { voiceName: 'Zephyr' } } as never);
  await stand({ ...page, voice: { name: 'Nobody', tone: 'whispering' } });
  await press();
  await end();
  act(() => setPersonalPrefs({ settings: { voiceName: 'Kore', voiceTone: 'plain' }, applied: { voiceName: 'Kore' } } as never));
  await press();
  expect(seen).toHaveLength(2);
  for (const { instructions, voice } of seen) {
    expect(voice).toBeUndefined();
    expect(instructions).toMatch(/^You talk with a person/);
  }
  await end();
});

it('turns the sound down to nothing and up again, and says why a speaker cannot be picked in this browser', async () => {
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { rest: vi.fn(), tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  await press();
  openSettings();
  expect(screen.queryByTestId('voice-speaker')).toBeNull();
  expect(screen.getByText(t('voice.speaker.byDevice'))).toBeTruthy();
  const volume = (to: string) => act(() => { fireEvent.change(screen.getByTestId('voice-volume'), { target: { value: to } }); });
  volume('70');
  expect(screen.queryByTestId('voice-unsilence')).toBeNull();
  volume('0');
  await act(async () => { fireEvent.click(screen.getByTestId('voice-unsilence')); });
  expect(JSON.parse(localStorage.getItem('quring.voice.sound') ?? '{}')).toMatchObject({ volume: 70 });
});

it('gives way to a card that stands, and comes back when it is gone', async () => {
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  const at = (left: number, top: number, width: number, height: number) => () => new DOMRect(left, top, width, height);
  await shown();
  await press();
  const root = screen.getByTestId('voice').parentElement!;
  root.getBoundingClientRect = at(window.innerWidth - 76, 576, 56, 56);
  const card = document.createElement('section');
  card.getBoundingClientRect = at(16, 200, window.innerWidth - 32, 430);
  let gone!: () => void;
  act(() => { gone = dockStands(card); });
  expect(root.style.marginBottom).toBe('442px');
  expect(screen.getByTestId('voice-panel').dataset.spot).toBe('full');
  act(() => gone());
  expect(root.style.marginBottom).toBe('');
  expect(screen.getByTestId('voice-panel').dataset.spot).toBeUndefined();
});

it('opens no conversation for a greeting nobody answered', async () => {
  let of!: { onCaptions: (c: { person: string; model: string }) => void };
  mocks.create.mockClear();
  mocks.keep.mockClear();
  mocks.open.mockImplementation(async (o) => { of = o; return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: vi.fn() }; });
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as never);
  const { unmount } = await shown();
  await press();
  act(() => of.onCaptions({ person: '', model: 'I am listening.' }));
  await act(async () => { unmount(); });
  expect(mocks.create).not.toHaveBeenCalled();
  expect(mocks.keep).not.toHaveBeenCalled();
});

it('keeps what was said in the conversation, the last of it when the person leaves the page', async () => {
  let of!: { onCaptions: (c: { person: string; model: string }) => void };
  mocks.open.mockImplementation(async (o) => { of = o; return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: vi.fn() }; });
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as never);
  const { unmount } = await shown();
  await press();
  act(() => { of.onCaptions({ person: 'What is new?', model: '' }); of.onCaptions({ person: 'What is new?', model: 'Nothing.' }); });
  await act(async () => { unmount(); });
  expect(mocks.keep.mock.calls.map(([id, , lines, leaving]) => [id, lines.map((l: { by: string; text: string }) => [l.by, l.text]), leaving]))
    .toEqual([['own', [['person', 'What is new?'], ['voice', 'Nothing.']], true]]);
});

const speaks = () => act(async () => { mocks.mic(Int16Array.from({ length: 48_000 }, (_, i) => (i % 2 ? 6_000 : -6_000))); });
// A meeting takes a stop of the sound for a gap, and words that stand still for complete. A slow machine makes both, so its clock goes on
// only where a test says so.
const passes = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const holdClock = () => { vi.useFakeTimers(); onTestFinished(() => { vi.useRealTimers(); }); };
/** A voice that is on, and what it was opened with. */
async function talking() {
  let of!: { runTool: (name: string, args: Record<string, unknown>, said?: { text: string; handedOn?: boolean }[]) => Promise<{ result: Record<string, unknown> }>; onEnd: (r: string) => void };
  const talk = { tell: vi.fn(), hearOnlyHeld: vi.fn(), ask: vi.fn(), leave: vi.fn(), close: vi.fn() };
  mocks.open.mockImplementation(async (o) => { of = o; o.onState('listening'); return { ...talk, close: () => o.onEnd('') }; });
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as never);
  const { unmount } = await shown();
  await press();
  return { of, talk, unmount };
}

// Rule: QAP-C21
it('says that words got no answer while a meeting is written down, with the line of the meeting below it', async () => {
  holdClock();
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  const native = { key: vi.fn(), on: vi.fn(), show: vi.fn(), level: vi.fn() };
  (window as { quringNative?: unknown }).quringNative = { voice: native };
  onTestFinished(() => { delete (window as { quringNative?: unknown }).quringNative; });
  const { of } = await talking();
  await act(async () => { await of.runTool('record_meeting', {}); });
  const words = () => screen.getByRole('status').textContent;
  const meeting = words();
  expect(meeting).toContain(t('voice.meeting.on', { time: '' }).split('·')[0].trim());
  act(() => { mocks.open.mock.lastCall![0].onUnanswered(); });
  expect(words()).toBe(t('voice.unanswered'));
  expect(screen.getByTestId('voice-note').textContent).toBe(meeting);
  // The small window has one line, and the meeting keeps it.
  expect(native.show.mock.lastCall![0]).toMatchObject({ words: meeting, view: { words: meeting } });
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-end')); });
});

it('writes a meeting down while the voice is off too, and at its end gives it to the agent with what was asked, where nothing is written unconfirmed', async () => {
  holdClock();
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  mocks.transcribe.mockResolvedValue('We ship on Friday.');
  mocks.read.mockImplementation(async (_, id) => mocks.keep.mock.calls.filter(([, talkId]) => talkId === id).at(-1)![2]);
  mocks.upload.mockImplementation(async (_, file: File) => [{ name: file.name }]);
  const { of, talk } = await talking();
  await act(async () => { expect((await of.runTool('record_meeting', { about: 'issue 7' })).result.recording).toBe(true); });
  expect(talk.hearOnlyHeld).toHaveBeenLastCalledWith(true);
  await end();
  expect(screen.getByTestId('voice').dataset.mic).toBe('open');
  expect(screen.getByTestId('voice-state').textContent).toContain(t('voice.meeting.on', { time: '' }).split('·')[0].trim());
  await speaks();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-end')); });
  await passes(0);
  expect(mocks.send).toHaveBeenCalled();
  const [chat, text, files, { spoken }] = mocks.send.mock.calls[0];
  expect([chat, files]).toEqual(['own', [mocks.upload.mock.calls[0][1].name]]);
  expect(text).toBe(`${t('voice.meeting.hand')}\n\n${t('voice.meeting.hand.about', { about: 'issue 7' })}`);
  expect(spoken).toBe(t('voice.meeting.hand.ask'));
  vi.useRealTimers();
  const read = new FileReader();
  await new Promise((resolve) => { read.onload = resolve; read.readAsText(mocks.upload.mock.calls[0][1] as File); });
  expect(read.result).toContain('We ship on Friday.');
  expect(localStorage.getItem('quring.voice.meeting')).toBeNull();
});

it('tells the agent of the pictures and the missing times of a meeting apart from the request people see', async () => {
  mocks.read.mockResolvedValue([{ by: 'room', text: 'We ship on Friday.', at: 1 }, { by: 'picture', text: 'p.jpg', at: 2 }, { by: 'gap', text: 'missing', at: 3 }]);
  mocks.upload.mockResolvedValue([{ name: 'transcript.txt' }]);
  expect(await handOver({ about: '', began: 1, until: 3, rows: [{ at: 'c1', id: 'r1' }], whole: true })).toBe('c1');
  expect(mocks.send).toHaveBeenCalledWith('c1', t('voice.meeting.hand'), ['transcript.txt'],
    { spoken: ['pictures', 'gaps', 'ask'].map((part) => t(`voice.meeting.hand.${part}` as 'voice.meeting.hand.ask')).join('\n\n') });
});

it('gives the agent what was said when the meeting began as it was heard, also what the voice left out of the request', async () => {
  holdClock();
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  mocks.transcribe.mockResolvedValue('We ship on Friday.');
  mocks.read.mockImplementation(async (_, id) => mocks.keep.mock.calls.filter(([, talkId]) => talkId === id).at(-1)![2]);
  mocks.upload.mockImplementation(async (_, file: File) => [{ name: file.name }]);
  const { of } = await talking();
  // The writing of the last words comes after the voice has understood them.
  const last = { text: '' };
  await act(async () => { await of.runTool('record_meeting', {}, [{ text: 'What is the weather?', handedOn: true }, last]); });
  last.text = 'Record this meeting, mainly what is decided.';
  await passes(1_000);
  expect(JSON.parse(localStorage.getItem('quring.voice.meeting')!).said).toEqual([last.text]);
  await speaks();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-end')); });
  await passes(0);
  expect(mocks.send).toHaveBeenCalled();
  const [, text, , { spoken }] = mocks.send.mock.calls[0];
  expect(text).toBe(t('voice.meeting.hand'));
  expect(spoken).toBe(`${t('voice.meeting.hand.said')}\n- ${last.text}\n\n${t('voice.meeting.hand.ask')}`);
});

it('says that it cannot where there is no dictation model', async () => {
  const { of } = await talking();
  expect((await of.runTool('record_meeting', {})).result.error).toBeTruthy();
  expect(screen.queryByTestId('voice-meeting-end')).toBeNull();
});

/** The navigator with something of its own that the test's browser does not have. */
const withNavigator = (own: object) => {
  vi.stubGlobal('navigator', Object.assign(Object.create(navigator), own));
  onTestFinished(() => { vi.unstubAllGlobals(); });
};
const pressBegin = () => act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-begin')); });

it('writes a meeting down at a press of its button without a sound, leaves it to the person to tell the others, and has the agent ask where the minutes go', async () => {
  holdClock();
  const writeText = vi.fn(async () => undefined);
  withNavigator({ clipboard: { writeText } });
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  mocks.transcribe.mockResolvedValue('We ship on Friday.');
  mocks.read.mockImplementation(async (_, id) => mocks.keep.mock.calls.filter(([, talkId]) => talkId === id).at(-1)![2]);
  mocks.upload.mockImplementation(async (_, file: File) => [{ name: file.name }]);
  const { talk } = await talking();
  talk.tell.mockClear();
  await pressBegin();
  // What it was saying stops, and it says nothing of the meeting.
  expect(talk.leave).toHaveBeenCalledWith(true);
  expect(talk.tell).not.toHaveBeenCalled();
  expect(talk.hearOnlyHeld).toHaveBeenLastCalledWith(true);
  expect(screen.queryByTestId('voice-meeting-begin')).toBeNull();
  expect(screen.getByTestId('voice-meeting-end')).toBeTruthy();
  expect(screen.getByTestId('voice-meeting-untold').textContent).toContain(t('voice.meeting.notice.others'));
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-tell')); });
  expect(writeText).toHaveBeenCalledWith(t('voice.meeting.notice.others'));
  expect(screen.queryByTestId('voice-meeting-untold')).toBeNull();
  await speaks();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-end')); });
  await passes(0);
  expect(mocks.send).toHaveBeenCalled();
  const [, text, , { spoken }] = mocks.send.mock.calls[0];
  expect(text).toBe(t('voice.meeting.hand'));
  expect(spoken).toBe(`${t('voice.meeting.hand.where')}\n\n${t('voice.meeting.hand.ask')}`);
  expect(screen.getByTestId('voice-meeting-begin')).toBeTruthy();
});

it('greets nobody and hears nobody when the button of a meeting was pressed while the voice was still connecting', async () => {
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as never);
  const [tell, hearOnlyHeld] = [vi.fn(), vi.fn()];
  let connected!: () => void;
  mocks.open.mockImplementation((o) => new Promise((resolve) => { connected = () => { o.onState('listening'); resolve({ tell, hearOnlyHeld, close: () => o.onEnd('') }); }; }));
  await shown();
  await press();
  await pressBegin();
  expect(screen.getByTestId('voice-meeting-end')).toBeTruthy();
  await act(async () => connected());
  expect(tell).not.toHaveBeenCalled();
  expect(hearOnlyHeld).toHaveBeenLastCalledWith(true);
});

it('offers no button for a meeting without a dictation model', async () => {
  await talking();
  expect(screen.queryByTestId('voice-meeting-begin')).toBeNull();
});

it('begins no meeting by its button while another window writes one down, or over one that has stopped, and says why', async () => {
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  mocks.mic = undefined as never;
  let held: { name: string }[] = [];
  withNavigator({ locks: { query: async () => ({ held }) } });
  await talking();
  held = [{ name: 'quring.voice.meeting' }];
  await pressBegin();
  expect(mocks.alert).toHaveBeenLastCalledWith(t('voice.meeting.heldUp.elsewhere'), 'warning');
  held = [];
  localStorage.setItem('quring.voice.meeting', JSON.stringify({ about: '', began: 1, until: 1, rows: [{ at: 'c1', id: 'r1' }] }));
  await pressBegin();
  expect(mocks.alert).toHaveBeenLastCalledWith(t('voice.meeting.heldUp.stopped'), 'warning');
  // The two buttons of the one that stopped stand in its place.
  expect(screen.queryByTestId('voice-meeting-begin')).toBeNull();
  expect(screen.getByTestId('voice-meeting-finish')).toBeTruthy();
  expect(mocks.mic).toBeUndefined();
});

it('offers to go on with a meeting that a page which is gone left, and takes no microphone by itself', async () => {
  localStorage.setItem('quring.voice.meeting', JSON.stringify({ about: '', began: 1, until: 1, rows: [{ at: 'c1', id: 'r1' }] }));
  mocks.mic = undefined as never;
  await stand(null);
  expect(screen.getByTestId('voice-meeting-finish')).toBeTruthy();
  expect(mocks.mic).toBeUndefined();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-on')); });
  expect(mocks.mic).toBeDefined();
  expect(screen.getByTestId('voice-meeting-end')).toBeTruthy();
});

it('goes on with a meeting of which nothing was written down yet, in the conversation it was asked in', async () => {
  holdClock();
  mocks.transcribe.mockResolvedValue('We ship on Friday.');
  mocks.keep.mockClear();
  localStorage.setItem('quring.voice.meeting', JSON.stringify({ about: '', began: 1, until: 1, rows: [], into: 'asked-here' }));
  await stand(null);
  expect(screen.getByTestId('voice-state').textContent).toContain(t('voice.meeting.stopped'));
  expect(screen.getByTestId('voice-meeting-finish')).toBeTruthy();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-on')); });
  await speaks();
  await passes(2_000);
  expect(mocks.keep.mock.calls[0]?.[0]).toBe('asked-here');
});

it('marks the end of a stopped meeting as missing when it is ended, once, also when handing it over is tried again', async () => {
  localStorage.setItem('quring.voice.meeting', JSON.stringify({ about: '', began: 1, until: 2_000, rows: [{ at: 'c1', id: 'r1' }] }));
  // Its last words were still sent as the page went, after `until` was noted.
  mocks.read.mockImplementation(async (_, id) => (id === 'r1' ? [{ by: 'room', text: 'We ship on Friday.', at: 5_000 }] : mocks.keep.mock.calls.find(([, talkId]) => talkId === id)![2]));
  mocks.upload.mockRejectedValueOnce(new Error('offline')).mockImplementation(async (_, file: File) => [{ name: file.name }]);
  await stand(null);
  const finish = () => act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-finish')); });
  await finish();
  expect(mocks.send).not.toHaveBeenCalled();
  await finish();
  expect(mocks.keep.mock.calls.map(([id, , lines]) => [id, lines])).toEqual([['c1', [{ by: 'gap', text: t('voice.meeting.cutOff'), at: 5_000 }]]]);
  expect(mocks.send.mock.calls[0][3].spoken).toContain(t('voice.meeting.hand.gaps'));
  const read = new FileReader();
  await new Promise((resolve) => { read.onload = resolve; read.readAsText(mocks.upload.mock.calls[1][1] as File); });
  expect((read.result as string).split('\n').at(-1)).toContain(`(${t('voice.meeting.cutOff')})`);
});

it('begins no other meeting over one that has stopped, and offers that one', async () => {
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  const { of } = await talking();
  const left = JSON.stringify({ about: 'issue 7', began: 1, until: 1, rows: [{ at: 'c1', id: 'r1' }] });
  localStorage.setItem('quring.voice.meeting', left);
  await act(async () => { expect((await of.runTool('record_meeting', { about: 'issue 8' })).result.error).toBeTruthy(); });
  expect(localStorage.getItem('quring.voice.meeting')).toBe(left);
  expect(screen.getByTestId('voice-meeting-finish')).toBeTruthy();
  expect(screen.queryByTestId('voice-meeting-end')).toBeNull();
});

it('gives the voice only the words in which it may have been called', async () => {
  holdClock();
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  const { of, talk } = await talking();
  await act(async () => { await of.runTool('record_meeting', {}); });
  talk.tell.mockClear();
  mocks.transcribe.mockResolvedValueOnce('Shall we go on?').mockResolvedValueOnce(`${t('voice.meeting.calls').split(',')[0]}, what did we decide?`);
  for (let i = 0; i < 14; i++) await speaks();
  await passes(0);
  expect(talk.tell).toHaveBeenCalledTimes(1);
  expect(talk.tell.mock.calls[0][0]).toContain('what did we decide?');
});

it('is turned on by the agent\'s card with the meeting written down at once, in the conversation it was asked in', async () => {
  holdClock();
  mocks.offers.mockResolvedValue({ voice: true, dictationMaxSeconds: Infinity });
  mocks.transcribe.mockResolvedValue('We ship on Friday.');
  vi.stubGlobal('navigator', Object.assign(Object.create(navigator), { permissions: { query: async () => ({ state: 'granted' }) } }));
  onTestFinished(() => { vi.unstubAllGlobals(); });
  const tell = vi.fn();
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell, hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await stand(null);
  expect(await voiceStands({ meeting: true })).toEqual({ voice: 'off', recording: false });

  pressedForVoice('c1', Promise.resolve(true));
  let told: unknown;
  await act(async () => { told = await openPressed('asked-here', { card: 'c1', meeting: true, about: 'issue 12' }); });
  expect(told).toEqual({ voice: 'on', recording: true });
  expect(screen.getByTestId('voice-meeting-end')).toBeTruthy();
  expect(JSON.parse(localStorage.getItem('quring.voice.meeting')!)).toMatchObject({ about: 'issue 12', into: 'asked-here' });
  // The room hears that it is written down.
  expect(tell.mock.calls.at(-1)![0]).toContain(t('voice.meeting.notice'));
  expect(await voiceStands({ meeting: true })).toMatchObject({ already: true });
  mocks.read.mockImplementation(async (_, id) => mocks.keep.mock.calls.filter(([, talkId]) => talkId === id).at(-1)![2]);
  mocks.upload.mockImplementation(async (_, file: File) => [{ name: file.name }]);
  await speaks();
  await act(async () => { fireEvent.click(screen.getByTestId('voice-meeting-end')); });
  await passes(0);
  expect(mocks.send).toHaveBeenCalled();
  expect(mocks.send.mock.calls[0].slice(0, 2)).toEqual(['asked-here', expect.stringContaining('issue 12')]);
});

it('tells the card why the voice did not start', async () => {
  vi.stubGlobal('navigator', Object.assign(Object.create(navigator), { permissions: { query: async () => ({ state: 'granted' }) } }));
  onTestFinished(() => { vi.unstubAllGlobals(); });
  mocks.open.mockRejectedValue(new DOMException('', 'NotAllowedError'));
  await stand(null);
  expect(await voiceStands({ meeting: true })).toMatchObject({ reason: 'no-dictation' });
  pressedForVoice('c1', Promise.resolve(true));
  let told: unknown;
  await act(async () => { told = await openPressed('chat', { card: 'c1', meeting: false }); });
  expect(told).toEqual({ voice: 'off', recording: false, reason: 'denied' });
});

it('stands in the head row while the desktop app draws above the page, and asks for the bottom only while the panel is there', async () => {
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell: vi.fn(), hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  const root = screen.getByTestId('voice').parentElement!;
  expect(root.style.top).toBe('');
  const area = document.body.appendChild(document.createElement('div'));
  let leaves!: () => void;
  act(() => { leaves = nativeViewStands(area); });
  expect(root.style.top).toBe('3px');
  expect(neededStrip()).toBe(0);
  await press();
  expect(neededStrip()).toBeGreaterThan(0);
  await end();
  expect(neededStrip()).toBe(0);
  act(() => leaves());
  expect(root.style.top).toBe('');
  area.remove();
});

it.each([[true], [false]])('goes on by itself on the page it had loaded anew, with its microphone as it was: open %s', async (isOpen) => {
  onTestFinished(() => { over.handed = undefined; resetSessionNews(); });
  const lines = [{ by: 'person', text: '새로고침해 줘', at: 1 }];
  over.handed = { isOn: true, isOpen, own: 'own-1', lines, work: null };
  const tell = vi.fn();
  mocks.open.mockImplementation(async (o) => { o.onState('listening'); return { tell, hearOnlyHeld: vi.fn(), close: () => o.onEnd('') }; });
  await shown();
  // Whose conversation its words go to is not known yet.
  expect(mocks.open).not.toHaveBeenCalled();
  setPersonalPrefs({ settings: {}, applied: {} } as unknown as Parameters<typeof setPersonalPrefs>[0]);
  await act(async () => { setSessionNews({ defaultChatId: null, defaultChatUnread: false, workUnread: false }); });
  expect(mocks.open.mock.calls[0][0].onlyHeld).toBe(!isOpen);
  expect(screen.getByRole('status').textContent).toBe(t(isOpen ? 'voice.listening' : 'voice.closed'));
  expect(tell).toHaveBeenCalledOnce();
  expect(tell.mock.calls[0][0]).toContain('loaded anew');
  expect(over.give!(true)).toEqual({ isOn: true, isOpen, own: 'own-1', lines, work: null });
  expect(over.give!(false)).toBeUndefined();
  await end();
  expect(mocks.open).toHaveBeenCalledOnce();
});
