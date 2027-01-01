// invariant — the sound that tries the speaker comes out of the one the voice uses: the one picked while it is there, else the default one.
// Rule: QAP-C30
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { chooseSound } from './devices';
import { Samples } from './samples';

let there: string[];
let sinks: string[];
let plugged: Set<() => void>;
let samples: Samples;

beforeEach(() => {
  [there, sinks, plugged] = [['box', 'phones'], [], new Set()];
  const param = { value: 0, setValueAtTime: vi.fn(), linearRampToValueAtTime: vi.fn() };
  const node = () => ({ gain: param, frequency: param, connect: (to: unknown) => to, start: vi.fn(), stop: vi.fn() });
  vi.stubGlobal('AudioContext', class {
    currentTime = 0;
    createGain = node;
    createOscillator = node;
    resume = async () => undefined;
    close = async () => undefined;
    setSinkId = async (id: string) => {
      if (id !== '' && !there.includes(id)) throw new DOMException('', 'NotFoundError');
      sinks.push(id);
    };
  });
  vi.stubGlobal('navigator', { ...navigator, mediaDevices: {
    enumerateDevices: async () => there.map((id) => ({ kind: 'audiooutput', deviceId: id, label: id, groupId: id })),
    addEventListener: (_: string, l: () => void) => { plugged.add(l); },
    removeEventListener: (_: string, l: () => void) => { plugged.delete(l); },
  } });
  chooseSound({ speaker: 'phones' });
  samples = new Samples(vi.fn());
});
afterEach(() => {
  samples.close();
  chooseSound({ speaker: '' });
  vi.unstubAllGlobals();
});

const plug = (devices: string[]) => {
  there = devices;
  plugged.forEach((l) => l());
};

it('goes to the default speaker when the one picked is pulled out, and back when it is there again', async () => {
  await samples.chime();
  expect(sinks).toEqual(['phones']);
  plug(['box']);
  await samples.chime();
  expect(sinks).toEqual(['phones', '']);
  plug(['box', 'phones']);
  await samples.chime();
  expect(sinks).toEqual(['phones', '', 'phones']);
});

it('takes the speaker picked once it is there, when it was not at the first try', async () => {
  there = ['box'];
  await samples.chime();
  expect(sinks).toEqual([]);
  plug(['box', 'phones']);
  await samples.chime();
  expect(sinks).toEqual(['phones']);
});

it('follows no device any more once it is closed', async () => {
  await samples.chime();
  samples.close();
  expect(plugged.size).toBe(0);
});
