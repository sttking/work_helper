import { t, type StringKey } from '../i18n';
import { describeFailure } from '../session/failure';
import { ApiError } from '../session/api';

/** Why the voice did not open or ended: the server's `error.code`, or one of this screen's own. */
export class VoiceError extends Error {
  constructor(readonly code: string) {
    super(code);
  }
}

/** The connection ended or did not open, and the server gave no code. */
export const LOST = 'connection.lost';

const WORDS: Readonly<Record<string, StringKey>> = {
  [LOST]: 'voice.why.lost',
  'voice.closed': 'voice.why.closed',
  'voice.failed': 'voice.why.unreachable',
  'voice.refused': 'voice.why.refused',
  'voice.unavailable': 'voice.why.unavailable',
  'auth.required': 'voice.why.signedOut',
  'request.invalid': 'voice.why.reload',
};

// The browser's names for a microphone or a screen that is there and allowed, and could not be opened all the same.
const DEVICE = new Set(['NotReadableError', 'AbortError', 'OverconstrainedError']);

/** What a person reads when the talk ended for that code, and what they can do next. */
export const wordsOf = (code: string): string => t(WORDS[code] ?? 'voice.why.other');

// Of the rest, the words send the person elsewhere first: to sign in, to an administrator, or to load the page anew.
const PASSING = new Set([LOST, 'voice.closed', 'voice.failed']);

/** Whether turning the voice on again is what the person can do about it. */
export const canTurnOnAgain = (code: string): boolean => PASSING.has(code);

/**
 * The same for what did not come about. What the browser or a library says of it is no sentence for a person and goes to the browser's
 * console; what the agent answered a request with is shown as everywhere in the conversation.
 */
export function whyFailed(e: unknown): string {
  // Nothing was talked of yet that could be gone on with.
  if (e instanceof VoiceError) return wordsOf(e.code === 'voice.closed' ? 'voice.failed' : e.code);
  console.warn('[voice]', e);
  if (e instanceof TypeError || (e instanceof ApiError && (e.said || e.code))) return describeFailure(e);
  return e instanceof DOMException && DEVICE.has(e.name) ? t('voice.why.device') : wordsOf('');
}
