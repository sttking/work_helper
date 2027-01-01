import { useEffect, useState } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { Icon } from './Icon';

// setTimeout's longest delay (about 24.8 days); a longer one fires at once, so an expiry further off is not timed.
const MAX_TIMER_MS = 2147483647;

interface Props {
  /** Operator text, drawn as text — never as markup, since it reaches every person's screen. */
  message: string;
  level?: 'info' | 'warning';
  /** ISO time; once it passes, an open screen drops the banner by itself. */
  expiresAt?: string;
  /** The ×. Remembering the dismissal (per `updatedAt`) is the caller's. Absent: a state that leaves by itself, no ×. */
  onDismiss?: () => void;
  className?: string;
}

/** The Announcement over the top centre of the page, outside its flow. Draws nothing for an empty or expired one. */
export function AnnouncementBanner({ message, level = 'info', expiresAt, onDismiss, className }: Props) {
  const expiry = expiresAt ? new Date(expiresAt).getTime() : null;
  const [expired, setExpired] = useState(() => expiry !== null && expiry <= Date.now());

  useEffect(() => {
    if (expiry === null) {
      setExpired(false);
      return;
    }
    const remaining = expiry - Date.now();
    setExpired(remaining <= 0);
    if (remaining <= 0 || remaining >= MAX_TIMER_MS) return;
    const timer = setTimeout(() => setExpired(true), remaining);
    return () => clearTimeout(timer);
  }, [expiry]);

  if (!message || expired) return null;
  const warning = level === 'warning';
  return (
    <div className={cx('announcement-banner', warning && 'announcement-banner--warning', className)} role={warning ? 'alert' : 'status'}>
      <div className="announcement-banner__text">{message}</div>
      {onDismiss && (
        <button type="button" className="announcement-banner__close" aria-label={t('part.announcement.close')} onClick={onDismiss}>
          <Icon name="close" />
        </button>
      )}
    </div>
  );
}
