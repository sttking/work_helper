import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { offerVoice, openPressed, pressedForVoice, voiceStands, type VoiceHere } from './asked';

// invariant — the microphone is opened for the agent's card only on the page where that card was pressed, once, and only when the server
// took the press in time; what is on already is not opened again, and why it did not start is told.
// Rule: QAP-C34

const step = (more: object = {}) => ({ action: 'voice', card: 'c1', meeting: true, about: 'minutes to issue 12', ...more });
let voice: { [K in keyof VoiceHere]: ReturnType<typeof vi.fn> };
let microphone: ReturnType<typeof vi.fn>;
let permission: string;
let gone: () => void;
const on = () => voice.stands.mockReturnValue({ voice: 'on', recording: true });

beforeEach(() => {
  vi.useFakeTimers();
  permission = 'granted';
  microphone = vi.fn(async () => ({ getTracks: () => [{ stop: vi.fn() }] }));
  vi.stubGlobal('navigator', { permissions: { query: async () => ({ state: permission }) }, mediaDevices: { getUserMedia: microphone } });
  voice = { stands: vi.fn(() => ({ voice: 'off', recording: false })), hinders: vi.fn(async () => null), start: vi.fn(async () => { on(); return null; }) };
  gone = offerVoice(voice as unknown as VoiceHere);
});
afterEach(() => { gone(); vi.useRealTimers(); vi.unstubAllGlobals(); });

it('opens what the pressed card asked for, in its conversation, and no second time', async () => {
  pressedForVoice('c1', Promise.resolve(true));
  expect(await openPressed('chat', step())).toEqual({ voice: 'on', recording: true });
  expect(voice.start).toHaveBeenCalledWith({ meeting: true, about: 'minutes to issue 12', conversation: 'chat' });
  expect(await openPressed('chat', step())).toBeNull();
  expect(voice.start).toHaveBeenCalledOnce();
});

it('keeps silent on a page where that card was not pressed, or was loaded anew since', async () => {
  pressedForVoice('another', Promise.resolve(true));
  expect(await openPressed('chat', step())).toBeNull();
  expect(voice.start).not.toHaveBeenCalled();
  expect(microphone).not.toHaveBeenCalled();
});

it('opens nothing for a press the server did not take: answered elsewhere, or past its time', async () => {
  pressedForVoice('c1', Promise.resolve(false));
  expect(await openPressed('chat', step())).toBeNull();
  expect(voice.start).not.toHaveBeenCalled();
});

it('opens nothing long after the press', async () => {
  pressedForVoice('c1', Promise.resolve(true));
  await vi.advanceTimersByTimeAsync(16_000);
  expect(await openPressed('chat', step())).toMatchObject({ reason: 'late', recording: false });
  expect(voice.start).not.toHaveBeenCalled();
});

it('tells that the microphone was refused, and lets one go that is given too late', async () => {
  permission = 'prompt';
  microphone.mockRejectedValueOnce(new DOMException('', 'NotAllowedError'));
  pressedForVoice('c1', Promise.resolve(true));
  expect(await openPressed('chat', step())).toMatchObject({ reason: 'denied' });

  const stop = vi.fn();
  let give!: (stream: unknown) => void;
  microphone.mockReturnValueOnce(new Promise((resolve) => { give = resolve; }));
  pressedForVoice('c2', Promise.resolve(true));
  const told = openPressed('chat', step({ card: 'c2' }));
  await vi.advanceTimersByTimeAsync(80_000);
  expect(await told).toMatchObject({ reason: 'late' });
  give({ getTracks: () => [{ stop }] });
  await vi.advanceTimersByTimeAsync(0);
  expect(stop).toHaveBeenCalledOnce();
  expect(voice.start).not.toHaveBeenCalled();
});

it('tells before any card what is on already and what stands in the way', async () => {
  expect(await voiceStands({ meeting: true })).toEqual({ voice: 'off', recording: false });
  permission = 'denied';
  expect(await voiceStands({ meeting: false })).toMatchObject({ reason: 'denied' });
  voice.hinders.mockResolvedValue('stopped');
  expect(await voiceStands({ meeting: true })).toMatchObject({ reason: 'stopped' });
  on();
  expect(await voiceStands({ meeting: true })).toEqual({ voice: 'on', recording: true, already: true });
  gone();
  expect(await voiceStands({ meeting: true })).toMatchObject({ reason: 'not-offered' });
  expect(voice.start).not.toHaveBeenCalled();
});

it('does not open a second one when it was turned on between the card and the press', async () => {
  on();
  pressedForVoice('c1', Promise.resolve(true));
  expect(await openPressed('chat', step())).toMatchObject({ already: true });
  expect(voice.start).not.toHaveBeenCalled();
});
