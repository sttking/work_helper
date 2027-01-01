import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

interface Props extends HTMLAttributes<HTMLDivElement> {
  /** The address of the list the person came from, its tab, filters and page included — not the list's bare root. */
  backHref?: string;
  backLabel?: ReactNode;
  /** After the back link: the item's name, state. */
  left?: ReactNode;
  /** Status or secondary actions, at the right end. */
  right?: ReactNode;
}

/** The top row of a screen about one item reached from another screen. A list opened from the sidebar has none. */
export function AdminPageHeader({ backHref, backLabel, left, right, className, ...rest }: Props) {
  return (
    <div className={cx('admin-page-header', className)} {...rest}>
      <div className="admin-page-header__left">
        {backHref !== undefined && (
          <a className="button button--dark button--sm" href={backHref}>
            <span aria-hidden="true">← </span>{backLabel ?? t('part.back')}
          </a>
        )}
        {left}
      </div>
      {right !== undefined && <div className="admin-page-header__right">{right}</div>}
    </div>
  );
}
