import { useEffect, useRef, useState } from 'react';
import type { MascotMood } from '../components/Mascot';

export interface MascotSignals {
  /** A turn runs. */
  running: boolean;
  /** The model thinks: the turn runs with no tool and nobody to wait for. */
  thinking: boolean;
  /** A tool runs. */
  tool: boolean;
  /** A card waits for the person. */
  asking: boolean;
  /** The last thing tried here failed and still says so on the screen. */
  failed: boolean;
  /** The turn that ended last ran to its end and its answer stands in the conversation: not one that failed, was stopped or said nothing. */
  answered: boolean;
  /** The person has words in the message box. */
  typing: boolean;
}

/** How long after the last key the person still counts as writing. */
const WRITING_MS = 4_000;

/** Whether the person is writing in the conversation's message box: words stand in it and a key went down a moment ago. */
export function useWriting(): boolean {
  const [writing, setWriting] = useState(false);
  useEffect(() => {
    let rest: ReturnType<typeof setTimeout> | undefined;
    const typed = (e: Event) => {
      const box = e.target;
      if (!(box instanceof HTMLTextAreaElement) || box.closest('#chatPane') === null) return;
      clearTimeout(rest);
      setWriting(box.value !== '');
      rest = setTimeout(() => setWriting(false), WRITING_MS);
    };
    document.addEventListener('input', typed);
    return () => { document.removeEventListener('input', typed); clearTimeout(rest); };
  }, []);
  return writing;
}

/** How long the character is glad that an answer was completed. */
export const GLAD_MS = 3_300;
/** How long nothing happens before it falls asleep. */
export const SLEEPY_MS = 90_000;

/** What the conversation is doing now. A card that waits wins over all: only the person can move it on. */
export function mascotMood(s: MascotSignals): Exclude<MascotMood, 'done' | 'asleep'> {
  if (s.asking) return 'asking';
  if (s.running) return s.tool ? 'working' : s.thinking ? 'thinking' : 'asking';
  if (s.failed) return 'failed';
  return s.typing ? 'typing' : 'idle';
}

/** `mascotMood`, glad for a moment after a turn ends with an answer and asleep once nothing has happened for long. */
export function useMascotMood(signals: MascotSignals): MascotMood {
  const mood = mascotMood(signals);
  const [passing, setPassing] = useState<'done' | 'asleep' | null>(null);
  const ran = useRef(signals.running);
  // Read as the turn ends: an answer taken back later must not start the effect again, which would drop the timer that ends the joy.
  const answered = useRef(signals.answered);
  answered.current = signals.answered;

  useEffect(() => {
    const ended = ran.current && !signals.running && answered.current;
    ran.current = signals.running;
    if (mood !== 'idle') { setPassing(null); return undefined; }
    if (ended) setPassing('done');
    const glad = ended ? setTimeout(() => setPassing(null), GLAD_MS) : undefined;
    const sleepy = setTimeout(() => setPassing('asleep'), SLEEPY_MS);
    return () => { clearTimeout(glad); clearTimeout(sleepy); };
  }, [mood, signals.running]);

  return mood === 'idle' && passing ? passing : mood;
}
