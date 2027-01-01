import { t } from '../i18n';
import { announceSessionsChanged, ApiError, keepVoiceTalk, readVoiceTalk, sendMessage, uploadFile } from '../session/api';
import type { VoiceLine } from '../session/types';
import { formatClock, formatDateTime } from '../time';
import { markWhole, type MeetingRecord } from './meeting';

const two = (n: number) => String(n).padStart(2, '0');
const stamp = (at: number) => {
  const d = new Date(at);
  return `${d.getFullYear()}${two(d.getMonth() + 1)}${two(d.getDate())}-${two(d.getHours())}${two(d.getMinutes())}`;
};

/** Puts a picture of the meeting's window among the conversation's files, and gives the name it got there. */
export async function keepPicture(conversation: string, picture: Blob, at: number): Promise<string> {
  const [file] = await uploadFile(conversation, new File([picture], `${t('voice.meeting.picture')}-${stamp(at)}${two(new Date(at).getSeconds())}.jpg`, { type: 'image/jpeg' }));
  return file.name;
}

/** All that was written down of a meeting, as the file the agent makes the minutes from. */
export function transcriptOf({ about, began }: Pick<MeetingRecord, 'about' | 'began'>, lines: VoiceLine[]): string {
  const said = [...lines].sort((a, b) => a.at - b.at);
  // Both sides are named only when both were heard apart.
  const side = said.some(({ by }) => by === 'far') ? { room: `${t('session.voiceTalk.room')}: `, far: `${t('session.voiceTalk.far')}: ` } : { room: '', far: '' };
  return [
    `${t('voice.meeting.file.when')}: ${formatDateTime(began)} – ${formatClock(said.at(-1)?.at ?? began)}`,
    ...(about ? [`${t('voice.meeting.file.about')}: ${about}`] : []),
    '',
    ...said.map(({ by, text, at }) => `[${formatClock(at)}] ${by === 'gap' ? `(${text})` : by === 'picture' ? `(${t('voice.meeting.file.picture', { name: text })})` : `${by === 'far' || by === 'room' ? side[by] : ''}${text}`}`),
  ].join('\n');
}

/**
 * Gives a meeting that is over to the agent, in the conversation its words stand in, and resolves with that conversation; null when nothing
 * was written down. How minutes are made, and where they go, is the agent's to find in the skills it has.
 */
export async function handOver(record: MeetingRecord): Promise<string | null> {
  const lines: VoiceLine[] = [];
  let conversation: string | null = null;
  for (const { at, id } of record.rows) {
    try {
      lines.push(...await readVoiceTalk(at, id));
      conversation = at;
    } catch (e) {
      // Its conversation was deleted, and what stood there with it.
      if (!(e instanceof ApiError && e.status === 404)) throw e;
    }
  }
  if (conversation === null || !lines.some(({ by }) => by === 'room' || by === 'far')) return null;
  if (!record.whole) {
    // The page went with its last piece. `until` may be older than the words it still sent as it went.
    const at = Math.max(record.until, ...lines.filter(({ by }) => by !== 'picture').map((line) => line.at));
    const missing: VoiceLine = { by: 'gap', text: t('voice.meeting.cutOff'), at };
    const id = crypto.randomUUID();
    await keepVoiceTalk(conversation, id, [missing]);
    lines.push(missing);
    record.rows.push({ at: conversation, id });
    markWhole(record);
  }
  const [file] = await uploadFile(conversation, new File([transcriptOf(record, lines)], `${t('voice.meeting.file')}-${stamp(record.began)}.txt`, { type: 'text/plain' }));
  const has = (side: VoiceLine['by']) => lines.some(({ by }) => by === side);
  // People see where the record came from and what was asked for; how the draft is made is for the agent alone.
  const request = [t('voice.meeting.hand'), ...(record.about ? [t('voice.meeting.hand.about', { about: record.about })] : [])];
  const how = [...(has('picture') ? [t('voice.meeting.hand.pictures')] : []), ...(has('gap') ? [t('voice.meeting.hand.gaps')] : []),
    ...(record.said?.length ? [[t('voice.meeting.hand.said'), ...record.said.map((words) => `- ${words}`)].join('\n')] : []),
    ...(record.byButton ? [t('voice.meeting.hand.where')] : []), t('voice.meeting.hand.ask')];
  await sendMessage(conversation, request.join('\n\n'), [file.name], { spoken: how.join('\n\n') });
  announceSessionsChanged();
  return conversation;
}
