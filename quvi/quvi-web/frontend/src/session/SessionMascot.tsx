import { Mascot, type MascotMood } from '../components/Mascot';
import { cx } from '../components/cx';
import { t, type StringKey } from '../i18n';
import { useMascotMood, useWriting, type MascotSignals } from './mascotMood';

/** The moods that are said in words in the name's place: the ones in which a turn is under way or waits for the person. */
const SAID: Partial<Record<MascotMood, StringKey>> = {
  typing: 'session.mascot.typing',
  thinking: 'session.mascot.thinking',
  working: 'session.mascot.working',
  asking: 'session.mascot.asking',
};

/**
 * The agent's character, at the top middle of its conversation: in a round, its name under it; while it is doing
 * something the name gives way to what it does. It reads the message box itself, so a key pressed there redraws nothing but this. Hidden from screen
 * readers: the conversation says the same in its own words.
 */
export function SessionMascot(signals: Omit<MascotSignals, 'typing'>) {
  const mood = useMascotMood({ ...signals, typing: useWriting() });
  const said = SAID[mood];
  return (
    <div className="cv-mascot" aria-hidden="true">
      <span className="cv-mascot__round"><Mascot mood={mood} className="cv-mascot__pet" /></span>
      <span className={cx('cv-mascot__name', said && 'cv-mascot__name--doing')}>{t(said ?? 'session.mascot.name')}</span>
    </div>
  );
}
