import { useState } from 'react';
import { Icon } from '../components/Icon';
import { t } from '../i18n';
import { dayOf, formatClock, useTimePrefs } from '../time';
import type { VoiceLine, VoiceTalkEntry } from './types';
import './voice-talk.css';

const BY: Record<Exclude<VoiceLine['by'], 'person'>, () => string> = {
  voice: () => t('session.voiceTalk.voice'), room: () => t('session.voiceTalk.room'), far: () => t('session.voiceTalk.far'), picture: () => t('session.voiceTalk.picture'), gap: () => '',
};

/** What was said to the voice and what it answered, or what it wrote down of a meeting — one folded line, so that a long talk does not push the conversation away. */
export function VoiceTalk({ talk, person }: { talk: VoiceTalkEntry; /** Who talked, when it was not the one who looks. */ person?: string }) {
  const prefs = useTimePrefs();
  const [open, setOpen] = useState(false);
  const { lines } = talk;
  if (lines.length === 0) return null;
  // Who is who matters once both sides stand in it.
  const byOf = (by: VoiceLine['by']) => (by === 'room' && !lines.some((l) => l.by === 'far') ? '' : by === 'person' ? person ?? t('session.voiceTalk.person') : BY[by]());
  const [from, to] = [formatClock(lines[0].at, prefs), formatClock(lines[lines.length - 1].at, prefs)];
  return (
    <div className="voice-talk">
      <button type="button" data-looks="keeps" className="voice-talk__fold" aria-expanded={open} data-testid="voice-talk" onClick={() => setOpen(!open)}>
        <Icon name="chevronRight" className="voice-talk__fold-chevron" />
        <span className="voice-talk__fold-title">{t(lines.some(({ by }) => by === 'room' || by === 'far') ? 'session.voiceTalk.meeting' : 'session.voiceTalk')}</span>
        <span className="voice-talk__fold-text" data-find="off">{`${from === to ? from : `${from} – ${to}`} · ${open ? t('session.voiceTalk.count', { count: lines.length }) : lines[0].text}`}</span>
      </button>
      {open && (
        <ol className="voice-talk__lines">
          {lines.map((line, i) => (
            <li key={i} data-by={line.by}>
              <time dateTime={new Date(line.at).toISOString()} title={dayOf(line.at, prefs)}>{formatClock(line.at, prefs)}</time>
              <span className="voice-talk__by">{byOf(line.by)}</span>
              <span>{line.text}</span>
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}
