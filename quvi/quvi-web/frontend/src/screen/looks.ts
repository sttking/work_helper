import { answerQuestion, ApiError, readStream } from '../session/api';
import { applyEvent, emptySession, type SessionState } from '../session/reducer';
import type { CanvasLookEntry, UserMessageEntry } from '../session/types';
import { retryAfter } from '../shell/updating';
import { isSaidHere, landWords, onOpenedHere, screenNow, waitsHere } from './situation';
import { openPressed, voiceStands } from '../voice/asked';
import { windowsForAgent } from './windows';
import { workScreen } from './work';

// The agent asks what stands on the person's screen while it works. The page they are on answers, whether it shows that conversation or not.

/** The page the person looks at answers first; one in the background only when none did. */
const BACKGROUND_MS = 1_500;
const RETRY_MS = 2_000;
/** A person who is back by then never left; the agent waits longer than this for an answer. */
const LEFT_MS = 1_000;

/** As the server asks it (`Entry.CanvasLook`). */
const WITH_PC_NAMES = 'pc-names';

const answered = new Set<string>();

/** Conversations whose turn asked something of the page its words were said on, which was not known to be this one, as they last stood. */
const notOurs = new Map<string, SessionState>();
// The events of a turn can come before the answer to the words that opened it, and nothing else may follow them: the agent waits.
onOpenedHere((sessionId, turn) => {
  const state = notOurs.get(sessionId);
  if (state?.workflowId === turn) answerScreenLooks(sessionId, state);
});

/** Answers what the running turn of `state` asks of the screen, once each. */
export function answerScreenLooks(sessionId: string, state: SessionState): void {
  notOurs.delete(sessionId);
  if (state.workflowId === null) return;
  if (waitsHere(sessionId)) {
    const rows = state.entries.flatMap(({ workflowId, entry }) => {
      const { type, origin, id, text, joined } = entry as UserMessageEntry;
      return type === 'userMessage' && !origin ? [{ id, turn: workflowId, text, joined }] : [];
    });
    // A notice can stand before the words that open the turn.
    const working = state.entries.some(({ workflowId, entry }) => workflowId === state.workflowId && entry.type !== 'userMessage' && entry.type !== 'notice');
    landWords(sessionId, state.workflowId, rows, working);
  }
  for (const row of state.entries) {
    const look = row.entry as CanvasLookEntry;
    if (look.type !== 'canvasLook' || look.mode !== 'screen' || look.state !== 'open' || row.workflowId !== state.workflowId) continue;
    if (answered.has(look.id)) continue;
    const step = look.actions?.[0];
    if (step?.action === 'voice' && step.card !== undefined) {
      answered.add(look.id);
      // The page the card was pressed on, whichever page the words were said on. Every other one keeps silent.
      void openPressed(sessionId, step).then((shape) => (shape ? answerQuestion(sessionId, look.id, JSON.stringify({ ok: true, shape })) : undefined)).catch(() => undefined);
      continue;
    }
    if (step) {
      const words = state.entries.flatMap(({ workflowId, entry }) => (workflowId === state.workflowId && entry.type === 'userMessage' && !(entry as UserMessageEntry).origin
        ? [(entry as UserMessageEntry).text] : []));
      // No other page does it instead, not even when this one is gone.
      if (!isSaidHere(state.workflowId, words)) {
        notOurs.set(sessionId, state);
        continue;
      }
      answered.add(look.id);
      let goes: (() => void) | undefined;
      void (step.action === 'voice' ? voiceStands(step) : workScreen(step, (go) => { goes = go; }))
        .then((shape) => answerQuestion(sessionId, look.id, JSON.stringify({ ok: true, shape }))).then(() => goes?.()).catch(() => undefined);
      continue;
    }
    answered.add(look.id);
    const answer = async () => {
      const [screen, windows] = await Promise.all([screenNow(), windowsForAgent(look.name === WITH_PC_NAMES)]);
      await answerQuestion(sessionId, look.id, JSON.stringify({ ok: true, shape: { ...screen, ...windows } }));
    };
    // Refused when another page answered first.
    setTimeout(() => { answer().catch(() => undefined); }, document.visibilityState === 'hidden' ? BACKGROUND_MS : 0);
  }
}

const following = new Map<string, AbortController>();

/** The person left the conversation for another screen while its turn runs: that turn is answered from here until it ends. */
export function followScreenLooks(sessionId: string): void {
  if (following.has(sessionId)) return;
  const abort = new AbortController();
  following.set(sessionId, abort);
  void follow(sessionId, abort.signal).finally(() => {
    if (following.get(sessionId) === abort) following.delete(sessionId);
  });
}

/** The conversation is on this page again and answers itself. */
export function leaveScreenLooks(sessionId: string): void {
  following.get(sessionId)?.abort();
  following.delete(sessionId);
}

async function follow(sessionId: string, signal: AbortSignal): Promise<void> {
  let state = emptySession;
  let ended = false;
  await retryAfter(LEFT_MS, signal);
  while (!signal.aborted && !ended) {
    const read = new AbortController();
    const stop = () => read.abort();
    signal.addEventListener('abort', stop, { once: true });
    try {
      await readStream(sessionId, state.lastSeq, (event) => {
        state = applyEvent(state, event, Date.now());
        if (event.type === 'workflow.completed') {
          // What waited here opens the next turn, and that one is answered from here too.
          ended = !(state.handing?.length && waitsHere(sessionId));
          if (ended) read.abort();
        } else {
          ended = false;
          answerScreenLooks(sessionId, state);
        }
      }, read.signal, undefined, 1);
    } catch (e) {
      // Refused: the conversation was deleted or is no longer the person's. Anything else is opened again below, from the last event that came.
      if (e instanceof ApiError && (e.status === 403 || e.status === 404)) ended = true;
    } finally {
      signal.removeEventListener('abort', stop);
    }
    if (!ended && !signal.aborted) await retryAfter(RETRY_MS, signal);
  }
}
