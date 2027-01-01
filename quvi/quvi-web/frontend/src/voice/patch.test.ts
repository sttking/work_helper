// Purpose: invariant — the talk goes on while the microphone or the speaker is changed or pulled out, a closed microphone stays closed on
// another device, and a device that is gone is replaced by the default one, said once. A microphone closed for long is given back, and
// only opening it takes it again.
// Rule: QAP-C21
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

type Track = MediaStreamTrack & { of: string };
const track = (of: string) => ({ of, label: of, kind: 'audio', enabled: true, readyState: 'live', stop(this: { readyState: string }) { this.readyState = 'ended'; } }) as unknown as Track;
let there: { kind: string; deviceId: string; label: string; groupId: string }[];
let given: Track[];
let sinks: string[];
let plugged: () => void;
let refuses: string;
/** What the browser waits for before it gives the microphone. */
let asks: Promise<void> | undefined;
let inMeeting: boolean;
const sources: { of: string; connected: boolean }[] = [];

const context = {
  setSinkId: async (id: string) => { if (id !== '' && id === refuses) throw new DOMException('', 'NotAllowedError'); sinks.push(id); },
  createMediaStreamSource: (s: { getAudioTracks: () => Track[] }) => {
    const source = { of: s.getAudioTracks()[0].of, connected: false, connect() { this.connected = true; }, disconnect() { this.connected = false; } };
    sources.push(source);
    return source;
  },
} as unknown as AudioContext;
const heard = () => sources.filter((s) => s.connected).map((s) => s.of);
const device = (kind: string, deviceId: string, groupId = deviceId) => ({ kind, deviceId, groupId, label: deviceId });

const events = { onDeaf: vi.fn(), onLost: vi.fn(), onChanged: vi.fn(), onSwitching: vi.fn(), onTaking: vi.fn(), onRefused: vi.fn(), keepsMic: () => inMeeting };
let devices: typeof import('./devices');
let patch: import('./patch').Patch;
const settled = () => vi.waitFor(() => undefined).then(() => new Promise((r) => { setTimeout(r, 5); }));

beforeEach(async () => {
  vi.resetModules();
  vi.clearAllMocks();
  localStorage.clear();
  [there, given, sinks, refuses] = [[device('audioinput', 'default', 'desk'), device('audioinput', 'desk'), device('audioinput', 'headset'), device('audiooutput', 'default', 'box'), device('audiooutput', 'box'), device('audiooutput', 'phones')], [], [], ''];
  sources.length = 0;
  [asks, inMeeting] = [undefined, false];
  vi.stubGlobal('navigator', { ...navigator, mediaDevices: {
    enumerateDevices: async () => there,
    getUserMedia: async ({ audio }: { audio: { deviceId?: { exact: string } } }) => {
      await asks;
      const want = audio.deviceId?.exact;
      if (want && !there.some((d) => d.deviceId === want)) throw new DOMException('', 'OverconstrainedError');
      const t = track(want ?? there.find((d) => d.kind === 'audioinput' && d.deviceId === 'default')!.groupId);
      given.push(t);
      return { getTracks: () => [t], getAudioTracks: () => [t] };
    },
    addEventListener: (_: string, l: () => void) => { plugged = l; },
    removeEventListener: () => { plugged = () => undefined; },
  } });
  devices = await import('./devices');
  patch = await (await import('./patch')).Patch.open(context, events);
  await patch.into({} as AudioNode);
});
afterEach(() => { patch.close(); vi.unstubAllGlobals(); vi.useRealTimers(); });

it('goes over to the microphone picked, closed when the other one was, and lets the other go', async () => {
  expect(heard()).toEqual(['desk']);
  patch.mute(true);
  devices.chooseSound({ mic: 'headset' });
  await settled();
  expect(heard()).toEqual(['headset']);
  expect(given.map((t) => [t.of, t.readyState, t.enabled])).toEqual([['desk', 'ended', false], ['headset', 'live', false]]);
  expect(devices.soundInUse().mic).toBe('headset');
  expect(events.onLost).not.toHaveBeenCalled();
});

it('takes the default one when the device picked is pulled out, says so once, and takes it back when it is there again', async () => {
  devices.chooseSound({ mic: 'headset', speaker: 'phones' });
  await settled();
  expect(sinks).toEqual(['phones']);
  const all = there;
  there = there.filter((d) => d.deviceId !== 'headset' && d.deviceId !== 'phones');
  plugged();
  plugged();
  await settled();
  expect(heard()).toEqual(['desk']);
  expect(sinks).toEqual(['phones', '']);
  expect(events.onLost.mock.calls).toEqual([['speaker'], ['mic']]);
  expect(devices.soundInUse().lost).toEqual({ mic: true, speaker: true });
  there = all;
  plugged();
  await settled();
  expect(heard()).toEqual(['headset']);
  expect(sinks).toEqual(['phones', '', 'phones']);
  expect(devices.soundInUse().lost).toEqual({ mic: false, speaker: false });
});

it('follows the default of the computer while nothing is picked, and leaves the devices alone when another one comes', async () => {
  there = [...there, device('audioinput', 'camera')];
  plugged();
  await settled();
  expect(given).toHaveLength(1);
  there = there.map((d) => (d.kind === 'audioinput' && d.deviceId === 'default' ? { ...d, groupId: 'headset' } : d));
  plugged();
  await settled();
  expect(heard()).toEqual(['headset']);
  expect(events.onLost).not.toHaveBeenCalled();
});

it('goes on with the default speaker when the browser refuses the one picked', async () => {
  refuses = 'phones';
  devices.chooseSound({ speaker: 'phones' });
  await settled();
  expect(sinks).toEqual(['']);
  expect(events.onLost.mock.calls).toEqual([['speaker']]);
  expect(events.onSwitching.mock.calls).toEqual([[true], [false]]);
});

it('keeps what was picked on this computer, and no name', () => {
  devices.chooseSound({ mic: 'headset', volume: 35 });
  expect(JSON.parse(localStorage.getItem('quring.voice.sound')!)).toEqual({ mic: 'headset', speaker: '', volume: 35 });
});

const MINUTE = 60_000;
const live = () => given.filter((t) => t.readyState === 'live').map((t) => [t.of, t.enabled]);
const passes = (ms: number) => vi.advanceTimersByTimeAsync(ms);
async function closedLong() {
  vi.useFakeTimers();
  patch.mute(true);
  await passes(10 * MINUTE);
}

it('gives the microphone back once it was closed for ten minutes without a break, and never while it is open', async () => {
  vi.useFakeTimers();
  await passes(30 * MINUTE);
  patch.mute(true);
  await passes(9 * MINUTE);
  patch.mute(false);
  patch.mute(true);
  await passes(9 * MINUTE);
  // Closed once more while it is closed, its time goes on.
  patch.mute(true);
  expect(live()).toEqual([['desk', false]]);
  await passes(MINUTE);
  expect(live()).toEqual([]);
  expect(heard()).toEqual([]);
  expect(devices.soundInUse().mic).toBe('');
});

it('takes it again when it is opened, says so meanwhile, and hears', async () => {
  await closedLong();
  expect(events.onTaking).not.toHaveBeenCalled();
  patch.mute(false);
  expect(events.onTaking.mock.calls).toEqual([[true]]);
  await passes(0);
  expect(events.onTaking.mock.calls).toEqual([[true], [false]]);
  expect(live()).toEqual([['desk', true]]);
  expect(heard()).toEqual(['desk']);
  expect(events.onChanged).not.toHaveBeenCalled();
  expect(events.onRefused).not.toHaveBeenCalled();
});

it('is not taken by a change of device while it is given back, and is the one meant by then when it is opened', async () => {
  await closedLong();
  there = there.map((d) => (d.kind === 'audioinput' && d.deviceId === 'default' ? { ...d, groupId: 'headset' } : d));
  plugged();
  devices.chooseSound({ volume: 50 });
  await passes(0);
  expect(given).toHaveLength(1);
  patch.mute(false);
  await passes(0);
  expect(live()).toEqual([['headset', true]]);
  expect(given).toHaveLength(2);
  expect(events.onChanged.mock.calls).toEqual([['mic']]);
  plugged();
  await passes(0);
  expect(given).toHaveLength(2);
});

it('does not take the speaker for gone while the browser names no device to a page without the microphone', async () => {
  devices.chooseSound({ speaker: 'phones' });
  await settled();
  await closedLong();
  const all = there;
  there = [];
  plugged();
  await passes(0);
  expect(sinks).toEqual(['phones']);
  expect(events.onLost).not.toHaveBeenCalled();
  there = all;
});

it('stays closed when it is closed again while it is taken, and its time begins anew', async () => {
  await closedLong();
  let gives!: () => void;
  asks = new Promise((resolve) => { gives = resolve; });
  patch.mute(false);
  patch.mute(true);
  patch.mute(false);
  patch.mute(true);
  await passes(MINUTE);
  gives();
  await passes(0);
  expect(given).toHaveLength(2);
  expect(live()).toEqual([['desk', false]]);
  await passes(9 * MINUTE);
  expect(live()).toHaveLength(1);
  await passes(MINUTE);
  expect(live()).toEqual([]);
});

it('says that it was not given, and tries again when it is opened once more', async () => {
  await closedLong();
  asks = Promise.reject(new DOMException('', 'NotAllowedError'));
  asks.catch(() => undefined);
  patch.mute(false);
  await passes(0);
  expect(events.onRefused).toHaveBeenCalledOnce();
  expect(events.onTaking.mock.calls).toEqual([[true], [false]]);
  expect(live()).toEqual([]);
  asks = undefined;
  patch.mute(true);
  patch.mute(false);
  await passes(0);
  expect(live()).toEqual([['desk', true]]);
});

it('lets go of a microphone that is given after the voice was ended', async () => {
  await closedLong();
  let gives!: () => void;
  asks = new Promise((resolve) => { gives = resolve; });
  patch.mute(false);
  await passes(0);
  patch.close();
  gives();
  await passes(0);
  expect(given).toHaveLength(2);
  expect(live()).toEqual([]);
});

it('keeps the microphone through a meeting, and gives it back after that', async () => {
  inMeeting = true;
  await closedLong();
  await passes(30 * MINUTE);
  expect(live()).toEqual([['desk', false]]);
  inMeeting = false;
  await passes(10 * MINUTE);
  expect(live()).toEqual([]);
});
