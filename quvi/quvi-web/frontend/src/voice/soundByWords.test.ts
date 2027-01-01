// invariant - words change the voice's sound on this computer and nothing else, never to a guess, and no device's name leaves the browser with
// what is typed.
// Rule: QAP-C30
import { beforeEach, expect, it, vi } from 'vitest';
import { act } from '../screen/hands';
import { workScreen } from '../screen/work';
import { chooseSound, soundChoice } from './devices';

const device = (kind: string, deviceId: string, label: string) => ({ kind, deviceId, label, groupId: label });
beforeEach(() => {
  vi.stubGlobal('AudioContext', class { setSinkId() { return Promise.resolve(); } });
  Object.defineProperty(navigator, 'mediaDevices', { configurable: true, value: {
    enumerateDevices: async () => [
      device('audiooutput', 'default', 'Default - Speakers (Realtek)'), device('audiooutput', 's1', 'Speakers (Realtek)'), device('audiooutput', 's2', "Someone's AirPods"),
      device('audioinput', 'm1', 'Microphone Array'), device('audioinput', 'm2', "Someone's AirPods"), device('audioinput', 'm3', 'USB Headset'),
    ],
  } });
  chooseSound({ mic: '', speaker: '', volume: 60 });
});
const sound = (ref: string, value = '') => act({ action: 'sound', ref, value });

it('turns the voice up and down, off and on, within what there is', async () => {
  expect(await sound('volume', 'up')).toMatchObject({ ok: true, sound: { volume: 80 } });
  await sound('volume', 'up');
  expect(await sound('volume', 'up')).toMatchObject({ sound: { volume: 100 } });
  expect(await sound('volume', 'off')).toMatchObject({ sound: { volume: 0 } });
  expect(await sound('volume', 'on')).toMatchObject({ sound: { volume: 50 } });
  expect(await sound('volume', '35')).toMatchObject({ sound: { volume: 35 } });
  expect(await sound('volume', 'loud')).toMatchObject({ ok: false, reason: 'bad-value' });
  expect(soundChoice().volume).toBe(35);
});

it('takes the one device that fits what it was called, asks among several, and changes nothing for none', async () => {
  expect(await sound('speaker', '이어폰')).toMatchObject({ ok: true, sound: { device: 'picked', name: "Someone's AirPods" } });
  expect(soundChoice().speaker).toBe('s2');
  expect(await sound('microphone', '헤드셋')).toMatchObject({ ok: false, reason: 'several-devices', names: ["Someone's AirPods", 'USB Headset'] });
  expect(await sound('speaker', 'HDMI')).toMatchObject({ ok: false, reason: 'no-device' });
  expect(soundChoice()).toMatchObject({ mic: '', speaker: 's2' });
  expect(await sound('speaker', 'default')).toMatchObject({ sound: { device: 'usual', name: expect.stringContaining('Realtek') } });
});

it('tells what is typed for no name of a device', async () => {
  const did = await workScreen({ action: 'sound', ref: 'speaker', value: '이어폰' });
  expect(did.did).toEqual({ ok: true, sound: { device: 'picked' } });
  expect(JSON.stringify([did, await workScreen({ action: 'sound', ref: 'microphone', value: '헤드셋' })])).not.toContain('AirPods');
});
