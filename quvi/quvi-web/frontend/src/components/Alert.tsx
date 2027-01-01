import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { Icon, type IconName } from './Icon';

export type AlertTone = 'success' | 'error' | 'warning' | 'info' | 'failure' | 'neutral';

const ICONS: Record<AlertTone, IconName> = {
  success: 'check', error: 'markAlert', failure: 'markAlert', warning: 'markAlert', info: 'markInfo', neutral: 'markNone',
};

/** For a part that writes the `.alert` markup itself. */
export function AlertIcon({ tone }: { tone: AlertTone }) {
  return <span className="alert__icon"><Icon name={ICONS[tone]} /></span>;
}

export interface AlertDetail {
  /** Where the reason points (a row, a tool name). */
  row?: ReactNode;
  message: ReactNode;
}

interface Props extends HTMLAttributes<HTMLDivElement> {
  tone: AlertTone;
  /** For the slot beside a button — a one-line result instead of a paragraph. */
  compact?: boolean;
  onClose?: () => void;
  /** A heading line over `detail`; with it, `children` is not drawn. */
  summary?: ReactNode;
  detail?: AlertDetail[];
}

/** A warning or result that stays in the screen. A passing notice is a toast (`showAlert`), not this. */
export function Alert({ tone, compact, onClose, summary, detail, className, children, ...rest }: Props) {
  const urgent = tone === 'error' || tone === 'failure' || tone === 'warning';
  return (
    <div className={cx('alert', `alert--${tone}`, compact && 'alert--compact', className)} role={urgent ? 'alert' : 'status'} {...rest}>
      <AlertIcon tone={tone} />
      {summary !== undefined ? (
        <div className="alert__content">
          <div className="alert__summary">{summary}</div>
          {detail && detail.length > 0 && (
            <ul className="alert__detail-list">
              {detail.map((d, i) => (
                <li key={i} className="alert__detail-item">
                  {d.row !== undefined && <span className="alert__detail-row">{d.row}</span>}
                  <span className="alert__detail-msg">{d.message}</span>
                </li>
              ))}
            </ul>
          )}
        </div>
      ) : (
        <div className="alert__message">{children}</div>
      )}
      {onClose && (
        <button type="button" className="alert__close" aria-label={t('part.close')} onClick={onClose}>
          <Icon name="close" size="sm" />
        </button>
      )}
    </div>
  );
}
