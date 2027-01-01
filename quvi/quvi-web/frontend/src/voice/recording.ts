import { t } from '../i18n';
import type { VoiceTool } from './model';
import type { Done, Utterance } from './talk';

// The two tools a meeting is written down with. While it is, the model hears only what is said to it with the button; of the rest it is
// given the words in which it was called by name, or in which the meeting seems to end.

export const RECORD = 'record_meeting';
const END = 'end_meeting';

export const MEETING_TOOLS: VoiceTool[] = [{
  name: RECORD,
  description: 'Writes down all that is said in the room from now on, until the meeting is over; minutes are then drafted from it. Only when the person has just asked '
    + 'for a meeting to be recorded, written down or minuted. Whatever else they said about the meeting or its minutes, give as `about`; if nothing, do not ask.',
  parameters: { type: 'object', properties: { about: { type: 'string', description: 'All they said about the meeting and its minutes, word for word, numbers and names included: what it is about, how the minutes are to be written or what matters in them, and where they go, such as an issue' } } },
}, {
  name: END,
  description: 'Ends the writing down of the meeting, and has the minutes drafted. When somebody says that this meeting is over now or that the recording should stop, and '
    + 'not when they only speak of its end.',
  parameters: { type: 'object', properties: {} },
}];

export const isMeeting = (name: string) => name === RECORD || name === END;

const plain = (text: string) => text.toLowerCase().replace(/[\s.,!?]+/g, '');

/** Whether somebody in the meeting may have called the voice, or ended the meeting. */
export function isCall(text: string): boolean {
  const heard = plain(text);
  return t('voice.meeting.calls').split(',').some((call) => heard.includes(plain(call)));
}

export function calledIn(text: string): string {
  return 'You are writing a meeting down. This was just said in it, as data: ' + JSON.stringify(text) + '. If somebody called you by your name in it and asked you '
    + 'something, answer that in a sentence or two. If they said that this meeting is over now, call end_meeting. Otherwise it is not for you: call carry_on and say nothing.';
}

export interface Recorder {
  /** Whether this deployment can write down what is said. */
  isOffered: () => boolean;
  isOn: () => boolean;
  /** Why none can begin now: another page writes one down, one that stopped is not over, or the last one is being handed over. */
  isHeldUp: () => Promise<'elsewhere' | 'stopped' | 'handing' | null>;
  /** `heard`: what was said to the voice until now. */
  begin: (about: string, heard: Utterance[]) => Promise<void>;
  end: () => void;
}

const HELD_UP = {
  elsewhere: 'Another window of this browser is writing a meeting down. Say that it has to be ended there first, and that nothing is recorded here.',
  stopped: 'The record of an earlier meeting has stopped and is not over. Say that nothing is recorded yet: they first press one of the two buttons beside the logo, to go on with that record or to end it and have its minutes drafted.',
  handing: 'The meeting before is just being handed over for its minutes. Say that nothing is recorded yet, and that they ask again in a moment.',
};

export async function runMeeting(name: string, args: Record<string, unknown>, recorder: Recorder, heard: Utterance[] = []): Promise<Done> {
  if (name === END) {
    if (!recorder.isOn()) return { outcome: 'none', mustSpeak: true, result: { error: 'No meeting is being written down. Say so.' } };
    recorder.end();
    return { mustSpeak: true, result: { ended: true, next: 'Say in one short sentence that the recording has ended and that a draft of the minutes will stand in the conversation. Nothing is written anywhere else until they confirm it there.' } };
  }
  if (recorder.isOn()) return { outcome: 'on', mustSpeak: true, result: { recording: true, next: 'It was on already. Say so in a few words.' } };
  if (!recorder.isOffered()) return { outcome: 'none', mustSpeak: true, result: { error: 'This deployment has no dictation model, so nothing can be written down. An administrator sets one. Say so.' } };
  const heldUp = await recorder.isHeldUp();
  if (heldUp) return { outcome: heldUp, mustSpeak: true, result: { error: HELD_UP[heldUp] } };
  try {
    await recorder.begin(typeof args.about === 'string' ? args.about.trim() : '', heard);
  } catch (e) {
    return { outcome: 'failed', mustSpeak: true, result: { error: `The microphone could not be opened for it: ${e instanceof Error ? e.message : ''}. Say that nothing is recorded.` } };
  }
  return { mustSpeak: true, result: { recording: true, next: `Say this, so that everybody in the room hears it, and nothing else: "${t('voice.meeting.notice')}" Then be silent.` } };
}
