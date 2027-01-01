import { useEffect, useRef, useState, type RefObject } from 'react';
import { showAlert } from '../../components/Toast';
import { t } from '../../i18n';
import { withdrawWords } from '../api';
import { describeFailure } from '../failure';
import type { SessionState } from '../reducer';
import type { UserMessageEntry } from '../types';
import { putBack } from './drafts';
import { sameWords } from './personTags';
import { steerQueue, wordsOf } from './steer-queue';

/** How long words must have left the waiting list, without standing in the conversation, to be taken as withdrawn. arbitrary. */
const GONE_MS = 2000;

/** Words asked back for editing whose answer was lost: the server may have withdrawn them. */
interface Unanswered {
  text: string;
  before: Set<string>;
  files: string[];
}

/**
 * Takes back a message the running answer has not taken: cancelled, or into the input to be edited. Only the server's answer says it
 * was withdrawn — until then nothing moves, so a message is never both sent and in the input, nor in neither.
 *
 * @param giveBack Puts the files sent with it back into the input. A cancelled message's too: they stay in the conversation, and
 *   only there can the person see that and take them out.
 */
export function useWithdraw(id: string, state: SessionState, input: RefObject<HTMLTextAreaElement | null>, giveBack: (files: string[]) => void) {
  const [busy, setBusy] = useState(false);
  const asking = useRef(false);
  const [unanswered, setUnanswered] = useState<Unanswered[]>([]);
  const settled = (text: string) => setUnanswered((u) => u.filter((x) => x.text !== text));

  const told = useRef<string[]>([]);
  useEffect(() => {
    steerQueue.told(id, told.current, state.waiting);
    told.current = state.waiting;
  }, [id, state.waiting]);

  // Words the agent made for attachments alone are not the person's.
  const putWordsBack = (text: string, files: string[]) => {
    if (files.length === 0 || text !== wordsOf('', files)) putBack(id, text);
  };

  async function withdraw(text: string, edit: boolean) {
    if (asking.current) return;
    asking.current = true;
    setBusy(true);
    // Cancelled now, whatever became of an earlier try to edit them: they are not wanted in the input any more.
    if (!edit) settled(text);
    const before = new Set(state.entries.map((r) => r.key));
    // Of the same words sent twice the last is withdrawn.
    const files = state.waitingFiles[state.waiting.lastIndexOf(text)] ?? [];
    try {
      if (!await withdrawWords(id, text)) {
        showAlert(t('chat.input.withdrawLate'), 'warning');
        return;
      }
      steerQueue.forget(id, text);
      giveBack(files);
      if (!edit) return;
      settled(text);
      putWordsBack(text, files);
      requestAnimationFrame(() => {
        const el = input.current;
        el?.focus();
        el?.setSelectionRange(el.value.length, el.value.length);
      });
    } catch (e) {
      showAlert(t('chat.input.withdrawFailed', { reason: describeFailure(e) }), 'error');
      if (edit) setUnanswered((u) => (u.some((x) => x.text === text) ? u : [...u, { text, before, files }]));
    } finally {
      asking.current = false;
      setBusy(false);
    }
  }

  useEffect(() => {
    // While one is asked again, its answer decides.
    if (busy || unanswered.length === 0) return;
    const stands = (u: Unanswered) => state.entries.some((r) => r.entry.type === 'userMessage' && !u.before.has(r.key)
      && sameWords(u.text, (r.entry as UserMessageEntry).text));
    const open = unanswered.filter((u) => !stands(u));
    if (open.length < unanswered.length) {
      setUnanswered(open);
      return;
    }
    const gone = open.filter((u) => !state.waiting.includes(u.text));
    if (gone.length === 0) return;
    const timer = setTimeout(() => {
      gone.forEach((u) => {
        giveBack(u.files);
        putWordsBack(u.text, u.files);
      });
      setUnanswered((u) => u.filter((x) => !gone.includes(x)));
    }, GONE_MS);
    return () => clearTimeout(timer);
  }, [id, busy, unanswered, state.waiting, state.entries]);

  return { withdraw, busy };
}
