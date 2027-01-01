// invariant — the voice is called by the chosen key only: pressed on this page, or told by an app's frame the person is pressing in.
// While another key is being chosen, a press calls nothing. A Mac has a default of its own. Rule: QAP-C21, QAP-C26
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { getPersonalPrefs, setPersonalPrefs } from '../personal/prefs';
import { pressedInApp, watchKey } from './key';
import { Press } from './press';
import { VoiceKeyChoice } from './VoiceKeyChoice';

const KEY = 'Ctrl+Shift+Space';
const press = { code: 'Space', key: ' ', ctrlKey: true, shiftKey: true };
const taps = vi.fn();
const lets = vi.fn();
let stop = () => {};
beforeEach(() => {
  taps.mockReset();
  lets.mockReset();
  stop = watchKey(KEY, new Press({ tap: taps, hold: () => {}, letGo: lets }), false);
});
afterEach(() => {
  stop();
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});
const tap = (with_: object) => {
  fireEvent.keyDown(document.body, with_);
  fireEvent.keyUp(document.body, with_);
};

test('boundary: only the chosen key calls the voice, once a press', () => {
  tap({ ...press, shiftKey: false });
  tap({ ...press, altKey: true });
  expect(taps).not.toHaveBeenCalled();
  fireEvent.keyDown(document.body, press);
  fireEvent.keyDown(document.body, { ...press, repeat: true });
  fireEvent.keyUp(document.body, press);
  expect(taps).toHaveBeenCalledTimes(1);
});

test('invariant: an app calls the voice only while the person is pressing in it', () => {
  vi.stubGlobal('navigator', { userActivation: { isActive: false } });
  pressedInApp(true);
  pressedInApp(false);
  expect(taps).not.toHaveBeenCalled();
  vi.stubGlobal('navigator', { userActivation: { isActive: true } });
  pressedInApp(true);
  pressedInApp(false);
  expect(taps).toHaveBeenCalledTimes(1);
});

test('invariant: a hold begun in an app ends where the key goes up, or when the person goes to another window', () => {
  vi.useFakeTimers();
  vi.stubGlobal('navigator', { userActivation: { isActive: true } });
  const focus = vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  const hold = () => { pressedInApp(true); vi.advanceTimersByTime(400); };
  // The caret moved into this page while the key was held.
  hold();
  pressedInApp(false, true);
  expect(lets).not.toHaveBeenCalled();
  expect(fireEvent.keyUp(document.body, { code: 'Space' })).toBe(false);
  expect(lets).toHaveBeenCalledTimes(1);

  hold();
  pressedInApp(false, true);
  fireEvent.blur(window);
  expect(lets).toHaveBeenCalledTimes(2);

  focus.mockReturnValue(false);
  hold();
  pressedInApp(false, true);
  expect(lets).toHaveBeenCalledTimes(3);
  // Gone before it was a hold: it was no tap either.
  pressedInApp(true);
  pressedInApp(false, true);
  expect(taps).not.toHaveBeenCalled();
  focus.mockRestore();
  vi.useRealTimers();
});

test('invariant: a Mac has its own default, and a key somebody chose, or off, holds there as anywhere', () => {
  const at = (platform: string, chosen: string | undefined, applied: string) => {
    vi.spyOn(navigator, 'platform', 'get').mockReturnValue(platform);
    setPersonalPrefs({ settings: chosen === undefined ? {} : { voiceKey: chosen }, applied: { voiceKey: applied } } as never);
    return getPersonalPrefs().voiceKey;
  };
  expect(at('MacIntel', undefined, KEY)).toBe('Ctrl+Shift+X');
  for (const pc of ['Win32', 'Linux x86_64']) expect(at(pc, undefined, KEY)).toBe(KEY);
  // The person's choice, then the deployment's.
  for (const own of [KEY, 'Meta+E', 'off']) expect(at('MacIntel', own, own)).toBe(own);
  for (const given of ['F9', 'off']) expect(at('MacIntel', undefined, given)).toBe(given);
});

test('invariant: the press that chooses a key is taken as the choice and calls nothing', () => {
  const picked = vi.fn();
  render(<VoiceKeyChoice value={KEY} onPick={picked} />);
  fireEvent.click(screen.getByTestId('voice-key'));
  tap({ code: 'KeyV', key: 'v' });
  tap({ code: 'F6', key: 'F6' });
  tap({ code: 'KeyA', key: 'A', shiftKey: true });
  tap({ code: 'Enter', key: 'Enter', ctrlKey: true });
  tap({ code: 'ControlLeft', key: 'Control', ctrlKey: true });
  expect(picked).not.toHaveBeenCalled();
  act(() => tap(press));
  expect(picked).toHaveBeenCalledExactlyOnceWith(KEY);
  expect(taps).not.toHaveBeenCalled();
  tap(press);
  expect(taps).toHaveBeenCalledTimes(1);
});

test('boundary: Esc leaves the key as it was', () => {
  const picked = vi.fn();
  render(<VoiceKeyChoice value={KEY} onPick={picked} />);
  fireEvent.click(screen.getByTestId('voice-key'));
  tap({ code: 'Escape', key: 'Escape' });
  tap({ code: 'KeyV', key: 'v', altKey: true });
  expect(picked).not.toHaveBeenCalled();
});
