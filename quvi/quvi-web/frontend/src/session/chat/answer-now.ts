import type { Row } from '../reducer';

// What stands under an answer without being the next thing the agent does — a card that waits on the person stands above the message box too.
const BESIDE = new Set(['file', 'canvas', 'canvasLook', 'followUps', 'dataResponse', 'notice', 'question', 'confirmation']);

/**
 * The key of the answer the list must not scroll past the beginning of: the last thing said, while no work came after it. Null while the
 * agent works or the person spoke last — then the list follows whatever comes.
 *
 * An answer of one bubble taller than the screen is kept at its beginning the same way as one of several bubbles. To follow such an answer
 * to its end instead, give null here when `bubblesOf` makes one bubble of it.
 */
export function answerNow(rows: readonly Row[]): string | null {
  for (let i = rows.length - 1; i >= 0; i--) {
    if (rows[i].entry.type === 'agentMessage') return rows[i].key;
    if (!BESIDE.has(rows[i].entry.type)) return null;
  }
  return null;
}
