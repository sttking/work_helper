import type { DisplaySettings } from '../settings/api';

/** What the voice says to have the person wait for work it handed on. Results, failures and cards are no part of it. */
export interface WaitingWords {
  /** It says that it hands something on. */
  takingOn: boolean;
  /** Work that takes this long is said to take longer; null: never. */
  stillAfterMs: number | null;
  /** From then on it is said again each time so long has passed; null: once. */
  stillEveryMs: number | null;
}

/** Until the settings are read. */
export const WAITING: WaitingWords = { takingOn: true, stillAfterMs: 20_000, stillEveryMs: null };

export function waitingWordsOf(applied: Pick<DisplaySettings, 'voiceTakingOn' | 'voiceStillAfter' | 'voiceStillEvery'>): WaitingWords {
  return {
    takingOn: applied.voiceTakingOn !== 'silent',
    stillAfterMs: msOf(applied.voiceStillAfter, WAITING.stillAfterMs),
    stillEveryMs: msOf(applied.voiceStillEvery, WAITING.stillEveryMs),
  };
}

function msOf(seconds: string | undefined, first: number | null): number | null {
  if (seconds === 'off') return null;
  const ms = Number(seconds) * 1_000;
  return ms > 0 ? ms : first;
}

/** For a model that begins while the person wants to hear nothing of it; one that is on learns it from the result of its call. */
export const NO_TAKING_ON = '\nThe person wants no words of waiting: when you hand something to the agent, call ask_agent without a word before or after it.';
