import { useEffect, useRef, useState } from 'react';
import { t } from '../i18n';
import './TopLoadingBar.css';

export type TopLoadingState = 'idle' | 'loading' | 'finishing' | 'failed' | 'fading';

interface TopLoadingBarProps {
  /** Whether a screen transition is currently fetching data. */
  active: boolean;
  /** Whether the transition that just ended failed. */
  failed?: boolean;
}

/**
 * YouTube-style thin top progress bar for fetch-and-render screen transitions.
 * Stays hidden when idle (e.g. cached instant switches), trickles while loading,
 * fills to 100% and fades out on completion, and never freezes on error.
 */
export function TopLoadingBar({ active, failed = false }: TopLoadingBarProps) {
  const [state, setState] = useState<TopLoadingState>(active ? 'loading' : 'idle');
  const [progress, setProgress] = useState<number>(active ? 20 : 0);
  const prevActive = useRef(active);

  useEffect(() => {
    const timers: number[] = [];
    const schedule = (fn: () => void, ms: number) => {
      const id = window.setTimeout(fn, ms);
      timers.push(id);
      return id;
    };

    if (active) {
      setState('loading');
      setProgress(22);
      // Trickle asymptotically toward 88% so the user sees steady movement without stalling at 100%.
      const interval = window.setInterval(() => {
        setProgress((p) => {
          if (p >= 88) return p;
          const step = Math.max(1.5, (90 - p) * 0.18);
          return Math.min(88, Math.round((p + step) * 10) / 10);
        });
      }, 180);
      prevActive.current = true;
      return () => {
        window.clearInterval(interval);
        timers.forEach((id) => window.clearTimeout(id));
      };
    }

    if (prevActive.current) {
      prevActive.current = false;
      setProgress(100);
      setState(failed ? 'failed' : 'finishing');
      schedule(() => {
        setState('fading');
        schedule(() => {
          setState('idle');
          setProgress(0);
        }, 220);
      }, failed ? 260 : 180);
    }

    return () => {
      timers.forEach((id) => window.clearTimeout(id));
    };
  }, [active, failed]);

  if (state === 'idle') return null;

  return (
    <div
      className="top-loading-bar"
      role="progressbar"
      aria-label={t('part.loading')}
      aria-busy={state === 'loading'}
      aria-valuemin={0}
      aria-valuemax={100}
      aria-valuenow={Math.round(progress)}
      data-testid="top-loading-bar"
      data-state={state}
    >
      <div className="top-loading-bar__fill" style={{ width: `${progress}%` }} />
    </div>
  );
}
