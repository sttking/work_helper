import { useSyncExternalStore } from 'react';
import { MicDenied } from '../desktop/dictationMic';
import { openMicrophone } from './devices';

// The voice turned on by the agent's card (StartVoice). The server cannot open a microphone: it asks, and only the page on which the
// person pressed that very card answers by opening it. What was pressed lives in this page's memory, so a page loaded anew opens nothing.

export type NotStarted = 'not-offered' | 'no-dictation' | 'denied' | 'no-microphone' | 'late' | 'elsewhere' | 'stopped' | 'handing' | 'failed';

export interface VoiceStands { voice: 'on' | 'off'; recording: boolean; already?: boolean; reason?: NotStarted }

export interface VoiceAsk {
  meeting: boolean;
  /** What the person asked of the minutes; empty when they did not. */
  about: string;
  /** The conversation the meeting's words stand in. */
  conversation: string;
}

export interface VoiceHere {
  stands: () => Pick<VoiceStands, 'voice' | 'recording'>;
  /** Why it cannot be started now, or null. Changes nothing. */
  hinders: (meeting: boolean) => Promise<NotStarted | null>;
  start: (ask: VoiceAsk) => Promise<NotStarted | null>;
}

export const START_VOICE = 'StartVoice';

/** Between the press and the server's word that it counts. Longer, and the microphone would open on somebody who no longer expects it. */
const PRESS_MS = 15_000;
/** So long the browser's own question for the microphone may stand; the server waits a little longer (StartVoiceTool). */
const GRANT_MS = 75_000;

let here: VoiceHere | null = null;
const watching = new Set<() => void>();

/** Until the returned is called. */
export function offerVoice(voice: VoiceHere): () => void {
  const set = (now: VoiceHere | null) => {
    here = now;
    watching.forEach((told) => told());
  };
  set(voice);
  return () => { if (here === voice) set(null); };
}

/** Whether the voice stands on this page at all, so that a press of its card can do something. */
export const useHasVoice = (): boolean => useSyncExternalStore((told) => {
  watching.add(told);
  return () => { watching.delete(told); };
}, () => here !== null);

const pressed = new Map<string, { at: number; counted: Promise<boolean> }>();

/** @param counted resolves true once the server took this press as the answer to the card */
export function pressedForVoice(card: string, counted: Promise<boolean>): void {
  pressed.set(card, { at: Date.now(), counted });
}

/** A click made by a person's hand or key, and not by a script. */
export const isPress = (e: Event): boolean => e.isTrusted;

const text = (value: unknown) => (typeof value === 'string' ? value : '');

const stands = (more: Partial<VoiceStands> = {}): VoiceStands => ({ voice: 'off', recording: false, ...here?.stands(), ...more });

const isOn = (meeting: boolean, now: VoiceStands) => (meeting ? now.recording : now.voice === 'on');

/** How the voice stands, before a card is put up: nothing is asked of the person that is on already or cannot be done. */
export async function voiceStands(step: Record<string, unknown>): Promise<VoiceStands> {
  const meeting = step.meeting === true;
  if (!here) return stands({ reason: 'not-offered' });
  if (isOn(meeting, stands())) return stands({ already: true });
  const reason = await here.hinders(meeting) ?? (await granted() === 'denied' ? 'denied' : null);
  return stands(reason ? { reason } : {});
}

/** Opens what the card `step` names asked for; null on every page but the one it was pressed on, and there but once. */
export async function openPressed(conversation: string, step: Record<string, unknown>): Promise<VoiceStands | null> {
  const card = text(step.card);
  const press = pressed.get(card);
  if (!press) return null;
  pressed.delete(card);
  if (!await press.counted) return null;
  if (Date.now() - press.at > PRESS_MS) return stands({ reason: 'late' });
  const meeting = step.meeting === true;
  if (!here) return stands({ reason: 'not-offered' });
  if (isOn(meeting, stands())) return stands({ already: true });
  const reason = await here.hinders(meeting) ?? await askMicrophone() ?? await here?.start({ meeting, about: text(step.about), conversation }) ?? null;
  return stands(reason ? { reason } : {});
}

async function granted(): Promise<PermissionState | 'unknown'> {
  try {
    return (await navigator.permissions.query({ name: 'microphone' as PermissionName })).state;
  } catch {
    // Not every browser tells.
    return 'unknown';
  }
}

/** Has the browser ask for the microphone first, so that a yes given long after opens nothing. */
async function askMicrophone(): Promise<NotStarted | null> {
  const state = await granted();
  if (state === 'granted') return null;
  if (state === 'denied') return 'denied';
  let timer: ReturnType<typeof setTimeout> | undefined;
  const late = new Promise<NotStarted>((resolve) => { timer = setTimeout(() => resolve('late'), GRANT_MS); });
  const given = openMicrophone({}).then(({ stream }) => {
    stream.getTracks().forEach((track) => track.stop());
    return null;
  }, whyNoMic);
  return Promise.race([given, late]).finally(() => clearTimeout(timer));
}

export function whyNoMic(e: unknown): NotStarted {
  const name = e instanceof DOMException ? e.name : '';
  // MicDenied carries the browser's own reason as its message.
  if (name === 'NotFoundError' || (e instanceof MicDenied && e.message.startsWith('NotFoundError'))) return 'no-microphone';
  return name === 'NotAllowedError' || e instanceof MicDenied ? 'denied' : 'failed';
}
