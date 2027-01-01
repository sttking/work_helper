import type { HTMLAttributes } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

interface LoadingProps extends Omit<HTMLAttributes<HTMLElement>, 'children'> {
  /** The result slot of an action the person pressed — 「Running…」 instead of 「Loading…」. */
  running?: boolean;
  /** Only for a count or a reason to wait (`Collecting 3/10…`); otherwise leave it to the two standard sentences. */
  text?: string;
  /** Inside a line of text (a count chip) — the spinner alone; the sentence goes to screen readers only. */
  inline?: boolean;
  /** Centre it where the slot itself sets no alignment. */
  center?: boolean;
}

/**
 * Where a list, table or panel is first filled, or where a pressed action's result will land. Draws nothing for the first
 * 300ms (CSS), so a fast load never flashes — screens add no timer. Changing `text` keeps the node, so the delay is not re-run.
 */
export function Loading({ running, text, inline, center, className, ...rest }: LoadingProps) {
  const sentence = text ?? t(running ? 'part.running' : 'part.loading');
  if (inline) {
    return (
      <span className={cx('loading-status loading-status--inline', className)} role="status" aria-label={sentence} {...rest}>
        <span className="spinner spinner--sm" aria-hidden="true" />
      </span>
    );
  }
  return (
    <div className={cx('loading-status', center && 'loading-status--center', className)} role="status" {...rest}>
      <span className="spinner spinner--sm" aria-hidden="true" />
      <span>{sentence}</span>
    </div>
  );
}

/** A table's single loading row. */
export function LoadingRow({ colSpan, ...opts }: LoadingProps & { colSpan: number }) {
  return (
    <tr className="loading-row">
      <td colSpan={colSpan}><Loading {...opts} /></td>
    </tr>
  );
}

/** Takes the place the loading line held, at once (no delay). */
export function LoadFailed({ detail, center }: { detail: string; center?: boolean }) {
  return (
    <div className={cx('loading-status', 'loading-status--failed', center && 'loading-status--center')} role="alert">
      {t('part.loadFailed', { detail })}
    </div>
  );
}
