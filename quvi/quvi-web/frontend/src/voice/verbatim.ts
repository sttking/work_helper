// Whether a text holds all that was said. The model writes it more cleanly than the transcript of the sound does, but may leave words out;
// the transcript mishears words, but leaves none out. So the model's text is taken only when nothing of the transcript is missing in it.

/** So many letters in a row may differ: a word heard otherwise, a figure in digits, a request that was not cut off. */
const MAX_GAP = 8;
const MIN_KEPT = 0.6;
/** Longer than this is not compared, and the transcript is taken: about ten minutes of talk. */
const MAX_LETTERS = 4_000;
/** A longer "write this" holds something that was to be written. */
const MAX_ASKING = 20;

const LETTER = /[\p{L}\p{N}]/u;

/** The letters and digits alone, and where each stood. */
function lettersOf(text: string): { letters: string; at: number[] } {
  let letters = '';
  const at: number[] = [];
  [...text.normalize('NFC')].reduce((pos, c) => {
    if (LETTER.test(c)) {
      const low = c.toLowerCase();
      letters += low;
      for (let i = 0; i < low.length; i++) at.push(pos);
    }
    return pos + c.length;
  }, 0);
  return { letters, at };
}

export const isEmpty = (text: string): boolean => lettersOf(text).letters === '';

/** Whether `text` holds what was `said`, from its first word to its last. */
export function holdsAll(said: string, text: string): boolean {
  const a = lettersOf(said).letters;
  const b = lettersOf(text).letters;
  if (a === '') return true;
  if (a.length > MAX_LETTERS || b.length > MAX_LETTERS) return false;
  // The longest common subsequence, walked back from its end.
  const width = b.length + 1;
  const best = new Uint16Array((a.length + 1) * width);
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      best[i * width + j] = a[i] === b[j] ? best[(i + 1) * width + j + 1] + 1 : Math.max(best[(i + 1) * width + j], best[i * width + j + 1]);
    }
  }
  if (best[0] < a.length * MIN_KEPT) return false;
  let gap = 0;
  for (let i = 0, j = 0; i < a.length;) {
    if (j < b.length && a[i] === b[j] && best[i * width + j] === best[(i + 1) * width + j + 1] + 1) {
      gap = 0;
      i++;
      j++;
    } else if (j < b.length && best[i * width + j + 1] >= best[(i + 1) * width + j]) j++;
    else {
      i++;
      if (++gap > MAX_GAP) return false;
    }
  }
  return true;
}

/** What was said without the words that only asked for it to be written, when they stand at its beginning or its end. */
export function withoutAsking(said: string, asking: string): string {
  const { letters, at } = lettersOf(said);
  const ask = lettersOf(asking).letters;
  if (ask === '' || ask.length > MAX_ASKING) return said.trim();
  const whole = said.normalize('NFC');
  const after = (at: number) => letters.length - at - ask.length;
  const first = letters.indexOf(ask);
  if (first >= 0 && first <= Math.min(MAX_GAP, after(first))) return whole.slice(at[first + ask.length] ?? whole.length).trim();
  const last = letters.lastIndexOf(ask);
  if (last >= 0 && after(last) <= MAX_GAP) return whole.slice(0, at[last]).trim();
  return said.trim();
}

/** So many letters of a sentence that asks for a card to be answered; a longer beginning is part of the answer. */
const MAX_LEAD = 40;

/** What was said without the sentences at its beginning that `text` leaves out, when it holds all the rest: "answer that card. Yes, but …". */
export function withoutLead(said: string, text: string): string {
  for (const end of said.matchAll(/[.?!。]\s+/gu)) {
    const from = end.index + end[0].length;
    if (lettersOf(said.slice(0, from)).letters.length > MAX_LEAD) break;
    const rest = said.slice(from);
    if (!isEmpty(rest) && holdsAll(rest, text)) return rest;
  }
  return said;
}
