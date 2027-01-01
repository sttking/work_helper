import { addressesIn, type Addresses } from './addresses';
import { insertAt } from '../session/chat/insertAt';
import { fieldsNow, fieldsTold, fill, type SpokenField } from './fields';
import type { VoiceTool } from './model';
import type { Done, Utterance } from './talk';
import { windowField } from '../screen/windows';
import { holdsAll, isEmpty, withoutAsking, withoutLead } from './verbatim';

// Writes down what the person says, into a field they see. It never sends, answers or approves: that is the person's own press.

export const WRITE_TOOL: VoiceTool = {
  name: 'write_down',
  description: 'Writes what the person says, word for word, into a field on the screen: the message box, or the text field of a card that '
    + 'waits. Call it when they ask you to write, type or put something down, also when they asked at the beginning and then spoke for long, and '
    + 'again for each further piece while they go on dictating. Also when they ask you to put something that is on the screen or that you were given there, such as '
    + '"put that address in the box": then `source` is elsewhere. Saying that you noted, put or moved it writes nothing: only when this gave `ok` does it stand there, and what stands is `wrote`. '
    + 'It only writes: sending, answering and approving are the person\'s own press.',
  parameters: {
    type: 'object',
    properties: {
      text: { type: 'string', description: 'All they want written, exactly as they said it, from the first word to the last, however long. '
        + 'Never shorten, sum up, improve, answer or translate it. Leave out only the words that ask for the writing. With source elsewhere: the thing they mean, copied whole from what a tool gave you, never from memory' },
      source: { type: 'string', enum: ['said', 'elsewhere'], description: 'said: they dictate, and the text is their own words. elsewhere: they only say which thing to put there - an address, a title, a '
        + 'number, a sentence from the screen, a card, an app or an answer - and the text is that thing' },
      asking: { type: 'string', description: 'The words of theirs that only ask for the writing, exactly as they said them, such as "write this down". Empty when there were none' },
      field: { type: 'string', description: 'The name of the field, as on_screen gives it, when they said which. Left out: where the caret is, else the card that waits, else the message box' },
      instead: { type: 'boolean', description: 'True when they correct what you wrote there last: this text takes its place' },
    },
    required: ['text', 'asking', 'source'],
  },
};

export const isWriting = (name: string) => name === WRITE_TOOL.name;

/** The writing of what was said may come so much later than the model's call. */
const QUIET_MS = 500;
const MOST_MS = 2_500;
const POLL_MS = 50;
const DRAWN_MS = 50;
/** So much of what was written is told back. */
const TOLD_MAX = 500;

interface Written { box: SpokenField['box']; at: number; text: string; takenBack: () => boolean }

export class Writing {
  private last: Written | null = null;

  /** @param addresses those the model was given; any other in its text is made up */
  constructor(private readonly addresses: Pick<Addresses, 'unknownIn'>) {}

  /** One piece after the other, in the order they were said. */
  private before: Promise<unknown> = Promise.resolve();

  /** @param said what the person said that may belong to it, the newest last; @param takenBack the model did not learn that it was written */
  run(args: Record<string, unknown>, said: Utterance[], takenBack: () => boolean = () => false): Promise<Done> {
    const done = this.before.then(() => this.write(args, said, takenBack));
    this.before = done.catch(() => undefined);
    return done;
  }

  private async write(args: Record<string, unknown>, said: Utterance[], takenBack: () => boolean): Promise<Done> {
    const text = String(args.text ?? '').trim();
    if (isEmpty(text)) return failed('There is no text.');
    await settled(said);
    const heard = this.belonging(said, text);
    const fields = fieldsNow();
    const of = plain(typeof args.field === 'string' ? args.field : '');
    const field = of ? fields.find((f) => plain(f.name) === of) ?? fields.find((f) => plain(f.name).includes(of)) : fields[0];
    const inApp = of && !field ? await windowField((name) => plain(name).includes(of)) : null;
    const asked = withoutAsking(heard, String(args.asking ?? ''));
    const rest = (inApp || field?.kind === 'card') && !holdsAll(asked, text) ? withoutLead(asked, text) : asked;
    const before = this.last;
    // What the person corrects is not what they just said.
    const instead = args.instead === true;
    const spoken = new Set(addressesIn(rest));
    const given = addressesIn(text).filter((one) => !spoken.has(one));
    const madeUp = this.addresses.unknownIn(text).filter((one) => !spoken.has(one));
    if (madeUp.length > 0) {
      return failed(`Nothing was written. No tool gave you ${madeUp.join(', ')}. Look with on_screen for the address they mean, among links, cards and the words of the app, and `
        + 'copy it. When it is not there, say that you do not have it.');
    }
    // Nobody says an address letter by letter: one that a tool gave was asked for, not dictated.
    const asHeard = args.source !== 'elsewhere' && given.length === 0 && !instead && !holdsAll(rest, text);
    const words = asHeard ? rest : text;

    if (inApp) return this.inApp(inApp, words, said, instead);
    if (!field) {
      return failed(fields.length ? 'No field has this name.' : 'No field on the screen now takes your words. Fields for passwords and keys never do.');
    }
    const { box } = field;
    const now = box.value;
    const stands = before?.box === box && now.slice(before.at, before.at + before.text.length) === before.text;
    // A model that did not learn that a piece was written gives it again with the next one.
    const again = stands && (instead || (before.takenBack() && holdsAll(before.text, words)));
    let next: { value: string; caret: number };
    if (again) {
      next = { value: now.slice(0, before.at) + words + now.slice(before.at + before.text.length), caret: before.at + words.length };
    } else if (instead && field.kind === 'card') next = { value: words, caret: words.length };
    else if (instead && now.trim() !== '') return failed('What you wrote last does not stand there any more, and what the person typed is not yours to replace. Nothing was changed.');
    else next = insertAt(now, box === document.activeElement ? box.selectionStart ?? now.length : now.length, words);
    if (box.maxLength >= 0 && next.value.length > box.maxLength) return failed(`The field takes ${box.maxLength} characters, and this would be ${next.value.length}. Nothing was written.`);
    if (!fill(box, next.value, next.caret)) return failed('The field did not take it.');
    // The screen draws the field anew, and may have put something else there.
    await new Promise((resolve) => { setTimeout(resolve, DRAWN_MS); });
    if (!box.isConnected || !box.value.includes(words)) {
      this.last = null;
      return failed('It does not stand in the field. Say that it was not written.');
    }
    this.last = { box, at: next.caret - words.length, text: words, takenBack };
    said.forEach((u) => { u.written = true; });
    const result = { ok: true, field: field.name, wrote: words.length > TOLD_MAX ? `${words.slice(0, TOLD_MAX)}\u2026` : words, ...(asHeard ? {
      note: 'What stands there is what was heard, not your text, because your text left out words. Give all of it the next time. If your text was a thing from the screen '
        + 'and no dictation, call again at once with it, source elsewhere and instead true.',
    } : {}) };
    if (document.hasFocus() && args.source === 'elsewhere') return { result: { ...result, next: 'Say in a few words what now stands there.' }, mustSpeak: true };
    if (document.hasFocus()) return { result, when: 'silent' };
    return { result: { ...result, next: 'They look at another window and do not see it. Say in a few words where it stands.' }, mustSpeak: true };
  }

  /** The desktop app puts words behind what stands there, and tells nothing of that. */
  private async inApp(field: NonNullable<Awaited<ReturnType<typeof windowField>>>, words: string, said: Utterance[], instead: boolean): Promise<Done> {
    if (instead) return failed('What stands in a window of the desktop app cannot be replaced from here. Nothing was changed: they correct it there by hand.');
    const did = await field.write(words);
    if (did !== 'written') return failed(IN_APP[did]);
    this.last = null;
    said.forEach((u) => { u.written = true; });
    return { result: { ok: true, field: field.name, wrote: words.slice(0, TOLD_MAX), next: 'Say in a few words what now stands there, and that they press the button there.' }, mustSpeak: true };
  }

  /** The last thing said, and those before it that are in the text as well: people pause while they dictate. */
  private belonging(said: Utterance[], text: string): string {
    const open = said.filter((u) => !u.written);
    let from = Math.max(0, open.length - 1);
    while (from > 0 && !isEmpty(open[from - 1].text) && holdsAll(open[from - 1].text, text)) from--;
    return open.slice(from).map((u) => u.text.trim()).filter(Boolean).join(' ');
  }
}

const IN_APP = {
  'too-long': 'It is longer than the field there takes. Nothing was written.',
  behind: 'Its window waits behind another one of the desktop app. Nothing was written: they answer the one before it first.',
  none: 'The window has no field that takes your words. Nothing was written.',
  gone: 'The window of the desktop app is not there any more, or did not answer. Say that you do not know whether it was written.',
};

/** A name is given back with its spaces, dots and case as the model hears them. */
const plain = (text: string) => text.normalize('NFC').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');

const failed = (error: string): Done => ({ result: { error, fields: fieldsTold() }, mustSpeak: true });

/** The writing of what was said has come. */
export async function settled(said: Utterance[]): Promise<void> {
  const length = () => said.reduce((n, u) => n + u.text.length, 0);
  const began = performance.now();
  let changed = began;
  let was = length();
  while (performance.now() - changed < QUIET_MS && performance.now() - began < MOST_MS) {
    await new Promise((resolve) => { setTimeout(resolve, POLL_MS); });
    if (length() === was) continue;
    was = length();
    changed = performance.now();
  }
}
