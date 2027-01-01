import { useSyncExternalStore } from 'react';

// Which microphone and speaker the voice uses on this computer, and how loud it is. It is kept in this browser alone: another computer has
// other devices. A device's name may hold a person's name, so names are read from the browser each time and are never kept or sent.

export interface SoundChoice {
  /** The browser's id of the device; '' for the one the computer uses by default. */
  mic: string;
  speaker: string;
  /** 0 to 100. */
  volume: number;
}

export type Side = 'mic' | 'speaker';

/** What is in use now. */
export interface SoundInUse {
  /** The microphone's name; '' while none is open. */
  mic: string;
  /** Picked, but not there or not given: the default one is used instead. */
  lost: Record<Side, boolean>;
}

export interface Device { id: string; name: string }

const KEPT = 'quring.voice.sound';
const DEFAULTS: SoundChoice = { mic: '', speaker: '', volume: 100 };
const NOT_IN_USE: SoundInUse = { mic: '', lost: { mic: false, speaker: false } };

const listeners = new Set<() => void>();
let choice: SoundChoice | null = null;
let inUse = NOT_IN_USE;

export const clampVolume = (volume: number) => Math.max(0, Math.min(100, Math.round(volume)));

function kept(): SoundChoice {
  try {
    const { mic, speaker, volume } = JSON.parse(localStorage.getItem(KEPT) ?? '{}') as Partial<Record<keyof SoundChoice, unknown>>;
    return {
      mic: typeof mic === 'string' ? mic : '', speaker: typeof speaker === 'string' ? speaker : '',
      volume: typeof volume === 'number' && Number.isFinite(volume) ? clampVolume(volume) : DEFAULTS.volume,
    };
  } catch {
    return DEFAULTS;
  }
}

export const soundChoice = (): SoundChoice => (choice ??= kept());

export function chooseSound(change: Partial<SoundChoice>): void {
  choice = { ...soundChoice(), ...change };
  try {
    localStorage.setItem(KEPT, JSON.stringify(choice));
  } catch { /* It holds until the page is closed. */ }
  listeners.forEach((l) => l());
}

export function onSound(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

// Another tab of this browser is on the same computer.
window.addEventListener('storage', (e) => {
  if (e.key !== KEPT) return;
  choice = null;
  listeners.forEach((l) => l());
});

export const soundInUse = (): SoundInUse => inUse;

/** null: the voice was ended. */
export function tellInUse(now: Partial<SoundInUse> | null): void {
  inUse = now === null ? NOT_IN_USE : { ...inUse, ...now };
  listeners.forEach((l) => l());
}

export const useSoundChoice = () => useSyncExternalStore(onSound, soundChoice);
export const useSoundInUse = () => useSyncExternalStore(onSound, soundInUse);

/** Loudness is heard by ratios: half the scale is to sound about half as loud, not nearly the same. */
export const gainOf = (volume: number) => (volume / 100) ** 2;

type WithSink = AudioContext & { setSinkId?: (id: string) => Promise<void> };

/** Whether this browser lets a page pick the speaker at all; Safari and Firefox do not. */
export function canPickSpeaker(): boolean {
  return typeof AudioContext !== 'undefined' && 'setSinkId' in AudioContext.prototype;
}

export async function playThrough(context: AudioContext, id: string): Promise<void> {
  await (context as WithSink).setSinkId?.(id);
}

/** Names come only once the microphone was given to the page. The browser's own entries for the default are left out. */
export async function listDevices(): Promise<{ mics: Device[]; speakers: Device[]; defaults: Record<Side, string> }> {
  const all = await navigator.mediaDevices.enumerateDevices();
  const of = (kind: MediaDeviceKind) => all.filter((d) => d.kind === kind && d.deviceId !== '');
  const real = (kind: MediaDeviceKind) => of(kind).filter((d) => d.deviceId !== 'default' && d.deviceId !== 'communications').map((d) => ({ id: d.deviceId, name: d.label }));
  // The entry for the default moves to another group when the person gives the computer another default.
  const usual = (kind: MediaDeviceKind) => of(kind).find((d) => d.deviceId === 'default')?.groupId ?? '';
  return { mics: real('audioinput'), speakers: real('audiooutput'), defaults: { mic: usual('audioinput'), speaker: usual('audiooutput') } };
}

/** Takes the microphone picked here, or the default one when it is not there. */
export async function openMicrophone(options: MediaTrackConstraints): Promise<{ stream: MediaStream; lost: boolean }> {
  const { mic } = soundChoice();
  if (mic) {
    try {
      return { stream: await navigator.mediaDevices.getUserMedia({ audio: { ...options, deviceId: { exact: mic } } }), lost: false };
    } catch (e) {
      if (e instanceof DOMException && e.name === 'NotAllowedError') throw e;
    }
  }
  return { stream: await navigator.mediaDevices.getUserMedia({ audio: options }), lost: mic !== '' };
}
