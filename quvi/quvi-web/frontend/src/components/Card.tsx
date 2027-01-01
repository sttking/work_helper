import type { HTMLAttributes, ReactNode } from 'react';
import { cx } from './cx';

interface Props extends Omit<HTMLAttributes<HTMLDivElement>, 'title'> {
  title?: ReactNode;
  /** A name beside the title, shortened with … when the row is tight. */
  subtitle?: ReactNode;
  /** Handles at the right end of the header row. */
  actions?: ReactNode;
  footer?: ReactNode;
  /** The one-line header (body-size title) even without subtitle or handles — so it lines up with sibling cards that have them. */
  bar?: boolean;
  /** Children go in without the body padding — for rows (settings fields) whose lines must reach the card's edges. */
  flush?: boolean;
  /** Rounder corners — for a screen whose cards stand apart as things of their own, not as one form's sections. */
  soft?: boolean;
}

export function Card({ title, subtitle, actions, footer, bar: barred, flush, soft, className, children, ...rest }: Props) {
  const bar = barred || subtitle !== undefined || actions !== undefined;
  return (
    <div className={cx('card', soft && 'card--soft', className)} {...rest}>
      {(title !== undefined || bar) && (
        <div className={cx('card__header', bar && 'card__header--bar')}>
          {title !== undefined && <h3 className="card__title">{title}</h3>}
          {subtitle !== undefined && <span className="card__subtitle">{subtitle}</span>}
          {actions !== undefined && <div className="card__actions">{actions}</div>}
        </div>
      )}
      {flush || children == null || children === false ? children : <div className="card__body">{children}</div>}
      {footer !== undefined && <div className="card__footer">{footer}</div>}
    </div>
  );
}
