import { useSyncExternalStore } from 'react';
import { sameWords } from './personTags';

// web_quvi chat-js/chat/steer-queue.js — what was sent into a running answer waits until the answer takes it in at the next
// tool boundary. It stands at the end of the conversation as the message it will be, marked as waiting. Per conversation, in memory.
//
// The agent tells which messages it has not taken yet (`words.waiting`), so the row stands the same after a reload and on another
// device. The queue here covers what the agent has not told: a send on its way, or an agent that does not tell.
//
// Only the waiting row is the screen's here. The agent says a message was taken in on one path only — its userMessage entry
// with `joined` — so web_quvi's second path (the reply's `steer.taken`) and the counting that kept the two from showing a
// message twice have nothing to do. What the turn never took in is the agent's too: a completed or stopped turn starts the
// next one with it, a failed one keeps it in the conversation and says so. web_quvi's resend, give-back-to-the-input and
// hold-while-away would send those words a second time.

export interface Queued {
  text: string;
  /** The turn it was sent into, once the send answered — '' when the answer names none. */
  workflowId?: string;
  /** The agent holds it and can give it back. */
  withdrawable?: boolean;
  /** Asked by voice. What went to the agent with it stays there: taken into the input it would be lost, so it is not edited while it waits. */
  spoken?: boolean;
  /** The names of the files sent with it. */
  files?: string[];
}

/** The words the agent gives a message of attachments alone (SessionService#post) — it tells them back as the message's text. */
export const wordsOf = (body: string, files: string[]): string => (body === '' ? `📎 ${files.join(', ')}` : body);

const queues = new Map<string, Queued[]>();
const listeners = new Set<() => void>();
const EMPTY: Queued[] = [];

function set(sessionId: string, list: Queued[]) {
  if (list.length === 0) queues.delete(sessionId);
  else queues.set(sessionId, list);
  listeners.forEach((l) => l());
}

export const steerQueue = {
  entries(sessionId: string): Queued[] {
    return queues.get(sessionId) ?? EMPTY;
  },

  /** Sent while an answer runs — it waits. Returned so the send's answer can name its turn or take it back. */
  add(sessionId: string, text: string, files: string[] = []): Queued {
    const entry: Queued = { text, ...(files.length > 0 ? { files } : {}) };
    set(sessionId, [...this.entries(sessionId), entry]);
    return entry;
  },

  /** The send answered: it waits in `workflowId`. */
  sentInto(sessionId: string, entry: Queued, workflowId: string | undefined) {
    set(sessionId, this.entries(sessionId).map((e) => (e === entry ? { ...e, workflowId: workflowId ?? '' } : e)));
  },

  /** It did not wait after all — it started its own turn, stayed a person's message, or never reached the server. */
  drop(sessionId: string, entry: Queued) {
    const list = this.entries(sessionId);
    const at = list.findIndex((e) => e === entry || (e.text === entry.text && e.workflowId === entry.workflowId));
    if (at >= 0) set(sessionId, list.filter((_, i) => i !== at));
  },

  /** The answer took in a message — the first waiting one with that text leaves the row (the same words sent twice wait twice). */
  taken(sessionId: string, text: string, workflowId: string) {
    const list = this.entries(sessionId);
    const at = list.findIndex((e) => sameWords(e.text, text) && (e.workflowId === undefined || e.workflowId === workflowId));
    if (at >= 0) set(sessionId, list.filter((_, i) => i !== at));
  },

  /** The agent's list went from `before` to `now`: what it newly tells is its own from here on — taken or withdrawn, on any screen, it goes with that list. */
  told(sessionId: string, before: string[], now: string[]) {
    const known = [...before];
    for (const text of now) {
      const at = known.indexOf(text);
      if (at >= 0) known.splice(at, 1);
      else this.forget(sessionId, text);
    }
  },

  /** One waiting message with those words leaves this screen's queue. */
  forget(sessionId: string, text: string) {
    const list = this.entries(sessionId);
    const at = list.findIndex((e) => sameWords(e.text, text));
    if (at >= 0) set(sessionId, list.filter((_, i) => i !== at));
  },

  /** The turn `running` began — what waited for any other is the agent's now (see above). */
  settle(sessionId: string, running: string) {
    const list = this.entries(sessionId);
    // A send still on its way has no turn yet — its answer decides.
    const left = list.filter((e) => e.workflowId === undefined || e.workflowId === running);
    if (left.length !== list.length) set(sessionId, left);
  },

  subscribe(listener: () => void): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },
};

/**
 * The row: what the agent says waits, then what only this screen knows. A message both know stands once.
 *
 * Only the turn that runs now has words waiting. That is read here, not kept up by events: a send can answer after its turn ended,
 * and the turn that then opens with those words need not carry them as they were typed, so no later event would take them off.
 */
export function waitingRow(told: string[], mine: Queued[], running: string | null, withdrawable = false, spoken: string[] = [], attachments: string[][] = []): Queued[] {
  const now = running === null ? [] : told;
  const left = [...now];
  const untold = mine.filter((e) => {
    if (e.workflowId !== undefined && e.workflowId !== running) return false;
    const at = left.findIndex((text) => sameWords(e.text, text));
    if (at >= 0) left.splice(at, 1);
    return at < 0;
  });
  return [...now.map((text, i) => ({ text, ...(withdrawable ? { withdrawable } : {}), ...(spoken.includes(text) ? { spoken: true } : {}),
    ...(attachments[i]?.length > 0 ? { files: attachments[i] } : {}) })), ...untold];
}

export function useSteerQueue(sessionId: string): Queued[] {
  return useSyncExternalStore(steerQueue.subscribe, () => steerQueue.entries(sessionId));
}
