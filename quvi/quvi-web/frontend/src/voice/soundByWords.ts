import { canPickSpeaker, chooseSound, clampVolume, listDevices, soundChoice, soundInUse, type Device } from './devices';

// The voice's volume, speaker and microphone, read and changed by words, whether they are said or typed. The microphone is never opened by
// it: that is the person's press. A device's name may hold a person's name, so who asks from outside this browser is told none.

export const SOUND_PARTS = ['volume', 'speaker', 'microphone'] as const;
type Part = (typeof SOUND_PARTS)[number];

export interface SoundTold {
  volume?: number;
  /** The computer's own choice, or one the person picked. */
  device?: 'usual' | 'picked' | 'gone';
  /** For the voice alone. */
  name?: string;
}
export type SoundDid = { ok: true; sound: SoundTold }
  | { ok: false; reason: 'bad-value' | 'no-device' | 'several-devices' | 'no-choice'; error: string; /** For the voice alone. */ names?: string[] };

const STEP = 20;
/** So loud again when it was silent. */
const AUDIBLE = 50;
/** Until the sound goes through the device that was picked, or is known not to. */
const TAKEN_MS = 400;

const plain = (text: string) => text.normalize('NFC').toLowerCase().replace(/[\s_-]+/g, '');
// No Hangul stands in code (UX-I18), so the Korean words are escaped. In the order they come: 이어폰, 헤드폰, 헤드셋, 에어팟, 버즈; 내장, 노트북, 배열;
// 모니터, 티브이; 기본, 기본장치, 컴퓨터기본.
/** What people call a kind of device, and how its name shows it. */
const KINDS: { called: RegExp; named: RegExp }[] = [
  { called: /\uC774\uC5B4\uD3F0|\uD5E4\uB4DC\uD3F0|\uD5E4\uB4DC\uC14B|\uC5D0\uC5B4\uD31F|\uBC84\uC988|earphone|earbud|headphone|headset|airpod/, named: /\uC774\uC5B4\uD3F0|\uD5E4\uB4DC\uD3F0|\uD5E4\uB4DC\uC14B|\uC5D0\uC5B4\uD31F|\uBC84\uC988|earphone|earbud|headphone|headset|airpod|buds|handsfree/ },
  { called: /\uB0B4\uC7A5|\uB178\uD2B8\uBD81|builtin|internal|laptop/, named: /\uB0B4\uC7A5|builtin|internal|realtek|\uBC30\uC5F4|array|macbook/ },
  { called: /\uBAA8\uB2C8\uD130|\uD2F0\uBE0C\uC774|tv|monitor|hdmi|display/, named: /hdmi|display|monitor|nvidia|tv/ },
];
const USUAL = /^(default|usual|\uAE30\uBCF8|\uAE30\uBCF8\uC7A5\uCE58|\uCEF4\uD4E8\uD130\uAE30\uBCF8)$/;

export const isSoundPart = (part: string): part is Part => (SOUND_PARTS as readonly string[]).includes(part);

export async function soundByWords(part: Part, value: string): Promise<SoundDid> {
  if (part === 'volume') return volume(value.trim());
  const side = part === 'speaker' ? 'speaker' : 'mic';
  const wanted = plain(value);
  if (wanted) {
    if (part === 'speaker' && !canPickSpeaker()) return { ok: false, reason: 'no-choice', error: 'This browser lets no page pick the speaker. The sound comes out where the device sends it.' };
    if (USUAL.test(wanted)) chooseSound({ [side]: '' });
    else {
      const found = fitting(await devicesOf(side), wanted);
      if (found.length !== 1) {
        return found.length ? { ok: false, reason: 'several-devices', error: 'Several fit. Ask which one they mean.', names: found.map((d) => d.name) }
          : { ok: false, reason: 'no-device', error: 'No device here is called so. Nothing was changed.', names: (await devicesOf(side)).map((d) => d.name).filter(Boolean) };
      }
      chooseSound({ [side]: found[0].id });
    }
    await new Promise((resolve) => { setTimeout(resolve, TAKEN_MS); });
  }
  const picked = soundChoice()[side];
  const lost = soundInUse().lost[side] || (picked !== '' && !(await devicesOf(side)).some((d) => d.id === picked));
  const name = await nameNow(side, lost ? '' : picked);
  return { ok: true, sound: { device: lost ? 'gone' : picked ? 'picked' : 'usual', ...(name ? { name } : {}) } };
}

function volume(value: string): SoundDid {
  const now = soundChoice().volume;
  const to = value === '' ? now : value === 'up' ? now + STEP : value === 'down' ? now - STEP : value === 'off' ? 0 : value === 'on' ? now || AUDIBLE
    : /^\d{1,3}%?$/.test(value) ? parseInt(value, 10) : null;
  if (to === null) return { ok: false, reason: 'bad-value', error: 'The volume is up, down, off, on or a number from 0 to 100.' };
  if (clampVolume(to) !== now) chooseSound({ volume: clampVolume(to) });
  return { ok: true, sound: { volume: soundChoice().volume } };
}

function fitting(devices: Device[], wanted: string): Device[] {
  const named = devices.filter((d) => d.name && plain(d.name).includes(wanted));
  if (named.length > 0) return named;
  const kind = KINDS.find(({ called }) => called.test(wanted));
  return kind ? devices.filter((d) => kind.named.test(plain(d.name))) : [];
}

async function devicesOf(side: 'mic' | 'speaker'): Promise<Device[]> {
  const found = await listDevices().catch(() => null);
  return (side === 'mic' ? found?.mics : found?.speakers) ?? [];
}

async function nameNow(side: 'mic' | 'speaker', id: string): Promise<string> {
  if (side === 'mic' && soundInUse().mic) return soundInUse().mic;
  const all = await navigator.mediaDevices?.enumerateDevices().catch(() => []) ?? [];
  return all.find((d) => d.kind === (side === 'mic' ? 'audioinput' : 'audiooutput') && d.deviceId === (id || 'default'))?.label ?? '';
}
