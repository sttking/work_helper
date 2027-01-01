import type { HTMLAttributes } from 'react';
import { cx } from './cx';

export type StatusTone = 'success' | 'error' | 'warning' | 'running' | 'neutral';

/**
 * A verdict — a dot and a word. `running`, in the brand colour, is only for work still going on; needing blue or purple for
 * anything else means the thing is a kind, i.e. a `Pill`. `filled` draws the word on
 * the tone's ground instead of the dot — for the one mark a row ends with, never for a column of them.
 */
export function StatusBadge({ tone = 'neutral', filled, className, ...rest }: HTMLAttributes<HTMLSpanElement> & { tone?: StatusTone; filled?: boolean }) {
  return <span className={cx('status-badge', `status-badge--${tone}`, filled && 'status-badge--filled', className)} {...rest} />;
}
